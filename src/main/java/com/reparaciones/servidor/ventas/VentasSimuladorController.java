package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.nsys.ImportadorNsys;
import com.reparaciones.servidor.pedidos.FilaPedido;
import com.reparaciones.servidor.pedidos.FilaVista;
import com.reparaciones.servidor.pedidos.FilasDAO;
import com.reparaciones.servidor.pedidos.ImeiDuplicadoException;
import com.reparaciones.servidor.pedidos.LecturaFilas;
import com.reparaciones.servidor.pedidos.LecturaGuardada;
import com.reparaciones.servidor.pedidos.Marca;
import com.reparaciones.servidor.pedidos.Reservas;
import com.reparaciones.servidor.pedidos.SincroSimulador;
import com.reparaciones.servidor.pedidos.VistaFilas;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigInteger;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Ventas · Simulador fase 2: logistica trabaja los pedidos del «Registro actividad» desde el ERP (nota y OK de cada linea, espera y
 *  nota del pedido, conflictos con la hoja). El IMEI se pone con el PUT de Pedidos. Toda escritura exige la fase 2 encendida
 *  ({@code ventas.simulador.escribir}); con ella apagada, 409. Cada escritura devuelve el pedido releido. */
@RestController
@RequestMapping("/api/ventas/simulador")
@PreAuthorize("hasRole('LOGISTICA')")
public class VentasSimuladorController {

    private static final Logger log = LoggerFactory.getLogger(VentasSimuladorController.class);
    static final String MSG_APAGADA = "La fase 2 del Simulador está apagada";
    static final String MSG_NOTA_IMEI = "Para un IMEI usa la celda del IMEI";
    static final String MSG_NOTA_LARGA = "La nota admite como mucho 60 caracteres";
    static final String MSG_QUITA_IMEI = "Quita el IMEI antes de poner una nota";
    static final String MSG_OK = "Indica si dar el OK (true o false)";
    static final String MSG_OK_SIN_IMEI = "Para dar el OK hace falta el IMEI";
    static final String MSG_FACTURADO = "Este pedido ya está facturado";
    static final String MSG_ESPERA = "Indica si poner el pedido en espera (true o false)";
    static final String MSG_NOTA_PEDIDO = "La nota del pedido admite como mucho 200 caracteres";
    static final String MSG_QUEDARSE = "Indica con qué quedarse: HOJA o ERP";
    static final String MSG_SIN_CONFLICTO = "Esta línea no tiene ningún conflicto abierto";
    static final String MSG_NO_SIMULADOR = "Esta fila no es del Simulador";
    static final String MSG_SIN_LINEA = "Esta fila no está en ningún pedido del Simulador que siga el ERP";
    static final String MSG_HISTORICO = "La fila es del histórico y no se edita";
    /** Nota de la marca ESPERA_STOCK que pone (y quita) la espera de un pedido; una marca a mano no se toca. */
    static final String NOTA_ESPERA = "En espera (pedido)";
    static final int MAX_NOTA = 60;
    static final int MAX_NOTA_PEDIDO = 200;
    static final int DIAS = 14;
    static final int MINUTOS_VIEJAS = 15;
    static final int DIAS_CATALOGO = 180;

    private final AjustesVentas ajustes;
    private final VentasDAO dao;
    private final FilasDAO filasDao;
    private final VistaFilas vistaFilas;
    private final Volcador volcador;
    private final AltaPedidos alta;
    private final RegistroIdempotencia idempotencia;
    private final Clock clock;

    @Autowired
    public VentasSimuladorController(AjustesVentas ajustes, VentasDAO dao, FilasDAO filasDao, VistaFilas vistaFilas, Volcador volcador,
                                     RegistroIdempotencia idempotencia, AltaPedidos alta) {
        this(ajustes, dao, filasDao, vistaFilas, volcador, idempotencia, alta, Clock.system(ImportadorNsys.MADRID));
    }

    VentasSimuladorController(AjustesVentas ajustes, VentasDAO dao, FilasDAO filasDao, VistaFilas vistaFilas, Volcador volcador,
                              RegistroIdempotencia idempotencia, AltaPedidos alta, Clock clock) {
        this.ajustes = ajustes;
        this.dao = dao;
        this.filasDao = filasDao;
        this.vistaFilas = vistaFilas;
        this.volcador = volcador;
        this.idempotencia = idempotencia;
        this.alta = alta;
        this.clock = clock;
    }

