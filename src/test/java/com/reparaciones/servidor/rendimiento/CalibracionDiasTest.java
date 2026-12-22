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
}
