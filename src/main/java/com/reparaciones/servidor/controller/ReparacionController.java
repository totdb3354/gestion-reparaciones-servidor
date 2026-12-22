package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.ComponenteDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionComponenteDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.job.UrgenteAutomaticoJob;
import com.reparaciones.servidor.model.*;
import com.reparaciones.servidor.nsys.DescripcionMovil;
import com.reparaciones.servidor.rendimiento.CargaPuntos;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.FiltroTecnico;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.PropiedadAsignacion;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.service.TipoTrabajo;
import com.reparaciones.servidor.service.CargaAsignacionesService;
import com.reparaciones.servidor.service.CargaTecnicos;
import com.reparaciones.servidor.service.EntregaGlassService;
import com.reparaciones.servidor.service.GuardadoReparacion;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

@RestController
@RequestMapping("/api/reparaciones")
public class ReparacionController {

    private final ReparacionDAO         dao;
    private final ReparacionComponenteDAO rcDao;
    private final LogDAO                logDao;
    private final com.reparaciones.servidor.dao.BorradorDAO borradorDao;
    private final ComponenteDAO         componenteDao;
    private final TecnicoDAO            tecnicoDao;
    private final RegistroIdempotencia  idempotencia;
    private final CargaAsignacionesService cargaAsignaciones;
    private final EntregaGlassService entregaGlass;
    private final GuardadoReparacion guardado;
    /** 0.9.21: la capacidad y el color de NSYS en el historial y las asignaciones. */
    private final DescripcionMovil descripcion;
    private final RendimientoService rendimiento;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ReparacionController.class);

    public ReparacionController(ReparacionDAO dao, ReparacionComponenteDAO rcDao, LogDAO logDao,
                                com.reparaciones.servidor.dao.BorradorDAO borradorDao, ComponenteDAO componenteDao,
                                TecnicoDAO tecnicoDao, RegistroIdempotencia idempotencia,
                                CargaAsignacionesService cargaAsignaciones, EntregaGlassService entregaGlass, GuardadoReparacion guardado,
                                DescripcionMovil descripcion, RendimientoService rendimiento) {
        this.dao         = dao;
        this.rcDao       = rcDao;
        this.logDao      = logDao;
        this.borradorDao = borradorDao;
        this.componenteDao = componenteDao;
        this.tecnicoDao   = tecnicoDao;
        this.idempotencia = idempotencia;
        this.cargaAsignaciones = cargaAsignaciones;
        this.entregaGlass = entregaGlass;
        this.guardado = guardado;
        this.descripcion = descripcion;
        this.rendimiento = rendimiento;
    }

    // Glass ≈ reparación: completar/editar/borrar se reutilizan; la acción de log
    // se distingue por el prefijo del ID (G = glass terminado, AG = asignación de glass).
    private static boolean esGlass(String idRep)      { return idRep != null && idRep.startsWith("G"); }
    private static boolean esGlassAsig(String idAsig) { return idAsig != null && idAsig.startsWith("AG"); }

    // ── raw ──────────────────────────────────────────────────────────────────

    @GetMapping("/imei/{imei}")
    public List<Reparacion> getByImei(@PathVariable String imei) {
        return dao.getByImei(imei);
    }

    // ── historial ─────────────────────────────────────────────────────────────

    /** Trabajos cerrados de un IMEI para el modal «Corregir cliente» (spec 0.9.8 añadido §3.1). */
    @PreAuthorize("hasRole('LOGISTICA')")
    @GetMapping("/imei/{imei}/cerrados")
    public List<TrabajoCerrado> getCerradosPorImei(@PathVariable String imei) {
        return dao.getCerradosPorImei(imei);
    }

    /** Corrige el cliente guardado de unos trabajos cerrados de un IMEI (spec 0.9.8 añadido §3.2). */
    @PreAuthorize("hasRole('LOGISTICA')")
    @PatchMapping("/cliente")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void corregirCliente(@RequestBody CorregirClienteRequest req,
                                @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (req.idReps() == null || req.idReps().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No hay trabajos que corregir");
        }
        if (req.idCli() != null && !dao.existeCliente(req.idCli())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El cliente no existe");
        }
        Map<String, Integer> antes = dao.getClienteGuardado(req.idReps());
        dao.corregirCliente(req.imei(), req.idReps(), req.idCli());
        for (String idRep : req.idReps()) {
            logDao.insertar(principal.getIdUsu(), "CORREGIR_CLIENTE_TRABAJO",
                    "ID_REP: " + idRep + ", IMEI: " + req.imei() + ", ID_CLI: " + idCliTexto(antes.get(idRep)) + " → " + idCliTexto(req.idCli()));
        }
    }

    private static String idCliTexto(Integer idCli) {
        return idCli == null ? "—" : String.valueOf(idCli);
    }

    @GetMapping("/historial")
    public List<ReparacionResumen> getHistorial(
            @RequestParam(required = false) Integer tecnico,
            @AuthenticationPrincipal UsuarioPrincipal principal) {
        return descripcion.rellenar(dao.getHistorial(FiltroTecnico.efectivo(principal, tecnico)));
    }

    // ── asignaciones ─────────────────────────────────────────────────────────

    @GetMapping("/asignaciones")
    public List<ReparacionResumen> getAsignaciones(
            @RequestParam(required = false) Integer tecnico,
            @AuthenticationPrincipal UsuarioPrincipal principal) {
        return descripcion.rellenar(dao.getAsignaciones(FiltroTecnico.efectivo(principal, tecnico)));
    }

    /**
     * Carga diaria por técnico, en los dos alcances (spec 3a §5). Cálculo que antes hacía el
     * cliente. El tramo "hecho hoy" degrada a vacío si su consulta falla, igual que el JavaFX.
     * El día se resuelve en Europe/Madrid (nunca la zona del proceso): a medianoche en el
     * servidor puede seguir siendo el día anterior en UTC, y viceversa.
     */
    @PreAuthorize("hasAnyRole('LOGISTICA','RENDIMIENTO')")
    @GetMapping("/carga-tecnicos")
    public CargaTecnicosRespuesta getCargaTecnicos(@AuthenticationPrincipal UsuarioPrincipal principal) {
        CargaAsignacionesService.Estado estado = cargaAsignaciones.cargar();
        List<ReparacionResumen> abiertas = estado.abiertas();
        List<ReparacionResumen> cerradasHoy = estado.cerradasHoy();
        DayOfWeek dia = CargaTecnicos.diaDeHoy();
        List<Tecnico> tecnicos = tecnicoDao.getAllActivos();
        java.util.function.ToDoubleFunction<Integer> horasHoy = id -> estado.horarioDe(id).horasDe(dia);
        RendimientoService.CargaHoy puntos = null;
        try {
            puntos = rendimiento.cargaDeHoy(abiertas.stream().map(RendimientoService::asignacion).toList(), tecnicos, horasHoy);
        } catch (RuntimeException e) {
            // degradación deliberada: con la fórmula de antes se sigue pudiendo asignar (spec 2026-12-17 §11.4)
            log.warn("La carga en puntos falló; se usa la de antes", e);
        }
        boolean verPuntos = principal != null && principal.tiene(Rol.RENDIMIENTO);
        return new CargaTecnicosRespuesta(
                filas(CargaTecnicos.calcularDia(abiertas, cerradasHoy, horasHoy, true, estado.inicioHoy()),
                        puntos == null ? null : puntos.pedidos(), puntos, verPuntos, estado, dia, tecnicos),
                filas(CargaTecnicos.calcularDia(abiertas, cerradasHoy, horasHoy, false, estado.inicioHoy()),
                        puntos == null ? null : puntos.total(), puntos, verPuntos, estado, dia, tecnicos));
    }

    /** Una fila por técnico ACTIVO, con ceros para quien no aparezca en el mapa, cada una con sus horas de hoy (1.11.0). El
     *  desglose (recuentos del tooltip) sale siempre de las asignaciones; los % salen de los puntos si los hay. */
    private List<CargaTecnicosRespuesta.FilaCarga> filas(Map<Integer, CargaTecnicos.DiaTecnico> mapa,
                                                          Map<Integer, CargaPuntos.Fila> enPuntos,
                                                          RendimientoService.CargaHoy carga, boolean verPuntos,
                                                          CargaAsignacionesService.Estado estado,
                                                          DayOfWeek dia, List<Tecnico> tecnicos) {
        CargaTecnicos.Desglose vacio = new CargaTecnicos.Desglose(0, 0, 0, 0, 0, 0);
        return tecnicos.stream()
                .map(t -> {
                    var horario = estado.horarioDe(t.getIdTec());
                    double horas = horario.horasDe(dia);
                    CargaTecnicos.DiaTecnico dt = mapa.getOrDefault(t.getIdTec(),
                            new CargaTecnicos.DiaTecnico(0, 0, vacio, vacio, horas <= 0));
                    CargaPuntos.Fila p = enPuntos == null ? null : enPuntos.get(t.getIdTec());
                    double pctHecho = p == null ? dt.pctHecho() : p.pctHecho();
                    double pctPendiente = p == null ? dt.pctPendiente() : p.pctPendiente();
                    boolean ausente = estado.ausentes().contains(t.getIdTec());
                    boolean conPuntos = verPuntos && p != null && !ausente;
                    var nivel = conPuntos ? carga.niveles().get(t.getIdTec()) : null;
                    return new CargaTecnicosRespuesta.FilaCarga(
                            t.getIdTec(), t.getNombre(), ausente ? 0 : pctHecho, ausente ? 0 : pctPendiente,
                            dto(dt.hecho()), dto(dt.pendiente()), dt.sinJornada(), horas, horario.propio(),
                            conPuntos ? p.hecho() : null, conPuntos ? p.pendiente() : null, conPuntos ? p.cien() : null,
                            conPuntos ? carga.objetivoDia().get(t.getIdTec()) : null,
                            conPuntos ? (nivel == null || nivel.usaMediana()) : null, ausente);
                })
                .toList();
    }

    /** Inicio de hoy en Madrid, como Timestamp (mismo cutoff que usa el job de urgentes). */
    private static Timestamp cutoffInicioDeHoyMadrid() {
        return UrgenteAutomaticoJob.cutoffInicioDeHoyMadrid(Clock.system(ZoneId.of("Europe/Madrid")));
    }

    private static CargaTecnicosRespuesta.DesgloseDto dto(CargaTecnicos.Desglose d) {
        return new CargaTecnicosRespuesta.DesgloseDto(
                d.normales(), d.chasis(), d.porCerrar(), d.glass(), d.enEsperaPieza());
    }

    /**
     * Badge y sufijos de Pendientes de la web (spec web-taller §5.2). Sin parámetro cuenta las del técnico
     * del token (el supertécnico también es técnico); ADMIN sin técnico recibe ceros. Con parámetro, la
     * regla de FiltroTecnico (un técnico solo puede pedirse a sí mismo).
     */
    @GetMapping("/pendientes/contadores")
    public ContadoresPendientes getContadoresPendientes(
            @RequestParam(required = false) Integer tecnico,
            @AuthenticationPrincipal UsuarioPrincipal principal) {
        Integer pedido = tecnico != null ? tecnico : principal.getIdTec();
        Integer efectivo = FiltroTecnico.efectivo(principal, pedido);
        if (efectivo == null) return new ContadoresPendientes(0, 0, 0);
        return dao.contarPendientes(efectivo);
    }

    /**
     * Asignaciones completadas hoy (corte = inicio de hoy en Madrid) — "hecho hoy" de la carga v2.
     * El ADMIN reutiliza la vista de asignaciones en solo lectura y también la lee (spec sp7b §4.3).
     */
    @PreAuthorize("hasRole('LOGISTICA')")
    @GetMapping("/asignaciones/completadas-hoy")
    public List<ReparacionResumen> getAsignacionesCompletadasHoy() {
        return dao.getAsignacionesCompletadasHoy(cutoffInicioDeHoyMadrid());
    }

    @GetMapping("/asignaciones/{idRep}")
    public ReparacionResumen getAsignacionById(@PathVariable String idRep) {
        return dao.getAsignacionAnyById(idRep)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep));
    }

    @GetMapping("/asignaciones/{idAsignacion}/solicitudes")
    public List<FilaReparacion> getSolicitudesPorAsignacion(@PathVariable String idAsignacion) {
        return rcDao.getSolicitudesPorAsignacion(idAsignacion);
    }

    // ── auxiliares ────────────────────────────────────────────────────────────

    @PreAuthorize("hasRole('LOGISTICA')")
    @GetMapping("/{idRep}/detalle-edicion")
    public ReparacionDAO.DetalleEdicion getDetalleEdicion(@PathVariable String idRep) {
        return dao.getDetalleEdicion(idRep);
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @GetMapping("/{idRep}/referenciadora")
    public ValorTexto getReferenciadora(@PathVariable String idRep) {
        return new ValorTexto(dao.getReferenciadora(idRep));
    }

    @GetMapping("/imei/{imei}/ya-reparados")
    public Set<Integer> getIdComsYaReparados(@PathVariable String imei,
                                              @RequestParam String excluir) {
        return dao.getIdComsYaReparados(imei, excluir);
    }

    /** Acciones "otro" ya guardadas del IMEI (se precargan bloqueadas al editar). */
    @GetMapping("/imei/{imei}/acciones")
    public List<String> getAccionesOtro(@PathVariable String imei,
                                        @RequestParam(required = false) String categoria,
                                        @RequestParam(required = false) String excluir,
                                        @RequestParam(required = false)
                                        @org.springframework.format.annotation.DateTimeFormat(
                                                iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE_TIME)
                                        java.time.LocalDateTime desde) {
        return dao.getAccionesOtro(imei, categoria, excluir, desde);
    }

    @GetMapping("/imei/{imei}/incidencia-activa")
    public ValorTexto getIncidenciaActivaPorImei(@PathVariable String imei,
            @RequestParam(defaultValue = "R") String tipo) {
        return new ValorTexto(dao.getIncidenciaActivaPorImei(imei, tipo));
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @GetMapping("/imei/{imei}/tiene-asignacion")
    public Map<String, Object> existeAsignacionParaTecnico(
            @PathVariable String imei, @RequestParam int tecnico,
            @RequestParam(defaultValue = "R") String tipo) {
        return Map.of("value", dao.existeAsignacionParaTecnico(imei, tecnico, tipo));
    }

    @GetMapping("/imei/{imei}/asignaciones-activas")
    public List<ReparacionDAO.AsignacionActiva> getAsignacionesActivasPorImei(@PathVariable String imei) {
        return dao.getAsignacionesActivasPorImei(imei);
    }

    // ── escritura ─────────────────────────────────────────────────────────────

    @PreAuthorize("hasRole('LOGISTICA')")
    @PostMapping("/asignaciones")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> insertarAsignacion(@RequestBody AsignacionRequest req,
                                                   @AuthenticationPrincipal UsuarioPrincipal principal) {
        String idRep = dao.insertarAsignacion(req.imei(), req.idTec(), req.comentario(), req.urgente(), req.esChasis(), principal.getIdTec(), principal.getIdUsu());
        String modelo = dao.getModeloByImei(req.imei());
        String tecnico = dao.getNombreTecnicoById(req.idTec());
        String detalleLog = "ID_REP: " + idRep + ", IMEI: " + req.imei() + ", MODELO: " + modelo +
                ", TECNICO: " + tecnico;
        if (req.urgente()) detalleLog += ", URGENTE: true";
        if (req.esChasis()) detalleLog += ", CHASIS: true";
        logDao.insertar(principal.getIdUsu(), "CREAR_ASIGNACION", detalleLog);
        return Map.of("value", idRep);
    }

    /**
     * Con {@code idAsignacion} (flujo nuevo y Glass): el técnico es el del token y la asignación debe ser
     * suya; el {@code idTec} del cuerpo se ignora. Sin {@code idAsignacion} (filas y acciones añadidas al
     * editar una reparación ya hecha): exige LOGISTICA y conserva el {@code idTec} del cuerpo, que es el
     * técnico original del trabajo (spec web-formulario §5.1).
     */
    // 1.4.0: con idAsignacion es trabajo propio (TECNICO); sin ella, una corrección de gestión (exigirLogistica).
    @PreAuthorize("hasAnyRole('TECNICO','LOGISTICA')")
    @PostMapping("/completa")
    @ResponseStatus(HttpStatus.CREATED)
    public void insertarCompleta(@RequestBody InsertarCompletaRequest req,
                                 @AuthenticationPrincipal UsuarioPrincipal principal,
                                 @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        int idTec;
        if (req.idAsignacion() != null) {
            PropiedadAsignacion.exigirTrabajoPropio(principal);   // antes de leer: sin TECNICO no hay trabajo propio
            idTec = PropiedadAsignacion.tecnicoEfectivo(principal, dao.getIdTecDeAsignacion(req.idAsignacion()));
        } else {
            PropiedadAsignacion.exigirLogistica(principal);
            idTec = req.idTec();
        }
        var peticion = new PeticionCompleta(req.filas(), req.imei(), idTec,
                req.idRepAnterior(), req.idAsignacion(), req.categoria());
        idempotencia.ejecutar(principal.getIdUsu(), "completa", claveIdempotencia, peticion,
                () -> {
                    // 0.9.21: con el SKU del taller, en la misma transacción.
                    guardado.insertarCompleta(req.filas(), req.imei(), idTec,
                            req.idRepAnterior(), req.idAsignacion(), req.categoria(), principal.getIdUsu());
                    return null;
                },
                ignorado -> {
                    String modelo = dao.getModeloByImei(req.imei());
                    String tecnico = dao.getNombreTecnicoById(idTec);
                    logDao.insertar(principal.getIdUsu(),
                            esGlassAsig(req.idAsignacion()) || "G".equals(req.categoria())
                                    ? "COMPLETAR_GLASS" : "COMPLETAR_REPARACION",
                            "ID_REP: " + req.idAsignacion() + ", IMEI: " + req.imei() +
                            ", MODELO: " + modelo + ", TECNICO: " + tecnico + componentesDe(req.filas()));
                });
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @PatchMapping("/asignaciones/{idRep}/urgente")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void actualizarUrgente(@PathVariable String idRep, @RequestBody UrgenteRequest req,
                                   @AuthenticationPrincipal UsuarioPrincipal principal) {
        dao.actualizarUrgente(idRep, req.urgente());
        String imei = dao.getImeiByIdRep(idRep);
        logDao.insertar(principal.getIdUsu(), "MARCAR_URGENTE",
                "ID_REP: " + idRep + (imei != null ? ", IMEI: " + imei : "") + ", URGENTE: " + req.urgente());
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @PatchMapping("/asignaciones/{idRep}/chasis")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void actualizarChasis(@PathVariable String idRep, @RequestBody ChasisRequest req,
                                  @AuthenticationPrincipal UsuarioPrincipal principal) {
        dao.actualizarChasis(idRep, req.esChasis());
        String imei = dao.getImeiByIdRep(idRep);
        logDao.insertar(principal.getIdUsu(), "MARCAR_CHASIS",
                "ID_REP: " + idRep + (imei != null ? ", IMEI: " + imei : "") + ", CHASIS: " + req.esChasis());
    }

    /** 1.7.0 (spec 2026-12-14-cambiar-tipo-asignacion): pasa una asignación abierta de reparación a glass o al revés.
     *  Devuelve el ID nuevo; las reglas y la escritura son del DAO. */
    @PreAuthorize("hasRole('LOGISTICA')")
    @PatchMapping("/asignaciones/{idRep}/tipo")
    public CambiarTipoRespuesta cambiarTipo(@PathVariable String idRep, @RequestBody CambiarTipoRequest req,
                                            @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (req.tipo() == null || req.tipo() == TipoTrabajo.PULIDO) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Tipo no válido");
        }
        ReparacionDAO.CambioTipoHecho hecho = dao.cambiarTipoAsignacion(idRep, req.tipo(), req.updatedAt());
        logDao.insertar(principal.getIdUsu(), "CAMBIAR_TIPO_ASIGNACION",
                "ID_REP: " + idRep + " → " + hecho.idNuevo() + ", IMEI: " + hecho.imei()
                        + ", TECNICO: " + dao.getNombreTecnicoById(hecho.idTec())
                        + (hecho.esChasis() ? ", CHASIS: true" : ""));
        return new CambiarTipoRespuesta(hecho.idNuevo());
    }

    /** Marca "por cerrar": solo el dueño de la asignación (técnico o supertécnico); nunca ajenas. */
    @PatchMapping("/asignaciones/{idRep}/por-cerrar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void actualizarPorCerrar(@PathVariable String idRep, @RequestBody PorCerrarRequest req,
                                     @AuthenticationPrincipal UsuarioPrincipal principal) {
        boolean esRepNormal = idRep != null && idRep.startsWith("A")
                && !idRep.startsWith("AG") && !idRep.startsWith("AP");
        if (!esRepNormal) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Solo aplica a asignaciones de reparación");
        }
        ReparacionResumen asig = dao.getAsignacionAnyById(idRep)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep));
        // Solo el dueño: es algo que solo sabe el que repara (spec por-cerrar-carga §2, ajuste smoke 2026-07-08)
        boolean esSuya = principal.getIdTec() != null && asig.getIdTec() == principal.getIdTec();
        if (!esSuya) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Solo puedes marcar tus propias asignaciones");
        }
        dao.actualizarPorCerrar(idRep, req.porCerrar());
        logDao.insertar(principal.getIdUsu(),
                req.porCerrar() ? "MARCAR_POR_CERRAR" : "QUITAR_POR_CERRAR",
                "ID_REP: " + idRep + ", IMEI: " + asig.getImei());
    }

    /**
     * Entrega del teléfono a la glass abierta del IMEI (spec entrega-glass 2026-08-28 §4).
     * Solo el dueño de la reparación normal; sella (o limpia) ENTREGADO_AT/ENTREGADO_POR en
     * TODAS las AG abiertas del IMEI. Sin lock optimista (toggle, último gana).
     * Al entregar apunta el «Abrir» automático a quien entrega y al deshacer lo borra (spec 2026-10-13); responde con lo que pasó.
     */
    @PatchMapping("/asignaciones/{idRep}/entrega-glass")
    public ResultadoEntregaGlass actualizarEntregaGlass(@PathVariable String idRep, @RequestBody EntregaGlassRequest req,
                                                        @AuthenticationPrincipal UsuarioPrincipal principal) {
        boolean esRepNormal = idRep != null && idRep.startsWith("A")
                && !idRep.startsWith("AG") && !idRep.startsWith("AP");
        if (!esRepNormal) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Solo aplica a asignaciones de reparación");
        }
        ReparacionResumen asig = dao.getAsignacionAnyById(idRep)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep));
        boolean esSuya = principal.getIdTec() != null && asig.getIdTec() == principal.getIdTec();
        if (!esSuya) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Solo puedes entregar tus propias asignaciones");
        }
        List<ReparacionDAO.GlassAbierta> glass = dao.getGlassAbiertas(asig.getImei());
        if (glass.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Sin glass abierta para este IMEI");
        }
        if (req.entregado() && asig.getGlassEntregadoAt() != null) {
            // Desde una lista sin refrescar se podría crear un segundo «Abrir» huérfano que deshacer no borra.
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "La entrega ya está registrada");
        }
        if (!req.entregado()) {
            // Quien marca, desmarca (decisión 2026-08-31): la firma ENTREGADO_POR manda.
            if (asig.getGlassEntregadoAt() == null) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "No hay entrega que deshacer");
            }
            if (!principal.getIdTec().equals(asig.getGlassEntregadoPor())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Solo quien registró la entrega puede deshacerla");
            }
        }
        ResultadoEntregaGlass resultado = req.entregado()
                ? entregaGlass.entregar(asig.getImei(), principal.getIdTec(), idRep)
                : entregaGlass.deshacer(asig.getImei());

        String ids  = glass.stream().map(ReparacionDAO.GlassAbierta::idRep)
                .collect(java.util.stream.Collectors.joining(","));
        String tecs = glass.stream().map(ReparacionDAO.GlassAbierta::nombreTecnico).distinct()
                .collect(java.util.stream.Collectors.joining(","));
        logDao.insertar(principal.getIdUsu(),
                req.entregado() ? "ENTREGAR_GLASS" : "DESHACER_ENTREGA_GLASS",
                "ID_REP: " + idRep + ", IMEI: " + asig.getImei() + ", GLASS: " + ids + ", TECNICO_GLASS: " + tecs
                        + detalleAbrir(resultado));
        return resultado;
    }

    /**
     * Llegada registrada por el propio técnico de glass (válvula de escape del gate "sin teléfono
     * no hay glass" — spec 2026-08-28 §2): sella la entrega en TODAS las AG abiertas del IMEI con
     * él como ENTREGADO_POR. Solo el dueño de la AG y solo si aún no hay entrega registrada.
     */
    @PatchMapping("/asignaciones/{idRep}/llegada")
    public ResultadoEntregaGlass marcarLlegadaGlass(@PathVariable String idRep,
                                                    @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (idRep == null || !idRep.startsWith("AG")) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Solo aplica a asignaciones de glass");
        }
        ReparacionResumen asig = dao.getAsignacionAnyById(idRep)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep));
        boolean esSuya = principal.getIdTec() != null && asig.getIdTec() == principal.getIdTec();
        if (!esSuya) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Solo puedes registrar la llegada de tus propias asignaciones");
        }
        if (asig.getEntregadoAt() != null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "La entrega ya está registrada");
        }
        ResultadoEntregaGlass resultado = entregaGlass.marcarLlegada(asig.getImei(), principal.getIdTec());
        logDao.insertar(principal.getIdUsu(), "ENTREGAR_GLASS",
                "ID_REP: " + idRep + ", IMEI: " + asig.getImei() + ", LLEGADA registrada por el tecnico de glass"
                        + detalleAbrir(resultado));
        return resultado;
    }

    /** Deshacer la llegada: solo el dueño de la AG y solo si la firma (ENTREGADO_POR) es suya. */
    @DeleteMapping("/asignaciones/{idRep}/llegada")
    public ResultadoEntregaGlass deshacerLlegadaGlass(@PathVariable String idRep,
                                                      @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (idRep == null || !idRep.startsWith("AG")) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Solo aplica a asignaciones de glass");
        }
        ReparacionResumen asig = dao.getAsignacionAnyById(idRep)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep));
        boolean esSuya = principal.getIdTec() != null && asig.getIdTec() == principal.getIdTec();
        if (!esSuya) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Solo puedes deshacer la llegada de tus propias asignaciones");
        }
        if (asig.getEntregadoAt() == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "No hay entrega que deshacer");
        }
        if (!principal.getIdTec().equals(asig.getEntregadoPor())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Solo quien registró la entrega puede deshacerla");
        }
        ResultadoEntregaGlass resultado = entregaGlass.deshacer(asig.getImei());
        logDao.insertar(principal.getIdUsu(), "DESHACER_ENTREGA_GLASS",
                "ID_REP: " + idRep + ", IMEI: " + asig.getImei() + ", LLEGADA deshecha por el tecnico de glass"
                        + detalleAbrir(resultado));
        return resultado;
    }

    /** «Pantalla rota» de una asignación de glass, desde «Terminar asignación» (spec 2026-12-21-captura-taller): la llama la
     *  web ANTES de los agotados y de `completa`, si la marca cambió respecto a la guardada (null = quitarla). Mismas reglas
     *  de propiedad que `completa`. Idempotente. */
    @PreAuthorize("hasAnyRole('TECNICO','LOGISTICA')")
    @PatchMapping("/asignaciones/{idRep}/pantalla-rota")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void marcarPantallaRotaAsignacion(@PathVariable String idRep, @RequestBody PantallaRotaRequest req,
                                             @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (idRep == null || !idRep.startsWith("AG")) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Solo aplica a asignaciones de glass");
        }
        PropiedadAsignacion.exigirTrabajoPropio(principal);
        Integer dueno = dao.getIdTecDeAsignacion(idRep);
        if (dueno == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep);
        PropiedadAsignacion.tecnicoEfectivo(principal, dueno);
        cambiarPantallaRota(idRep, idRep, req.pantallaRota(), principal);
    }

    /** Marca ya guardada en una asignación de glass, para que el formulario parta de ella al abrirlo (si «Terminar» solo
     *  mandó agotados, o falló `completa` tras el PATCH). Mismas reglas que el PATCH de la asignación. */
    @PreAuthorize("hasAnyRole('TECNICO','LOGISTICA')")
    @GetMapping("/asignaciones/{idRep}/pantalla-rota")
    public PantallaRotaVista getPantallaRotaAsignacion(@PathVariable String idRep,
                                                       @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (idRep == null || !idRep.startsWith("AG")) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Solo aplica a asignaciones de glass");
        }
        PropiedadAsignacion.exigirTrabajoPropio(principal);
        Integer dueno = dao.getIdTecDeAsignacion(idRep);
        if (dueno == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep);
        PropiedadAsignacion.tecnicoEfectivo(principal, dueno);
        return dao.getPantallaRota(idRep)
                .map(m -> new PantallaRotaVista(m.pantallaRota(), true, m.idTecCargado()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep));
    }

    /** Marca de un glass terminado (G…), para la edición desde Historial. Sin su asignación (datos antiguos): no editable. */
    @PreAuthorize("hasRole('LOGISTICA')")
    @GetMapping("/{idRep}/pantalla-rota")
    public PantallaRotaVista getPantallaRota(@PathVariable String idRep) {
        exigirGlassTerminado(idRep);
        return dao.getAsignacionGlassDe(idRep)
                .flatMap(dao::getPantallaRota)
                .map(m -> new PantallaRotaVista(m.pantallaRota(), true, m.idTecCargado()))
                .orElse(new PantallaRotaVista(null, false, null));
    }

    /** Cambia la marca de un glass terminado (G…) en su asignación, desde «Guardar cambios» de la edición. */
    @PreAuthorize("hasRole('LOGISTICA')")
    @PatchMapping("/{idRep}/pantalla-rota")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void editarPantallaRota(@PathVariable String idRep, @RequestBody PantallaRotaRequest req,
                                   @AuthenticationPrincipal UsuarioPrincipal principal) {
        exigirGlassTerminado(idRep);
        String idAg = dao.getAsignacionGlassDe(idRep).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.UNPROCESSABLE_ENTITY, "Este glass no tiene su asignación: no se puede marcar la pantalla rota"));
        cambiarPantallaRota(idRep, idAg, req.pantallaRota(), principal);
    }

    private static void exigirGlassTerminado(String idRep) {
        if (idRep == null || !idRep.startsWith("G")) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Solo aplica a glass terminados");
        }
    }

    /** Guarda la marca en la AG y apunta en el log solo si cambia. */
    private void cambiarPantallaRota(String idRep, String idAg, PantallaRota nueva, UsuarioPrincipal principal) {
        PantallaRota antes = dao.getPantallaRota(idAg).map(ReparacionDAO.MarcaPantallaRota::pantallaRota).orElse(null);
        dao.marcarPantallaRota(idAg, nueva);
        if (antes != nueva) {
            logDao.insertar(principal.getIdUsu(), "PANTALLA_ROTA", "ID_REP: " + idRep + ", ASIGNACION: " + idAg
                    + ", IMEI: " + dao.getImeiByIdRep(idAg) + ", " + textoPantallaRota(antes) + " → " + textoPantallaRota(nueva));
        }
    }

    private static String textoPantallaRota(PantallaRota p) {
        if (p == null) return "sin marca";
        return p == PantallaRota.GLASS ? "rota en glass" : "rota al abrir";
    }

    /** Coletilla del log con lo que pasó con el «Abrir» automático (spec 2026-10-13 §4.1). */
    private static String detalleAbrir(ResultadoEntregaGlass r) {
        if (r.abrir() == null) return r.idRepBorrado() != null ? ", ABRIR BORRADO: " + r.idRepBorrado() : "";
        return ", ABRIR: " + (r.abrir() == EstadoAbrir.CREADO ? r.idRepAbrir() : r.abrir().name());
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @PatchMapping("/asignaciones/{idRep}")
    public void actualizarAsignacion(@PathVariable String idRep,
                                      @RequestBody ActualizarAsignacionRequest req,
                                      @AuthenticationPrincipal UsuarioPrincipal principal) {
        ReparacionResumen ant = dao.getAsignacionAnyById(idRep).orElse(null);
        dao.actualizarAsignacion(idRep, req.idTec(), req.comentarioAsignacion(), req.updatedAt(), principal.getIdTec());

        List<String> cambios = new ArrayList<>();
        cambios.add("ID_REP: " + idRep);
        if (ant != null) {
            cambios.add("IMEI: " + ant.getImei());
            if (ant.getIdTec() != req.idTec()) {
                String nomAnt = dao.getNombreTecnicoById(ant.getIdTec());
                String nomNue = dao.getNombreTecnicoById(req.idTec());
                cambios.add("TEC_ANT: " + nomAnt + " → TEC_NUE: " + nomNue);
            }
            String comAnt = ant.getComentarioAsignacion() != null ? ant.getComentarioAsignacion() : "";
            String comNue = req.comentarioAsignacion() != null ? req.comentarioAsignacion() : "";
            if (!comAnt.equals(comNue)) {
                cambios.add("COM_ANT: '" + comAnt + "' → COM_NUE: '" + comNue + "'");
            }
        }
        logDao.insertar(principal.getIdUsu(),
                esGlassAsig(idRep) ? "ACTUALIZAR_ASIGNACION_GLASS" : "ACTUALIZAR_ASIGNACION",
                String.join(", ", cambios));
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @PutMapping("/{idRep}")
    public void editarReparacion(@PathVariable String idRep, @RequestBody EditarRequest req,
                                 @AuthenticationPrincipal UsuarioPrincipal principal,
                                 @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        var peticion = new PeticionEditar(idRep, req.idComNuevo(), req.esReutilizadoNuevo(),
                req.observacionNueva(), req.nNuevas(), req.updatedAt());
        // El "antes" (ant) tiene que leerse justo delante de la escritura, no después: es la base de la
        // comparación del log. Va dentro de la escritura para que solo se lea la primera vez (nunca en un
        // reintento servido del registro) y siga reflejando el estado previo a este cambio, como siempre.
        idempotencia.ejecutar(principal.getIdUsu(), "editar", claveIdempotencia, peticion,
                () -> {
                    ReparacionResumen ant = dao.getResumenById(idRep).orElse(null);
                    guardado.editarReparacion(idRep, req.idComNuevo(), req.esReutilizadoNuevo(),
                            req.observacionNueva(), req.nNuevas(), req.updatedAt(), principal.getIdUsu());
                    return ant;
                },
                ant -> {
                    List<String> cambios = new ArrayList<>();
                    cambios.add("ID_REP: " + idRep);
                    if (ant != null) {
                        cambios.add("IMEI: " + ant.getImei());
                        String comAnt = ant.getTipoComponente() != null ? ant.getTipoComponente() : "";
                        String comNue = req.idComNuevo() > 0 ? dao.getTipoComponenteById(req.idComNuevo()) : comAnt;
                        if (!comAnt.equals(comNue)) {
                            cambios.add("COM_ANT: " + comAnt + " → COM_NUE: " + comNue);
                        }
                        String obsAnt = ant.getObservaciones() != null ? ant.getObservaciones() : "";
                        String obsNue = req.observacionNueva() != null ? req.observacionNueva() : "";
                        if (!obsAnt.equals(obsNue)) {
                            cambios.add("OBS_ANT: '" + obsAnt + "' → OBS_NUE: '" + obsNue + "'");
                        }
                    }
                    logDao.insertar(principal.getIdUsu(),
                            esGlass(idRep) ? "EDITAR_GLASS" : "EDITAR_REPARACION",
                            String.join(", ", cambios));
                });
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @PostMapping("/{idRep}/incidencia")
    @ResponseStatus(HttpStatus.CREATED)
    public void marcarIncidenciaYAsignar(@PathVariable String idRep,
                                          @RequestBody IncidenciaRequest req,
                                          @AuthenticationPrincipal UsuarioPrincipal principal,
                                          @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        // Con clave, un reintento sobre la misma reparación y con el mismo cuerpo devuelve el 201 de la primera
        // vez sin crear otra incidencia ni otra asignación.
        var peticion = new PeticionIncidencia(idRep, req.comentario(), req.imei(), req.idTec());
        idempotencia.ejecutar(principal.getIdUsu(), "incidencia", claveIdempotencia, peticion,
                () -> {
                    dao.marcarIncidenciaYAsignar(idRep, req.comentario(), req.imei(), req.idTec(),
                            principal.getIdTec(), principal.getIdUsu());
                    return null;
                },
                ignorado -> {
                    String modelo = dao.getModeloByImei(req.imei());
                    String tecnicoNue = dao.getNombreTecnicoById(req.idTec());
                    logDao.insertar(principal.getIdUsu(),
                            esGlass(idRep) ? "MARCAR_INCIDENCIA_GLASS" : "MARCAR_INCIDENCIA",
                            "ID_REP: " + idRep + ", IMEI: " + req.imei() + ", MODELO: " + modelo +
                            ", TECNICO_NUE: " + tecnicoNue);
                });
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @DeleteMapping("/imei/{imei}/incidencia-activa")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void borrarIncidenciaPorImei(@PathVariable String imei,
            @RequestParam(defaultValue = "R") String tipo,
            @AuthenticationPrincipal UsuarioPrincipal principal) {
        dao.borrarIncidenciaPorImei(imei, tipo);
        logDao.insertar(principal.getIdUsu(), "BORRAR_INCIDENCIA_ACTIVA", "IMEI: " + imei + ", TIPO: " + tipo);
    }

    @PreAuthorize("hasRole('TECNICO')")
    @PostMapping("/{idAsignacion}/agotar-componente")
    @ResponseStatus(HttpStatus.CREATED)
    public void agotarComponente(@PathVariable String idAsignacion,
                                  @RequestBody AgotarRequest req,
                                  @AuthenticationPrincipal UsuarioPrincipal principal,
                                  @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        PropiedadAsignacion.tecnicoEfectivo(principal, dao.getIdTecDeAsignacion(idAsignacion));
        var peticion = new PeticionAgotar(idAsignacion, req.idCom(), req.cantidad(), req.descripcion());
        idempotencia.ejecutar(principal.getIdUsu(), "agotar", claveIdempotencia, peticion,
                () -> {
                    dao.agotarComponente(idAsignacion, req.idCom(), req.cantidad(), req.descripcion());
                    return null;
                },
                ignorado -> {
                    String tipo = dao.getTipoComponenteById(req.idCom());
                    String imei = dao.getImeiByIdRep(idAsignacion);
                    logDao.insertar(principal.getIdUsu(), "AGOTAR_COMPONENTE",
                            "ID_ASIG: " + idAsignacion + (imei != null ? ", IMEI: " + imei : "") + ", TIPO: " + tipo + ", CANT: " + req.cantidad());
                });
    }

    @PreAuthorize("hasRole('TECNICO')")
    @PostMapping("/{idAsignacion}/filas")
    @ResponseStatus(HttpStatus.CREATED)
    public ValorTexto guardarFilaIndividual(@PathVariable String idAsignacion,
                                            @RequestBody GuardarFilaRequest req,
                                            @AuthenticationPrincipal UsuarioPrincipal principal,
                                            @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false) String claveIdempotencia) {
        int idTec = PropiedadAsignacion.tecnicoEfectivo(principal, dao.getIdTecDeAsignacion(idAsignacion));
        var peticion = new PeticionFilas(idAsignacion, req.filas(), req.imei(), idTec, req.idRepAnterior());
        return idempotencia.ejecutar(principal.getIdUsu(), "filas", claveIdempotencia, peticion,
                () -> new ValorTexto(guardado.guardarFilaIndividual(req.filas(), req.imei(), idTec,
                        req.idRepAnterior(), idAsignacion, principal.getIdUsu())),
                resultado -> {
                    String tecnico = dao.getNombreTecnicoById(idTec);
                    logDao.insertar(principal.getIdUsu(),
                            esGlassAsig(idAsignacion) ? "GUARDAR_FILA_INDIVIDUAL_GLASS" : "GUARDAR_FILA_INDIVIDUAL",
                            "ID_REP: " + resultado.value() + ", ID_ASIG: " + idAsignacion +
                            ", IMEI: " + req.imei() + ", TECNICO: " + tecnico + componentesDe(req.filas()));
                });
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @DeleteMapping("/asignaciones/{idAsig}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminarAsignacion(@PathVariable String idAsig,
                                   @RequestBody(required = false) MotivoRequest req,
                                   @AuthenticationPrincipal UsuarioPrincipal principal) {
        // La vista de getAsignacionAnyById filtra por FECHA_FIN IS NULL y excluye 'AP%': una A/AG ya
        // cerrada existe en Reparacion pero no aparece aquí. Solo sirve para enriquecer el log (con
        // fallback si no aparece); la existencia real la decide el DAO transaccional contra la tabla.
        ReparacionResumen rep = dao.getAsignacionAnyById(idAsig).orElse(null);
        dao.eliminarAsignacion(idAsig);
        String detalle = rep != null
                ? "ID_REP: " + idAsig + ", IMEI: " + rep.getImei() +
                  ", MODELO: " + (rep.getModelo() != null ? rep.getModelo() : "?") +
                  ", TECNICO: " + rep.getNombreTecnico()
                : "ID_REP: " + idAsig;
        logDao.insertar(principal.getIdUsu(),
                esGlassAsig(idAsig) ? "ELIMINAR_ASIGNACION_GLASS" : "ELIMINAR_ASIGNACION", detalle,
                req != null ? req.motivo() : null);
    }

    @PreAuthorize("hasRole('LOGISTICA')")
    @DeleteMapping("/{idRep}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable String idRep,
                         @RequestBody(required = false) MotivoRequest req,
                         @AuthenticationPrincipal UsuarioPrincipal principal) {
        // getResumenById solo devuelve ID_REP 'R%'/'G%': un pulido 'P...' no aparece aquí aunque exista
        // en Reparacion. Solo sirve para enriquecer el log (con fallback si no aparece); la existencia
        // real la decide el DAO transaccional contra la tabla.
        ReparacionResumen rep = dao.getResumenById(idRep).orElse(null);
        guardado.eliminar(idRep, principal.getIdUsu());
        String detalle = rep != null
                ? "ID_REP: " + idRep + ", IMEI: " + rep.getImei() +
                  ", MODELO: " + (rep.getModelo() != null ? rep.getModelo() : "?") +
                  ", TECNICO: " + rep.getNombreTecnico()
                : "ID_REP: " + idRep;
        logDao.insertar(principal.getIdUsu(),
                esGlass(idRep) ? "ELIMINAR_GLASS" : "ELIMINAR_REPARACION", detalle,
                req != null ? req.motivo() : null);
    }

    // ── borrador del modal ─────────────────────────────────────────────────────
    // La variable de ruta se llama idRep en el contrato, pero es el id de la asignación: el borrador
    // solo se lee, guarda y borra sobre una asignación propia (PropiedadAsignacion).

    @PreAuthorize("hasRole('TECNICO')")
    @GetMapping("/{idRep}/borrador")
    public ContenidoBorrador getBorrador(@PathVariable String idRep,
                                         @AuthenticationPrincipal UsuarioPrincipal principal) {
        PropiedadAsignacion.tecnicoEfectivo(principal, dao.getIdTecDeAsignacion(idRep));
        return new ContenidoBorrador(borradorDao.get(idRep));
    }

    @PreAuthorize("hasRole('TECNICO')")
    @PutMapping("/{idRep}/borrador")
    public void guardarBorrador(@PathVariable String idRep, @RequestBody BorradorRequest req,
                                @AuthenticationPrincipal UsuarioPrincipal principal) {
        Integer dueno = dao.getIdTecDeAsignacion(idRep);
        PropiedadAsignacion.tecnicoEfectivo(principal, dueno);
        // 1.7.0: tecnicoEfectivo deja pasar el null; aquí no hay DAO que dé el 409 (la FK daría 500): la asignación ya
        // no existe (borrada, cerrada o con el tipo cambiado) y el formulario abierto con el ID viejo recibe el 409.
        if (dueno == null) throw new ResponseStatusException(HttpStatus.CONFLICT,
                com.reparaciones.servidor.dao.BorradorDAO.MSG_ASIGNACION_YA_NO_EXISTE);
        borradorDao.guardar(idRep, req.contenido());
    }

    @PreAuthorize("hasRole('TECNICO')")
    @DeleteMapping("/{idRep}/borrador")
    public void eliminarBorrador(@PathVariable String idRep,
                                 @AuthenticationPrincipal UsuarioPrincipal principal) {
        PropiedadAsignacion.tecnicoEfectivo(principal, dao.getIdTecDeAsignacion(idRep));
        borradorDao.eliminar(idRep);
    }

    // ── request records ───────────────────────────────────────────────────────

    record BorradorRequest(String contenido) {}   // package-private: lo construye el test
    record CorregirClienteRequest(String imei, List<String> idReps, @Schema(nullable = true) Integer idCli) {}
    private record AsignacionRequest(String imei, int idTec, @Schema(nullable = true) String comentario, boolean urgente, boolean esChasis) {}
    record InsertarCompletaRequest(List<FilaReparacion> filas, String imei, int idTec,
                                   @Schema(nullable = true) String idRepAnterior,
                                   @Schema(nullable = true) String idAsignacion,
                                   @Schema(nullable = true) String categoria) {}   // package-private: lo construye el test
private record ActualizarAsignacionRequest(int idTec, @Schema(nullable = true) String comentarioAsignacion, LocalDateTime updatedAt) {}
    record EditarRequest(int idComNuevo, boolean esReutilizadoNuevo,
                        @Schema(nullable = true) String observacionNueva, int nNuevas,
                        LocalDateTime updatedAt) {}   // package-private: lo construye el test
    private record IncidenciaRequest(String comentario, String imei, int idTec) {}
    record AgotarRequest(int idCom, int cantidad, @Schema(nullable = true) String descripcion) {}   // package-private: lo construye el test
    private record UrgenteRequest(boolean urgente) {}
    private record ChasisRequest(boolean esChasis) {}
    record CambiarTipoRequest(TipoTrabajo tipo, LocalDateTime updatedAt) {}   // package-private: lo construye el test
    record CambiarTipoRespuesta(String idRep) {}
    private record PorCerrarRequest(boolean porCerrar) {}
    record EntregaGlassRequest(boolean entregado) {}   // package-private: lo construye el test
    record PantallaRotaRequest(@Schema(nullable = true) PantallaRota pantallaRota) {}   // package-private: lo construye el test
    /** Marca de un glass terminado para la edición: editable = se encontró su asignación de glass. */
    public record PantallaRotaVista(@Schema(nullable = true) PantallaRota pantallaRota, boolean editable,
                                    @Schema(nullable = true) Integer idTecCargado) {}
    record GuardarFilaRequest(List<FilaReparacion> filas, String imei, int idTec,
                              @Schema(nullable = true) String idRepAnterior) {}   // package-private: lo construye el test
    private record MotivoRequest(@Schema(nullable = true) String motivo) {}

    // ── peticiones de reintentos seguros ────────────────────────────────────────
    // Lo que define cada escritura del formulario (ruta + cuerpo, con el técnico ya resuelto): un
    // reintento con la misma clave se reconoce comparando esta petición con la guardada (equals()).
    // Las filas son las mismas instancias que recibe el DAO, que solo las lee: comparten objeto sin riesgo.
    private record PeticionCompleta(List<FilaReparacion> filas, String imei, int idTecEfectivo,
                                    String idRepAnterior, String idAsignacion, String categoria) {}
    private record PeticionFilas(String idAsignacion, List<FilaReparacion> filas, String imei,
                                 int idTecEfectivo, String idRepAnterior) {}
    private record PeticionIncidencia(String idRep, String comentario, String imei, int idTec) {}
    private record PeticionAgotar(String idAsignacion, int idCom, int cantidad, String descripcion) {}
    private record PeticionEditar(String idRep, int idComNuevo, boolean esReutilizadoNuevo,
                                  String observacionNueva, int nNuevas, LocalDateTime updatedAt) {}

    /** Tipos de los componentes consumidos, para el detalle del log ("" si no hay filas con pieza). */
    private String componentesDe(List<FilaReparacion> filas) {
        if (filas == null) return "";
        String tipos = filas.stream()
                .filter(f -> f.idCom > 0)
                .map(f -> { try { return componenteDao.getTipoById(f.idCom); } catch (Exception e) { return "?"; } })
                .collect(java.util.stream.Collectors.joining(", "));
        return tipos.isEmpty() ? "" : ", COMPONENTES: " + tipos;
    }
}
