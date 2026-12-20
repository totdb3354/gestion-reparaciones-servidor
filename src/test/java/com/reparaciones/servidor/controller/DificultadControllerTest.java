package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.model.ValorDificultad;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DificultadControllerTest {

    private final DificultadPuntosDAO dao = mock(DificultadPuntosDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final RendimientoService rendimiento = mock(RendimientoService.class);
    private final DificultadController ctl = new DificultadController(dao, logDao, rendimiento);
    private final UsuarioPrincipal admin = new UsuarioPrincipal(1, "admin", "x", "ADMIN", null);

    @org.junit.jupiter.api.BeforeEach void hoy() { when(rendimiento.hoy()).thenReturn(LocalDate.of(2026, 12, 16)); }

    @Test void getDevuelveLaTabla() {
        when(dao.getAll()).thenReturn(List.of(new ValorDificultad("bateria", 1.0)));
        assertEquals(1, ctl.getValores().size());
    }

    @Test void putActualizaYLogueaSoloLosCambios() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0, "chasis", 2.0));
        when(dao.fijarAMano("chasis", 3.0)).thenReturn(1);
        ctl.actualizarValores(List.of(
                new ValorDificultad("bateria", 1.0),   // sin cambio → ni update ni log
                new ValorDificultad("chasis", 3.0)), admin);
        verify(dao, never()).fijarAMano("bateria", 1.0);
        verify(dao, never()).actualizar(anyString(), anyDouble());
        verify(dao).fijarAMano("chasis", 3.0);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("chasis: 2,0 -> 3,0"));
    }

    @Test void elLogLlevaTresDecimales() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        when(dao.fijarAMano("glass", 0.625)).thenReturn(1);
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("glass: 0,5 -> 0,625"));
    }

    @Test void putRechazaNegativosYNoEscribe() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> ctl.actualizarValores(List.of(new ValorDificultad("bateria", -0.5)), admin));
        assertEquals(422, ex.getStatusCode().value());
        verify(dao, never()).actualizar(anyString(), anyDouble());
        verifyNoInteractions(logDao);
    }

    @Test void putRechazaClaveDesconocida() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> ctl.actualizarValores(List.of(new ValorDificultad("revision", 0.13)), admin));
        assertEquals(422, ex.getStatusCode().value());
        verify(dao, never()).actualizar(anyString(), anyDouble());
    }

    @Test void putConservaDosDecimalesEnElLog() {
        when(dao.getValores()).thenReturn(Map.of("pulido", 0.25));
        when(dao.fijarAMano("pulido", 0.75)).thenReturn(1);
        ctl.actualizarValores(List.of(new ValorDificultad("pulido", 0.75)), admin);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("pulido: 0,25 -> 0,75"));
    }

    @Test void unaClaveMedibleSeFijaAManoYUnaNoMedibleSeActualizaSinMarca() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0, "revision", 0.2));
        when(rendimiento.hoy()).thenReturn(LocalDate.of(2026, 12, 16));
        ctl.actualizarValores(List.of(new ValorDificultad("bateria", 2.0), new ValorDificultad("revision", 0.25)), admin);
        verify(dao).fijarAMano("bateria", 2.0);
        verify(dao, never()).fijarAMano(eq("revision"), anyDouble());
        verify(dao).actualizar("revision", 0.25);
        verify(dao, never()).actualizar(eq("bateria"), anyDouble());
        verify(rendimiento).rehacerMes(java.time.YearMonth.of(2026, 12));
    }

    @Test void glassMarcoYLaserQuedanAManoPorqueLosIgualaElErp() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.625, "laser", 0.25));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.7), new ValorDificultad("laser", 0.3)), admin);
        verify(dao).fijarAMano("glass", 0.7);
        verify(dao).fijarAMano("laser", 0.3);
        verify(dao, never()).actualizar(anyString(), anyDouble());
    }

    @Test void dentroDeUnaTransaccionElMesSeRehaceDespuesDelCommit() {
        // si se rehiciese dentro, leería 6 meses con las filas bloqueadas y podría dar el error 1020 de MariaDB
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        TransactionSynchronizationManager.initSynchronization();
        try {
            ctl.actualizarValores(List.of(new ValorDificultad("bateria", 2.0)), admin);
            verify(dao).fijarAMano("bateria", 2.0);
            verify(rendimiento, never()).rehacerMes(any());
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            verify(rendimiento).rehacerMes(YearMonth.of(2026, 12));
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test void siRehacerElMesFallaLosValoresQuedanGuardados() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        when(rendimiento.rehacerMes(any())).thenThrow(new RuntimeException("sin base"));   // lo rehace la tarea de cada hora
        assertDoesNotThrow(() -> ctl.actualizarValores(List.of(new ValorDificultad("bateria", 2.0)), admin));
        verify(dao).fijarAMano("bateria", 2.0);
    }

    @Test void laTransaccionEsReadCommitted() throws Exception {
        // leer y luego actualizar las mismas filas en REPEATABLE READ da el error 1020 de MariaDB si otra las cambia entre medias
        var m = DificultadController.class.getMethod("actualizarValores", List.class, UsuarioPrincipal.class);
        assertEquals(Isolation.READ_COMMITTED, m.getAnnotation(Transactional.class).isolation());
    }

    @Test void sinCambiosNoRehaceElMes() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ctl.actualizarValores(List.of(new ValorDificultad("bateria", 1.0)), admin);
        verifyNoInteractions(rendimiento);
    }
}
