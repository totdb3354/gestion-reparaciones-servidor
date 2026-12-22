package com.reparaciones.servidor.administracion;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

/** Días que no viene: tramos y textos (spec 2026-12-17-carga-por-puntos §17). */
class AusenciasTest {

    static LocalDate d(int a, int m, int dia) { return LocalDate.of(a, m, dia); }
    static final Set<LocalDate> FESTIVOS = Set.of(d(2026, 12, 25), d(2027, 1, 1));
    static final Predicate<LocalDate> TALLER = x -> x.getDayOfWeek().getValue() <= 5 && !FESTIVOS.contains(x);

    @Test void lasNavidadesSonUnSoloTramoDeNueveDias() {
        var dias = List.of(d(2026, 12, 22), d(2026, 12, 23), d(2026, 12, 24), d(2026, 12, 28), d(2026, 12, 29),
                d(2026, 12, 30), d(2026, 12, 31), d(2027, 1, 4), d(2027, 1, 5));
        var t = Ausencias.tramos(dias, TALLER);
        assertEquals(List.of(new Ausencias.Tramo(d(2026, 12, 22), d(2027, 1, 5), 9)), t);
        assertEquals("del 22/12 al 05/01 (9 días)", Ausencias.texto(t));
    }

    @Test void unDiaLaborableSinMarcarCortaElTramo() {
        var t = Ausencias.tramos(List.of(d(2026, 12, 15), d(2026, 12, 10), d(2026, 12, 11)), TALLER);
        assertEquals(2, t.size());
        assertEquals("del 10/12 al 11/12 (2 días), el 15/12", Ausencias.texto(t));
    }

    @Test void conSuHorarioDeLunesAJuevesElJuevesYElLunesVanJuntos() {
        Predicate<LocalDate> lunAJue = x -> x.getDayOfWeek().getValue() <= 4;
        var t = Ausencias.tramos(List.of(d(2026, 12, 17), d(2026, 12, 21)), lunAJue);
        assertEquals(List.of(new Ausencias.Tramo(d(2026, 12, 17), d(2026, 12, 21), 2)), t);
    }

    @Test void elProximoEsElDeHoyOElSiguiente() {
        var t = Ausencias.tramos(List.of(d(2026, 12, 10), d(2026, 12, 22), d(2026, 12, 23)), TALLER);
        assertEquals(d(2026, 12, 22), Ausencias.proximo(t, d(2026, 12, 18)).desde());
        assertEquals(d(2026, 12, 22), Ausencias.proximo(t, d(2026, 12, 23)).desde());
        assertNull(Ausencias.proximo(t, d(2026, 12, 24)));
    }
}