    /** Los pedidos sin facturar de los ultimos 14 dias y todos los creados en el ERP sin facturar; con {@code cerrados}, tambien los
     *  facturados de los ultimos 14 dias. Por numero de pedido, el mas nuevo primero. Funciona tambien con la fase 2 apagada. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = ListaPedidosVenta.class)))
    })
    @GetMapping("/pedidos")
    public ListaPedidosVenta pedidos(@RequestParam(required = false, defaultValue = "false") boolean cerrados) {
        LocalDateTime ahora = LocalDateTime.now(clock);
        List<PedidoVentaVista> pedidos = vistas(dao.abiertos(DIAS, cerrados, ahora.toLocalDate()));
        Volcador.Estado v = volcador.estado();
        LocalDateTime lectura = filasDao.ultimaLectura(Set.of(LecturaFilas.OK)).map(LecturaGuardada::fin).orElse(null);
        EstadoVolcadoVista estado = new EstadoVolcadoVista(ajustes.escribir(), lectura, v.ultimaBuena(), v.ultimoError(), v.pendientes(),
                dao.pendientesViejas(ahora.minusMinutes(MINUTOS_VIEJAS)));
        return new ListaPedidosVenta(estado, pedidos);
    }

    /** Pone (o, vacia, quita) la nota de la L de una linea sin IMEI: hasta 60 caracteres, recortada, y no un IMEI (ese va en la celda del IMEI). */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/lineas/{idFila}/nota")
    public PedidoVentaVista nota(@PathVariable int idFila, @RequestBody PeticionNota req,
                                 @AuthenticationPrincipal UsuarioPrincipal principal,
                                 @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        String nota = req.nota() == null ? "" : req.nota().strip();
        if (nota.length() > MAX_NOTA) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NOTA_LARGA);
        if (esImei(nota)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NOTA_IMEI);
        FilaPedido fila = filaDelSimulador(idFila);
        EstadoLinea e = linea(idFila);
        if (tieneImei(fila)) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_QUITA_IMEI);
        if (dao.facturadoDeFila(idFila)) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_FACTURADO);
        return idempotencia.ejecutar(principal.getIdUsu(), "ventas-nota", claveIdempotencia, new CambioNota(idFila, nota), () -> {
            dao.quererL(idFila, nota, LocalDateTime.now(clock));
            return pedidoVista(e.orderId());
        });
    }

    /** Da ({@code ok} true, exige el IMEI de la fila) o quita el OK de una linea. 409 si el pedido ya esta facturado. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/lineas/{idFila}/ok")
    public PedidoVentaVista ok(@PathVariable int idFila, @RequestBody PeticionOk req,
                               @AuthenticationPrincipal UsuarioPrincipal principal,
                               @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        if (req.ok() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_OK);
        boolean ok = req.ok();
        FilaPedido fila = filaDelSimulador(idFila);
        EstadoLinea e = linea(idFila);
        if (ok && !tieneImei(fila)) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_OK_SIN_IMEI);
        if (dao.facturadoDeFila(idFila)) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_FACTURADO);
        return idempotencia.ejecutar(principal.getIdUsu(), "ventas-ok", claveIdempotencia, new CambioOk(idFila, ok), () -> {
            dao.quererOk(idFila, ok, principal.getIdUsu(), LocalDateTime.now(clock));
            return pedidoVista(e.orderId());
        });
    }

    /** Pone o quita la espera del pedido. Al ponerla, las filas vivas sin IMEI ni marca del pedido llevan ESPERA_STOCK con la nota
     *  «En espera (pedido)» y su reserva se suelta en ese momento (MARCADA, salvo con la etiqueta impresa); al quitarla,
     *  se quita esa marca solo donde tenga esa nota (una marca puesta a mano se queda). */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/pedidos/{orderId}/espera")
    public PedidoVentaVista espera(@PathVariable String orderId, @RequestBody PeticionEspera req,
                                   @AuthenticationPrincipal UsuarioPrincipal principal,
                                   @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        if (req.espera() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_ESPERA);
        boolean espera = req.espera();
        if (!dao.existePedido(orderId)) throw pedidoNoExiste(orderId);
        return idempotencia.ejecutar(principal.getIdUsu(), "ventas-espera", claveIdempotencia, new CambioEspera(orderId, espera), () -> {
            LocalDateTime ahora = LocalDateTime.now(clock);
            Integer usu = principal.getIdUsu();
            dao.espera(orderId, espera, usu, ahora);
            String esperaStock = Marca.ESPERA_STOCK.name();
            int marcadas = 0;
            for (FilaPedido f : filasDao.porIds(dao.filasDe(orderId))) {
                if (espera) {
                    // marcaAnterior "" = solo si sigue sin marca (con la fila bloqueada): nunca se pisa una marca a mano.
                    if (f.cerradaEn() == null && !tieneImei(f) && f.marca() == null
                            && filasDao.ponerMarca(f.id(), esperaStock, NOTA_ESPERA, "", usu, ahora) == FilasDAO.Resultado.PUESTO) {
                        marcadas++;
                        // M-5: la reserva se suelta ya, como la soltaria la pasada (MARCADA: el bot devuelve el movil); con la
                        // etiqueta impresa no (pudo salir con ella: CON_ETIQUETA, lo decide la pasada).
                        if (f.imeiReservado() != null && f.impresaEn() == null)
                            filasDao.soltarReserva(f.id(), f.imeiReservado(), Reservas.MARCADA, ahora);
                    }
                } else if (esperaStock.equals(f.marca()) && NOTA_ESPERA.equals(f.marcaNota())
                        && filasDao.ponerMarca(f.id(), null, null, esperaStock, usu, ahora) == FilasDAO.Resultado.PUESTO) marcadas++;
            }
            log.info("Ventas: espera {} en un pedido; {} fila(s) {}", espera ? "puesta" : "quitada", marcadas, espera ? "marcadas" : "desmarcadas");
            return pedidoVista(orderId);
        });
    }

    /** Pone (o, vacia, quita) la nota del pedido: hasta 200 caracteres, recortada. Solo en el ERP: no va a la hoja. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/pedidos/{orderId}/nota")
    public PedidoVentaVista notaPedido(@PathVariable String orderId, @RequestBody PeticionNota req,
                                       @AuthenticationPrincipal UsuarioPrincipal principal,
                                       @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        String texto = req.nota() == null ? "" : req.nota().strip();
        if (texto.length() > MAX_NOTA_PEDIDO) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NOTA_PEDIDO);
        String nota = texto.isEmpty() ? null : texto;
        if (!dao.existePedido(orderId)) throw pedidoNoExiste(orderId);
        return idempotencia.ejecutar(principal.getIdUsu(), "ventas-nota-pedido", claveIdempotencia, new CambioNotaPedido(orderId, nota), () -> {
            dao.notaPedido(orderId, nota);
            return pedidoVista(orderId);
        });
    }

    /** Resuelve el conflicto abierto de una linea: HOJA (vale lo del Simulador; si es un IMEI en la L, se pone tambien en la fila; si
     *  la L de la hoja esta vacia o es una nota, la fila suelta su IMEI y queda abierta para picar otra vez) o ERP (se vuelve a volcar
     *  lo del ERP). Una linea en error final (agoto los intentos de volcarla) con ERP vuelve a la cola. 409 si no hay conflicto (ni
     *  error final, con ERP) o si el IMEI de la hoja ya esta en otra fila (no se resuelve). */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PostMapping("/lineas/{idFila}/conflicto")
    public PedidoVentaVista conflicto(@PathVariable int idFila, @RequestBody PeticionConflicto req,
                                      @AuthenticationPrincipal UsuarioPrincipal principal,
                                      @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        if (!"HOJA".equals(req.quedarse()) && !"ERP".equals(req.quedarse()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_QUEDARSE);
        boolean hoja = "HOJA".equals(req.quedarse());
        FilaPedido fila = filaDelSimulador(idFila);
        EstadoLinea e = linea(idFila);
        boolean reintentar = !e.enConflicto() && !hoja && errorFinal(e);
        if (!e.enConflicto() && !reintentar) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SIN_CONFLICTO);
        return idempotencia.ejecutar(principal.getIdUsu(), "ventas-conflicto", claveIdempotencia, new CambioConflicto(idFila, hoja), () -> {
            LocalDateTime ahora = LocalDateTime.now(clock);
            if (reintentar) {
                dao.reintentar(idFila, ahora);
                log.info("Ventas: la fila {} vuelve a la cola de volcado (estaba en error final)", idFila);
                return pedidoVista(e.orderId());
            }
            String valor = e.conflictoHoja() == null ? "" : e.conflictoHoja().strip();
            // La hoja sin IMEI en la L (vacia o una nota): la fila suelta el suyo, como al quitarlo en Pedidos (vuelve al stock), y
            // queda abierta para picar otra vez. Una fila ya cerrada con el IMEI se reabre sin el.
            if (hoja && "L".equals(e.conflictoCol()) && !esImei(valor) && tieneImei(fila)) {
                if (fila.cerradaEn() != null) filasDao.corregirSimulador(idFila, null, ahora);
                else {
                    FilasDAO.Resultado r = filasDao.ponerImei(idFila, null, null, principal.getIdUsu(), ahora);
                    if (r == FilasDAO.Resultado.NO_EXISTE) throw filaNoExiste(idFila);
                    if (r == FilasDAO.Resultado.CERRADA) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
                }
            }
            // El IMEI de la hoja va tambien a la fila, salvo que ya lo tenga.
            if (hoja && "L".equals(e.conflictoCol()) && esImei(valor) && !valor.equals(fila.imei() == null ? null : fila.imei().strip())) {
                FilasDAO.Resultado r;
                try {
                    r = filasDao.ponerImei(idFila, valor, null, principal.getIdUsu(), ahora);
                } catch (ImeiDuplicadoException ex) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, ex.mensaje());
                }
                if (r == FilasDAO.Resultado.NO_EXISTE) throw filaNoExiste(idFila);
                if (r == FilasDAO.Resultado.CERRADA) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
                if (r == FilasDAO.Resultado.PUESTO) soltarReservasPorPuesto(idFila, valor, principal.getIdUsu(), ahora);
            }
            dao.resolver(idFila, hoja, ahora);
            log.info("Ventas: conflicto de la fila {} (columna {}) resuelto con {}", idFila, e.conflictoCol(), hoja ? "la hoja" : "el ERP");
            return pedidoVista(e.orderId());
        });
    }

    /** Como en Pedidos (1.5.2): el IMEI puesto deja de estar reservado en otras filas, en una transaccion aparte; si falla, el IMEI
     *  ya esta guardado y la pasada de reservas lo suelta. */
    private void soltarReservasPorPuesto(int idFila, String imei, Integer idUsu, LocalDateTime ahora) {
        try {
            int n = filasDao.soltarReservasPorPuesto(idFila, imei, idUsu, ahora);
            if (n > 0) log.info("Ventas: IMEI de la hoja puesto en la fila {}: {} reserva(s) soltada(s) en otras filas", idFila, n);
        } catch (RuntimeException ex) {
            log.warn("Ventas: no se pudo soltar al momento la reserva del IMEI puesto en la fila {}; la suelta la pasada", idFila, ex);
        }
    }

    // ---------------------------------------------------------------- entrega 2: pedidos del ERP

    /** Lo que ofrece el formulario: los SKUs de movil de las filas del Simulador de los ultimos 180 dias, los complementos fijos y los
     *  clientes (sin los excluidos, cuyos pedidos llegan solos de su hoja). */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = CatalogoVentas.class))),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @GetMapping("/catalogo")
    public CatalogoVentas catalogo() {
        exigirFase2();
        LocalDate hoy = LocalDateTime.now(clock).toLocalDate();
        return new CatalogoVentas(dao.skusRecientes(hoy.minusDays(DIAS_CATALOGO)), SincroVentas.COMPLEMENTOS_FIJOS,
                dao.clientes(ajustes.excluidos()));
    }

    /** Crea un pedido del ERP (cliente y lineas); devuelve el pedido nuevo. Sin transaccion propia: {@code AltaPedidos.crear} abre la
     *  suya en cada intento de numerarlo. Con la misma clave de idempotencia, un reintento no crea otro. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PostMapping("/pedidos")
    public PedidoVentaVista crear(@RequestBody PeticionPedidoVenta req, @AuthenticationPrincipal UsuarioPrincipal principal,
                                  @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        // solo la escritura va dentro: ya confirmada, un fallo al releer no debe soltar la clave (el reintento crearia otro pedido).
        // La vista se lee por su ID_VENTA: si el volcador lo ha renumerado entre medias, una repeticion devuelve su numero nuevo.
        AltaPedidos.Creado creado = idempotencia.ejecutar(principal.getIdUsu(), "ventas-crear", claveIdempotencia,
                new CambioCrear(req.cliente(), req.lineas()), () -> alta.crear(req.cliente(), req.lineas(), principal.getIdUsu()));
        List<PedidoVentaVista> p = vistas(dao.pedidoPorId(creado.idVenta()));
        if (p.isEmpty()) throw pedidoNoExiste(creado.orderId());
        return p.get(0);
    }

    /** Deja el pedido del ERP con las lineas del formulario (las que no vienen se quitan, las nuevas se crean); el cliente se ignora. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/pedidos/{orderId}/lineas")
    public PedidoVentaVista editar(@PathVariable String orderId, @RequestBody PeticionPedidoVenta req,
                                   @AuthenticationPrincipal UsuarioPrincipal principal,
                                   @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        int idVenta = idempotencia.ejecutar(principal.getIdUsu(), "ventas-editar", claveIdempotencia,
                new CambioEditar(orderId, req.lineas()), () -> alta.editar(orderId, req.lineas(), principal.getIdUsu()));
        return pedidoVistaPorId(idVenta, orderId);
    }

    /** Quita una linea del pedido del ERP (sin OK ni IMEI): queda por borrar hasta que el volcador la quite de la hoja. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @DeleteMapping("/pedidos/{orderId}/lineas/{idVFila}")
    public PedidoVentaVista quitar(@PathVariable String orderId, @PathVariable int idVFila,
                                   @AuthenticationPrincipal UsuarioPrincipal principal,
                                   @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        int idVenta = idempotencia.ejecutar(principal.getIdUsu(), "ventas-quitar", claveIdempotencia, new CambioQuitar(orderId, idVFila),
                () -> alta.quitar(orderId, idVFila, principal.getIdUsu()));
        return pedidoVistaPorId(idVenta, orderId);
    }

    /** Cancela el pedido del ERP: quita las lineas sin OK ni IMEI. 204 si no queda ninguna (el pedido ya no se ve); si quedan lineas
     *  con el OK o un IMEI, 200 con el pedido (no se canceló: las lineas que quedan son las que no estan por borrar). */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = PedidoVentaVista.class))),
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PostMapping("/pedidos/{orderId}/cancelar")
    public ResponseEntity<PedidoVentaVista> cancelar(@PathVariable String orderId, @AuthenticationPrincipal UsuarioPrincipal principal,
                                                     @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        exigirFase2();
        int quedan = idempotencia.ejecutar(principal.getIdUsu(), "ventas-cancelar", claveIdempotencia, new CambioCancelar(orderId),
                () -> alta.cancelar(orderId, principal.getIdUsu()));
        return quedan == 0 ? ResponseEntity.<PedidoVentaVista>noContent().build() : ResponseEntity.ok(pedidoVista(orderId));
    }

    // ---------------------------------------------------------------- vistas

    /** La vista por su ID_VENTA (no cambia): tras editar o quitar, el pedido puede haber cambiado de número (renumerado por el
     *  volcador, o cancelado sin llegar a la hoja con el número soltado: sale con la lápida y sin poder editarse). */
    private PedidoVentaVista pedidoVistaPorId(int idVenta, String orderId) {
        List<PedidoVentaVista> p = vistas(dao.pedidoPorId(idVenta));
        if (p.isEmpty()) throw pedidoNoExiste(orderId);
        return p.get(0);
    }

    PedidoVentaVista pedidoVista(String orderId) {
        List<PedidoVentaVista> p = vistas(dao.pedido(orderId));
        if (p.isEmpty()) throw pedidoNoExiste(orderId);
        return p.get(0);
    }

    /** Junta cabeceras, lineas (con la vista de su fila de Pedidos) y complementos; por numero de pedido, el mas nuevo primero. */
    private List<PedidoVentaVista> vistas(VentasDAO.Abiertos a) {
        List<Integer> ids = new ArrayList<>();
        for (List<VentasDAO.LineaAbierta> ls : a.lineas().values()) for (VentasDAO.LineaAbierta l : ls) ids.add(l.estado().idFila());
        Map<Integer, FilaVista> filas = new HashMap<>();
        if (!ids.isEmpty()) for (FilaVista v : vistaFilas.vistasDe(filasDao.porIds(ids))) filas.put(v.idFila(), v);
        List<PedidoVentaVista> r = new ArrayList<>();
        for (VentasDAO.PedidoAbierto p : a.pedidos()) {
            boolean erp = AltaPedidos.ORIGEN_ERP.equals(p.origen());
            // las Venta_fila solo las tienen los pedidos del ERP
            List<VentaFila> vfilas = erp ? dao.filasDeVenta(p.idVenta()) : List.of();
            Map<Integer, VentaFila> porFila = new HashMap<>();
            for (VentaFila vf : vfilas) if (vf.idFila() != null) porFila.put(vf.idFila(), vf);
            List<LineaVentaVista> lineas = new ArrayList<>();
            for (VentasDAO.LineaAbierta l : a.lineas().getOrDefault(p.idVenta(), List.of())) {
                FilaVista f = filas.get(l.estado().idFila());
                if (f == null) continue;
                VentaFila vf = porFila.get(l.estado().idFila());
                if (vf != null && vf.estado() == VentaFila.EstadoFila.BORRADA) continue;
                lineas.add(linea(f, l, vf));
            }
            List<ComplementoVista> complementos = complementos(a.complementos().getOrDefault(p.idVenta(), List.of()), vfilas);
            boolean editable = erp && p.facturadoEn() == null && !p.cancelado();
            r.add(new PedidoVentaVista(p.orderId(), p.cliente(), p.fecha(), p.origen(), p.idMarketplace(), p.lineaFact(), p.formaPago(),
                    p.facturadoEn() != null, p.enEsperaEn() != null, p.nota(), lineas, complementos, editable, p.numeroCambiadoDe()));
        }
        r.sort(POR_NUMERO_DESC);
        return r;
    }

    /** Los complementos que lee la hoja y los del ERP aun por escribir. Cada Venta_fila de complemento ya en la hoja (EN_HOJA o por
     *  borrar) se empareja con el leido de su SKU y cantidad de la hoja (se ve una vez, con su ID_VFILA; por borrar no se ve, pero consume su pareja; una borrada ni se ve ni consume); una
     *  en CREAR sale con {@code porCrear}; una en la hoja que la lectura aun no trae sale con lo del ERP. Los leidos sin pareja salen tal cual. */
    static List<ComplementoVista> complementos(List<VentasDAO.Complemento> leidos, List<VentaFila> vfilas) {
        List<VentasDAO.Complemento> libres = new ArrayList<>(leidos);
        List<ComplementoVista> propios = new ArrayList<>();
        for (VentaFila vf : vfilas) {
            // una BORRADA se queda asi para siempre: no consume pareja (taparia un complemento igual que se ponga luego a mano)
            if (vf.esMovil() || vf.estado() == VentaFila.EstadoFila.BORRADA) continue;
            if (vf.estado() == VentaFila.EstadoFila.CREAR) {
                propios.add(new ComplementoVista(vf.sku(), vf.cantidad(), null, vf.idVFila(), true, false, avisoHoja(vf)));
                continue;
            }
            String skuHoja = (vf.skuHoja() != null ? vf.skuHoja() : vf.sku()).strip().toUpperCase(Locale.ROOT);
            int cantidadHoja = vf.cantidadHoja() != null ? vf.cantidadHoja() : vf.cantidad();
            VentasDAO.Complemento par = null;
            for (VentasDAO.Complemento c : libres)
                if (c.sku() != null && c.sku().strip().toUpperCase(Locale.ROOT).equals(skuHoja)
                        && c.cantidad() != null && c.cantidad() == cantidadHoja) { par = c; break; }
            if (par != null) libres.remove(par);
            String aviso = avisoHoja(vf);
            // uno por borrar no sale, salvo con aviso (conflicto o error final): se ve y se puede volver a quitar
            if (vf.estado() == VentaFila.EstadoFila.BORRAR && (aviso == null || !atascada(vf))) continue;
            propios.add(new ComplementoVista(vf.sku(), vf.cantidad(), par == null ? null : par.precio(), vf.idVFila(), false,
                    vf.estado() == VentaFila.EstadoFila.BORRAR, aviso));
        }
        List<ComplementoVista> r = new ArrayList<>();
        for (VentasDAO.Complemento c : leidos)
            if (libres.contains(c)) r.add(new ComplementoVista(c.sku(), c.cantidad(), c.precio(), null, false, false, null));
        r.addAll(propios);
        return r;
    }

    /** Texto corto si la fila del ERP está en conflicto con la hoja (no se reintenta sola: lo mira una persona) o pendiente con un
     *  error (se reintenta o agotó los intentos); nulo si no hay nada que avisar. No lleva lo que hay en la hoja, salvo el número
     *  de fila de una posible fila equivocada. */
    static String avisoHoja(VentaFila vf) {
        if (vf == null || vf.estado() == VentaFila.EstadoFila.BORRADA) return null;
        if (vf.conflictoEn() != null) {
            String col = vf.conflictoCol() == null ? "" : vf.conflictoCol();
            String que = switch (col) {
                case "A" -> "su fila tiene otro Order id (columna A)";
                case "G" -> "su fila tiene otro SKU (columna G), cambiado a mano";
                case "H" -> "su fila tiene otra cantidad (columna H), cambiada a mano";
                // Minor-1: una línea quitada con IMEI u OK no se borra; para quitarla de verdad hay que quitarle antes el IMEI o el OK
                case "L" -> "su fila tiene un IMEI (columna L). Para quitarla, quita antes el IMEI (en el ERP o en el Simulador) y vuelve"
                        + " a quitar la línea cuando el Simulador ya no lo tenga";
                case "M" -> "su fila tiene el OK (columna M). Para quitarla, quita antes el OK (en el ERP o en el Simulador) y vuelve a"
                        + " quitar la línea cuando el Simulador ya no lo tenga";
                case "*" -> "posible fila equivocada" + filaEquivocada(vf.conflictoHoja());
                default -> "su fila no es como la espera el ERP";
            };
            return "Conflicto con el Simulador: " + que + ("L".equals(col) || "M".equals(col) ? "." : ". Revisar a mano.");
        }
        if (!vf.pendiente() || vf.ultimoError() == null) return null;
        boolean final_ = vf.intentos() >= VentasDAO.MAX_INTENTOS;
        String aviso = (final_ ? "No se pudo escribir en el Simulador: " : "Se reintenta en el Simulador: ") + vf.ultimoError();
        // Minor-6: una quitada sin marca atascada sale volviéndola a quitar (se da por borrada si su marca sigue sin aparecer)
        if (final_ && vf.estado() == VentaFila.EstadoFila.BORRAR && Volcador.MSG_MARCA_PERDIDA.equals(vf.ultimoError()))
            aviso += ". Si su fila ya no está en el Simulador, vuelve a quitar la línea: se da por quitada sin tocar ninguna otra fila";
        return aviso;
    }

    /** La fila de una posible fila equivocada: «N» (la única que se sabe) o «escrita/marca» (Minor-2: se escribió en una y la fila
     *  del ERP está en otra). */
    private static String filaEquivocada(String hoja) {
        if (hoja == null || hoja.isBlank()) return "";
        int barra = hoja.indexOf('/');
        if (barra < 0) return " (fila " + hoja + ")";
        return ": se escribió en la fila " + hoja.substring(0, barra) + " y la fila del ERP está en la " + hoja.substring(barra + 1);
    }

    /** En conflicto o con los intentos agotados: no sigue sola. */
    private static boolean atascada(VentaFila vf) {
        return vf.conflictoEn() != null || vf.intentos() >= VentasDAO.MAX_INTENTOS;
    }

    /** Numero de pedido de mayor a menor; los que no son un numero, detras (y entre ellos, de mayor a menor como texto). */
    static final Comparator<PedidoVentaVista> POR_NUMERO_DESC = (x, y) -> {
        boolean nx = x.orderId().matches("\\d+"), ny = y.orderId().matches("\\d+");
        if (nx && ny) return new BigInteger(y.orderId()).compareTo(new BigInteger(x.orderId()));
        if (nx != ny) return nx ? -1 : 1;
        return y.orderId().compareTo(x.orderId());
    };

    static LineaVentaVista linea(FilaVista f, VentasDAO.LineaAbierta l) {
        return linea(f, l, null);
    }

    static LineaVentaVista linea(FilaVista f, VentasDAO.LineaAbierta l, VentaFila vf) {
        EstadoLinea e = l.estado();
        String conflictoErp = null;
        if (e.enConflicto())
            conflictoErp = "M".equals(e.conflictoCol()) ? (ok(e) ? "OK" : "") : (e.lErp() != null ? e.lErp() : e.lHoja());
        return new LineaVentaVista(f, nota(e), ok(e), e.okEn(), e.pendiente(), e.pendienteDesde(), e.intentos(), l.ultimoError(),
                e.enConflicto() ? e.conflictoCol() : null, e.enConflicto() ? e.conflictoHoja() : null, conflictoErp,
                l.avisoPrecio(), l.precio(), errorFinal(e), vf == null ? null : vf.idVFila(),
                vf != null && vf.estado() == VentaFila.EstadoFila.CREAR, vf != null && vf.estado() == VentaFila.EstadoFila.BORRAR,
                avisoHoja(vf));
    }

    /** Lo que hay en la L si no es un IMEI: la del ERP si la ha tocado; si no, la de la hoja. */
    static String nota(EstadoLinea e) {
        String l = e.lErp() != null ? e.lErp() : e.lHoja();
        return l == null || l.isBlank() || esImei(l) ? null : l;
    }

    /** Pendiente y sin conflicto, pero ya sin intentos: no se reintenta sola. */
    static boolean errorFinal(EstadoLinea e) {
        return e.pendiente() && !e.enConflicto() && e.intentos() >= VentasDAO.MAX_INTENTOS;
    }

    static boolean ok(EstadoLinea e) {
        return e.okErp() != null ? e.okErp() : e.okHoja();
    }

    // ---------------------------------------------------------------- comprobaciones

    private void exigirFase2() {
        if (!ajustes.escribir()) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_APAGADA);
    }

    private FilaPedido filaDelSimulador(int idFila) {
        FilaPedido fila = filasDao.porId(idFila).orElseThrow(() -> filaNoExiste(idFila));
        if (!SincroSimulador.ORIGEN.equals(fila.origen())) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_NO_SIMULADOR);
        return fila;
    }

    private EstadoLinea linea(int idFila) {
        EstadoLinea e = dao.estados(List.of(idFila)).get(idFila);
        if (e == null) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SIN_LINEA);
        return e;
    }

    private static boolean tieneImei(FilaPedido f) {
        return f.imei() != null && !f.imei().isBlank();
    }

    static boolean esImei(String s) {
        return s != null && s.strip().matches("\\d{15}");
    }

    private static ResponseStatusException filaNoExiste(int id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe la fila " + id);
    }

    private static ResponseStatusException pedidoNoExiste(String orderId) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe el pedido " + orderId);
    }

    private record CambioNota(int idFila, String nota) {}

    private record CambioOk(int idFila, boolean ok) {}

    private record CambioEspera(String orderId, boolean espera) {}

    private record CambioNotaPedido(String orderId, String nota) {}

    private record CambioConflicto(int idFila, boolean hoja) {}

    private record CambioCrear(String cliente, List<LineaPedidoVenta> lineas) {}

    private record CambioEditar(String orderId, List<LineaPedidoVenta> lineas) {}

    private record CambioQuitar(String orderId, int idVFila) {}

    private record CambioCancelar(String orderId) {}
}
