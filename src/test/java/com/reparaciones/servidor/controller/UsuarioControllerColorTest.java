package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.UsuarioDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.security.EstadoUsuarioService;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** PUT /api/usuarios/yo/color (spec 2026-12-18-color-cuenta): cada uno cambia solo el suyo, 422 fuera de los 6, sin log. */
class UsuarioControllerColorTest {

    private final UsuarioDAO dao = mock(UsuarioDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final EstadisticasService estadisticas = mock(EstadisticasService.class);
    private final UsuarioController ctl = new UsuarioController(dao, logDao, mock(RegistroIdempotencia.class),
            mock(EstadoUsuarioService.class), estadisticas);
    private final UsuarioPrincipal ana = new UsuarioPrincipal(8, "ana", "x", "TECNICO", 4);

    @Test void guardaElColorDelUsuarioDelTokenSinLog() {
        ctl.cambiarColor(new UsuarioController.ColorRequest("verde"), ana);
        verify(dao).guardarColor(8, "verde");
        verifyNoInteractions(logDao);
        verifyNoInteractions(estadisticas);   // el color no cambia ninguna cifra: la foto de las estadísticas sigue valiendo
    }

    @Test void elAzulSeGuardaComoNull() {
        ctl.cambiarColor(new UsuarioController.ColorRequest("azul"), ana);
        verify(dao).guardarColor(8, null);
    }

    @Test void unColorQueNoEsDeLosSeisDa422SinGuardar() {
        for (String malo : new String[] { "rojo", "", "Verde", null }) {
            var e = assertThrows(ResponseStatusException.class,
                    () -> ctl.cambiarColor(new UsuarioController.ColorRequest(malo), ana), String.valueOf(malo));
            assertEquals(422, e.getStatusCode().value());
            assertEquals(ColoresCuenta.MSG_NO_VALIDO, e.getReason());
        }
        verify(dao, never()).guardarColor(anyInt(), any());
    }
}
