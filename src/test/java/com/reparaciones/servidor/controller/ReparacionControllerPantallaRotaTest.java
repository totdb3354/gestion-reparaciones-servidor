package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.*;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.model.PantallaRota;
import com.reparaciones.servidor.nsys.DescripcionMovil;
import com.reparaciones.servidor.nsys.TallerReparaciones;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.service.CargaAsignacionesService;
import com.reparaciones.servidor.service.EntregaGlassService;
import com.reparaciones.servidor.service.GuardadoReparacion;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** «Pantalla rota» del formulario de glass (spec 2026-12-21-captura-taller). */
class ReparacionControllerPantallaRotaTest {

    private final ReparacionDAO dao = mock(ReparacionDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final ReparacionController ctl = new ReparacionController(
            dao, mock(ReparacionComponenteDAO.class), logDao, mock(BorradorDAO.class), mock(ComponenteDAO.class),
            mock(TecnicoDAO.class), new RegistroIdempotencia(),
            mock(CargaAsignacionesService.class), mock(EntregaGlassService.class),
            new GuardadoReparacion(dao, mock(TallerReparaciones.class), mock(com.reparaciones.servidor.service.AusenciaAlRegistrar.class), mock(com.reparaciones.servidor.dao.PantallaRotaDAO.class), mock(com.reparaciones.servidor.dao.LogDAO.class)),
            mock(DescripcionMovil.class), mock(com.reparaciones.servidor.rendimiento.RendimientoService.class));
    private final UsuarioPrincipal tecnico = new UsuarioPrincipal(42, "tecnico_j", "x", "TECNICO", 7);
    private final UsuarioPrincipal logistica = new UsuarioPrincipal(5, "super", "x", "SUPERTECNICO", 3);

    private int statusDe(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run).getStatusCode().value();
    }

    private static ReparacionController.PantallaRotaRequest req(PantallaRota p) {
        return new ReparacionController.PantallaRotaRequest(p);
    }

    // ── PATCH de la asignación («Terminar asignación») ──

    @Test void laAsignacionPropiaGuardaLaMarcaYLaApuntaEnElLog() {
        when(dao.getIdTecDeAsignacion("AG20261221_1")).thenReturn(7);
        when(dao.getPantallaRota("AG20261221_1")).thenReturn(Optional.of(new ReparacionDAO.MarcaPantallaRota(null, null)));
        when(dao.getImeiByIdRep("AG20261221_1")).thenReturn("351111112222333");
        ctl.marcarPantallaRotaAsignacion("AG20261221_1", req(PantallaRota.ABRIR), tecnico);
        verify(dao).marcarPantallaRota("AG20261221_1", PantallaRota.ABRIR);
        verify(logDao).insertar(42, "PANTALLA_ROTA",
                "ID_REP: AG20261221_1, ASIGNACION: AG20261221_1, IMEI: 351111112222333, sin marca → rota al abrir");
    }

    @Test void siLaMarcaNoCambiaNoSeApuntaEnElLog() {
        when(dao.getIdTecDeAsignacion("AG20261221_1")).thenReturn(7);
        when(dao.getPantallaRota("AG20261221_1"))
                .thenReturn(Optional.of(new ReparacionDAO.MarcaPantallaRota(PantallaRota.GLASS, 7)));
        ctl.marcarPantallaRotaAsignacion("AG20261221_1", req(PantallaRota.GLASS), tecnico);
        verify(dao).marcarPantallaRota("AG20261221_1", PantallaRota.GLASS);
        verifyNoInteractions(logDao);
    }

    @Test void laAsignacionDeOtroEs403YNoEscribe() {
        when(dao.getIdTecDeAsignacion("AG20261221_1")).thenReturn(99);
        assertEquals(403, statusDe(() -> ctl.marcarPantallaRotaAsignacion("AG20261221_1", req(PantallaRota.GLASS), tecnico)));
        verify(dao, never()).marcarPantallaRota(anyString(), any());
    }

    @Test void soloAsignacionesDeGlassYQueExistan() {
        assertEquals(422, statusDe(() -> ctl.marcarPantallaRotaAsignacion("A20261221_1", req(PantallaRota.GLASS), tecnico)));
        when(dao.getIdTecDeAsignacion("AG20261221_9")).thenReturn(null);
        assertEquals(404, statusDe(() -> ctl.marcarPantallaRotaAsignacion("AG20261221_9", req(PantallaRota.GLASS), tecnico)));
        verify(dao, never()).marcarPantallaRota(anyString(), any());
    }

    @Test void quitarLaMarcaDeLaAsignacionGuardaNuloYLoApunta() {
        when(dao.getIdTecDeAsignacion("AG20261221_1")).thenReturn(7);
        when(dao.getPantallaRota("AG20261221_1"))
                .thenReturn(Optional.of(new ReparacionDAO.MarcaPantallaRota(PantallaRota.GLASS, 7)));
        when(dao.getImeiByIdRep("AG20261221_1")).thenReturn("351111112222333");
        ctl.marcarPantallaRotaAsignacion("AG20261221_1", req(null), tecnico);
        verify(dao).marcarPantallaRota("AG20261221_1", null);
        verify(logDao).insertar(42, "PANTALLA_ROTA",
                "ID_REP: AG20261221_1, ASIGNACION: AG20261221_1, IMEI: 351111112222333, rota en glass → sin marca");
    }

