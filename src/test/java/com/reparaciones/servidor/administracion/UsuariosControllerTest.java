package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.UsuarioDAO;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.model.ContadoresPendientes;
import com.reparaciones.servidor.model.ValorTexto;
import com.reparaciones.servidor.security.EstadoUsuarioService;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.reparaciones.servidor.security.Rol.ADMIN;
import static com.reparaciones.servidor.security.Rol.LOGISTICA;
import static com.reparaciones.servidor.security.Rol.TECNICO;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Gestión › Usuarios (spec 2026-12-03 §5.5): validación, reglas de los 409, efectos y registro de actividad. */
class UsuariosControllerTest {

    private final UsuariosDAO dao = mock(UsuariosDAO.class);
    private final UsuarioDAO usuarioDao = mock(UsuarioDAO.class);
    private final ReparacionDAO reparacionDao = mock(ReparacionDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final RegistroIdempotencia idempotencia = mock(RegistroIdempotencia.class);
    private final EstadoUsuarioService estado = mock(EstadoUsuarioService.class);
    private final PasswordEncoder encoder = mock(PasswordEncoder.class);
    private final com.reparaciones.servidor.dao.HorarioDAO horarioDao = mock(com.reparaciones.servidor.dao.HorarioDAO.class);
    private final com.reparaciones.servidor.rendimiento.RendimientoService rendimiento =
            mock(com.reparaciones.servidor.rendimiento.RendimientoService.class);
    private final UsuariosController ctl =
            new UsuariosController(dao, usuarioDao, reparacionDao, logDao, idempotencia, estado, encoder, horarioDao,
                    rendimiento, mock(com.reparaciones.servidor.dao.AusenciaDAO.class),
                    mock(com.reparaciones.servidor.pedidos.CalendarioLaboral.class),
                    mock(com.reparaciones.servidor.estadisticas.EstadisticasService.class));

    /** Quien cambia: el admin 1. */
    private final UsuarioPrincipal admin = new UsuarioPrincipal(1, "admin", "", "ADMIN", null);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void idempotenciaDirecta() {
        // Sin clave de reintento, ejecutar escribe y registra: aquí se hace lo mismo sin la tabla de reintentos.
        when(idempotencia.ejecutar(anyInt(), anyString(), any(), any(), any(Supplier.class), any(Consumer.class)))
                .thenAnswer(inv -> {
                    Object r = ((Supplier<Object>) inv.getArgument(4)).get();
                    ((Consumer<Object>) inv.getArgument(5)).accept(r);
                    return r;
                });
        when(reparacionDao.contarPendientes(anyInt())).thenReturn(new ContadoresPendientes(0, 0, 0));
        when(encoder.encode(anyString())).thenReturn("hash");
    }

    private void existe(int idUsu, Set<Rol> roles, boolean activo, Integer idTec) {
        when(dao.estado(idUsu)).thenReturn(Optional.of(new UsuariosDAO.Estado(idUsu, "Persona " + idUsu,
                roles.isEmpty() ? EnumSet.noneOf(Rol.class) : EnumSet.copyOf(roles), activo, idTec)));
    }

    private static ResponseStatusException rechazo(Executable e) {
        return assertThrows(ResponseStatusException.class, e);
    }

    // ── alta ────────────────────────────────────────────────────────────────────

    @Test void altaConRolesCreaYDevuelveLaContrasenaTemporal() {
        ResponseEntity<?> r = ctl.alta(new UsuariosController.AltaUsuarioRequest(" Logística 1 ", "log1",
                List.of("LOGISTICA")), admin, null);
        assertEquals(201, r.getStatusCode().value());
        assertTrue(((ValorTexto) r.getBody()).value().length() > 0);
        verify(dao).alta(eq("Logística 1"), eq("log1"), eq("hash"), eq(EnumSet.of(LOGISTICA)));
        verify(logDao).insertar(eq(1), eq("CREAR_USUARIO"), eq("NOMBRE_USUARIO: log1, NOMBRE: Logística 1, ROLES: [LOGISTICA]"));
    }

    @Test void altaSinRolesOConUnRolQueNoExisteEs422() {
        for (List<String> roles : List.of(List.<String>of(), List.of("SUPERTECNICO"))) {
            ResponseStatusException ex = rechazo(() -> ctl.alta(
                    new UsuariosController.AltaUsuarioRequest("Uno", "uno", roles), admin, null));
            assertEquals(422, ex.getStatusCode().value());
        }
        ResponseStatusException ex = rechazo(() -> ctl.alta(
                new UsuariosController.AltaUsuarioRequest("Uno", "uno", null), admin, null));
        assertEquals(422, ex.getStatusCode().value());
        verify(dao, never()).alta(any(), any(), any(), any());
    }

    @Test void altaConAdminEs422() {
        ResponseStatusException ex = rechazo(() -> ctl.alta(
                new UsuariosController.AltaUsuarioRequest("Uno", "uno", List.of("ADMIN")), admin, null));
        assertEquals(422, ex.getStatusCode().value());
        assertEquals(ReglasRoles.MSG_ADMIN_FUERA, ex.getReason());
        verify(dao, never()).alta(any(), any(), any(), any());
    }

    @Test void altaConUsuarioRepetidoEs409() {
        when(usuarioDao.existeNombreUsuario("uno")).thenReturn(true);
        ResponseEntity<?> r = ctl.alta(new UsuariosController.AltaUsuarioRequest("Uno", "uno", List.of("TECNICO")), admin, null);
        assertEquals(409, r.getStatusCode().value());
        verify(dao, never()).alta(any(), any(), any(), any());
        verifyNoInteractions(logDao);
    }

    // ── cambiar roles ───────────────────────────────────────────────────────────

    @Test void cambiarRolesEscribeInvalidaYRegistraAntesYDespues() {
        existe(5, Set.of(TECNICO), true, 3);
        ctl.cambiarRoles(5, new UsuariosController.CambiarRolesRequest(List.of("TECNICO", "LOGISTICA")), admin);
        verify(dao).cambiarRoles(5, EnumSet.of(TECNICO, LOGISTICA));
        verify(estado).invalidar(5);
        verify(logDao).insertar(1, "CAMBIAR_ROLES",
                "ID_USU: 5, NOMBRE: Persona 5, ANTES: [TECNICO], DESPUES: [TECNICO, LOGISTICA]");
    }

    @Test void quitarTecnicoConTrabajoPendienteEs409() {
        existe(5, Set.of(TECNICO, LOGISTICA), true, 3);
        when(reparacionDao.contarPendientes(3)).thenReturn(new ContadoresPendientes(1, 1, 0));
        ResponseStatusException ex = rechazo(() -> ctl.cambiarRoles(5,
                new UsuariosController.CambiarRolesRequest(List.of("LOGISTICA")), admin));
        assertEquals(409, ex.getStatusCode().value());
        assertEquals("Tiene 2 trabajos sin terminar: reasígnalos antes de quitarle Técnico.", ex.getReason());
        verify(dao, never()).cambiarRoles(anyInt(), any());
        verifyNoInteractions(logDao);
    }

    @Test void noSeDaAdminNiSeTocaAUnAdminEs409() {
        existe(5, Set.of(LOGISTICA), true, null);
        assertEquals(ReglasRoles.MSG_ADMIN_FUERA, rechazo(() -> ctl.cambiarRoles(5,
                new UsuariosController.CambiarRolesRequest(List.of("LOGISTICA", "ADMIN")), admin)).getReason());
        existe(6, Set.of(ADMIN), true, null);
        for (List<String> roles : List.of(List.of("LOGISTICA"), List.of("ADMIN", "TECNICO"))) {
            assertEquals(ReglasRoles.MSG_ADMIN_FIJO, rechazo(() -> ctl.cambiarRoles(6,
                    new UsuariosController.CambiarRolesRequest(roles), admin)).getReason());
        }
        verify(dao, never()).cambiarRoles(anyInt(), any());
    }

    @Test void cambiarASinRolesEs422() {
        assertEquals(422, rechazo(() -> ctl.cambiarRoles(5,
                new UsuariosController.CambiarRolesRequest(List.of()), admin)).getStatusCode().value());
    }

    @Test void cambiarRolesDeQuienNoExisteEs404() {
        when(dao.estado(9)).thenReturn(Optional.empty());
        assertEquals(404, rechazo(() -> ctl.cambiarRoles(9,
                new UsuariosController.CambiarRolesRequest(List.of("TECNICO")), admin)).getStatusCode().value());
    }

    // ── activar, desactivar y eliminar ──────────────────────────────────────────

    @Test void aUnAdminNoSeLeDesactivaNiSeLeEliminaYAOtroSi() {
        existe(6, Set.of(ADMIN), true, null);
        assertEquals(ReglasRoles.MSG_ADMIN_FIJO, rechazo(() -> ctl.desactivar(6, admin)).getReason());
        assertEquals(ReglasRoles.MSG_ADMIN_FIJO, rechazo(() -> ctl.eliminar(6, admin)).getReason());
        assertEquals(ReglasRoles.MSG_ADMIN_FIJO, rechazo(() -> ctl.activar(6, admin)).getReason());
        verify(dao, never()).eliminar(anyInt(), any());
        existe(5, Set.of(LOGISTICA), true, null);
        ctl.desactivar(5, admin);
        verify(dao).activar(5, false);
        verify(estado).invalidar(5);
        verify(logDao).insertar(1, "DESACTIVAR_USUARIO", "ID_USU: 5, NOMBRE: Persona 5");
    }

    @Test void eliminarConHistorialEs409() {
        existe(5, Set.of(LOGISTICA), true, null);
        when(usuarioDao.tieneReferenciasDeUsuario(5)).thenReturn(true);
        ResponseStatusException ex = rechazo(() -> ctl.eliminar(5, admin));
        assertEquals(409, ex.getStatusCode().value());
        verify(dao, never()).eliminar(anyInt(), any());
    }

    @Test void eliminarSinHistorialBorraPersonaYFicha() {
        existe(5, Set.of(TECNICO), false, 3);
        ctl.eliminar(5, admin);
        verify(usuarioDao).tieneReferencias(3);
        verify(dao).eliminar(5, 3);
        verify(logDao).insertar(1, "ELIMINAR_USUARIO", "ID_USU: 5, NOMBRE: Persona 5");
    }

    @Test void tieneHistorialMiraLaFichaOLaPersona() {
        existe(5, Set.of(TECNICO), true, 3);
        when(usuarioDao.tieneReferencias(3)).thenReturn(true);
        assertTrue(ctl.tieneHistorial(5).value());
        existe(7, Set.of(LOGISTICA), true, null);
        assertEquals(false, ctl.tieneHistorial(7).value());
        verify(usuarioDao).tieneReferenciasDeUsuario(7);
        when(dao.estado(9)).thenReturn(Optional.empty());
        assertEquals(404, rechazo(() -> ctl.tieneHistorial(9)).getStatusCode().value());
    }

    // ── listar: horario de hoy ──────────────────────────────────────────────────

    @Test void listarDaElHorarioPropioDeHoySoloAQuienEsTecnicoYLoTieneVigente() {
        var d = java.time.LocalDate.of(2020, 1, 1);
        java.util.Map<java.time.DayOfWeek, com.reparaciones.servidor.util.Horario.Franja> m = new java.util.EnumMap<>(java.time.DayOfWeek.class);
        m.put(java.time.DayOfWeek.MONDAY, new com.reparaciones.servidor.util.Horario.Franja(java.time.LocalTime.of(8, 30), java.time.LocalTime.of(14, 30)));
        m.put(java.time.DayOfWeek.FRIDAY, new com.reparaciones.servidor.util.Horario.Franja(java.time.LocalTime.of(9, 0), java.time.LocalTime.of(13, 0)));
        var propio = new com.reparaciones.servidor.util.Horario(m, true);
        var conPropio = new com.reparaciones.servidor.util.Periodos(List.of(new com.reparaciones.servidor.util.Periodos.Periodo(d, propio)));
        var conTaller = new com.reparaciones.servidor.util.Periodos(List.of(new com.reparaciones.servidor.util.Periodos.Periodo(d, com.reparaciones.servidor.util.Horario.TALLER)));
        var sinRol = new com.reparaciones.servidor.util.Periodos(List.of(new com.reparaciones.servidor.util.Periodos.Periodo(d, propio)));
        when(horarioDao.todos()).thenReturn(java.util.Map.of(21, conPropio, 22, conTaller, 24, sinRol));
        when(rendimiento.hoy()).thenReturn(java.time.LocalDate.of(2026, 12, 18));
        when(dao.listar()).thenReturn(List.of(
                new UsuarioVista(1, "A", "a", List.of("TECNICO"), true, 21, false, null, null, null, false, null, null),
                new UsuarioVista(2, "B", "b", List.of("TECNICO"), true, 22, false, null, null, null, false, null, null),
                new UsuarioVista(3, "C", "c", List.of("TECNICO"), true, 23, false, null, null, null, false, null, null),
                new UsuarioVista(4, "D", "d", List.of("LOGISTICA"), true, 24, false, null, null, null, false, null, null)));

        List<UsuarioVista> l = ctl.listar();

        assertEquals(d, l.get(0).horarioDesde());
        assertEquals(List.of(new DiaHorario(1, "08:30", "14:30"), new DiaHorario(5, "09:00", "13:00")), l.get(0).horarioDias());
        for (int i = 1; i < 4; i++) {
            assertEquals(null, l.get(i).horarioDesde(), "usuario " + i);
            assertEquals(null, l.get(i).horarioDias(), "usuario " + i);
        }
    }
}
