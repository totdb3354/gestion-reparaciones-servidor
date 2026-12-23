package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.*;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.model.MarcaPantalla;
import com.reparaciones.servidor.model.PantallaRota;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.nsys.DescripcionMovil;
import com.reparaciones.servidor.nsys.TallerReparaciones;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.service.CargaAsignacionesService;
import com.reparaciones.servidor.service.EntregaGlassService;
import com.reparaciones.servidor.service.GuardadoReparacion;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** «Pantalla rota» como etiqueta del IMEI: PUT de la asignación (spec 2026-12-23-pantalla-rota-etiqueta). */
class ReparacionControllerPantallaRotaTest {

    private static final String IMEI = "351111112222333";

    private final ReparacionDAO dao = mock(ReparacionDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final PantallaRotaDAO pantallaDao = mock(PantallaRotaDAO.class);
    private final ReparacionController ctl = new ReparacionController(
            dao, mock(ReparacionComponenteDAO.class), logDao, mock(BorradorDAO.class), mock(ComponenteDAO.class),
            mock(TecnicoDAO.class), new RegistroIdempotencia(),
            mock(CargaAsignacionesService.class), mock(EntregaGlassService.class),
            new GuardadoReparacion(dao, mock(TallerReparaciones.class), mock(com.reparaciones.servidor.service.AusenciaAlRegistrar.class), mock(PantallaRotaDAO.class), mock(LogDAO.class)),
            mock(DescripcionMovil.class), mock(com.reparaciones.servidor.rendimiento.RendimientoService.class),
            new com.reparaciones.servidor.service.PantallaRotaService(pantallaDao, logDao));
    private final UsuarioPrincipal tecnico = new UsuarioPrincipal(42, "tecnico_j", "x", "TECNICO", 7);
    private final UsuarioPrincipal logistica = new UsuarioPrincipal(5, "super", "x", "SUPERTECNICO", 3);

    private int statusDe(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run).getStatusCode().value();
    }

    private static ReparacionController.PantallaRotaRequest req(PantallaRota p) {
        return new ReparacionController.PantallaRotaRequest(p);
    }

    private static ReparacionResumen asig(String idRep, int idTec, LocalDateTime fin) {
        return new ReparacionResumen(idRep, IMEI, "x", LocalDateTime.now(), fin, null, null, false, false,
                null, null, idTec, 0, null, null, null, 0, false, null, LocalDateTime.now(), "iPhone");
    }

    private void abierta(String idRep, int idTec) {
        when(dao.getAsignacionAnyById(idRep)).thenReturn(Optional.of(asig(idRep, idTec, null)));
    }

    private void marca(PantallaRota tipo) {
        when(pantallaDao.abierta(IMEI)).thenReturn(Optional.of(new MarcaPantalla(1, IMEI, tipo, 7)));
    }

    // ── rechazos ──

    @Test void sinAsignacionEs404() {
        when(dao.getIdTecDeAsignacion("AG20261221_9")).thenReturn(null);
        assertEquals(404, statusDe(() -> ctl.ponerPantallaRota("AG20261221_9", req(PantallaRota.GLASS), tecnico)));
        verifyNoInteractions(pantallaDao);
    }

    @Test void unPulidoEs422() {
        assertEquals(422, statusDe(() -> ctl.ponerPantallaRota("AP20261221_1", req(PantallaRota.ABRIR), logistica)));
        verifyNoInteractions(pantallaDao);
    }

    @Test void unaFilaQueNoEsAsignacionEs422() {
        assertEquals(422, statusDe(() -> ctl.ponerPantallaRota("R20261221_1", req(PantallaRota.ABRIR), logistica)));
        verifyNoInteractions(pantallaDao);
    }

    @Test void unaAsignacionCerradaQueYaNoSaleEs422() {
        when(dao.getIdTecDeAsignacion("AG20261221_2")).thenReturn(7);   // existe, pero ya no está abierta
        assertEquals(422, statusDe(() -> ctl.ponerPantallaRota("AG20261221_2", req(PantallaRota.GLASS), tecnico)));
        verifyNoInteractions(pantallaDao);
    }

    @Test void unaAsignacionConFechaFinEs422() {
        when(dao.getAsignacionAnyById("AG20261221_3"))
                .thenReturn(Optional.of(asig("AG20261221_3", 7, LocalDateTime.now())));
        assertEquals(422, statusDe(() -> ctl.ponerPantallaRota("AG20261221_3", req(PantallaRota.GLASS), tecnico)));
        verifyNoInteractions(pantallaDao);
    }

    @Test void elTecnicoNoPuedeDesdeUnaDeReparacion() {
        abierta("A20261221_1", 7);
        assertEquals(403, statusDe(() -> ctl.ponerPantallaRota("A20261221_1", req(PantallaRota.GLASS), tecnico)));
        verifyNoInteractions(pantallaDao);
    }

