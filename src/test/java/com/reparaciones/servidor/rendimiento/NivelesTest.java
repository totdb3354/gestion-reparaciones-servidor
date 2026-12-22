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

    @Test void unDiaQueNoVieneNoEsJornadaYSusPuntosNoEntranEnElNivel() {
        var ev = List.of(e(1, LUN.atTime(10, 0), 1.0, false), e(1, VIE.atTime(10, 0), 3.0, false));
        DiasAusente aus = DiasAusente.de(Map.of(1, Set.of(VIE)));
        var r = Niveles.ritmo(ev, TALLER, Set.of(), LUN, VIE, aus).get(1);
        assertEquals(1.0, r.puntos(), 1e-9);
        assertEquals(1.125, r.jornadas(), 1e-9);        // solo el lunes (9 h)
        assertEquals(3.0, r.puntosExtra(), 1e-9);       // lo editado ese día: fuera del nivel, como lo de fuera de horario
        assertEquals(0.0, r.horasExtra(), 1e-9);        // y no suma horas extra
    }

    @Test void objetivoConLaMediaDelRestoYElMejor() {
        // el ejemplo del spec: media del resto 17,6 y mejor 20,2
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 70), 2, r(15.0, 65), 3, r(20.2, 80));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER);
        var l = Niveles.calcular(rit, pap, P);
        var t1 = de(l, 1);
        assertEquals(15.4, t1.nivel(), 1e-9);
        assertEquals(17.6, t1.mediaGrupo(), 1e-9);
        assertEquals(20.2, t1.mejorGrupo(), 1e-9);
        assertEquals(15.4 + 0.10 * 2.2 + 0.20 * 4.8, t1.objetivo(), 1e-9);   // 16,58
        assertEquals(20.2, de(l, 3).objetivo(), 1e-9);                       // el mejor mantiene su nivel
    }

    @Test void conCincoJornadasTieneSuNivelPropioYNoLaMediana() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 70), 2, r(15.0, 65), 3, r(20.2, 80), 4, r(14.0, 5));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER, 4, Papel.TALLER);
        var t4 = de(Niveles.calcular(rit, pap, P), 4);
        assertFalse(t4.usaMediana());
        assertEquals(14.0, t4.nivel(), 1e-9);
        assertNull(t4.objetivo());                      // menos de 20 jornadas: sin objetivo
        assertEquals(5, t4.jornadas(), 1e-9);
    }

    @Test void sinNingunaJornadaUsaLaMediana() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 70), 2, r(15.0, 65), 3, r(20.2, 80));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER, 4, Papel.TALLER);
        var t4 = de(Niveles.calcular(rit, pap, P), 4);
        assertTrue(t4.usaMediana());
        assertEquals(15.4, t4.nivel(), 1e-9);
        assertNull(t4.objetivo());
        assertEquals(0, t4.jornadas(), 1e-9);
    }

    @Test void conTreintaJornadasNoCuentaParaElEquipoPeroTieneObjetivo() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 70), 2, r(10.0, 30), 6, r(40.0, 50));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 6, Papel.APOYO);
        var l = Niveles.calcular(rit, pap, P);
        var t1 = de(l, 1);
        assertNull(t1.mediaGrupo());                    // el de 30 no entra en su media ni en su mejor
        assertNull(t1.mejorGrupo());
        assertEquals(15.0, t1.objetivo(), 1e-9);
        var t2 = de(l, 2);
        assertEquals(15.0, t2.mediaGrupo(), 1e-9);
        assertEquals(15.0, t2.mejorGrupo(), 1e-9);
        assertEquals(10.0 + 0.10 * 5.0 + 0.20 * 5.0, t2.objetivo(), 1e-9);
        assertEquals(15.0, de(l, 6).nivel(), 1e-9);     // la mediana tampoco lo cuenta: solo el de 70 jornadas
    }

    @Test void apoyoConCienJornadasNoEntraEnLaMediana() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 70), 2, r(17.0, 70), 7, r(40.0, 100), 8, r(0.0, 0));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 7, Papel.APOYO, 8, Papel.TALLER);
        var l = Niveles.calcular(rit, pap, P);
        assertTrue(de(l, 7).usaMediana());              // el apoyo no tiene nivel propio
        assertEquals(16.0, de(l, 7).nivel(), 1e-9);
        assertEquals(16.0, de(l, 8).nivel(), 1e-9);     // mediana de 15 y 17, sin el 40 del apoyo
    }

    @Test void siNadieLlegaAlMinimoDelEquipoLaMedianaEsLaDelTallerConNivelPropio() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 30), 2, r(17.0, 10), 3, r(12.0, 20), 7, r(40.0, 100));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER, 7, Papel.APOYO,
                8, Papel.TALLER);
        var l = Niveles.calcular(rit, pap, P);          // el apoyo (100) tiene 60 o más, pero no cuenta en la mediana
        assertEquals(15.0, de(l, 8).nivel(), 1e-9);     // mediana de 15, 17 y 12
        assertTrue(de(l, 8).usaMediana());
    }

    @Test void todoElEquipoSeComparaJunto() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 70), 2, r(15.0, 65), 3, r(20.2, 80));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER);
        var t1 = de(Niveles.calcular(rit, pap, P), 1);
        assertEquals(17.6, t1.mediaGrupo(), 1e-9);
        assertEquals(15.4 + 0.10 * 2.2 + 0.20 * 4.8, t1.objetivo(), 1e-9);   // 16,58
    }

    @Test void elApoyoNoTieneNivelNiObjetivoYUsaLaMediana() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 70), 2, r(17.0, 70), 3, r(30.0, 70));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.APOYO);
        var l = Niveles.calcular(rit, pap, P);
        var apoyo = de(l, 3);
        assertTrue(apoyo.usaMediana());
        assertEquals(16.0, apoyo.nivel(), 1e-9);              // mediana de 15 y 17: el apoyo no entra
        assertNull(apoyo.objetivo());
        assertNull(apoyo.mediaGrupo());
        assertNull(apoyo.mejorGrupo());
        assertEquals(70, apoyo.jornadas(), 1e-9);
        assertEquals(17.0, de(l, 1).mejorGrupo(), 1e-9);     // el apoyo (30) no es el mejor
        assertEquals(17.0, de(l, 1).mediaGrupo(), 1e-9);     // ni entra en la media del resto
    }

    @Test void laMedianaDelTallerNoCuentaElApoyo() {
        var propios = List.of(new Niveles.Propio(Papel.TALLER, 15, 70), new Niveles.Propio(Papel.TALLER, 17, 70),
                new Niveles.Propio(Papel.APOYO, 30, 70));
        assertEquals(16.0, Niveles.medianaTaller(propios, 60), 1e-9);
    }

    @Test void conJornadasPeroSinPuntosUsaLaMedianaYNoUnNivelCero() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 70), 2, r(0.0, 25));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER);
        var t2 = de(Niveles.calcular(rit, pap, P), 2);
        assertTrue(t2.usaMediana());
        assertEquals(15.0, t2.nivel(), 1e-9);
    }

    @Test void sinNadieConNivelLaMedianaEsCero() {
        var t = de(Niveles.calcular(Map.of(), Map.of(1, Papel.TALLER), P), 1);
        assertTrue(t.usaMediana());
        assertEquals(0, t.nivel(), 1e-9);
    }

    @Test void losPesosSeCambian() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 70), 2, r(15.0, 65), 3, r(20.2, 80));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER);
        var t1 = de(Niveles.calcular(rit, pap, new Niveles.Parametros(0, 50, 60, 20)), 1);
        assertEquals(15.4 + 0.5 * 4.8, t1.objetivo(), 1e-9);
    }
}
