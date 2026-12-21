package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Jornada de 8 h y horas extra con el horario de cada técnico (spec §5.5; programa externo modelo.es_extra,
 *  horas_del_dia, estimar_horas_extra). 2026-12-14 es lunes, 2026-12-18 viernes, 2026-12-19 sábado. */
class JornadasTest {

    static final LocalDate LUN = LocalDate.of(2026, 12, 14), VIE = LocalDate.of(2026, 12, 18), SAB = LocalDate.of(2026, 12, 19);
    static final Horario MANANA = manana();
    static final Set<LocalDate> SIN_FESTIVOS = Set.of();

    static Horario manana() {
        Map<DayOfWeek, Horario.Franja> m = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY))
            m.put(d, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30)));
        return new Horario(m, true);
    }

    static Evento e(int tec, LocalDateTime cuando) {
        return new Evento(tec, "350000000000001", cuando, Tarea.BATERIA, null, "bati13", 'R', null, null, null, false, 1);
    }

    static final Jornadas.Horarios TALLER_SALVO_2 = (tec, dia) -> tec == 2 ? MANANA : Horario.TALLER;

    @Test void horaExtraConElHorarioDelTaller() {
        assertFalse(Jornadas.esExtra(LUN.atTime(18, 15), Horario.TALLER, SIN_FESTIVOS));
        assertTrue(Jornadas.esExtra(LUN.atTime(18, 16), Horario.TALLER, SIN_FESTIVOS));
        assertFalse(Jornadas.esExtra(LUN.atTime(7, 50), Horario.TALLER, SIN_FESTIVOS));    // antes de la entrada: normal
        assertTrue(Jornadas.esExtra(VIE.atTime(14, 46), Horario.TALLER, SIN_FESTIVOS));
        assertTrue(Jornadas.esExtra(SAB.atTime(10, 0), Horario.TALLER, SIN_FESTIVOS));
        assertTrue(Jornadas.esExtra(LUN.atTime(10, 0), Horario.TALLER, Set.of(LUN)));       // festivo
    }

    @Test void horaExtraConUnHorarioDeMananas() {
        assertTrue(Jornadas.esExtra(LUN.atTime(16, 0), MANANA, SIN_FESTIVOS));
        assertFalse(Jornadas.esExtra(LUN.atTime(8, 10), MANANA, SIN_FESTIVOS));
        assertFalse(Jornadas.esExtra(LUN.atTime(14, 45), MANANA, SIN_FESTIVOS));
    }

    @Test void jornadasDeOchoHorasPorDiaConCierreEnHorario() {
        var ev = Jornadas.marcar(List.of(e(1, LUN.atTime(10, 0)), e(1, VIE.atTime(10, 0)), e(2, LUN.atTime(9, 0)),
                e(1, SAB.atTime(10, 0)), e(2, VIE.atTime(16, 0))), TALLER_SALVO_2, SIN_FESTIVOS);
        var j = Jornadas.jornadas(ev, TALLER_SALVO_2);
        Map<String, Double> m = new HashMap<>();
        for (var d : j) m.put(d.idTec() + "|" + d.dia(), d.jornadas());
        assertEquals(1.125, m.get("1|" + LUN), 1e-9);
        assertEquals(0.75, m.get("1|" + VIE), 1e-9);
        assertEquals(0.75, m.get("2|" + LUN), 1e-9);
        assertFalse(m.containsKey("1|" + SAB));      // solo horas extra: no es jornada
        assertFalse(m.containsKey("2|" + VIE));      // un cierre a las 16:00 con horario de mañanas: hora extra
        assertEquals(3, j.size());
    }

    @Test void horasExtraEstimadasPorElUltimoCierre() {
        var ev = Jornadas.marcar(List.of(e(1, SAB.atTime(8, 0)), e(1, SAB.atTime(12, 0)), e(1, LUN.atTime(19, 0)),
                e(3, LUN.atTime(18, 16))), TALLER_SALVO_2, SIN_FESTIVOS);
        Map<String, Double> m = new HashMap<>();
        for (var h : Jornadas.horasExtra(ev, TALLER_SALVO_2, SIN_FESTIVOS)) m.put(h.idTec() + "|" + h.dia(), h.horas());
        assertEquals(4.0, m.get("1|" + SAB), 1e-9);          // sábado: desde su primer cierre (8:00, antes de las 8:30)
        assertEquals(1.0, m.get("1|" + LUN), 1e-9);          // lunes: desde la salida (18:00)
        assertEquals(0.27, m.get("3|" + LUN), 0.01);         // 16 minutos
        var unSoloMinuto = Jornadas.marcar(List.of(e(1, VIE.atTime(14, 46))), TALLER_SALVO_2, SIN_FESTIVOS);
        assertEquals(0.27, Jornadas.horasExtra(unSoloMinuto, TALLER_SALVO_2, SIN_FESTIVOS).get(0).horas(), 0.01);
        var sabadoTarde = Jornadas.marcar(List.of(e(1, SAB.atTime(8, 40))), TALLER_SALVO_2, SIN_FESTIVOS);
        assertEquals(0.25, Jornadas.horasExtra(sabadoTarde, TALLER_SALVO_2, SIN_FESTIVOS).get(0).horas(), 1e-9);   // mínimo
    }

    @Test void fraccionDeLaFranjaHastaUnaHora() {
        var f = Horario.TALLER.franjaDe(DayOfWeek.MONDAY);       // 8:30 a 18:00
        assertEquals(0.0, Jornadas.fraccionHasta(f, LocalTime.of(8, 0)), 1e-9);
        assertEquals(0.5, Jornadas.fraccionHasta(f, LocalTime.of(13, 15)), 1e-9);
        assertEquals(1.0, Jornadas.fraccionHasta(f, LocalTime.of(20, 0)), 1e-9);
    }
}