    @Test void sinFichaDeTecnicoEs403YNoLeeNiEscribe() {
        UsuarioPrincipal sinTecnico = new UsuarioPrincipal(1, "admin", "x", "ADMIN", null);
        assertEquals(403, statusDe(() -> ctl.marcarPantallaRotaAsignacion("AG20261221_1", req(PantallaRota.GLASS), sinTecnico)));
        verify(dao, never()).getIdTecDeAsignacion(anyString());
        verify(dao, never()).marcarPantallaRota(anyString(), any());
    }

    // ── GET de la asignación (el formulario de glass parte de la marca ya guardada) ──

    @Test void leerLaMarcaDeLaAsignacionPropia() {
        when(dao.getIdTecDeAsignacion("AG20261221_1")).thenReturn(7);
        when(dao.getPantallaRota("AG20261221_1"))
                .thenReturn(Optional.of(new ReparacionDAO.MarcaPantallaRota(PantallaRota.ABRIR, 12)));
        assertEquals(new ReparacionController.PantallaRotaVista(PantallaRota.ABRIR, true, 12),
                ctl.getPantallaRotaAsignacion("AG20261221_1", tecnico));
    }

    @Test void leerLaMarcaDeUnaAsignacionAjenaEs403() {
        when(dao.getIdTecDeAsignacion("AG20261221_1")).thenReturn(99);
        assertEquals(403, statusDe(() -> ctl.getPantallaRotaAsignacion("AG20261221_1", tecnico)));
        verify(dao, never()).getPantallaRota(anyString());
    }

    @Test void leerLaMarcaSoloDeAsignacionesDeGlassYQueExistan() {
        assertEquals(422, statusDe(() -> ctl.getPantallaRotaAsignacion("A20261221_1", tecnico)));
        when(dao.getIdTecDeAsignacion("AG20261221_9")).thenReturn(null);
        assertEquals(404, statusDe(() -> ctl.getPantallaRotaAsignacion("AG20261221_9", tecnico)));
        when(dao.getIdTecDeAsignacion("AG20261221_8")).thenReturn(7);
        when(dao.getPantallaRota("AG20261221_8")).thenReturn(Optional.empty());
        assertEquals(404, statusDe(() -> ctl.getPantallaRotaAsignacion("AG20261221_8", tecnico)));
    }

    @Test void leerLaMarcaSinFichaDeTecnicoEs403() {
        UsuarioPrincipal sinTecnico = new UsuarioPrincipal(1, "admin", "x", "ADMIN", null);
        assertEquals(403, statusDe(() -> ctl.getPantallaRotaAsignacion("AG20261221_1", sinTecnico)));
        verify(dao, never()).getIdTecDeAsignacion(anyString());
    }

    // ── GET y PATCH de una G… (edición desde Historial) ──

    @Test void leerLaMarcaDeUnaGConSuAsignacion() {
        when(dao.getAsignacionGlassDe("G20261221_4")).thenReturn(Optional.of("AG20261221_1"));
        when(dao.getPantallaRota("AG20261221_1"))
                .thenReturn(Optional.of(new ReparacionDAO.MarcaPantallaRota(PantallaRota.ABRIR, 12)));
        assertEquals(new ReparacionController.PantallaRotaVista(PantallaRota.ABRIR, true, 12), ctl.getPantallaRota("G20261221_4"));
    }

    @Test void unaGSinAsignacionNoEsEditable() {
        when(dao.getAsignacionGlassDe("G20261221_4")).thenReturn(Optional.empty());
        assertEquals(new ReparacionController.PantallaRotaVista(null, false, null), ctl.getPantallaRota("G20261221_4"));
    }

    @Test void soloFilasG() {
        assertEquals(422, statusDe(() -> ctl.getPantallaRota("R20261221_4")));
        assertEquals(422, statusDe(() -> ctl.editarPantallaRota("AG20261221_1", req(null), logistica)));
    }

    @Test void editarUnaGGuardaEnSuAsignacion() {
        when(dao.getAsignacionGlassDe("G20261221_4")).thenReturn(Optional.of("AG20261221_1"));
        when(dao.getPantallaRota("AG20261221_1"))
                .thenReturn(Optional.of(new ReparacionDAO.MarcaPantallaRota(PantallaRota.ABRIR, 12)));
        when(dao.getImeiByIdRep("AG20261221_1")).thenReturn("351111112222333");
        ctl.editarPantallaRota("G20261221_4", req(null), logistica);
        verify(dao).marcarPantallaRota("AG20261221_1", null);
        verify(logDao).insertar(5, "PANTALLA_ROTA",
                "ID_REP: G20261221_4, ASIGNACION: AG20261221_1, IMEI: 351111112222333, rota al abrir → sin marca");
    }

    @Test void editarUnaGSinAsignacionEs422() {
        when(dao.getAsignacionGlassDe("G20261221_4")).thenReturn(Optional.empty());
        assertEquals(422, statusDe(() -> ctl.editarPantallaRota("G20261221_4", req(PantallaRota.GLASS), logistica)));
        verify(dao, never()).marcarPantallaRota(anyString(), any());
        verify(logDao, never()).insertar(anyInt(), anyString(), anyString());
    }
}
