package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.model.ValorDificultad;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DificultadControllerTest {

    private final DificultadPuntosDAO dao = mock(DificultadPuntosDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final EstadisticasService est = mock(EstadisticasService.class);
    private final DificultadController ctl = new DificultadController(dao, logDao, est);
    private final UsuarioPrincipal admin = new UsuarioPrincipal(1, "admin", "x", "ADMIN", null);

    @Test void getDevuelveLaTabla() {
        when(dao.getAll()).thenReturn(List.of(new ValorDificultad("bateria", 1.0)));
        assertEquals(1, ctl.getValores().size());
    }

    @Test void putActualizaYLogueaSoloLosCambios() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0, "chasis", 2.0));
        ctl.actualizarValores(List.of(
                new ValorDificultad("bateria", 1.0),   // sin cambio → ni update ni log
                new ValorDificultad("chasis", 3.0)), admin);
        verify(dao).actualizarVarios(Map.of("chasis", 3.0));
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("chasis: 2,0 -> 3,0"));
    }

    @Test void putConservaTresDecimalesYAvisaALasEstadisticas() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin);
        verify(dao).actualizarVarios(Map.of("glass", 0.625));
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("glass: 0,5 -> 0,625"));
        verify(est).invalidar();
    }

    @Test void sinCambiosNoAvisa() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.625));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin);
        verifyNoInteractions(est);
    }

    @Test void putRechazaNegativosYNoEscribe() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> ctl.actualizarValores(List.of(new ValorDificultad("bateria", -0.5)), admin));
        assertEquals(422, ex.getStatusCode().value());
        verify(dao, never()).actualizarVarios(any());
        verifyNoInteractions(logDao);
    }

    @Test void putRechazaClaveDesconocida() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> ctl.actualizarValores(List.of(new ValorDificultad("revision", 0.13)), admin));
        assertEquals(422, ex.getStatusCode().value());
        verify(dao, never()).actualizarVarios(any());
    }

    @Test void putConservaDosDecimalesEnElLog() {
        when(dao.getValores()).thenReturn(Map.of("pulido", 0.25));
        ctl.actualizarValores(List.of(new ValorDificultad("pulido", 0.75)), admin);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("pulido: 0,25 -> 0,75"));
    }

    @Test void unCambioDeUnaMilesimaCuentaComoCambio() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.010, "marco", 0.008));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.011), new ValorDificultad("marco", 0.009)), admin);
        verify(dao).actualizarVarios(Map.of("glass", 0.011, "marco", 0.009));
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("glass: 0,01 -> 0,011"));
        verify(est).invalidar();
    }

    @Test void masDeTresDecimalesSeRedondeanComoLaBase() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.6254)), admin);
        verify(dao).actualizarVarios(Map.of("glass", 0.625));
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("glass: 0,5 -> 0,625"));
    }

    @Test void unValorQueSoloDifiereDeMasDeTresDecimalesNoEsCambio() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.625));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.6254)), admin);
        verify(dao, never()).actualizarVarios(any());
        verifyNoInteractions(est, logDao);
    }

    @Test void avisaALaFotoDespuesDeEscribirYNoAntes() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin);
        var orden = inOrder(dao, est);
        orden.verify(dao).actualizarVarios(any());
        orden.verify(est).invalidar();
    }

    @Test void siElRegistroFallaDespuesDeEscribirAvisaIgualALaFoto() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        doThrow(new RuntimeException("fallo del registro")).when(logDao).insertar(anyInt(), anyString(), anyString());
        assertThrows(RuntimeException.class, () -> ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin));
        verify(dao).actualizarVarios(Map.of("glass", 0.625));
        verify(est).invalidar();
    }

    @Test void siLaEscrituraFallaNoAvisaALaFoto() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        doThrow(new RuntimeException("fallo")).when(dao).actualizarVarios(any());
        assertThrows(RuntimeException.class, () -> ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin));
        verifyNoInteractions(est, logDao);
    }
}
