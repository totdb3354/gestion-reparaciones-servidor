package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.RachaDias.Dia;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;

import static com.reparaciones.servidor.rendimiento.ResultadoDia.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Las fotos leídas con las ausencias, los festivos y los horarios de ahora (spec 2026-12-29-progreso-tecnicos §4). */
class HistoricoProgresoTest {

    /** Lunes 21/12; el viernes 25 es festivo; el 28 vuelve a ser lunes. */
    static final LocalDate LUN = LocalDate.of(2026, 12, 21), MAR = LUN.plusDays(1), MIE = LUN.plusDays(2), JUE = LUN.plusDays(3),
            VIE = LUN.plusDays(4), SAB = LUN.plusDays(5), DOM = LUN.plusDays(6), LUN2 = LUN.plusDays(7);
    static final int A = 1, B = 2;

    final RendimientoDAO dao = mock(RendimientoDAO.class);
    final AusenciaDAO ausencias = mock(AusenciaDAO.class);
    final HorarioDAO horarios = mock(HorarioDAO.class);
    final CalendarioLaboral calendario = mock(CalendarioLaboral.class);
    final HistoricoProgreso historico = new HistoricoProgreso(dao, ausencias, horarios, calendario);

    static FotoDia foto(int idTec, LocalDate dia, int pct, int pendiente) {
        return new FotoDia(idTec, dia, pct, pendiente, true, 9, 0, 0);
    }

    /** Horario propio de martes y sábado, de 9:00 a 14:00. */
    static Periodos martesYSabado() {
        var f = new Horario.Franja(LocalTime.of(9, 0), LocalTime.of(14, 0));
        return new Periodos(List.of(new Periodos.Periodo(LocalDate.of(2026, 1, 1),
                new Horario(Map.of(DayOfWeek.TUESDAY, f, DayOfWeek.SATURDAY, f), true))));
    }

    @BeforeEach void base() {
        when(calendario.festivos()).thenReturn(Set.of(VIE));
        when(horarios.todos()).thenReturn(Map.of());
        when(horarios.periodos(anyInt())).thenReturn(new Periodos(List.of()));
        when(ausencias.entre(LUN, LUN2)).thenReturn(Map.of());
        when(dao.primeraFoto()).thenReturn(LUN);
    }

    @Test void sinFotosNoHayHistoricoNiMasConsultas() {
        when(dao.primeraFoto()).thenReturn(null);
        assertEquals(Map.of(), historico.todos(LUN2));
        verify(dao, never()).fotos(any(), any());
        verifyNoInteractions(ausencias, horarios, calendario);
    }

    /** El primer día: la primera foto es de después del día que se pide. */
    @Test void hastaAntesDeLaPrimeraFotoVaVacio() {
        assertEquals(Map.of(), historico.todos(LUN.minusDays(1)));
        verify(dao, never()).fotos(any(), any());
    }

    @Test void cadaDiaSaleConSuResultadoYSuPorcentaje() {
        when(dao.fotos(LUN, LUN2)).thenReturn(List.of(foto(A, LUN, 104, 20), foto(A, MAR, 78, 0), foto(A, MIE, 120, 0),
                foto(A, LUN2, 70, 30)));
        when(ausencias.entre(LUN, LUN2)).thenReturn(Map.of(A, Set.of(MIE)));
        SortedMap<LocalDate, Dia> d = historico.todos(LUN2).get(A);
        assertEquals(List.of(LUN, MAR, MIE, JUE, VIE, SAB, DOM, LUN2), List.copyOf(d.keySet()));
        assertEquals(new Dia(SUMA, 104), d.get(LUN));
        assertEquals(new Dia(TERMINADO, 78), d.get(MAR));
        assertEquals(new Dia(NO_VINO, 120), d.get(MIE));            // vino a ratos: con la ausencia puesta, no suma
        assertEquals(new Dia(SIN_FOTO, null), d.get(JUE));
        assertEquals(new Dia(FESTIVO, null), d.get(VIE));
        assertEquals(new Dia(NO_LABORABLE, null), d.get(SAB));
        assertEquals(new Dia(NO_LABORABLE, null), d.get(DOM));
        assertEquals(new Dia(CORTA, 70), d.get(LUN2));
    }

    /** Se quita la ausencia después: el mismo día, con la misma foto, vuelve a contar. */
    @Test void quitarLaAusenciaCambiaElResultadoSinTocarLaFoto() {
        when(dao.fotos(LUN, LUN2)).thenReturn(List.of(foto(A, MIE, 120, 0)));
        when(ausencias.entre(LUN, LUN2)).thenReturn(Map.of(A, Set.of(MIE))).thenReturn(Map.of());
        assertEquals(new Dia(NO_VINO, 120), historico.todos(LUN2).get(A).get(MIE));
        assertEquals(new Dia(SUMA, 120), historico.todos(LUN2).get(A).get(MIE));
    }

    @Test void cadaTecnicoVaConSuHorarioYSusAusencias() {
        when(dao.fotos(LUN, LUN2)).thenReturn(List.of(foto(A, LUN, 100, 0), foto(B, LUN, 100, 0), foto(A, MAR, 100, 0),
                foto(B, MAR, 100, 0), foto(B, SAB, 100, 0)));
        when(horarios.todos()).thenReturn(Map.of(B, martesYSabado()));
        when(ausencias.entre(LUN, LUN2)).thenReturn(Map.of(A, Set.of(MAR)));
        var h = historico.todos(LUN2);
        assertEquals(Set.of(A, B), h.keySet());
        assertEquals(SUMA, h.get(A).get(LUN).resultado());
        assertEquals(NO_VINO, h.get(A).get(MAR).resultado());
        assertEquals(NO_LABORABLE, h.get(B).get(LUN).resultado());   // no trabaja los lunes
        assertEquals(SUMA, h.get(B).get(MAR).resultado());
        assertEquals(NO_LABORABLE, h.get(B).get(SAB).resultado());   // el sábado no cuenta aunque tenga franja
    }

