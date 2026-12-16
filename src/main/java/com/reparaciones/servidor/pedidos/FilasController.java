package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.nsys.ImportadorNsys;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** «Pedidos» como la hoja (spec «Pedidos como la hoja» §7): SUPERTECNICO y ADMIN (no hay jerarquia de roles: van los dos nombrados). */
@RestController
@RequestMapping("/api/pedidos")
@PreAuthorize("hasRole('LOGISTICA')")
public class FilasController {

    private static final Logger log = LoggerFactory.getLogger(FilasController.class);
    static final int MIN_BUSCAR = 2;
    static final String MSG_BUSCAR_CORTO = "Escribe al menos 2 caracteres";
    static final String MSG_IMEI = "Un IMEI son 15 cifras";
    static final String MSG_CAMBIADO = "Otra persona ha cambiado el IMEI de esta fila mientras tanto. Recarga y vuelve a intentarlo.";
    static final String MSG_SIMULADOR = "Esta línea es del Simulador: el IMEI se teclea allí";
    static final String MSG_SIMULADOR_NO_SEGUIDA = "Esta línea del Simulador no la sigue el ERP: cámbiala en la hoja";
    static final String MSG_HISTORICO = "La fila es del histórico y no se edita";
    static final String MSG_MARCA_CAMBIADA = "Otra persona ha cambiado la marca de esta fila mientras tanto. Recarga y vuelve a intentarlo.";
    static final String MSG_MARCA = "La marca debe ser ESPERA_STOCK, EN_REVISION, PENDIENTE_COLOR o CANCELADO (o nula para quitarla)";
    static final String MSG_NOTA = "La nota de la marca admite como mucho 200 caracteres";
    static final int MAX_NOTA = 200;
    static final String MSG_VALIDAR = "Indica si validar (true o false)";
    static final String MSG_SIN_IMEI = "La fila no tiene IMEI: no hay nada que validar";
    static final String MSG_NO_VALIDABLE = "Solo se puede validar un aviso de SKU (otro modelo, otro color o grado, grado que no se vende o SKU que el maestro no conoce)";
    static final String MSG_FALTA = "Indica si falta enviar (true o false)";
    static final String MSG_FALTA_CANCELADA = "Este móvil está cancelado: quita la cancelación antes de marcar «Falta por enviar»";
    static final String MSG_NO_MARCABLE = "Solo se puede marcar en un pedido de web con la etiqueta ya generada";

    private final VistaFilas vistaFilas;
    private final FilasDAO dao;
    private final RegistroIdempotencia idempotencia;
    private final Clock clock;
    /** Ventas · Simulador fase 2: con {@link ParticipanteSimulador#fase2()} las filas del Simulador se trabajan desde aqui. */
    private final ParticipanteSimulador participante;

    @Autowired
    public FilasController(VistaFilas vista, FilasDAO dao, RegistroIdempotencia idempotencia,
                           ObjectProvider<ParticipanteSimulador> participante) {
        this(vista, dao, idempotencia, Clock.system(ImportadorNsys.MADRID),
                participante.getIfAvailable(() -> ParticipanteSimulador.NINGUNO));
    }

    FilasController(VistaFilas vista, FilasDAO dao, RegistroIdempotencia idempotencia, Clock clock) {
        this(vista, dao, idempotencia, clock, ParticipanteSimulador.NINGUNO);
    }

    FilasController(VistaFilas vista, FilasDAO dao, RegistroIdempotencia idempotencia, Clock clock, ParticipanteSimulador participante) {
        this.vistaFilas = vista;
        this.dao = dao;
        this.idempotencia = idempotencia;
        this.clock = clock;
        this.participante = participante;
    }

    /** Una fila del Simulador solo se edita aqui con la fase 2 encendida y si el ERP la sigue ({@link ParticipanteSimulador#seguidas}):
     *  si no, 409 ({@link #MSG_SIMULADOR} como en la 1.5.5 con la fase 2 apagada; {@link #MSG_SIMULADOR_NO_SEGUIDA} con ella encendida). */
    private void exigirEditableSiSimulador(FilaPedido fila) {
        if (!SincroSimulador.ORIGEN.equals(fila.origen())) return;
        if (!participante.fase2()) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SIMULADOR);
        if (!participante.seguidas(List.of(fila.id())).contains(fila.id()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SIMULADOR_NO_SEGUIDA);
    }

