package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.TelefonoDAO;
import com.reparaciones.servidor.nsys.DescripcionMovil;
import com.reparaciones.servidor.nsys.ModeloNsys;
import com.reparaciones.servidor.nsys.TallerReparaciones;
import com.reparaciones.servidor.service.AusenciaAlRegistrar;
import com.reparaciones.servidor.service.GuardadoReparacion;
import com.reparaciones.servidor.security.PropiedadAsignacion;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;

/** Completar pulidos es trabajo propio: el técnico sale del token, nunca del cuerpo. */
class PulidoControllerCompletarLoteTest {

    private static final List<String> IDS = List.of("AP20260916_1", "AP20260916_2");

    private final ReparacionDAO dao = mock(ReparacionDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final PulidoController ctl = new PulidoController(dao, logDao, mock(TelefonoDAO.class), mock(ModeloNsys.class),
            mock(DescripcionMovil.class), new GuardadoReparacion(dao, mock(TallerReparaciones.class), mock(AusenciaAlRegistrar.class), mock(com.reparaciones.servidor.dao.PantallaRotaDAO.class), mock(com.reparaciones.servidor.dao.LogDAO.class)));

    @Test void elTecnicoYElSupertecnicoCompletanConSuFicha() {
        ctl.completarLote(new PulidoController.LoteRequest(IDS), new UsuarioPrincipal(8, "tecnico_n", "x", "TECNICO", 4));
        ctl.completarLote(new PulidoController.LoteRequest(IDS), new UsuarioPrincipal(7, "tecnico_f", "x", "SUPERTECNICO", 3));
        verify(dao).completarPulidoLote(IDS, 4);
        verify(dao).completarPulidoLote(IDS, 3);
        verify(logDao).insertar(8, "COMPLETAR_PULIDO_LOTE", "IDS: AP20260916_1,AP20260916_2");
    }

    @Test void sinTrabajoPropioEs403SinEscribir() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, () -> ctl.completarLote(
                new PulidoController.LoteRequest(IDS), new UsuarioPrincipal(1, "admin", "x", "ADMIN", null)));
        assertEquals(403, ex.getStatusCode().value());
        assertEquals(PropiedadAsignacion.MSG_NO_ES_TUYA, ex.getReason());
        verify(dao, never()).completarPulidoLote(any(), anyInt());
        verifyNoInteractions(logDao);
    }

    @Test void siElLoteSeRechazaNoQuedaEnElRegistro() {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, PropiedadAsignacion.MSG_NO_ES_TUYA))
                .when(dao).completarPulidoLote(IDS, 4);
        assertThrows(ResponseStatusException.class, () -> ctl.completarLote(
                new PulidoController.LoteRequest(IDS), new UsuarioPrincipal(8, "tecnico_n", "x", "TECNICO", 4)));
        verifyNoInteractions(logDao);
    }

    @Test void exigeElRolTecnico() throws Exception {
        assertEquals("hasRole('TECNICO')", PulidoController.class
                .getMethod("completarLote", PulidoController.LoteRequest.class, UsuarioPrincipal.class)
                .getAnnotation(PreAuthorize.class).value());
    }
}
