package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Igualación de glass, marco y láser (spec 2026-12-17-carga-por-puntos §10.3). */
class IgualacionGlassTest {

    static final Jornadas.Horarios TALLER = (tec, dia) -> Horario.TALLER;
    static final LocalDate INI = LocalDate.of(2026, 9, 7);   // lunes, sin festivos en la prueba

    static Evento ev(int tec, LocalDate d, Tarea t, char clase, double puntos) {
        return new Evento(tec, "35000000000000" + tec, d.atTime(11, 0), t, null, null, clase, null, "R" + tec + d, null, false, puntos);
    }

    /** Los primeros n días de lunes a viernes desde INI. */
    static List<LocalDate> laborables(int n) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d = INI; out.size() < n; d = d.plusDays(1))
            if (d.getDayOfWeek().getValue() <= 5) out.add(d);
        return out;
    }

    static double jornadas(List<LocalDate> dias) {
        return dias.stream().mapToDouble(d -> Horario.TALLER.horasDe(d.getDayOfWeek()) / 8).sum();
    }

    @Test void midelLosDiasDeReparacionYLosDeGlassYDejaFueraLosMixtos() {
        List<LocalDate> dias = laborables(30);
        List<Evento> e = new ArrayList<>();
        for (LocalDate d : dias) {
            e.add(ev(1, d, Tarea.BATERIA, 'R', 10));                                // día de reparación
            e.add(ev(2, d, Tarea.GLASS, 'G', 9));                                   // día de glass: glass + abrir de la G
            e.add(ev(2, d, Tarea.ABRIR, 'G', 0.5));
            e.add(ev(3, d, Tarea.BATERIA, 'R', 5));                                 // mixto (50 %): no entra
            e.add(ev(3, d, Tarea.GLASS, 'G', 5));
        }
        var m = IgualacionGlass.medir(e, TALLER, Set.of(1, 2, 3), DiasAusente.NINGUNO, INI, dias.get(29));
        assertEquals(30, m.diasR());
        assertEquals(30, m.diasG());
        assertEquals(300 / jornadas(dias), m.r(), 1e-9);
        assertEquals(285 / jornadas(dias), m.g(), 1e-9);
        assertEquals(300.0 / 285, m.factor(), 1e-9);
    }

    @Test void conMenosDeTreintaDiasDeAlgunoNoHayFactor() {
        List<LocalDate> dias = laborables(30);
        List<Evento> e = new ArrayList<>();
        for (LocalDate d : dias) e.add(ev(1, d, Tarea.BATERIA, 'R', 10));
        for (LocalDate d : dias.subList(0, 29)) e.add(ev(2, d, Tarea.GLASS, 'G', 9));
        var m = IgualacionGlass.medir(e, TALLER, Set.of(1, 2), DiasAusente.NINGUNO, INI, dias.get(29));
        assertEquals(29, m.diasG());
        assertNull(m.factor());
    }

    @Test void elApoyoLasHorasExtraYLosDiasQueNoVieneNoEntran() {
        List<LocalDate> dias = laborables(30);
        List<Evento> e = new ArrayList<>();
        for (LocalDate d : dias) {
            e.add(ev(1, d, Tarea.BATERIA, 'R', 10));
            e.add(ev(4, d, Tarea.BATERIA, 'R', 40));                               // apoyo: fuera del equipo
        }
        e.add(ev(1, dias.get(0), Tarea.BATERIA, 'R', 99).conExtra(true));         // hora extra
        var m = IgualacionGlass.medir(e, TALLER, Set.of(1), DiasAusente.de(Map.of(1, Set.of(dias.get(1)))), INI, dias.get(29));
        assertEquals(29, m.diasR());
        assertEquals(290 / (jornadas(dias) - jornadas(List.of(dias.get(1)))), m.r(), 1e-9);
    }

    @Test void losValoresSalenDeLaV7PorElFactorConTresDecimales() {
        var v = IgualacionGlass.valores(16.4 / 15.1);
        assertEquals(0.679, v.get("glass"), 1e-9);
        assertEquals(0.679, v.get("marco"), 1e-9);
        assertEquals(0.272, v.get("laser"), 1e-9);
        assertEquals(Set.of("glass", "marco", "laser"), v.keySet());
    }

    @Test void elErpSoloCalculaLasTresIgualadas() {
        // calibración por tiempo apagada desde el 22/12: las que medía (batería, chasis, otro…) son solo a mano
        for (String c : List.of("glass", "marco", "laser")) assertTrue(IgualacionGlass.calculaElErp(c), c);
        for (String c : CalibracionFilas.MEDIBLES.keySet()) assertFalse(IgualacionGlass.calculaElErp(c), c);
        for (String c : List.of("abrir", "cerrar", "revision", "comb_segunda", "union_dias"))
            assertFalse(IgualacionGlass.calculaElErp(c), c);
    }
}