    /** Todos empiezan el primer día del taller, aunque su primera foto sea posterior. */
    @Test void quienEmpiezaDespuesTieneLosDiasDeAntesSinFoto() {
        when(dao.fotos(LUN, LUN2)).thenReturn(List.of(foto(A, LUN, 100, 0), foto(B, MIE, 100, 0)));
        var b = historico.todos(LUN2).get(B);
        assertEquals(LUN, b.firstKey());
        assertEquals(new Dia(SIN_FOTO, null), b.get(LUN));
    }

    /** El fin de año no parte nada: el 1 de enero es festivo y la racha sigue. */
    @Test void elHistoricoCruzaElAnyo() {
        LocalDate mie30 = LocalDate.of(2026, 12, 30), jue31 = mie30.plusDays(1), anyoNuevo = mie30.plusDays(2),
                lun4 = LocalDate.of(2027, 1, 4);
        when(calendario.festivos()).thenReturn(Set.of(anyoNuevo));
        when(dao.primeraFoto()).thenReturn(mie30);
        when(dao.fotos(mie30, lun4)).thenReturn(List.of(foto(A, mie30, 100, 0), foto(A, jue31, 105, 0), foto(A, lun4, 101, 0)));
        SortedMap<LocalDate, Dia> d = historico.todos(lun4).get(A);
        assertEquals(List.of(new Dia(SUMA, 100), new Dia(SUMA, 105), new Dia(FESTIVO, null), new Dia(NO_LABORABLE, null),
                new Dia(NO_LABORABLE, null), new Dia(SUMA, 101)), List.copyOf(d.values()));
        assertEquals(mie30, d.firstKey());
        assertEquals(lun4, d.lastKey());
        assertEquals(3, RachaDias.de(d).diasActual());
    }

    /** Cada día se mira con el horario que valía ese día: desde el miércoles 23 ya no trabaja los lunes. */
    @Test void unCambioDeHorarioSoloCuentaDesdeSuFecha() {
        var f = new Horario.Franja(LocalTime.of(9, 0), LocalTime.of(14, 0));
        when(horarios.todos()).thenReturn(Map.of(A, new Periodos(List.of(
                new Periodos.Periodo(LocalDate.of(2026, 1, 1), new Horario(Map.of(DayOfWeek.MONDAY, f, DayOfWeek.TUESDAY, f), true)),
                new Periodos.Periodo(MIE, new Horario(Map.of(DayOfWeek.TUESDAY, f, DayOfWeek.WEDNESDAY, f), true))))));
        when(dao.fotos(LUN, LUN2)).thenReturn(List.of(foto(A, LUN, 100, 0), foto(A, MAR, 100, 0), foto(A, MIE, 100, 0),
                foto(A, LUN2, 100, 0)));
        SortedMap<LocalDate, Dia> d = historico.todos(LUN2).get(A);
        assertEquals(new Dia(SUMA, 100), d.get(LUN));
        assertEquals(new Dia(SUMA, 100), d.get(MIE));                // con el horario de antes no trabajaba los miércoles
        assertEquals(new Dia(NO_LABORABLE, null), d.get(JUE));
        assertEquals(new Dia(NO_LABORABLE, 100), d.get(LUN2));
    }

    /** Cada lectura hace sus propios mapas. */
    @Test void unaLecturaNoTocaLosDiasDeOtra() {
        when(dao.fotos(LUN, LUN2)).thenReturn(List.of(foto(A, LUN2, 100, 0)));
        SortedMap<LocalDate, Dia> d = historico.todos(LUN2).get(A);
        d.put(LUN2.plusDays(1), new Dia(SUMA, 103));
        assertEquals(2, RachaDias.de(d).diasActual());
        assertEquals(LUN2, historico.todos(LUN2).get(A).lastKey());
    }

    @Test void unaSolaConsultaDeCadaCosaParaTodosLosTecnicos() {
        when(dao.fotos(LUN, LUN2)).thenReturn(List.of(foto(A, LUN, 100, 0), foto(B, LUN, 100, 0)));
        historico.todos(LUN2);
        verify(dao).primeraFoto();
        verify(dao).fotos(LUN, LUN2);
        verify(ausencias).entre(LUN, LUN2);
        verify(horarios).todos();
        verify(calendario).festivos();
        verifyNoMoreInteractions(dao, ausencias, horarios, calendario);
    }

    @Test void laborableEsDeLunesAViernesNoFestivoConFranjaYSinAusencia() {
        when(horarios.periodos(B)).thenReturn(martesYSabado());
        when(ausencias.deTecnico(A, MIE, MIE)).thenReturn(Set.of(MIE));
        assertTrue(historico.laborable(A, LUN));
        assertFalse(historico.laborable(A, MIE), "ausente");
        assertFalse(historico.laborable(A, VIE), "festivo");
        assertFalse(historico.laborable(A, SAB), "sábado");
        assertFalse(historico.laborable(B, LUN), "sin franja");
        assertTrue(historico.laborable(B, MAR));
        assertFalse(historico.laborable(B, SAB), "sábado con franja");
    }
}
