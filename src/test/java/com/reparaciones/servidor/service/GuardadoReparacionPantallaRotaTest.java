package com.reparaciones.servidor.service;

import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.PantallaRotaDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.model.FilaReparacion;
import com.reparaciones.servidor.model.MarcaPantalla;
import com.reparaciones.servidor.model.PantallaRota;
import com.reparaciones.servidor.nsys.TallerDAO;
import com.reparaciones.servidor.nsys.TallerReparaciones;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Al guardar una reparación con pieza de pantalla (lcd…), la marca «Pantalla rota» del IMEI se cierra (spec 2026-12-23). */
class GuardadoReparacionPantallaRotaTest {

    private static final String IMEI = "355400000000111";
    private static final String ASIG = "A20261223_1";
    private final ReparacionDAO dao = mock(ReparacionDAO.class);
    private final PantallaRotaDAO pantallaRota = mock(PantallaRotaDAO.class);
    private final LogDAO log = mock(LogDAO.class);
    private final TallerReparaciones taller = mock(TallerReparaciones.class);
    private final GuardadoReparacion guardado = new GuardadoReparacion(dao, taller,
            mock(AusenciaAlRegistrar.class), pantallaRota, log);

    private static FilaReparacion fila(int idCom, boolean reutilizado) {
        FilaReparacion f = new FilaReparacion();
        f.idCom = idCom;
        f.cantidad = reutilizado ? 0 : 1;
        f.reutilizado = reutilizado;
        return f;
    }

    private void hayMarca(PantallaRota tipo) {
        when(pantallaRota.abierta(IMEI)).thenReturn(Optional.of(new MarcaPantalla(1, IMEI, tipo, 7)));
    }

    @Test void conPiezaLcdNuevaCierraLaMarcaYDejaLog() {
        List<FilaReparacion> filas = List.of(fila(201, false), fila(202, false));
        when(dao.insertarCompleta(filas, IMEI, 4, null, ASIG, null)).thenReturn(List.of("R20261223_5", "R20261223_6"));
        when(dao.idComsDePantalla(any())).thenReturn(Set.of(202));
        hayMarca(PantallaRota.GLASS);
        when(pantallaRota.cerrar(IMEI, "R20261223_6")).thenReturn(true);

        guardado.insertarCompleta(filas, IMEI, 4, null, ASIG, null, 8);

        verify(pantallaRota).cerrar(IMEI, "R20261223_6");
        verify(log).insertar(8, "PANTALLA_ROTA",
                "IMEI: " + IMEI + ", ASIGNACION: " + ASIG + ", rota en glass → cerrada por R20261223_6");
    }

    @Test void conPiezaLcdReutilizadaTambienCierra() {
        List<FilaReparacion> filas = List.of(fila(202, true));
        when(dao.insertarCompleta(filas, IMEI, 4, null, ASIG, null)).thenReturn(List.of("R20261223_5"));
        when(dao.idComsDePantalla(any())).thenReturn(Set.of(202));
        hayMarca(PantallaRota.ABRIR);
        when(pantallaRota.cerrar(IMEI, "R20261223_5")).thenReturn(true);

        guardado.insertarCompleta(filas, IMEI, 4, null, ASIG, null, 8);

        verify(log).insertar(8, "PANTALLA_ROTA",
                "IMEI: " + IMEI + ", ASIGNACION: " + ASIG + ", rota al abrir → cerrada por R20261223_5");
    }

    @Test void guardarFilaConPantallaCierraConLaRQueDevuelveElDao() {
        List<FilaReparacion> filas = List.of(fila(202, false));
        when(dao.guardarFilaIndividual(filas, IMEI, 4, null, ASIG)).thenReturn("R20261223_5");
        when(dao.idComsDePantalla(any())).thenReturn(Set.of(202));
        hayMarca(PantallaRota.GLASS);
        when(pantallaRota.cerrar(IMEI, "R20261223_5")).thenReturn(true);

        guardado.guardarFilaIndividual(filas, IMEI, 4, null, ASIG, 8);

        verify(pantallaRota).cerrar(IMEI, "R20261223_5");
        verify(log).insertar(eq(8), eq("PANTALLA_ROTA"), anyString());
    }

    @Test void conOtraPiezaNoLlamaACerrar() {
        List<FilaReparacion> filas = List.of(fila(201, false));
        when(dao.insertarCompleta(filas, IMEI, 4, null, ASIG, null)).thenReturn(List.of("R20261223_5"));
        when(dao.idComsDePantalla(any())).thenReturn(Set.of());

        guardado.insertarCompleta(filas, IMEI, 4, null, ASIG, null, 8);

        verify(pantallaRota, never()).cerrar(anyString(), anyString());
        verifyNoInteractions(log);
    }

