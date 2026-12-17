package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Papel;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Nivel y objetivo del mes (spec 2026-12-17-carga-por-puntos §7 y §8). 2026-12-14 es lunes. */
class NivelesTest {

    static final LocalDate LUN = LocalDate.of(2026, 12, 14), VIE = LocalDate.of(2026, 12, 18);
    static final Jornadas.Horarios TALLER = (tec, dia) -> Horario.TALLER;
    static final Niveles.Parametros P = Niveles.Parametros.porDefecto();

    static Evento e(int tec, LocalDateTime cuando, double puntos, boolean extra) {
        return new Evento(tec, "350000000000001", cuando, Tarea.BATERIA, null, "bati13", 'R', null, null, null, extra, puntos);
    }

    static Niveles.Ritmo r(double porJornada, double jornadas) {
        return new Niveles.Ritmo(porJornada * jornadas, jornadas, 0, 0);
    }

    static Niveles.Nivel de(List<Niveles.Nivel> l, int id) {
        return l.stream().filter(n -> n.idTec() == id).findFirst().orElseThrow();
    }

    @Test void laVentanaEsDeSeisMesesSinPasarDelSuelo() {
        assertEquals(LocalDate.of(2026, 7, 6), Niveles.desde(YearMonth.of(2026, 12)));
        assertEquals(LocalDate.of(2026, 11, 30), Niveles.hasta(YearMonth.of(2026, 12)));
        assertEquals(LocalDate.of(2026, 9, 1), Niveles.desde(YearMonth.of(2027, 3)));
    }

    @Test void ritmoSoloCuentaElHorarioLaboralYApartaLasHorasExtra() {
        var ev = List.of(e(1, LUN.atTime(10, 0), 1.0, false), e(1, LUN.atTime(19, 0), 1.5, true),
                e(1, VIE.atTime(10, 0), 3.0, false), e(1, VIE.plusDays(7).atTime(10, 0), 9.0, false));
        var m = Niveles.ritmo(ev, TALLER, Set.of(), LUN, VIE);
        var r = m.get(1);
        assertEquals(4.0, r.puntos(), 1e-9);
        assertEquals(1.125 + 0.75, r.jornadas(), 1e-9);
        assertEquals(1.5, r.puntosExtra(), 1e-9);
        assertEquals(1.0, r.horasExtra(), 1e-9);       // de las 18:00 a las 19:00
        assertEquals(4.0 / 1.875, r.porJornada(), 1e-9);
    }

    @Test void objetivoConLaMediaDelRestoYElMejor() {
        // el ejemplo del spec: media del resto 17,6 y mejor 20,2
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 50), 2, r(15.0, 45), 3, r(20.2, 60));
        Map<Integer, Papel> pap = Map.of(1, Papel.REPARACION, 2, Papel.REPARACION, 3, Papel.REPARACION);
        var l = Niveles.calcular(rit, pap, P);
        var t1 = de(l, 1);
        assertEquals(15.4, t1.nivel(), 1e-9);
        assertEquals(17.6, t1.mediaGrupo(), 1e-9);
        assertEquals(20.2, t1.mejorGrupo(), 1e-9);
        assertEquals(15.4 + 0.10 * 2.2 + 0.20 * 4.8, t1.objetivo(), 1e-9);   // 16,58
        assertEquals(20.2, de(l, 3).objetivo(), 1e-9);                       // el mejor mantiene su nivel
    }

    @Test void conMenosDeVeinteJornadasUsaLaMedianaYNoTieneObjetivo() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 50), 2, r(15.0, 45), 3, r(20.2, 60), 4, r(14.0, 12));
        Map<Integer, Papel> pap = Map.of(1, Papel.REPARACION, 2, Papel.REPARACION, 3, Papel.REPARACION, 4, Papel.REPARACION);
        var t4 = de(Niveles.calcular(rit, pap, P), 4);
        assertTrue(t4.usaMediana());
        assertEquals(15.4, t4.nivel(), 1e-9);
        assertNull(t4.objetivo());
        assertEquals(12, t4.jornadas(), 1e-9);
    }

    @Test void conPocasJornadasNoPuedeSerElMejorPeroSiCuentaEnLaMedia() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 50), 2, r(25.0, 38));
        Map<Integer, Papel> pap = Map.of(1, Papel.REPARACION, 2, Papel.REPARACION);
        var t1 = de(Niveles.calcular(rit, pap, P), 1);
        assertNull(t1.mejorGrupo());
        assertEquals(15.0 + 0.10 * 10.0, t1.objetivo(), 1e-9);
    }

    @Test void posventaTieneSuNivelPeroNiObjetivoNiEntraEnElGrupo() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 50), 2, r(17.0, 50), 5, r(30.0, 50));
        Map<Integer, Papel> pap = Map.of(1, Papel.REPARACION, 2, Papel.REPARACION, 5, Papel.POSVENTA);
        var l = Niveles.calcular(rit, pap, P);
        assertEquals(30.0, de(l, 5).nivel(), 1e-9);
        assertNull(de(l, 5).objetivo());
        assertEquals(17.0, de(l, 1).mediaGrupo(), 1e-9);
    }

    @Test void noCuentaVaConLaMedianaYCristalEsOtroGrupo() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 50), 2, r(17.0, 50), 3, r(12.0, 50), 6, r(40.0, 50));
        Map<Integer, Papel> pap = Map.of(1, Papel.REPARACION, 2, Papel.REPARACION, 3, Papel.CRISTAL, 6, Papel.NO_CUENTA);
        var l = Niveles.calcular(rit, pap, P);
        assertTrue(de(l, 6).usaMediana());
        assertEquals(15.0, de(l, 6).nivel(), 1e-9);     // mediana de 15, 17 y 12
        assertNull(de(l, 3).mediaGrupo());              // solo en su grupo
        assertEquals(12.0, de(l, 3).objetivo(), 1e-9);
    }

    @Test void sinNadieConNivelLaMedianaEsCero() {
        var t = de(Niveles.calcular(Map.of(), Map.of(1, Papel.REPARACION), P), 1);
        assertTrue(t.usaMediana());
        assertEquals(0, t.nivel(), 1e-9);
    }

    @Test void losPesosSeCambian() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 50), 2, r(15.0, 45), 3, r(20.2, 60));
        Map<Integer, Papel> pap = Map.of(1, Papel.REPARACION, 2, Papel.REPARACION, 3, Papel.REPARACION);
        var t1 = de(Niveles.calcular(rit, pap, new Niveles.Parametros(0, 50, 40, 20)), 1);
        assertEquals(15.4 + 0.5 * 4.8, t1.objetivo(), 1e-9);
    }
}
