package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.UsuarioDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.estadisticas.Papel;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.security.EstadoUsuarioService;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Papel en estadísticas desde Gestión › Usuarios (spec §4.6 y §6.1). */
class PapelEstadisticaTest {

    final UsuariosDAO dao = mock(UsuariosDAO.class);
    final LogDAO logDao = mock(LogDAO.class);
    final EstadisticasService est = mock(EstadisticasService.class);
    final UsuariosController ctl = new UsuariosController(dao, mock(UsuarioDAO.class), mock(ReparacionDAO.class), logDao,
            mock(RegistroIdempotencia.class), mock(EstadoUsuarioService.class), mock(PasswordEncoder.class),
            mock(HorarioDAO.class), est);
    final UsuarioPrincipal admin = new UsuarioPrincipal(1, "admin", "", Set.of(Rol.ADMIN), null, 0);

    @Test void cambiaElPapelLoApuntaYAvisaALasEstadisticas() {
        when(dao.estado(11)).thenReturn(Optional.of(new UsuariosDAO.Estado(11, "Persona A", Set.of(Rol.TECNICO), true, 21)));
        when(dao.papel(21)).thenReturn("REPARACION");
        ctl.cambiarPapel(11, new UsuariosController.PapelRequest("POSVENTA"), admin);
        verify(dao).cambiarPapel(21, Papel.POSVENTA);
        verify(est).invalidar();
        verify(logDao).insertar(1, "PAPEL_ESTADISTICA", "ID_USU: 11, NOMBRE: Persona A, ANTES: REPARACION, DESPUES: POSVENTA");
    }

    @Test void sinRolTecnicoOPapelRaroEs422() {
        when(dao.estado(12)).thenReturn(Optional.of(new UsuariosDAO.Estado(12, "Persona B", Set.of(Rol.LOGISTICA), true, null)));
        var e1 = assertThrows(ResponseStatusException.class, () -> ctl.cambiarPapel(12, new UsuariosController.PapelRequest("APOYO"), admin));
        assertEquals(422, e1.getStatusCode().value());
        when(dao.estado(11)).thenReturn(Optional.of(new UsuariosDAO.Estado(11, "Persona A", Set.of(Rol.TECNICO), true, 21)));
        var e2 = assertThrows(ResponseStatusException.class, () -> ctl.cambiarPapel(11, new UsuariosController.PapelRequest("JEFE"), admin));
        assertEquals(422, e2.getStatusCode().value());
        verify(dao, never()).cambiarPapel(anyInt(), any());
    }

    @Test void elMismoPapelNoEscribeNada() {
        when(dao.estado(11)).thenReturn(Optional.of(new UsuariosDAO.Estado(11, "Persona A", Set.of(Rol.TECNICO), true, 21)));
        when(dao.papel(21)).thenReturn("CRISTAL");
        ctl.cambiarPapel(11, new UsuariosController.PapelRequest("CRISTAL"), admin);
        verify(dao, never()).cambiarPapel(anyInt(), any());
        verifyNoInteractions(logDao, est);
    }
}