    @Test void sinMarcaAbiertaNoMiraLasPiezasNiCierraNiDejaLog() {
        List<FilaReparacion> filas = List.of(fila(202, false));
        when(dao.insertarCompleta(filas, IMEI, 4, null, ASIG, null)).thenReturn(List.of("R20261223_5"));

        guardado.insertarCompleta(filas, IMEI, 4, null, ASIG, null, 8);

        verify(pantallaRota).abierta(IMEI);
        verify(dao, never()).idComsDePantalla(any());
        verify(pantallaRota, never()).cerrar(anyString(), anyString());
        verify(log, never()).insertar(anyInt(), anyString(), anyString());
    }

    @Test void siAlCerrarYaNoHabiaMarcaNoDejaLog() {
        List<FilaReparacion> filas = List.of(fila(202, false));
        when(dao.insertarCompleta(filas, IMEI, 4, null, ASIG, null)).thenReturn(List.of("R20261223_5"));
        when(dao.idComsDePantalla(any())).thenReturn(Set.of(202));
        hayMarca(PantallaRota.GLASS);
        when(pantallaRota.cerrar(IMEI, "R20261223_5")).thenReturn(false);

        guardado.insertarCompleta(filas, IMEI, 4, null, ASIG, null, 8);

        verify(log, never()).insertar(anyInt(), anyString(), anyString());
    }

    // ── «Guardar cambios» de una R… (editarReparacion)

    private void editando() {
        when(dao.bloquearReparacion("R20261223_5")).thenReturn(Optional.of(IMEI));
        when(dao.imeiDe("R20261223_5")).thenReturn(Optional.of(IMEI));
    }

    @Test void editarConPantallaCierraLaMarcaConEsaRYLoApunta() {
        editando();
        when(dao.idComsDePantalla(Set.of(202))).thenReturn(Set.of(202));
        hayMarca(PantallaRota.ABRIR);
        when(pantallaRota.cerrar(IMEI, "R20261223_5")).thenReturn(true);

        guardado.editarReparacion("R20261223_5", 202, false, null, 1, null, 8);

        verify(pantallaRota).cerrar(IMEI, "R20261223_5");
        verify(log).insertar(8, "PANTALLA_ROTA",
                "IMEI: " + IMEI + ", ASIGNACION: sin asignación, rota al abrir → cerrada por R20261223_5");
    }

    @Test void editarConPantallaReutilizadaTambienCierra() {
        editando();
        when(dao.idComsDePantalla(Set.of(202))).thenReturn(Set.of(202));
        hayMarca(PantallaRota.GLASS);
        when(pantallaRota.cerrar(IMEI, "R20261223_5")).thenReturn(true);

        guardado.editarReparacion("R20261223_5", 202, true, null, 0, null, 8);

        verify(pantallaRota).cerrar(IMEI, "R20261223_5");
    }

    @Test void editarConOtraPiezaNoCierra() {
        editando();
        when(dao.idComsDePantalla(Set.of(201))).thenReturn(Set.of());
        hayMarca(PantallaRota.GLASS);

        guardado.editarReparacion("R20261223_5", 201, false, null, 1, null, 8);

        verify(pantallaRota, never()).cerrar(anyString(), anyString());
        verify(log, never()).insertar(anyInt(), anyString(), anyString());
    }

    @Test void editarSoloLaObservacionDeUnaFilaQueYaEraLcdNoCierraLaMarca() {
        editando();
        when(taller.pieza("R20261223_5")).thenReturn(Optional.of(new TallerDAO.PiezaDeReparacion("R20261223_5", IMEI, 202, false)));
        when(dao.idComsDePantalla(Set.of(202))).thenReturn(Set.of(202));
        hayMarca(PantallaRota.GLASS);

        guardado.editarReparacion("R20261223_5", 202, false, "nota", 1, null, 8);

        verify(pantallaRota, never()).cerrar(anyString(), anyString());
        verify(log, never()).insertar(anyInt(), anyString(), anyString());
    }

    @Test void editarCambiandoDeOtraPiezaALcdCierraLaMarca() {
        editando();
        when(taller.pieza("R20261223_5")).thenReturn(Optional.of(new TallerDAO.PiezaDeReparacion("R20261223_5", IMEI, 201, false)));
        when(dao.idComsDePantalla(Set.of(202))).thenReturn(Set.of(202));
        hayMarca(PantallaRota.GLASS);
        when(pantallaRota.cerrar(IMEI, "R20261223_5")).thenReturn(true);

        guardado.editarReparacion("R20261223_5", 202, false, null, 1, null, 8);

        verify(pantallaRota).cerrar(IMEI, "R20261223_5");
    }

    @Test void unaGlassConLcdNoCierra() {
        List<FilaReparacion> filas = List.of(fila(202, false));
        when(dao.insertarCompleta(filas, IMEI, 4, null, "AG20261223_1", "G")).thenReturn(List.of("G20261223_5"));
        when(dao.idComsDePantalla(any())).thenReturn(Set.of(202));

        guardado.insertarCompleta(filas, IMEI, 4, null, "AG20261223_1", "G", 8);

        verify(pantallaRota, never()).cerrar(anyString(), anyString());
    }
}
