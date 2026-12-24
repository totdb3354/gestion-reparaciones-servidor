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

    /** Cada técnico con días de una jornada a su media, de lunes a viernes desde el 06/07/2026: racha = semana = nivel. */
    static Map<Integer, List<Rachas.Dia>> dias(Map<Integer, Niveles.Ritmo> rit) {
        Map<Integer, List<Rachas.Dia>> out = new HashMap<>();
        rit.forEach((id, r) -> {
            List<Rachas.Dia> l = new ArrayList<>();
            LocalDate x = LocalDate.of(2026, 7, 6);
            for (int i = 0; i < (int) Math.round(r.jornadas()); i++) {
                while (x.getDayOfWeek().getValue() > 5) x = x.plusDays(1);
                l.add(new Rachas.Dia(x, r.porJornada() == null ? 0 : r.porJornada(), 1.0));
                x = x.plusDays(1);
            }
            out.put(id, l);
        });
        return out;
    }

    /** Serie con una racha r y, si semana != null, una semana de 5 días a esa media al final. */
    static List<Rachas.Dia> serie(double r, Double semana, int jornadas) {
        List<Rachas.Dia> l = new ArrayList<>();
        LocalDate x = LocalDate.of(2026, 7, 6);
        for (int i = 0; i < jornadas; i++) {
            while (x.getDayOfWeek().getValue() > 5) x = x.plusDays(1);
            l.add(new Rachas.Dia(x, r, 1.0));
            x = x.plusDays(1);
        }
        if (semana != null) {
            x = x.with(java.time.DayOfWeek.MONDAY).plusWeeks(1);
            for (int i = 0; i < 5; i++) l.add(new Rachas.Dia(x.plusDays(i), semana, 1.0));
        }
        return l;
    }

    @Test void laVentanaDelNivelEsDeUnAnoYLaDeLaTablaDeSeisMesesSinPasarDelSuelo() {
        assertEquals(LocalDate.of(2026, 7, 6), Niveles.desde(YearMonth.of(2026, 12)));
        assertEquals(LocalDate.of(2026, 11, 30), Niveles.hasta(YearMonth.of(2026, 12)));
        assertEquals(LocalDate.of(2026, 7, 6), Niveles.desde(YearMonth.of(2027, 3)));
        assertEquals(LocalDate.of(2026, 9, 1), Niveles.desdeTabla(YearMonth.of(2027, 3)));
        assertEquals(LocalDate.of(2026, 9, 1), Niveles.desde(YearMonth.of(2027, 9)));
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

    @Test void objetivoConLaMediaDeRachasYLaReferenciaDelMejor() {
        Map<Integer, List<Rachas.Dia>> d = Map.of(1, serie(21, 24.0, 80), 2, serie(18, null, 80), 3, serie(16, null, 80),
                4, serie(14, null, 80));
        Map<Integer, Niveles.Ritmo> rit = new HashMap<>();
        d.forEach((id, l) -> rit.put(id, new Niveles.Ritmo(l.stream().mapToDouble(Rachas.Dia::puntos).sum(), l.size(), 0, 0)));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER, 4, Papel.TALLER);
        var l = Niveles.calcular(rit, d, pap, P);
        var mejor = de(l, 1);
        // racha del mejor: sus 20 últimas jornadas mezclan 15 días a 21 y la semana a 24 → (15×21 + 5×24) ÷ 20 = 21,75
        assertEquals(21.75, mejor.racha().media(), 1e-9);
        assertEquals(24.0, mejor.semana().media(), 1e-9);
        double media = (21.75 + 18 + 16 + 14) / 4;
        double ref = (24.0 + 21.75) / 2;
        assertEquals(media, mejor.mediaGrupo(), 1e-9);
        assertEquals(21.75, mejor.mejorGrupo(), 1e-9);
        assertEquals(ref, mejor.referencia(), 1e-9);
        assertEquals(1, mejor.idMejor());
        assertEquals(21.75 + 0.25 * (ref - 21.75), mejor.objetivo(), 1e-9);      // el mejor también sube
        var t3 = de(l, 3);
        assertEquals(16 + 0.10 * (media - 16) + 0.25 * (ref - 16), t3.objetivo(), 1e-9);
        var t2 = de(l, 2);
        assertEquals(18 + 0.25 * (ref - 18), t2.objetivo(), 1e-9);       // la media (17,44) está por debajo de su racha: no suma
        var t4 = de(l, 4);
        assertEquals(mejor.mediaGrupo(), t4.mediaGrupo(), 1e-9);          // un solo número para todo el taller
        assertEquals(mejor.referencia(), t4.referencia(), 1e-9);
        assertEquals(1, t4.idMejor());
    }

    @Test void conRachasIgualesElMejorEsElDeMasJornadasYLuegoElDeMenorId() {
        // 2 y 3 con la misma racha; el 3 con más jornadas en el año: es el mejor
        Map<Integer, List<Rachas.Dia>> d = Map.of(1, serie(15, null, 80), 2, serie(20, null, 80), 3, serie(20, null, 80));
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15, 80), 2, r(20, 80), 3, r(20, 90));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER);
        assertEquals(3, de(Niveles.calcular(rit, d, pap, P), 1).idMejor());
        // mismas rachas y mismas jornadas: el de menor id
        Map<Integer, Niveles.Ritmo> igual = Map.of(1, r(15, 80), 2, r(20, 80), 3, r(20, 80));
        assertEquals(2, de(Niveles.calcular(igual, d, pap, P), 1).idMejor());
    }

    @Test void unoDelTallerConMenosDelMinimoNoEntraEnLaMedianaSiOtroLlega() {
        // 1 y 2 llegan a 60 jornadas (15 y 17); el 3 tiene 30 jornadas a 40: la mediana es 16, no 17
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 70), 2, r(17.0, 70), 3, r(40.0, 30));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER, 4, Papel.TALLER);
        var t4 = de(Niveles.calcular(rit, dias(rit), pap, P), 4);
        assertTrue(t4.usaMediana());
        assertEquals(16.0, t4.nivel(), 1e-9);
    }

    @Test void quienHaceMasSiempreTieneMasObjetivo() {
        for (var p : List.of(P, new Niveles.Parametros(0, 99, 60, 20), new Niveles.Parametros(49, 50, 60, 20))) {
            Map<Integer, List<Rachas.Dia>> d = new HashMap<>();
            Map<Integer, Niveles.Ritmo> rit = new HashMap<>();
            Map<Integer, Papel> pap = new HashMap<>();
            double[] rachas = {9, 12.5, 14, 15.5, 17, 20};
            for (int i = 0; i < rachas.length; i++) {
                d.put(i + 1, serie(rachas[i], i == rachas.length - 1 ? 26.0 : null, 80));
                rit.put(i + 1, new Niveles.Ritmo(rachas[i] * 80, 80, 0, 0));
                pap.put(i + 1, Papel.TALLER);
            }
            var l = Niveles.calcular(rit, d, pap, p);
            for (int i = 1; i < rachas.length; i++)
                assertTrue(de(l, i + 1).objetivo() > de(l, i).objetivo(), p + ": " + i);
        }
    }

    @Test void sinSemanaValidaLaReferenciaEsLaRachaDelMejor() {
        // trabaja lunes, martes y miércoles: ninguna semana llega a 4 días, así que no hay mejor semana
        List<Rachas.Dia> l = new ArrayList<>();
        LocalDate lunes = LocalDate.of(2026, 7, 6);
        for (int s = 0; s < 30; s++)
            for (int i = 0; i < 3; i++) l.add(new Rachas.Dia(lunes.plusWeeks(s).plusDays(i), 20, 1.0));
        var n = de(Niveles.calcular(Map.of(1, r(20, 90)), Map.of(1, l), Map.of(1, Papel.TALLER), P), 1);
        assertNull(n.semana());
        assertEquals(20.0, n.referencia(), 1e-9);
        assertEquals(20.0, n.objetivo(), 1e-9);
    }

    @Test void siLaMejorSemanaDelMejorQuedaPorDebajoDeSuRachaLaReferenciaEsSuRacha() {
        // Racha de 20 jornadas de jueves a miércoles: los dos días fuertes del principio y los tres del final caen en semanas
        // que completan días flojos, así que ninguna semana válida (4 días o más) llega a la racha.
        //   semana 1: 2, 2, 2, 40, 40 → 17,2 · semanas 2-4: 20 · semana 5: 40, 40, 40, 2, 2 → 24,8
        //   racha (jue de la 1 a mié de la 5) = (5 × 40 + 15 × 20) ÷ 20 = 25 (la única ventana con los cinco días a 40)
        // (24,8 + 25) ÷ 2 = 24,9 < 25: la referencia no baja de la racha.
        double[] medias = {2, 2, 2, 40, 40, 20, 20, 20, 20, 20, 20, 20, 20, 20, 20, 20, 20, 20, 20, 20, 40, 40, 40, 2, 2};
        List<Rachas.Dia> l = new ArrayList<>();
        LocalDate x = LocalDate.of(2026, 7, 6);
        for (double m : medias) {
            while (x.getDayOfWeek().getValue() > 5) x = x.plusDays(1);
            l.add(new Rachas.Dia(x, m, 1.0));
            x = x.plusDays(1);
        }
        var n = de(Niveles.calcular(Map.of(1, r(20, 90)), Map.of(1, l), Map.of(1, Papel.TALLER), P), 1);
        assertEquals(25.0, n.racha().media(), 1e-9);
        assertEquals(24.8, n.semana().media(), 1e-9);            // la mejor semana válida, por debajo de su racha
        assertEquals(1, n.idMejor());
        assertEquals(25.0, n.referencia(), 1e-9);                 // max((24,8 + 25) ÷ 2, 25)
        assertEquals(25.0, n.objetivo(), 1e-9);                   // ni la media ni la referencia pasan de su racha
    }

    @Test void unaSemanaCortadaPorElPrincipioDelAnoSoloCuentaSusDiasDentroYNoVale() {
        // el año del nivel de septiembre de 2028 empieza el miércoles 01/09/2027: de la semana del 30/08 solo entran
        // miércoles, jueves y viernes (3 días), aunque el lunes y el martes también trabajó, y muy fuerte
        YearMonth mes = YearMonth.of(2028, 9);
        LocalDate desde = Niveles.desde(mes), lunes = desde.with(java.time.DayOfWeek.MONDAY);
        assertEquals(java.time.DayOfWeek.WEDNESDAY, desde.getDayOfWeek());
        List<Evento> ev = new ArrayList<>();
        for (int i = 0; i < 5; i++) ev.add(e(1, lunes.plusDays(i).atTime(10, 0), 30.0, false));        // semana cortada
        for (int i = 0; i < 5; i++) ev.add(e(1, lunes.plusWeeks(1).plusDays(i).atTime(10, 0), 10.0, false));
        var dias = Rachas.dias(ev, TALLER, desde, Niveles.hasta(mes), DiasAusente.NINGUNO).get(1);
        assertEquals(8, dias.size());
        assertEquals(desde, dias.get(0).dia());                   // el lunes y el martes, fuera
        var s = Rachas.mejorSemana(dias).orElseThrow();
        assertEquals(lunes.plusWeeks(1), s.desde());              // la cortada (3 días) no cuenta: gana la floja entera
        assertEquals(5, s.dias());
        // con el año empezando el lunes, la misma semana sí cuenta y gana
        var entera = Rachas.dias(ev, TALLER, lunes, Niveles.hasta(mes), DiasAusente.NINGUNO).get(1);
        assertEquals(lunes, Rachas.mejorSemana(entera).orElseThrow().desde());
    }

    @Test void conMenosDeSesentaJornadasTieneObjetivoPeroNoMueveElEquipo() {
        Map<Integer, List<Rachas.Dia>> d = Map.of(1, serie(15, 18.0, 80), 2, serie(23, 30.0, 30));
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, new Niveles.Ritmo(15 * 80 + 18 * 5, 85, 0, 0),
                2, new Niveles.Ritmo(23 * 30 + 30 * 5, 35, 0, 0));
        var l = Niveles.calcular(rit, d, Map.of(1, Papel.TALLER, 2, Papel.TALLER), P);
        var nuevo = de(l, 2);
        assertEquals(1, nuevo.idMejor());                       // el nuevo no es el mejor aunque tenga más racha
        assertNotNull(nuevo.objetivo());
        assertEquals(nuevo.racha().media(), nuevo.objetivo(), 1e-9);   // por encima de la referencia: se queda en su racha
        assertEquals(de(l, 1).racha().media(), de(l, 1).mediaGrupo(), 1e-9);   // la media solo con el que cuenta
    }

    @Test void sinRachaNoHayObjetivoYElApoyoNada() {
        Map<Integer, List<Rachas.Dia>> d = Map.of(1, serie(15, null, 80), 2, serie(14, null, 12), 3, serie(16, null, 80));
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15, 80), 2, r(14, 12), 3, r(16, 80));
        var l = Niveles.calcular(rit, d, Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.APOYO), P);
        assertNull(de(l, 2).racha());
        assertNull(de(l, 2).objetivo());
        assertEquals(14.0, de(l, 2).nivel(), 1e-9);              // con nivel propio
        assertNull(de(l, 3).objetivo());
        assertNull(de(l, 3).racha());
        assertTrue(de(l, 3).usaMediana());
    }

    @Test void sinNadieEnElEquipoElObjetivoEsLaRacha() {
        var n = de(Niveles.calcular(Map.of(1, r(15, 30)), Map.of(1, serie(15, 20.0, 30)), Map.of(1, Papel.TALLER), P), 1);
        assertNull(n.mediaGrupo());
        assertNull(n.referencia());
        assertNull(n.idMejor());
        assertNull(n.mejorGrupo());
        assertEquals(n.racha().media(), n.objetivo(), 1e-9);
    }

    @Test void losParametrosDePartidaSon10_25_60_20() {
        assertEquals(new Niveles.Parametros(10, 25, 60, 20), Niveles.Parametros.porDefecto());
    }

    @Test void conCincoJornadasTieneSuNivelPropioYNoLaMediana() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 70), 2, r(15.0, 65), 3, r(20.2, 80), 4, r(14.0, 5));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER, 4, Papel.TALLER);
        var t4 = de(Niveles.calcular(rit, dias(rit), pap, P), 4);
        assertFalse(t4.usaMediana());
        assertEquals(14.0, t4.nivel(), 1e-9);
        assertNull(t4.objetivo());                      // menos de 20 jornadas: sin objetivo
        assertEquals(5, t4.jornadas(), 1e-9);
    }

    @Test void sinNingunaJornadaUsaLaMediana() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 70), 2, r(15.0, 65), 3, r(20.2, 80));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER, 4, Papel.TALLER);
        var t4 = de(Niveles.calcular(rit, dias(rit), pap, P), 4);
        assertTrue(t4.usaMediana());
        assertEquals(15.4, t4.nivel(), 1e-9);
        assertNull(t4.objetivo());
        assertEquals(0, t4.jornadas(), 1e-9);
    }

    @Test void apoyoConCienJornadasNoEntraEnLaMediana() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 70), 2, r(17.0, 70), 7, r(40.0, 100), 8, r(0.0, 0));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 7, Papel.APOYO, 8, Papel.TALLER);
        var l = Niveles.calcular(rit, dias(rit), pap, P);
        assertTrue(de(l, 7).usaMediana());              // el apoyo no tiene nivel propio
        assertEquals(16.0, de(l, 7).nivel(), 1e-9);
        assertEquals(16.0, de(l, 8).nivel(), 1e-9);     // mediana de 15 y 17, sin el 40 del apoyo
    }

    @Test void siNadieLlegaAlMinimoDelEquipoLaMedianaEsLaDelTallerConNivelPropio() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 30), 2, r(17.0, 10), 3, r(12.0, 20), 7, r(40.0, 100));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER, 7, Papel.APOYO,
                8, Papel.TALLER);
        var l = Niveles.calcular(rit, dias(rit), pap, P);          // el apoyo (100) tiene 60 o más, pero no cuenta en la mediana
        assertEquals(15.0, de(l, 8).nivel(), 1e-9);     // mediana de 15, 17 y 12
        assertTrue(de(l, 8).usaMediana());
    }

    @Test void elApoyoNoTieneNivelNiObjetivoYUsaLaMediana() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 70), 2, r(17.0, 70), 3, r(30.0, 70));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.APOYO);
        var l = Niveles.calcular(rit, dias(rit), pap, P);
        var apoyo = de(l, 3);
        assertTrue(apoyo.usaMediana());
        assertEquals(16.0, apoyo.nivel(), 1e-9);              // mediana de 15 y 17: el apoyo no entra
        assertNull(apoyo.objetivo());
        assertNull(apoyo.mediaGrupo());
        assertNull(apoyo.mejorGrupo());
        assertEquals(70, apoyo.jornadas(), 1e-9);
        assertEquals(17.0, de(l, 1).mejorGrupo(), 1e-9);     // el apoyo (30) no es el mejor
        assertEquals(16.0, de(l, 1).mediaGrupo(), 1e-9);     // ni entra en la media de rachas (15 y 17)
    }

    @Test void laMedianaDelTallerNoCuentaElApoyo() {
        var propios = List.of(new Niveles.Propio(Papel.TALLER, 15, 70), new Niveles.Propio(Papel.TALLER, 17, 70),
                new Niveles.Propio(Papel.APOYO, 30, 70));
        assertEquals(16.0, Niveles.medianaTaller(propios, 60), 1e-9);
    }

    @Test void conJornadasPeroSinPuntosUsaLaMedianaYNoUnNivelCero() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.0, 70), 2, r(0.0, 25));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER);
        var t2 = de(Niveles.calcular(rit, dias(rit), pap, P), 2);
        assertTrue(t2.usaMediana());
        assertEquals(15.0, t2.nivel(), 1e-9);
    }

    @Test void sinNadieConNivelLaMedianaEsCero() {
        var t = de(Niveles.calcular(Map.of(), Map.of(), Map.of(1, Papel.TALLER), P), 1);
        assertTrue(t.usaMediana());
        assertEquals(0, t.nivel(), 1e-9);
    }

    @Test void losPesosSeCambian() {
        Map<Integer, Niveles.Ritmo> rit = Map.of(1, r(15.4, 70), 2, r(15.0, 65), 3, r(20.2, 80));
        Map<Integer, Papel> pap = Map.of(1, Papel.TALLER, 2, Papel.TALLER, 3, Papel.TALLER);
        var t1 = de(Niveles.calcular(rit, dias(rit), pap, new Niveles.Parametros(0, 50, 60, 20)), 1);
        assertEquals(15.4 + 0.5 * 4.8, t1.objetivo(), 1e-9);
    }
}