    @Test void elTecnicoNoPuedeDesdeUnaGlassAjena() {
        abierta("AG20261221_1", 9);
        assertEquals(403, statusDe(() -> ctl.ponerPantallaRota("AG20261221_1", req(PantallaRota.GLASS), tecnico)));
        verifyNoInteractions(pantallaDao);
        verify(logDao, never()).insertar(anyInt(), anyString(), anyString());
    }

    @Test void sinFichaDeTecnicoEs403() {
        abierta("AG20261221_1", 7);
        UsuarioPrincipal sinTecnico = new UsuarioPrincipal(43, "x", "x", "TECNICO", null);
        assertEquals(403, statusDe(() -> ctl.ponerPantallaRota("AG20261221_1", req(PantallaRota.GLASS), sinTecnico)));
        verifyNoInteractions(pantallaDao);
    }

    // ── cambios ──

    @Test void elTecnicoEnSuGlassPoneGlassCargadoAlTecnicoCalculado() {
        abierta("AG20261221_1", 7);
        when(pantallaDao.tecnicoCargado(IMEI, "AG20261221_1", PantallaRota.GLASS)).thenReturn(7);
        ctl.ponerPantallaRota("AG20261221_1", req(PantallaRota.GLASS), tecnico);
        verify(pantallaDao).poner(IMEI, PantallaRota.GLASS, 7, 42);
        verify(logDao).insertar(42, "PANTALLA_ROTA",
                "IMEI: " + IMEI + ", ASIGNACION: AG20261221_1, sin marca → rota en glass");
    }

    @Test void logisticaDesdeUnaDeReparacionPoneAbrir() {
        abierta("A20261221_1", 9);
        when(pantallaDao.tecnicoCargado(IMEI, "A20261221_1", PantallaRota.ABRIR)).thenReturn(null);
        ctl.ponerPantallaRota("A20261221_1", req(PantallaRota.ABRIR), logistica);
        verify(pantallaDao).poner(IMEI, PantallaRota.ABRIR, null, 5);
        verify(logDao).insertar(5, "PANTALLA_ROTA",
                "IMEI: " + IMEI + ", ASIGNACION: A20261221_1, sin marca → rota al abrir");
    }

    @Test void logisticaTambienPuedeDesdeUnaGlassAjena() {
        abierta("AG20261221_1", 9);
        ctl.ponerPantallaRota("AG20261221_1", req(PantallaRota.GLASS), logistica);
        verify(pantallaDao).poner(eq(IMEI), eq(PantallaRota.GLASS), any(), eq(5));
    }

    @Test void elMismoTipoNoHaceNadaNiApuntaLog() {
        abierta("AG20261221_1", 7);
        marca(PantallaRota.GLASS);
        ctl.ponerPantallaRota("AG20261221_1", req(PantallaRota.GLASS), tecnico);
        verify(pantallaDao, never()).poner(anyString(), any(), any(), anyInt());
        verify(pantallaDao, never()).quitar(anyString(), anyInt());
        verify(logDao, never()).insertar(anyInt(), anyString(), anyString());
    }

    @Test void nullQuitaLaMarcaYLoApunta() {
        abierta("A20261221_1", 9);
        marca(PantallaRota.ABRIR);
        ctl.ponerPantallaRota("A20261221_1", req(null), logistica);
        verify(pantallaDao).quitar(IMEI, 5);
        verify(pantallaDao, never()).poner(anyString(), any(), any(), anyInt());
        verify(logDao).insertar(5, "PANTALLA_ROTA",
                "IMEI: " + IMEI + ", ASIGNACION: A20261221_1, rota al abrir → sin marca");
    }

    @Test void quitarSinMarcaNoHaceNada() {
        abierta("A20261221_1", 9);
        ctl.ponerPantallaRota("A20261221_1", req(null), logistica);
        verify(pantallaDao, never()).quitar(anyString(), anyInt());
        verify(logDao, never()).insertar(anyInt(), anyString(), anyString());
    }

    @Test void cambiarDeTipoRecalculaYApuntaElCambio() {
        abierta("AG20261221_1", 7);
        marca(PantallaRota.GLASS);
        when(pantallaDao.tecnicoCargado(IMEI, "AG20261221_1", PantallaRota.ABRIR)).thenReturn(12);
        ctl.ponerPantallaRota("AG20261221_1", req(PantallaRota.ABRIR), logistica);
        verify(pantallaDao).poner(IMEI, PantallaRota.ABRIR, 12, 5);
        verify(logDao).insertar(5, "PANTALLA_ROTA",
                "IMEI: " + IMEI + ", ASIGNACION: AG20261221_1, rota en glass → rota al abrir");
    }
}
