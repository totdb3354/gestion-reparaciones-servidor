package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Tarea;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Calibración por días mezclados (spec 2026-12-22-calibracion-dias-mezclados §3-§4). Datos inventados. */
class CalibracionDiasTest {

    static final LocalDate LUN = LocalDate.of(2026, 11, 16);      // lunes
    static final Jornadas.Horarios TALLER = Jornadas.desde(Map.of());
    static final int BAT = 0, CHA = 1, PANT = 2, OTRO = 8, GLASS_MARCO = 10, ABRIR = 12, CERRAR = 13;

    static Evento ev(int tec, LocalDate dia, Tarea t, char clase, double puntos, boolean extra) {
        return new Evento(tec, "350000000000001", dia.atTime(10, 0), t, null, "x", clase, null, null, null, extra, puntos);
    }

    static int[] unidades(int bateria, int chasis, int otro) {
        int[] u = new int[CalibracionDias.VARIABLES.size()];
        u[BAT] = bateria;
        u[CHA] = chasis;
        u[OTRO] = otro;
        return u;
    }

    // ── Variables y días (§3.2, §3.3) ──

    @Test void cadaTareaVaASuVariable() {
        assertArrayEquals(new String[]{"abrir", "cerrar"}, CalibracionDias.variables(Tarea.ABRIR_CERRAR));
        assertArrayEquals(new String[]{"otro"}, CalibracionDias.variables(Tarea.SIN_COMENTARIO));
        assertArrayEquals(new String[]{"pulido"}, CalibracionDias.variables(Tarea.PULIR));
        assertArrayEquals(new String[]{"glass_marco"}, CalibracionDias.variables(Tarea.MARCO));
        assertArrayEquals(new String[]{"otro_refurbish"}, CalibracionDias.variables(Tarea.OTRO_REFURBISH));
        for (Tarea t : Tarea.values())
            for (String v : CalibracionDias.variables(t)) assertTrue(CalibracionDias.VARIABLES.contains(v), t + " → " + v);
    }

    @Test void losValoresV7DeCadaVariable() {
        double[] v7 = CalibracionDias.valoresV7();
        assertEquals(1.0, v7[BAT]);
        assertEquals(3.0, v7[CHA]);
        assertEquals(0.625, v7[GLASS_MARCO]);                                        // el del glass
        assertEquals(0.0, v7[CalibracionDias.VARIABLES.indexOf("otro_refurbish")]);   // no tiene valor propio
    }

    @Test void cuentanLosDiasDelEquipoEnHorarioSinFestivosAusenciasExtraNiGlass() {
        List<Evento> e = new ArrayList<>();
        e.add(ev(1, LUN, Tarea.BATERIA, 'R', 1, false));
        e.add(ev(1, LUN, Tarea.BATERIA, 'R', 1, false));
        e.add(ev(1, LUN, Tarea.CHASIS, 'R', 3, false));
        e.add(ev(1, LUN, Tarea.ABRIR_CERRAR, 'R', 0, false));
        e.add(ev(1, LUN, Tarea.CHASIS, 'R', 3, true));                          // hora extra: no cuenta
        e.add(ev(1, LUN.plusDays(1), Tarea.BATERIA, 'R', 1, false));            // festivo
        e.add(ev(1, LUN.plusDays(2), Tarea.BATERIA, 'R', 1, false));            // no viene
        for (int i = 0; i < 3; i++) e.add(ev(1, LUN.plusDays(3), Tarea.GLASS, 'G', 0.625, false));
        e.add(ev(1, LUN.plusDays(3), Tarea.MARCO, 'G', 0.625, false));          // día de glass
        e.add(ev(1, LUN.plusDays(4), Tarea.BATERIA, 'R', 1, true));             // solo extra
        e.add(ev(1, LUN.plusDays(5), Tarea.BATERIA, 'R', 1, false));            // sábado: sin horas de horario
        e.add(ev(2, LUN, Tarea.BATERIA, 'R', 1, false));                        // no es del equipo
        e.add(ev(1, LUN.minusDays(7), Tarea.BATERIA, 'R', 1, false));           // fuera de la ventana
        e.add(ev(3, LUN.plusDays(3), Tarea.BATERIA, 'R', 1, false));            // día mixto: sí cuenta
        e.add(ev(3, LUN.plusDays(3), Tarea.GLASS, 'G', 0.625, false));
        var dias = CalibracionDias.dias(e, TALLER, Set.of(LUN.plusDays(1)), Set.of(1, 3),
                DiasAusente.de(Map.of(1, Set.of(LUN.plusDays(2)))), LUN, LUN.plusDays(6));
        assertEquals(2, dias.size());
        var lunes = dias.get(0);
        assertEquals(1, lunes.idTec());
        assertEquals(LUN, lunes.dia());
        assertEquals(540, lunes.minutos(), 1e-9);                             // lunes del taller: 9 h
        int[] u = new int[CalibracionDias.VARIABLES.size()];
        u[BAT] = 2; u[CHA] = 1; u[ABRIR] = 1; u[CERRAR] = 1;                      // abrir+cerrar cuenta en las dos
        assertArrayEquals(u, lunes.unidades());
        var mixto = dias.get(1);
        assertEquals(3, mixto.idTec());
        assertEquals(480, mixto.minutos(), 1e-9);                             // jueves: 8 h
        assertEquals(1, mixto.unidades()[BAT]);
        assertEquals(1, mixto.unidades()[GLASS_MARCO]);
    }