    /** {@code vista}: {@code pedidos} (por defecto) o {@code simulador}, que trae solo las lineas del Simulador (de solo lectura).
     *  Sin {@code buscar}: el periodo (por defecto, el ultimo mes hasta hoy) mas las vivas. Con {@code buscar} (2 caracteres o mas):
     *  todo el historico, las 500 mas recientes. */
    @GetMapping("/filas")
    public ListaFilas filas(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                            @RequestParam(required = false) String buscar,
                            @RequestParam(required = false, defaultValue = "pedidos") String vista) {
        String texto = buscar == null ? "" : buscar.strip();
        if (!texto.isEmpty() && texto.length() < MIN_BUSCAR)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_BUSCAR_CORTO);
        boolean simulador = switch (vista) {
            case "pedidos" -> false;
            case "simulador" -> true;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "vista: pedidos o simulador");
        };
        return vistaFilas.filas(desde, hasta, texto, simulador);
    }

    @GetMapping("/filas/{id}/recomendados")
    public List<Recomendador.Candidato> recomendados(@PathVariable int id) {
        return vistaFilas.recomendados(id).orElseThrow(() -> noExiste(id));
    }

    /** Quien ha tocado el IMEI de la fila, del mas reciente al mas antiguo; lista vacia en una fila del historico (no hay registro). */
    @GetMapping("/filas/{id}/cambios")
    public List<CambioImei> cambios(@PathVariable int id) {
        FilaPedido fila = dao.porId(id).orElseThrow(() -> noExiste(id));
        if (VistaFilas.HISTORICO.equals(fila.origen())) return List.of();
        return dao.cambiosDeFila(id);
    }

    /** Pone, cambia o quita (imei nulo o en blanco) el IMEI de una fila de ShippyPro (también enviada o no pendiente). Devuelve la fila releida con su aviso. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = FilaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/filas/{id}/imei")
    public FilaVista ponerImei(@PathVariable int id, @RequestBody PeticionImei req,
                               @AuthenticationPrincipal UsuarioPrincipal principal,
                               @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        String imei = req.imei() == null || req.imei().isBlank() ? null : req.imei().strip();
        if (imei != null && !imei.matches("\\d{15}")) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_IMEI);
        String anterior = req.imeiAnterior() == null ? null : req.imeiAnterior().strip();
        if (anterior != null && !anterior.isEmpty() && !anterior.matches("[0-9]{15}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_IMEI);
        FilaPedido fila = dao.porId(id).orElseThrow(() -> noExiste(id));
        exigirEditableSiSimulador(fila);
        if (VistaFilas.HISTORICO.equals(fila.origen()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
        return idempotencia.ejecutar(principal.getIdUsu(), "pedido-imei", claveIdempotencia, new Cambio(id, imei, anterior), () -> {
            // El origen se decide en la transaccion del DAO, con la fila bloqueada.
            FilasDAO.Resultado r;
            try {
                r = dao.ponerImei(id, imei, anterior, principal.getIdUsu(), LocalDateTime.now(clock));
            } catch (ImeiDuplicadoException e) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, e.mensaje());
            }
            if (r != FilasDAO.Resultado.PUESTO) {
                if (r == FilasDAO.Resultado.NO_EXISTE) throw noExiste(id);
                if (r == FilasDAO.Resultado.CAMBIADA) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CAMBIADO);
                throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
            }
            // Fase 2: ventas apunta lo que hay que escribir en la L del Simulador (el IMEI ya esta guardado).
            if (SincroSimulador.ORIGEN.equals(fila.origen())) {
                try {
                    participante.imeiPuesto(id, imei, principal.getIdUsu(), LocalDateTime.now(clock));
                } catch (RuntimeException e) {
                    // El IMEI ya esta guardado pero no se apunto para la hoja: la proxima lectura podria quitarlo.
                    log.error("Pedidos: IMEI guardado en la fila {} del Simulador pero no apuntado para la hoja", id, e);
                    throw e;
                }
            }
            if (imei != null) soltarReservasPorPuesto(id, imei, principal.getIdUsu());
            return vistaFilas.fila(id).orElseThrow(() -> noExiste(id));
        });
    }

    /** 1.5.2: la persona manda. El IMEI que acaba de poner deja de estar reservado en otras filas al momento, en una transaccion
     *  aparte; si falla, el IMEI ya esta guardado y la pasada de reservas lo suelta como hasta ahora. */
    private void soltarReservasPorPuesto(int id, String imei, Integer idUsu) {
        try {
            int n = dao.soltarReservasPorPuesto(id, imei, idUsu, LocalDateTime.now(clock));
            if (n > 0) log.info("Pedidos: IMEI {} puesto a mano en la fila {}: {} reserva(s) soltada(s) en otras filas", imei, id, n);
        } catch (RuntimeException e) {
            log.warn("Pedidos: no se pudo soltar al momento la reserva del IMEI {} puesto en la fila {}; la suelta la pasada", imei, id, e);
        }
    }

    /** Marca ({@code falta} true) o desmarca el movil de una fila como «falta enviar» (envio parcial de un pedido de web: la etiqueta salio
     *  con todos los moviles y este todavia no). Marcar exige una fila de ShippyPro de un canal web con la etiqueta generada; marcar lo ya
     *  marcado o desmarcar lo no marcado no hace nada. Devuelve la fila releida. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = FilaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/filas/{id}/falta-enviar")
    public FilaVista ponerFaltaEnviar(@PathVariable int id, @RequestBody PeticionFaltaEnviar req,
                                      @AuthenticationPrincipal UsuarioPrincipal principal,
                                      @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        if (req.falta() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_FALTA);
        boolean falta = req.falta();
        FilaPedido fila = dao.porId(id).orElseThrow(() -> noExiste(id));
        if (SincroSimulador.ORIGEN.equals(fila.origen()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SIMULADOR);
        if (VistaFilas.HISTORICO.equals(fila.origen()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
        return idempotencia.ejecutar(principal.getIdUsu(), "pedido-falta-enviar", claveIdempotencia, new CambioFalta(id, falta), () -> {
            // Las reglas se deciden en la transaccion del DAO, con la fila bloqueada.
            FilasDAO.Resultado r = dao.ponerFaltaEnviar(id, falta, principal.getIdUsu(), LocalDateTime.now(clock));
            if (r == FilasDAO.Resultado.NO_EXISTE) throw noExiste(id);
            if (r == FilasDAO.Resultado.CERRADA) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
            if (r == FilasDAO.Resultado.NO_MARCABLE) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_NO_MARCABLE);
            if (r == FilasDAO.Resultado.CANCELADA_NO_MARCABLE) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_FALTA_CANCELADA);
            return vistaFilas.fila(id).orElseThrow(() -> noExiste(id));
        });
    }

    /** Pone, cambia o quita (marca nula) la marca de una fila de ShippyPro, con su nota opcional (hasta 200, recortada; vacia = sin nota).
     *  {@code marcaAnterior} (nula = no comprueba, "" = esperaba la fila sin marca) como el {@code imeiAnterior} del IMEI: 409 si no coincide.
     *  Poner la misma marca con otra nota es un cambio; misma marca y nota, o quitar sin marca, es un 200 sin apunte. Devuelve la fila releida.
     *  409 con el mensaje del IMEI duplicado si se quita la cancelacion y el IMEI ya esta en otra fila. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = FilaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/filas/{id}/marca")
    public FilaVista ponerMarca(@PathVariable int id, @RequestBody PeticionMarca req,
                                @AuthenticationPrincipal UsuarioPrincipal principal,
                                @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        String marca = req.marca();
        if (marca != null && !Marca.valida(marca)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_MARCA);
        String anterior = req.marcaAnterior();
        if (anterior != null && !anterior.isEmpty() && !Marca.valida(anterior))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_MARCA);
        String nota = req.nota() == null ? null : req.nota().strip();
        if (nota != null && nota.length() > MAX_NOTA) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_NOTA);
        String notaFinal = marca == null || nota == null || nota.isEmpty() ? null : nota;
        FilaPedido fila = dao.porId(id).orElseThrow(() -> noExiste(id));
        exigirEditableSiSimulador(fila);
        if (VistaFilas.HISTORICO.equals(fila.origen()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
        return idempotencia.ejecutar(principal.getIdUsu(), "pedido-marca", claveIdempotencia, new CambioMarca(id, marca, notaFinal, anterior), () -> {
            // Las reglas se deciden en la transaccion del DAO, con la fila bloqueada.
            FilasDAO.Resultado r;
            try {
                r = dao.ponerMarca(id, marca, notaFinal, anterior, principal.getIdUsu(), LocalDateTime.now(clock));
            } catch (ImeiDuplicadoException e) {
                // Quitar la cancelacion de una fila cuyo IMEI ya se puso en otra (spec 2026-11-23 §3).
                throw new ResponseStatusException(HttpStatus.CONFLICT, e.mensaje());
            }
            if (r == FilasDAO.Resultado.NO_EXISTE) throw noExiste(id);
            if (r == FilasDAO.Resultado.CAMBIADA) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_MARCA_CAMBIADA);
            if (r == FilasDAO.Resultado.CERRADA) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
            return vistaFilas.fila(id).orElseThrow(() -> noExiste(id));
        });
    }

    /** Da por bueno ({@code validar} true) el aviso naranja de SKU del IMEI de la fila, o quita la validacion (false). Validar exige IMEI y que el
     *  aviso actual sea de SKU (MODELO, CAPACIDAD, COLOR, GRADO, COLOR_O_GRADO, GRADO_NO_VENDIBLE, GRADO_ID o SKU_DESCONOCIDO; si no, 409). La validacion vale solo para ese IMEI.
     *  {@code imeiAnterior} como en el PUT del IMEI (409 si no coincide). Validar lo ya validado o quitar lo no validado: 200 sin apunte. Devuelve la fila releida. */
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = FilaVista.class))),
        @ApiResponse(responseCode = "400", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    @PutMapping("/filas/{id}/validacion")
    public FilaVista ponerValidacion(@PathVariable int id, @RequestBody PeticionValidacion req,
                                     @AuthenticationPrincipal UsuarioPrincipal principal,
                                     @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        if (req.validar() == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_VALIDAR);
        boolean validar = req.validar();
        String anterior = req.imeiAnterior() == null ? null : req.imeiAnterior().strip();
        if (anterior != null && !anterior.isEmpty() && !anterior.matches("[0-9]{15}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_IMEI);
        FilaPedido fila = dao.porId(id).orElseThrow(() -> noExiste(id));
        exigirEditableSiSimulador(fila);
        if (VistaFilas.HISTORICO.equals(fila.origen()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
        return idempotencia.ejecutar(principal.getIdUsu(), "pedido-validacion", claveIdempotencia, new CambioValidacion(id, validar, anterior), () -> {
            String imeiVisto = null, motivo = null;
            if (validar) {
                // El aviso actual se calcula fuera de la transaccion; el DAO comprueba con la fila bloqueada que el IMEI siga siendo el mismo.
                FilaVista v = vistaFilas.fila(id).orElseThrow(() -> noExiste(id));
                if (v.imei() == null || v.imei().isBlank()) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SIN_IMEI);
                imeiVisto = v.imei();
                motivo = v.motivoValidado() != null ? v.motivoValidado() : v.motivo();
                if (motivo == null || !AvisoImei.MOTIVOS_SKU.contains(motivo))
                    throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_NO_VALIDABLE);
            }
            // Las reglas se deciden en la transaccion del DAO, con la fila bloqueada.
            FilasDAO.Resultado r = dao.ponerValidacion(id, validar, imeiVisto, motivo, anterior, principal.getIdUsu(), LocalDateTime.now(clock));
            if (r == FilasDAO.Resultado.NO_EXISTE) throw noExiste(id);
            if (r == FilasDAO.Resultado.CAMBIADA) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CAMBIADO);
            if (r == FilasDAO.Resultado.CERRADA) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_HISTORICO);
            return vistaFilas.fila(id).orElseThrow(() -> noExiste(id));
        });
    }

    @GetMapping("/fuentes")
    public List<FuenteVista> fuentes() {
        return vistaFilas.fuentes();
    }

    private record Cambio(int id, String imei, String imeiAnterior) {}

    private record CambioFalta(int id, boolean falta) {}

    private record CambioValidacion(int id, boolean validar, String imeiAnterior) {}

    private record CambioMarca(int id, String marca, String nota, String marcaAnterior) {}

    private static ResponseStatusException noExiste(int id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No existe la fila " + id);
    }
}
