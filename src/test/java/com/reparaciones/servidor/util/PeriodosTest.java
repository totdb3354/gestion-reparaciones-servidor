package com.reparaciones.servidor.util;

import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Periodos con fecha «desde» (1.11.0): el horario en una fecha y el «hasta» deducido. */
class PeriodosTest {

    private static Horario manana() {
        Map<DayOfWeek, Horario.Franja> m = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY))
            m.put(d, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30)));
        return new Horario(m, true);
    }
    private static final LocalDate SEP = LocalDate.of(2026, 9, 1);
    private static final LocalDate NOV = LocalDate.of(2026, 11, 1);

    @Test void sinPeriodosEsElTaller() {
        assertSame(Horario.TALLER, new Periodos(List.of()).en(LocalDate.of(2026, 12, 15)));
    }

    @Test void antesDelPrimeroEsElTallerYElDiaDesdeYaValeElNuevo() {
        Periodos p = new Periodos(List.of(new Periodos.Periodo(SEP, manana())));
        assertSame(Horario.TALLER, p.en(SEP.minusDays(1)));
        assertEquals(30.0, p.en(SEP).horasSemana(), 1e-9);
        assertEquals(30.0, p.en(LocalDate.of(2027, 1, 1)).horasSemana(), 1e-9);
    }

    @Test void unPeriodoComoElTallerCortaUnoPropio() {
        // desordenados a propósito: se ordenan por «desde»
        Periodos p = new Periodos(List.of(new Periodos.Periodo(NOV, Horario.TALLER), new Periodos.Periodo(SEP, manana())));
        assertTrue(p.en(NOV.minusDays(1)).propio());
        assertSame(Horario.TALLER, p.en(NOV));
        assertEquals(SEP, p.vigente(NOV.minusDays(1)).orElseThrow().desde());
        assertTrue(p.vigente(SEP.minusDays(1)).isEmpty());
    }

    @Test void elHastaEsElDiaAntesDelSiguiente() {
        Periodos p = new Periodos(List.of(new Periodos.Periodo(SEP, manana()), new Periodos.Periodo(NOV, Horario.TALLER)));
        assertEquals(LocalDate.of(2026, 10, 31), p.hasta(p.lista().get(0)));
        assertNull(p.hasta(p.lista().get(1)));
    }
}
