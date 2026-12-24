package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.*;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.nsys.DescripcionMovil;
import com.reparaciones.servidor.nsys.TallerReparaciones;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.service.CargaAsignacionesService;
import com.reparaciones.servidor.service.EntregaGlassService;
import com.reparaciones.servidor.service.GuardadoReparacion;
import com.reparaciones.servidor.service.TipoTrabajo;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 1.7.0: el controlador delega en el DAO, devuelve el ID nuevo y deja el log con el viejo y el nuevo. */
class ReparacionControllerCambiarTipoTest {

    private static final LocalDateTime UPD = LocalDateTime.of(2026, 12, 14, 9, 30, 0);
    private final ReparacionDAO dao = mock(ReparacionDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final ReparacionController ctl = new ReparacionController(
            dao, mock(ReparacionComponenteDAO.class), logDao, mock(BorradorDAO.class), mock(ComponenteDAO.class),
            mock(TecnicoDAO.class), new RegistroIdempotencia(),
            mock(CargaAsignacionesService.class), mock(EntregaGlassService.class),
            new GuardadoReparacion(dao, mock(TallerReparaciones.class), mock(com.reparaciones.servidor.service.AusenciaAlRegistrar.class), mock(com.reparaciones.servidor.dao.PantallaRotaDAO.class), mock(com.reparaciones.servidor.dao.LogDAO.class)), mock(DescripcionMovil.class), mock(com.reparaciones.servidor.rendimiento.RendimientoService.class),
            mock(com.reparaciones.servidor.service.PantallaRotaService.class));
    private final UsuarioPrincipal super7 = new UsuarioPrincipal(7, "super_j", "x", "SUPERTECNICO", 3);

    @Test void cambiaDevuelveElIdNuevoYRegistraConChasis() {
        when(dao.cambiarTipoAsignacion("A20261214_1", TipoTrabajo.GLASS, UPD))
                .thenReturn(new ReparacionDAO.CambioTipoHecho("AG20261214_4", "350000000000011", 4, true));
        when(dao.getNombreTecnicoById(4)).thenReturn("Técnico A");

        var r = ctl.cambiarTipo("A20261214_1", new ReparacionController.CambiarTipoRequest(TipoTrabajo.GLASS, UPD), super7);

        assertEquals("AG20261214_4", r.idRep());
        verify(logDao).insertar(7, "CAMBIAR_TIPO_ASIGNACION",
                "ID_REP: A20261214_1 → AG20261214_4, IMEI: 350000000000011, TECNICO: Técnico A, CHASIS: true");
    }

    @Test void sinChasisElLogNoLoNombra() {
        when(dao.cambiarTipoAsignacion("AG20261214_2", TipoTrabajo.REPARACION, UPD))
                .thenReturn(new ReparacionDAO.CambioTipoHecho("A20261214_8", "350000000000033", 5, false));
        when(dao.getNombreTecnicoById(5)).thenReturn("Técnico B");

        ctl.cambiarTipo("AG20261214_2", new ReparacionController.CambiarTipoRequest(TipoTrabajo.REPARACION, UPD), super7);

        verify(logDao).insertar(7, "CAMBIAR_TIPO_ASIGNACION",
                "ID_REP: AG20261214_2 → A20261214_8, IMEI: 350000000000033, TECNICO: Técnico B");
    }

    @Test void tipoNuloOPulidoEs422SinTocarNada() {
        for (TipoTrabajo malo : new TipoTrabajo[] {null, TipoTrabajo.PULIDO}) {
            ResponseStatusException e = assertThrows(ResponseStatusException.class,
                    () -> ctl.cambiarTipo("A20261214_1", new ReparacionController.CambiarTipoRequest(malo, UPD), super7));
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, e.getStatusCode());
            assertEquals("Tipo no válido", e.getReason());
        }
        verifyNoInteractions(dao, logDao);
    }

    @Test void siElDaoDiceQueNoNoHayLog() {
        when(dao.cambiarTipoAsignacion("A20261214_1", TipoTrabajo.GLASS, UPD))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Este móvil ya tiene una glass abierta."));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> ctl.cambiarTipo("A20261214_1", new ReparacionController.CambiarTipoRequest(TipoTrabajo.GLASS, UPD), super7));
        assertEquals("Este móvil ya tiene una glass abierta.", e.getReason());
        verifyNoInteractions(logDao);
    }
}
