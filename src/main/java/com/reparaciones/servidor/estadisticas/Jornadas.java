package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;

import java.time.*;
import java.util.*;

/**
 * Jornada y horas extra con el horario de cada técnico (spec §5.5; programa externo modelo.es_extra, horas_del_dia y
 * estimar_horas_extra). Diferencia decidida con la 1.10.0: la salida es la del horario de cada técnico, no la del taller.
 */
public final class Jornadas {

    private Jornadas() {}

    /** Lo cerrado hasta 15 minutos después de la salida es del horario normal (se cierra al acabar). */
    public static final int MARGEN_MIN = 15;
    /** Sábado, domingo, festivo o día que no trabaja: las horas extra se cuentan desde aquí (o desde el primer cierre). */
    public static final LocalTime INICIO_SIN_JORNADA = LocalTime.of(8, 30);
    public static final double HORAS_JORNADA = 8.0;
    public static final double MIN_HORAS_EXTRA = 0.25;

    public interface Horarios {
        Horario de(int idTec, LocalDate dia);
    }

    public static Horarios desde(Map<Integer, Periodos> periodos) {
        return (tec, dia) -> {
            Periodos p = periodos.get(tec);
            return p == null ? Horario.TALLER : p.en(dia);
        };
    }

    public record DiaJornada(int idTec, LocalDate dia, double horas) {
        public double jornadas() { return horas / HORAS_JORNADA; }
    }

    public record HorasExtra(int idTec, LocalDate dia, double horas) {}

    /** Clave técnico y día. hashCode y equals a mano: los de los record van por MethodHandle y son lentos hasta que la
     *  JVM los compila, y aquí se llaman por cada evento de cada indicador. */
    private record TecDia(int idTec, LocalDate dia) {
        @Override public int hashCode() { return 31 * idTec + dia.hashCode(); }
        @Override public boolean equals(Object o) { return o instanceof TecDia t && t.idTec == idTec && t.dia.equals(dia); }
    }

    private static int minuto(LocalTime t) { return t.getHour() * 60 + t.getMinute(); }

    public static boolean esExtra(LocalDateTime cierre, Horario h, Set<LocalDate> festivos) {
        if (festivos.contains(cierre.toLocalDate())) return true;
        Horario.Franja f = h.franjaDe(cierre.getDayOfWeek());
        if (f == null) return true;
        return minuto(cierre.toLocalTime()) > minuto(f.salida()) + MARGEN_MIN;
    }

    public static List<Evento> marcar(List<Evento> eventos, Horarios horarios, Set<LocalDate> festivos) {
        List<Evento> out = new ArrayList<>(eventos.size());
        for (Evento e : eventos) out.add(e.conExtra(esExtra(e.cierre(), horarios.de(e.idTec(), e.dia()), festivos)));
        return out;
    }

    /** Un día de un técnico es jornada si tiene algún cierre en horario normal; vale las horas de su horario ese día. */
    public static List<DiaJornada> jornadas(List<Evento> marcados, Horarios horarios) {
        Map<TecDia, DiaJornada> out = new LinkedHashMap<>();
        for (Evento e : marcados) {
            if (e.extra()) continue;
            out.computeIfAbsent(new TecDia(e.idTec(), e.dia()), k ->
                    new DiaJornada(e.idTec(), e.dia(), horarios.de(e.idTec(), e.dia()).horasDe(e.dia().getDayOfWeek())));
        }
        return List.copyOf(out.values());
    }

    /** Horas extra por técnico y día, por la hora de su último cierre (decisión de dirección en el programa externo). */
    public static List<HorasExtra> horasExtra(List<Evento> marcados, Horarios horarios, Set<LocalDate> festivos) {
        Map<TecDia, int[]> minMax = new LinkedHashMap<>();
        Map<TecDia, Evento> primero = new HashMap<>();
        for (Evento e : marcados) {
            if (!e.extra()) continue;
            TecDia k = new TecDia(e.idTec(), e.dia());
            int m = minuto(e.cierre().toLocalTime());
            minMax.merge(k, new int[]{m, m}, (a, b) -> new int[]{Math.min(a[0], b[0]), Math.max(a[1], b[1])});
            primero.putIfAbsent(k, e);
        }
        List<HorasExtra> out = new ArrayList<>();
        for (var en : minMax.entrySet()) {
            Evento e = primero.get(en.getKey());
            Horario.Franja f = festivos.contains(e.dia()) ? null
                    : horarios.de(e.idTec(), e.dia()).franjaDe(e.dia().getDayOfWeek());
            int ini = f == null ? Math.min(minuto(INICIO_SIN_JORNADA), en.getValue()[0]) : minuto(f.salida());
            double horas = Math.max((en.getValue()[1] - ini) / 60.0, MIN_HORAS_EXTRA);
            out.add(new HorasExtra(e.idTec(), e.dia(), horas));
        }
        return out;
    }

    /** Parte de la franja que ha pasado a una hora (0 antes de la entrada, 1 desde la salida). Para «Hoy». */
    public static double fraccionHasta(Horario.Franja f, LocalTime corte) {
        int a = minuto(f.entrada()), b = minuto(f.salida()), c = minuto(corte);
        if (c <= a) return 0;
        if (c >= b) return 1;
        return (c - a) / (double) (b - a);
    }
}
