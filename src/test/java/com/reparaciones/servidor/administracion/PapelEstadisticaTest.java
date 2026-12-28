package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.UsuarioDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.estadisticas.Papel;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.EstadoUsuarioService;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Grupo del técnico, Taller o Apoyo (spec 2026-12-17-carga-por-puntos §9.3, D12 y D13), desde Gestión › Usuarios. Lo
 *  usan las estadísticas de la 1.15.0 y el rendimiento: un solo PUT y una sola columna. */
class PapelEstadisticaTest {

    final UsuariosDAO dao = mock(UsuariosDAO.class);
    final LogDAO logDao = mock(LogDAO.class);
    final EstadisticasService est = mock(EstadisticasService.class);
    final RendimientoService rendimiento = mock(RendimientoService.class);
    final UsuariosController ctl = new UsuariosController(dao, mock(UsuarioDAO.class), mock(ReparacionDAO.class), logDao,
            mock(RegistroIdempotencia.class), mock(EstadoUsuarioService.class), mock(PasswordEncoder.class),
            mock(HorarioDAO.class), rendimiento, mock(AusenciaDAO.class), mock(CalendarioLaboral.class), est);
    final UsuarioPrincipal admin = new UsuarioPrincipal(1, "admin", "", Set.of(Rol.ADMIN), null, 0);

    private void tecnico(String papel) {
        when(dao.estado(11)).thenReturn(Optional.of(new UsuariosDAO.Estado(11, "Persona A", Set.of(Rol.TECNICO), true, 21)));
        when(dao.papel(21)).thenReturn(papel);
        when(rendimiento.hoy()).thenReturn(LocalDate.of(2026, 12, 16));
    }

    @Test void cambiaElGrupoLoApuntaAvisaYRehaceElMes() {
        tecnico("TALLER");
        ctl.cambiarPapel(11, new UsuariosController.PapelRequest("APOYO"), admin);
        verify(dao).cambiarPapel(21, Papel.APOYO);
        verify(est).invalidar();
        verify(rendimiento).rehacerMesDesdePeticion(YearMonth.of(2026, 12));
        verify(logDao).insertar(1, "PAPEL_ESTADISTICA", "ID_USU: 11, NOMBRE: Persona A, ANTES: TALLER, DESPUES: APOYO");
    }

    @Test void delApoyoAlTallerTambien() {
        tecnico("APOYO");
        ctl.cambiarPapel(11, new UsuariosController.PapelRequest("TALLER"), admin);
        verify(dao).cambiarPapel(21, Papel.TALLER);
        verify(est).invalidar();
        verify(rendimiento).rehacerMesDesdePeticion(YearMonth.of(2026, 12));
        verify(logDao).insertar(1, "PAPEL_ESTADISTICA", "ID_USU: 11, NOMBRE: Persona A, ANTES: APOYO, DESPUES: TALLER");
    }

    @Test void sinRolTecnicoOGrupoRaroEs422() {
        when(dao.estado(12)).thenReturn(Optional.of(new UsuariosDAO.Estado(12, "Persona B", Set.of(Rol.LOGISTICA), true, null)));
        var e1 = assertThrows(ResponseStatusException.class, () -> ctl.cambiarPapel(12, new UsuariosController.PapelRequest("APOYO"), admin));
        assertEquals(422, e1.getStatusCode().value());
        assertEquals("Solo las personas con el rol Técnico tienen grupo.", e1.getReason());
        when(dao.estado(11)).thenReturn(Optional.of(new UsuariosDAO.Estado(11, "Persona A", Set.of(Rol.TECNICO), true, 21)));
        for (String raro : java.util.Arrays.asList("JEFE", null)) {
            var e2 = assertThrows(ResponseStatusException.class, () -> ctl.cambiarPapel(11, new UsuariosController.PapelRequest(raro), admin));
            assertEquals(422, e2.getStatusCode().value());
            assertEquals("Grupo no válido.", e2.getReason());
        }
        verify(dao, never()).cambiarPapel(anyInt(), any());
    }

    @Test void posventaYaNoEsUnGrupo() {
        tecnico("TALLER");
        for (String viejo : List.of("POSVENTA", "REPARACION", "CRISTAL", "NO_CUENTA")) {
            var e = assertThrows(ResponseStatusException.class,
                    () -> ctl.cambiarPapel(11, new UsuariosController.PapelRequest(viejo), admin));
            assertEquals(422, e.getStatusCode().value());
            assertEquals("Grupo no válido.", e.getReason());
        }
        verify(dao, never()).cambiarPapel(anyInt(), any());
        verify(rendimiento, never()).rehacerMesDesdePeticion(any());
    }

    @Test void elMismoPapelNoEscribeNada() {
        tecnico("TALLER");
        ctl.cambiarPapel(11, new UsuariosController.PapelRequest("TALLER"), admin);
        tecnico("APOYO");
        ctl.cambiarPapel(11, new UsuariosController.PapelRequest("APOYO"), admin);
        verify(dao, never()).cambiarPapel(anyInt(), any());
        verify(rendimiento, never()).rehacerMesDesdePeticion(any());
        verify(est, never()).invalidar();
        verifyNoInteractions(logDao, est, rendimiento);
    }

    @Test void siRehacerFallaElPapelQuedaGuardado() {
        tecnico("TALLER");
        when(rendimiento.rehacerMesDesdePeticion(any())).thenThrow(new RuntimeException("sin base"));
        assertDoesNotThrow(() -> ctl.cambiarPapel(11, new UsuariosController.PapelRequest("APOYO"), admin));
        verify(dao).cambiarPapel(21, Papel.APOYO);
        verify(est).invalidar();
    }

    @Test void activarDesactivarYEliminarAvisanALasEstadisticas() {
        when(dao.estado(11)).thenReturn(Optional.of(new UsuariosDAO.Estado(11, "Persona A", Set.of(Rol.TECNICO), true, 21)));
        ctl.activar(11, admin);
        ctl.desactivar(11, admin);
        ctl.eliminar(11, admin);
        verify(est, times(3)).invalidar();
    }

    @Test void listarNoMuestraPapelSinElRolTecnico() throws Exception {
        var jdbc = mock(org.springframework.jdbc.core.JdbcTemplate.class);
        var rs = mock(java.sql.ResultSet.class);
        when(rs.getInt("ID_USU")).thenReturn(1);
        when(rs.getInt("ID_TEC")).thenReturn(21);
        when(rs.getString("NOMBRE")).thenReturn("Persona A");
        when(rs.getString("NOMBRE_USUARIO")).thenReturn("a");
        when(rs.getBoolean("ACTIVO")).thenReturn(true);
        when(rs.getString("PAPEL_ESTADISTICA")).thenReturn("APOYO");
        when(rs.getString("ROLES")).thenReturn("LOGISTICA", "TECNICO");
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class))).thenAnswer(inv -> {
            var m = (org.springframework.jdbc.core.RowMapper<UsuarioVista>) inv.getArgument(1);
            return java.util.List.of(m.mapRow(rs, 0), m.mapRow(rs, 1));
        });
        var l = new UsuariosDAO(jdbc).listar();
        assertNull(l.get(0).papelEstadistica());
        assertEquals("APOYO", l.get(1).papelEstadistica());
    }
}
