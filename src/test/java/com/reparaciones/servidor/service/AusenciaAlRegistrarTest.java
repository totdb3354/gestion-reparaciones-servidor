package com.reparaciones.servidor.service;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** La marca de hoy se quita sola al registrar trabajo desde el formulario (spec 2026-12-17-carga-por-puntos §17). */
class AusenciaAlRegistrarTest {

    final AusenciaDAO dao = mock(AusenciaDAO.class);
    final LogDAO logDao = mock(LogDAO.class);
    final Clock reloj = Clock.fixed(LocalDate.of(2026, 12, 18).atTime(10, 42).atZone(Jornada.MADRID).toInstant(), Jornada.MADRID);
    final AusenciaAlRegistrar a = new AusenciaAlRegistrar(dao, logDao, reloj);

    @Test void siEstabaMarcadoHoyLoQuitaYLoApunta() {
        when(dao.quitarUno(21, LocalDate.of(2026, 12, 18))).thenReturn(true);
        when(dao.nombre(21)).thenReturn("Técnico A");
        a.alRegistrar(21);
        verify(logDao).insertarIntento("ERP", "AUSENCIA",
                "quitó que Técnico A no viene el 18/12: ha registrado una reparación a las 10:42");
    }

    @Test void siNoEstabaMarcadoNoApuntaNada() {
        a.alRegistrar(21);
        verify(dao).quitarUno(21, LocalDate.of(2026, 12, 18));
        verifyNoInteractions(logDao);
    }

    @Test void siFallaElLogElGuardadoSigue() {
        when(dao.quitarUno(anyInt(), any())).thenReturn(true);
        doThrow(new RuntimeException("sin log")).when(logDao).insertarIntento(any(), any(), any());
        assertDoesNotThrow(() -> a.alRegistrar(21));
    }
}
