package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.controller.ValidacionUsuarios;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.UsuarioDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.estadisticas.Papel;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.model.ContadoresPendientes;
import com.reparaciones.servidor.model.ValorTexto;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.Grupo;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.EstadoUsuarioService;
import com.reparaciones.servidor.security.PasswordTemporal;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.RolesEfectivos;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gestión › Usuarios con roles que se suman (spec 2026-12-03 §5.5). Solo ADMIN, salvo la lista, que también ve RENDIMIENTO
 * (spec 2026-12-17-carga-por-puntos §11.4). Los administradores no salen en la lista
 * ni se cambia nada sobre ellos, y el rol ADMIN no se da desde aquí ({@link ReglasRoles}). Cada escritura retira el estado
 * cacheado de la persona (EstadoUsuarioService) y queda en el registro de actividad. Sustituirá a las rutas de
 * {@code /api/usuarios/tecnicos/**} cuando la web cambie de pantalla.
 */
@RestController
@RequestMapping("/api/usuarios")
@PreAuthorize("hasRole('ADMIN')")
public class UsuariosController {

    private static final Logger log = LoggerFactory.getLogger(UsuariosController.class);

    static final String OP_ALTA = "alta-usuario";
    static final String MSG_NO_ENCONTRADO = "Usuario no encontrado.";

    public record AltaUsuarioRequest(String nombre, String nombreUsuario, List<String> roles) {}
    public record CambiarRolesRequest(List<String> roles) {}
    public record PapelRequest(String papel) {}

    static final String MSG_PAPEL_SIN_TECNICO = "Solo las personas con el rol Técnico tienen papel en las estadísticas.";
    static final String MSG_PAPEL_NO_VALIDO = "Papel no válido.";

    private final UsuariosDAO           dao;
    private final UsuarioDAO            usuarioDao;
    private final ReparacionDAO         reparacionDao;
    private final LogDAO                logDao;
    private final RegistroIdempotencia  idempotencia;
    private final EstadoUsuarioService  estadoUsuario;
    private final PasswordEncoder       passwordEncoder;
    private final com.reparaciones.servidor.dao.HorarioDAO horarioDao;
    private final RendimientoService rendimiento;
    private final AusenciaDAO ausenciaDao;
    private final CalendarioLaboral calendario;
    private final EstadisticasService   estadisticas;

    public UsuariosController(UsuariosDAO dao, UsuarioDAO usuarioDao, ReparacionDAO reparacionDao, LogDAO logDao,
                              RegistroIdempotencia idempotencia, EstadoUsuarioService estadoUsuario,
                              PasswordEncoder passwordEncoder, com.reparaciones.servidor.dao.HorarioDAO horarioDao,
                              RendimientoService rendimiento, AusenciaDAO ausenciaDao, CalendarioLaboral calendario,
                              EstadisticasService estadisticas) {
        this.dao             = dao;
        this.usuarioDao      = usuarioDao;
        this.reparacionDao   = reparacionDao;
        this.logDao          = logDao;
        this.idempotencia    = idempotencia;
        this.estadoUsuario   = estadoUsuario;
        this.passwordEncoder = passwordEncoder;
        this.horarioDao      = horarioDao;
        this.rendimiento     = rendimiento;
        this.ausenciaDao     = ausenciaDao;
        this.calendario      = calendario;
        this.estadisticas    = estadisticas;
    }

    /** La lista. La ve también RENDIMIENTO (para el horario y los días que no viene): esta anotación manda sobre la de la
     *  clase. Si fallan los días que no viene, la lista sale sin ellos. */
    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','RENDIMIENTO')")
    public List<UsuarioVista> listar() {
        Map<Integer, com.reparaciones.servidor.util.Periodos> periodos = horarioDao.todos();
        LocalDate hoy = rendimiento.hoy();
        Map<Integer, Set<LocalDate>> aus;
        Set<LocalDate> fest;
        try {
            aus = ausenciaDao.entre(hoy, hoy.plusDays(AusenciaController.MAX_DIAS_CAMBIO));
            fest = aus.isEmpty() ? Set.of() : calendario.festivos();
        } catch (RuntimeException e) {
            log.warn("Usuarios: no se pudieron leer los días que no viene; la lista sale sin ellos", e);
            aus = Map.of();
            fest = Set.of();
        }
        Map<Integer, Set<LocalDate>> ausencias = aus;
        Set<LocalDate> festivos = fest;
        return dao.listar().stream().map(u -> {
            if (u.idTec() == null) return u;
            UsuarioVista v = !u.roles().contains(Rol.TECNICO.name()) || !periodos.containsKey(u.idTec()) ? u
                    : periodos.get(u.idTec()).vigente(hoy)
                            .filter(p -> p.horario().propio())
                            .map(p -> u.conHorario(p.desde(), ValidacionHorario.diasDe(p.horario())))
                            .orElse(u);
            Set<LocalDate> d = ausencias.get(u.idTec());
            if (d == null || d.isEmpty() || !u.roles().contains(Rol.TECNICO.name())) return v;
            com.reparaciones.servidor.util.Periodos suyos =
                    periodos.getOrDefault(u.idTec(), new com.reparaciones.servidor.util.Periodos(List.of()));
            Ausencias.Tramo t = Ausencias.proximo(Ausencias.tramos(d, Ausencias.laborable(suyos, festivos)), hoy);
            return v.conAusencia(d.contains(hoy), t == null ? null : t.desde(), t == null ? null : t.hasta());
        }).toList();
    }

    /** Alta con roles. Como el alta de Técnicos: nombres recortados, 422 antes que 409, contraseña temporal generada por
     *  el servidor y devuelta una sola vez, y clave de reintento. */
    @PostMapping
    @ApiResponses({
        @ApiResponse(responseCode = "201", content = @Content(schema = @Schema(implementation = ValorTexto.class))),
        @ApiResponse(responseCode = "409", content = @Content),
        @ApiResponse(responseCode = "422", content = @Content)
    })
    public ResponseEntity<?> alta(@RequestBody AltaUsuarioRequest req,
                                  @AuthenticationPrincipal UsuarioPrincipal principal,
                                  @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false)
                                  String claveIdempotencia) {
        String nombre = recortar(req.nombre());
        String nombreUsuario = recortar(req.nombreUsuario());
        ValidacionUsuarios.validarNombres(nombre, nombreUsuario);
        Set<Rol> roles = rolesDe(req.roles());
        String invalido = ReglasRoles.validarAlta(roles);
        if (invalido != null) throw ValidacionUsuarios.regla(invalido);
        var peticion = new AltaUsuarioRequest(nombre, nombreUsuario, roles.stream().map(Enum::name).toList());
        try {
            return idempotencia.ejecutar(principal.getIdUsu(), OP_ALTA, claveIdempotencia, peticion,
                    () -> {
                        if (dao.existeNombre(nombre)
                                || (roles.contains(Rol.TECNICO) && usuarioDao.existeNombreTecnico(nombre))) {
                            throw new Duplicado("Ya existe una persona con ese nombre.");
                        }
                        if (usuarioDao.existeNombreUsuario(nombreUsuario)) {
                            throw new Duplicado("Ese nombre de usuario ya existe.");
                        }
                        String password = PasswordTemporal.generar();
                        try {
                            dao.alta(nombre, nombreUsuario, passwordEncoder.encode(password), roles);
                            estadisticas.invalidar();
                        } catch (DataIntegrityViolationException e) {
                            throw new Duplicado("Ese nombre de usuario ya existe.");
                        }
                        return ResponseEntity.status(HttpStatus.CREATED).body(new ValorTexto(password));
                    },
                    ignorado -> logDao.insertar(principal.getIdUsu(), "CREAR_USUARIO",
                            "NOMBRE_USUARIO: " + nombreUsuario + ", NOMBRE: " + nombre + ", ROLES: " + texto(roles)));
        } catch (Duplicado d) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", d.getMessage()));
        }
    }

    @PutMapping("/{idUsu}/roles")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content),
        @ApiResponse(responseCode = "422", content = @Content)
    })
    public void cambiarRoles(@PathVariable int idUsu, @RequestBody CambiarRolesRequest req,
                             @AuthenticationPrincipal UsuarioPrincipal principal) {
        Set<Rol> nuevos = rolesDe(req.roles());
        if (nuevos.isEmpty()) throw ValidacionUsuarios.regla(ReglasRoles.MSG_SIN_ROLES);
        UsuariosDAO.Estado e = exigir(idUsu);
        conflictoSi(ReglasRoles.comprobarCambio(e.marcados(), nuevos, pendientes(e.idTec())));
        dao.cambiarRoles(idUsu, nuevos);
        estadisticas.invalidar();
        estadoUsuario.invalidar(idUsu);
        logDao.insertar(principal.getIdUsu(), "CAMBIAR_ROLES", "ID_USU: " + idUsu + ", NOMBRE: " + e.nombre()
                + ", ANTES: " + texto(e.marcados()) + ", DESPUES: " + texto(nuevos));
    }

    @PutMapping("/{idUsu}/papel-estadistica")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "422", content = @Content)
    })
    /** Papel en estadísticas (1.15.0) o grupo del rendimiento (carga por puntos, §9.3). PUENTE hasta que las estadísticas
     *  pasen a un solo equipo: la columna guarda aún los cinco papeles de la 1.15.0 y el selector de grupo manda
     *  {@code TALLER} o {@code APOYO}. {@code APOYO} es también un papel y se guarda tal cual; {@code TALLER} deja el papel
     *  si ya es del taller (reparación o cristal) y si no lo pone en {@code REPARACION} ({@link #papelDe}). El cambio avisa
     *  a las estadísticas, va al registro y rehace el mes del rendimiento. */
    public void cambiarPapel(@PathVariable int idUsu, @RequestBody PapelRequest req,
                             @AuthenticationPrincipal UsuarioPrincipal principal) {
        UsuariosDAO.Estado e = exigir(idUsu);
        if (e.idTec() == null || !e.marcados().contains(Rol.TECNICO))
            throw ValidacionUsuarios.regla(MSG_PAPEL_SIN_TECNICO);
        String antes = dao.papel(e.idTec());
        Papel nuevo = papelDe(req.papel(), antes);
        if (nuevo.name().equals(antes)) return;
        dao.cambiarPapel(e.idTec(), nuevo);
        estadisticas.invalidar();
        logDao.insertar(principal.getIdUsu(), "PAPEL_ESTADISTICA", "ID_USU: " + idUsu + ", NOMBRE: " + e.nombre()
                + ", ANTES: " + antes + ", DESPUES: " + nuevo.name());
        try {
            rendimiento.rehacerMes(java.time.YearMonth.from(rendimiento.hoy()));
        } catch (RuntimeException x) {
            // el papel ya está guardado; el mes queda por rehacer y lo rehace la tarea de cada hora
            log.warn("No se pudo rehacer el mes tras cambiar el papel", x);
        }
    }

    /** El papel que se guarda: uno de los cinco de la 1.15.0, o {@code TALLER} del selector de grupo (ver
     *  {@link #cambiarPapel}). 422 si no es ninguno. */
    static Papel papelDe(String pedido, String antes) {
        if (Grupo.TALLER.name().equals(pedido)) {
            if (antes != null && Grupo.de(antes) == Grupo.TALLER) return Papel.valueOf(antes);
            return Papel.REPARACION;
        }
        try {
            return Papel.valueOf(pedido);
        } catch (RuntimeException x) {
            throw ValidacionUsuarios.regla(MSG_PAPEL_NO_VALIDO);
        }
    }

    @PatchMapping("/{idUsu}/activar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    public void activar(@PathVariable int idUsu, @AuthenticationPrincipal UsuarioPrincipal principal) {
        UsuariosDAO.Estado e = exigir(idUsu);
        conflictoSi(ReglasRoles.comprobarQueNoEsAdmin(e.marcados()));
        dao.activar(idUsu, true);
        estadisticas.invalidar();
        estadoUsuario.invalidar(idUsu);
        logDao.insertar(principal.getIdUsu(), "ACTIVAR_USUARIO", "ID_USU: " + idUsu + ", NOMBRE: " + e.nombre());
    }

    @PatchMapping("/{idUsu}/desactivar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    public void desactivar(@PathVariable int idUsu, @AuthenticationPrincipal UsuarioPrincipal principal) {
        UsuariosDAO.Estado e = exigir(idUsu);
        conflictoSi(ReglasRoles.comprobarQueNoEsAdmin(e.marcados()));
        dao.activar(idUsu, false);
        estadisticas.invalidar();
        estadoUsuario.invalidar(idUsu);
        logDao.insertar(principal.getIdUsu(), "DESACTIVAR_USUARIO", "ID_USU: " + idUsu + ", NOMBRE: " + e.nombre());
    }

    /** ¿Tiene historial? La papelera lo pregunta antes de confirmar el borrado, como hacía la pantalla de Técnicos: con
     *  historial solo informa (se puede desactivar). Lo mismo que comprueba el DELETE. */
    @GetMapping("/{idUsu}/tiene-historial")
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = ValorBooleano.class))),
        @ApiResponse(responseCode = "404", content = @Content)
    })
    public ValorBooleano tieneHistorial(@PathVariable int idUsu) {
        return new ValorBooleano(tieneHistorial(exigir(idUsu)));
    }

    /** Respuesta de {@link #tieneHistorial(int)}. */
    public record ValorBooleano(boolean value) {}

    private boolean tieneHistorial(UsuariosDAO.Estado e) {
        return e.idTec() != null ? usuarioDao.tieneReferencias(e.idTec()) : usuarioDao.tieneReferenciasDeUsuario(e.idUsu());
    }

    /** Solo si no tiene historial (lo mismo que el borrado de Técnicos: reparaciones, revisiones, envíos…). */
    @DeleteMapping("/{idUsu}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    public void eliminar(@PathVariable int idUsu, @AuthenticationPrincipal UsuarioPrincipal principal) {
        UsuariosDAO.Estado e = exigir(idUsu);
        conflictoSi(ReglasRoles.comprobarQueNoEsAdmin(e.marcados()));
        if (tieneHistorial(e)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ValidacionUsuarios.msgTieneReferencias(e.nombre()));
        }
        dao.eliminar(idUsu, e.idTec());
        estadisticas.invalidar();
        estadoUsuario.invalidar(idUsu);
        logDao.insertar(principal.getIdUsu(), "ELIMINAR_USUARIO", "ID_USU: " + idUsu + ", NOMBRE: " + e.nombre());
    }

    private UsuariosDAO.Estado exigir(int idUsu) {
        return dao.estado(idUsu).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NO_ENCONTRADO));
    }

    private int pendientes(Integer idTec) {
        if (idTec == null) return 0;
        ContadoresPendientes c = reparacionDao.contarPendientes(idTec);
        return c.reparaciones() + c.glass() + c.pulidos();
    }

    /** 422 si trae un rol que no existe (también SUPERTECNICO, que ya no es un rol). Lista ausente = vacía. */
    private static Set<Rol> rolesDe(List<String> textos) {
        try {
            return RolesEfectivos.desdeTextos(textos == null ? List.of() : textos);
        } catch (IllegalArgumentException e) {
            throw ValidacionUsuarios.regla(ValidacionUsuarios.MSG_ROL);
        }
    }

    private static void conflictoSi(String mensaje) {
        if (mensaje != null) throw new ResponseStatusException(HttpStatus.CONFLICT, mensaje);
    }

    private static String texto(Set<Rol> roles) {
        return roles.stream().map(Enum::name).toList().toString();
    }

    private static String recortar(String s) {
        return s == null ? null : s.trim();
    }

    /** 409 de duplicado dentro de la escritura del alta: no se registra y se responde con su mensaje. */
    private static final class Duplicado extends RuntimeException {
        Duplicado(String mensaje) {
            super(mensaje, null, false, false);
        }
    }
}
