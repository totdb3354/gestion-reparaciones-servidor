package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Racha y mejor semana (spec 2026-12-23-objetivo-por-racha §2). 2026-11-02 es lunes. */
class RachasTest {

    static final LocalDate L = LocalDate.of(2026, 11, 2);
    static final Jornadas.Horarios TALLER = (tec, dia) -> Horario.TALLER;

    static Rachas.Dia d(LocalDate dia, double puntos, double jornadas) { return new Rachas.Dia(dia, puntos, jornadas); }

    /** n días de lunes a viernes seguidos desde el lunes L, cada uno con su media y una jornada. */
    static List<Rachas.Dia> laborables(double... medias) {
        List<Rachas.Dia> out = new ArrayList<>();
        LocalDate x = L;
        for (double m : medias) {
            while (x.getDayOfWeek().getValue() > 5) x = x.plusDays(1);
            out.add(d(x, m, 1.0));
            x = x.plusDays(1);
        }
        return out;
    }

    static Evento e(int tec, LocalDateTime cuando, double puntos, boolean extra) {
        return new Evento(tec, "350000000000001", cuando, Tarea.BATERIA, null, "bati13", 'R', null, null, null, extra, puntos);
    }

    @Test void losDiasSonLosQueTienenJornadaConSusPuntosEnHorario() {
        var ev = List.of(e(1, L.atTime(10, 0), 2.0, false), e(1, L.atTime(19, 0), 5.0, true),
                e(1, L.plusDays(2).atTime(11, 0), 3.0, false), e(1, L.plusDays(3).atTime(11, 0), 4.0, false));
        DiasAusente aus = DiasAusente.de(Map.of(1, Set.of(L.plusDays(3))));
        var dias = Rachas.dias(ev, TALLER, L, L.plusDays(6), aus).get(1);
        assertEquals(2, dias.size());                                   // el jueves no viene: fuera
        assertEquals(d(L, 2.0, Horario.TALLER.horasDe(L.getDayOfWeek()) / 8), dias.get(0));   // la hora extra no suma
        assertEquals(L.plusDays(2), dias.get(1).dia());
    }

    @Test void laRachaEsLaMejorMediaDeNJornadasSeguidas() {
        var dias = laborables(10, 10, 20, 20, 20, 10);
        var r = Rachas.racha(dias, 3).orElseThrow();
        assertEquals(20.0, r.media(), 1e-9);
        assertEquals(L.plusDays(2), r.desde());
        assertEquals(L.plusDays(4), r.hasta());
        assertEquals(3, r.dias());
    }

    @Test void losDiasSinJornadaNoCortanLaRacha() {
        // viernes y lunes siguiente son seguidos en la serie: el fin de semana no está
        var dias = List.of(d(L.plusDays(4), 20, 1), d(L.plusDays(7), 20, 1), d(L.plusDays(8), 20, 1), d(L.plusDays(9), 5, 1));
        var r = Rachas.racha(dias, 3).orElseThrow();
        assertEquals(20.0, r.media(), 1e-9);
        assertEquals(L.plusDays(4), r.desde());
        assertEquals(L.plusDays(8), r.hasta());
    }

    @Test void conDiasDeSeisHorasElTramoTieneMasDias() {
        var dias = new ArrayList<Rachas.Dia>();
        for (int i = 0; i < 4; i++) dias.add(d(L.plusDays(i), 15.0 * 0.75, 0.75));     // 4 días = 3 jornadas
        var r = Rachas.racha(dias, 3).orElseThrow();
        assertEquals(4, r.dias());
        assertEquals(15.0, r.media(), 1e-9);
    }

    @Test void enEmpateGanaLaMasReciente() {
        var r = Rachas.racha(laborables(12, 12, 9, 12, 12), 2).orElseThrow();
        assertEquals(L.plusDays(3), r.desde());
    }

    @Test void sinNJornadasNoHayRacha() {
        assertTrue(Rachas.racha(laborables(20, 20), 3).isEmpty());
        assertTrue(Rachas.racha(List.of(), 3).isEmpty());
    }

    @Test void laMejorSemanaNecesitaCuatroDiasConJornada() {
        var dias = new ArrayList<>(laborables(10, 10, 10, 10, 10));              // semana del 02/11: media 10
        dias.add(d(L.plusDays(7), 30, 1));                                        // semana del 09/11: 3 días
        dias.add(d(L.plusDays(8), 30, 1));
        dias.add(d(L.plusDays(9), 30, 1));
        var s = Rachas.mejorSemana(dias).orElseThrow();
        assertEquals(10.0, s.media(), 1e-9);
        assertEquals(L, s.desde());
        assertEquals(5, s.dias());
        dias.add(d(L.plusDays(10), 30, 1));                                       // con el cuarto día ya vale
        assertEquals(L.plusDays(7), Rachas.mejorSemana(dias).orElseThrow().desde());
    }

    @Test void laSemanaCuentaDiasNoJornadas() {
        var dias = new ArrayList<Rachas.Dia>();
        for (int i = 0; i < 5; i++) dias.add(d(L.plusDays(i), 12 * 0.75, 0.75));   // semana entera de 6 h: 3,75 jornadas
        assertEquals(12.0, Rachas.mejorSemana(dias).orElseThrow().media(), 1e-9);
    }

    @Test void sinSemanaValidaNoHayMejorSemana() {
        assertTrue(Rachas.mejorSemana(laborables(20, 20, 20)).isEmpty());
    }
}
