package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.rendimiento.RachaDias.Dia;
import com.reparaciones.servidor.rendimiento.RachaDias.Tramo;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.SortedMap;
import java.util.TreeMap;

import static com.reparaciones.servidor.rendimiento.ResultadoDia.*;
import static org.junit.jupiter.api.Assertions.*;

/** Racha de días al 100 % (spec 2026-12-29-progreso-tecnicos §4). El 2026-12-21 es lunes. */
class RachaDiasTest {

    static final LocalDate L = LocalDate.of(2026, 12, 21);

    /** Un día detrás de otro desde el lunes L. */
    static SortedMap<LocalDate, Dia> dias(ResultadoDia... rs) {
        SortedMap<LocalDate, Dia> out = new TreeMap<>();
        for (int i = 0; i < rs.length; i++) {
            Integer pct = switch (rs[i]) {
                case SUMA -> 110;
                case CORTA -> 80 + i;
                case TERMINADO -> 60;
                default -> null;
            };
            out.put(L.plusDays(i), new Dia(rs[i], pct));
        }
        return out;
    }

    @Test void sinDiasNoHayRacha() {
        var r = RachaDias.de(new TreeMap<>());
        assertEquals(List.of(), r.tramos());
        assertNull(r.actual());
        assertNull(r.mejor());
        assertEquals(0, r.diasActual());
        assertEquals(0, r.diasMejor());
    }

    @Test void cuentaLosQueSumanYLosNeutrosNiSumanNiCortan() {
        // de lunes a jueves, festivo, fin de semana y lunes
        var r = RachaDias.de(dias(SUMA, TERMINADO, SUMA, NO_VINO, FESTIVO, NO_LABORABLE, NO_LABORABLE, SUMA));
        assertEquals(new Tramo(L, L.plusDays(7), 3, null, null), r.actual());
        assertEquals(r.actual(), r.mejor());
        assertEquals(List.of(r.actual()), r.tramos());
    }

    @Test void loNeutroDeLosExtremosNoAlargaElTramo() {
        var r = RachaDias.de(dias(SIN_FOTO, SUMA, SUMA, SIN_OBJETIVO, SIN_FOTO));
        assertEquals(new Tramo(L.plusDays(1), L.plusDays(2), 2, null, null), r.actual());
    }

    @Test void elQueCortaCierraElTramoConSuDiaYSuPorcentaje() {
        var r = RachaDias.de(dias(SUMA, SUMA, NO_VINO, CORTA));
        assertNull(r.actual());
        assertEquals(0, r.diasActual());
        assertEquals(List.of(new Tramo(L, L.plusDays(1), 2, L.plusDays(3), 83)), r.tramos());
        assertEquals(2, r.diasMejor());
    }

    @Test void variosCortesSeguidosNoDejanTramosVacios() {
        var r = RachaDias.de(dias(CORTA, CORTA, SUMA, CORTA, CORTA, SUMA));
        assertEquals(List.of(new Tramo(L.plusDays(5), L.plusDays(5), 1, null, null),
                new Tramo(L.plusDays(2), L.plusDays(2), 1, L.plusDays(3), 83)), r.tramos());
    }

    @Test void laMejorEsLaMasLargaYVanDeLaMasRecienteALaMasAntigua() {
        var r = RachaDias.de(dias(SUMA, SUMA, SUMA, CORTA, SUMA, CORTA, SUMA, SUMA));
        assertEquals(List.of(2, 1, 3), r.tramos().stream().map(Tramo::dias).toList());
        assertEquals(L, r.mejor().desde());
        assertEquals(3, r.diasMejor());
        assertEquals(2, r.diasActual());
    }

    @Test void laQueEstaEnCursoPuedeSerLaMejor() {
        var r = RachaDias.de(dias(SUMA, CORTA, SUMA, SUMA));
        assertSame(r.actual(), r.mejor());
    }

    @Test void siEmpatanLaMejorEsLaMasReciente() {
        var r = RachaDias.de(dias(SUMA, SUMA, CORTA, SUMA, SUMA, CORTA));
        assertEquals(L.plusDays(3), r.mejor().desde());
    }

    /** Se marca después que ese día no vino: deja de cortar y los dos tramos pasan a ser uno. */
    @Test void unaAusenciaPuestaDespuesJuntaLaRacha() {
        SortedMap<LocalDate, Dia> d = dias(SUMA, SUMA, CORTA, SUMA);
        assertEquals(1, RachaDias.de(d).diasActual());
        d.put(L.plusDays(2), new Dia(NO_VINO, 82));
        assertEquals(new Tramo(L, L.plusDays(3), 3, null, null), RachaDias.de(d).actual());
    }
}
