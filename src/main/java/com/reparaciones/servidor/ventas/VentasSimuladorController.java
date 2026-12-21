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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

    private final AjustesVentas ajustes;
    private final VentasDAO dao;
    private final FilasDAO filasDao;
    private final VistaFilas vistaFilas;
    private final Volcador volcador;
    private final RegistroIdempotencia idempotencia;
    private final Clock clock;

    @Autowired
    public VentasSimuladorController(AjustesVentas ajustes, VentasDAO dao, FilasDAO filasDao, VistaFilas vistaFilas, Volcador volcador,
                                     RegistroIdempotencia idempotencia) {
        this(ajustes, dao, filasDao, vistaFilas, volcador, idempotencia, Clock.system(ImportadorNsys.MADRID));
    }

    VentasSimuladorController(AjustesVentas ajustes, VentasDAO dao, FilasDAO filasDao, VistaFilas vistaFilas, Volcador volcador,
                              RegistroIdempotencia idempotencia, Clock clock) {
        this.ajustes = ajustes;
        this.dao = dao;
        this.filasDao = filasDao;
        this.vistaFilas = vistaFilas;
        this.volcador = volcador;
        this.idempotencia = idempotencia;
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

    // ---------------------------------------------------------------- vistas

    private PedidoVentaVista pedidoVista(String orderId) {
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
            List<LineaVentaVista> lineas = new ArrayList<>();
            for (VentasDAO.LineaAbierta l : a.lineas().getOrDefault(p.idVenta(), List.of())) {
                FilaVista f = filas.get(l.estado().idFila());
                if (f != null) lineas.add(linea(f, l));
            }
            List<ComplementoVista> complementos = a.complementos().getOrDefault(p.idVenta(), List.of()).stream()
                    .map(c -> new ComplementoVista(c.sku(), c.cantidad(), c.precio())).toList();
            r.add(new PedidoVentaVista(p.orderId(), p.cliente(), p.fecha(), p.origen(), p.idMarketplace(), p.lineaFact(), p.formaPago(),
                    p.facturadoEn() != null, p.enEsperaEn() != null, p.nota(), lineas, complementos));
        }
        r.sort(POR_NUMERO_DESC);
        return r;
    }

    /** Numero de pedido de mayor a menor; los que no son un numero, detras (y entre ellos, de mayor a menor como texto). */
    static final Comparator<PedidoVentaVista> POR_NUMERO_DESC = (x, y) -> {
        boolean nx = x.orderId().matches("\\d+"), ny = y.orderId().matches("\\d+");
        if (nx && ny) return new BigInteger(y.orderId()).compareTo(new BigInteger(x.orderId()));
        if (nx != ny) return nx ? -1 : 1;
        return y.orderId().compareTo(x.orderId());
    };

    static LineaVentaVista linea(FilaVista f, VentasDAO.LineaAbierta l) {
        EstadoLinea e = l.estado();
        String conflictoErp = null;
        if (e.enConflicto())
            conflictoErp = "M".equals(e.conflictoCol()) ? (ok(e) ? "OK" : "") : (e.lErp() != null ? e.lErp() : e.lHoja());
        return new LineaVentaVista(f, nota(e), ok(e), e.okEn(), e.pendiente(), e.pendienteDesde(), e.intentos(), l.ultimoError(),
                e.enConflicto() ? e.conflictoCol() : null, e.enConflicto() ? e.conflictoHoja() : null, conflictoErp,
                l.avisoPrecio(), l.precio(), errorFinal(e));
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
}