    @Test void elRecorteQuitaEl5PorCientoDeCadaLado() {
        List<CalibracionDias.Dia> dias = new ArrayList<>();
        for (int i = 1; i <= 40; i++) dias.add(new CalibracionDias.Dia(1, LUN.plusDays(i), 540, unidades(i, 0, 0)));
        var quedan = CalibracionDias.recortar(dias);
        assertEquals(36, quedan.size());                                    // 2 de abajo y 2 de arriba
        assertEquals(3, quedan.get(0).unidades()[BAT]);
        assertEquals(38, quedan.get(35).unidades()[BAT]);
        assertEquals(19, CalibracionDias.recortar(dias.subList(0, 19)).size());   // con menos de 20 no quita ninguno
    }

    // ── Ajuste con velocidad (§3.4) ──

    /** 7 composiciones (batería, chasis, otro) que se repiten, 3 técnicos uno tras otro. Minutos exactos: m = 20, 66 y 18
     *  divididos por la velocidad de cada técnico. */
    static final int[][] COMPOSICIONES = {{6, 5, 5}, {15, 2, 6}, {6, 3, 9}, {12, 2, 6}, {9, 0, 10}, {3, 4, 8}, {10, 1, 12}};
    static final double[] M = {20, 66, 18};

    record Datos(double[][] x, double[] y, int[] tec, double[] pesos) {}

    static Datos exactos(double[] velocidad) {
        int n = 210;
        double[][] x = new double[n][3];
        double[] y = new double[n], pesos = new double[n];
        int[] tec = new int[n];
        for (int i = 0; i < n; i++) {
            int[] c = COMPOSICIONES[(i / 3) % COMPOSICIONES.length];
            for (int p = 0; p < 3; p++) x[i][p] = c[p];
            tec[i] = i % 3;
            y[i] = (c[0] * M[0] + c[1] * M[1] + c[2] * M[2]) / velocidad[tec[i]];
            pesos[i] = 1;
        }
        return new Datos(x, y, tec, pesos);
    }

    @Test void recuperaLosMinutosYLaVelocidadDeCadaTecnico() {
        var d = exactos(new double[]{1.2, 0.8, 1.0});                   // media 1 (mismos días cada uno)
        var a = CalibracionDias.ajustar(d.x(), d.y(), d.tec(), d.pesos(), null);
        for (int p = 0; p < 3; p++) assertEquals(M[p], a.minutos()[p], M[p] * 0.01);
        assertArrayEquals(new double[]{1.2, 0.8, 1.0}, a.velocidad(), 0.01);
    }

    @Test void conVelocidad1DaLoMismoQueSinVelocidad() {
        var d = exactos(new double[]{1, 1, 1});
        var a = CalibracionDias.ajustar(d.x(), d.y(), d.tec(), d.pesos(), null);
        double[][] g = new double[3][3];
        double[] b = new double[3];
        for (int i = 0; i < d.y().length; i++)
            for (int p = 0; p < 3; p++) {
                b[p] += d.x()[i][p] * d.y()[i];
                for (int q = 0; q < 3; q++) g[p][q] += d.x()[i][p] * d.x()[i][q];
            }
        assertArrayEquals(Nnls.resolver(g, b), a.minutos(), 1e-6);
        assertArrayEquals(new double[]{1, 1, 1}, a.velocidad(), 1e-9);
    }

    @Test void unPesoDe2EsComoRepetirElDia() {
        Random azar = new Random(5);
        int n = 60;
        double[][] x = new double[n][3];
        double[] y = new double[n], pesos = new double[n];
        int[] tec = new int[n];
        for (int i = 0; i < n; i++) {
            for (int p = 0; p < 3; p++) x[i][p] = 1 + azar.nextInt(8);
            y[i] = x[i][0] * 20 + x[i][1] * 66 + x[i][2] * 18 + azar.nextGaussian() * 30;
            tec[i] = i % 3;
            pesos[i] = 1;
        }
        pesos[0] = 2;
        var conPeso = CalibracionDias.ajustar(x, y, tec, pesos, null);
        double[][] x2 = Arrays.copyOf(x, n + 1);
        x2[n] = x[0];
        double[] y2 = Arrays.copyOf(y, n + 1);
        y2[n] = y[0];
        int[] tec2 = Arrays.copyOf(tec, n + 1);
        tec2[n] = tec[0];
        double[] unos = new double[n + 1];
        Arrays.fill(unos, 1);
        assertArrayEquals(CalibracionDias.ajustar(x2, y2, tec2, unos, null).minutos(), conPeso.minutos(), 1e-9);
        // desde un resultado ya ajustado, no hace falta más que una vuelta
        assertEquals(1, CalibracionDias.ajustar(x, y, tec, pesos, conPeso).vueltas());
    }

    @Test void elCambioRelativoNoCuentaLasColumnasEnCero() {
        assertEquals(0.0, CalibracionDias.cambioRelativo(new double[]{0, 10}, new double[]{1e-12, 10}));
        assertEquals(0.1, CalibracionDias.cambioRelativo(new double[]{0, 10}, new double[]{0, 11}), 1e-12);
    }
}
