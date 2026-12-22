package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.util.Periodos;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Predicate;

/** Días que no viene (spec 2026-12-17-carga-por-puntos §17): tramos, textos y lo que viaja por la API. Puro. */
public final class Ausencias {

    private Ausencias() {}

    static final DateTimeFormatter DM = DateTimeFormatter.ofPattern("dd/MM");

    /** Días marcados seguidos: entre uno y el siguiente solo hay días que no trabaja. */
    public record Tramo(LocalDate desde, LocalDate hasta, int dias) {}

    /** Un día con trabajo: la hora (Madrid) de su primera línea, «9:15». */
    public record DiaTrabajado(LocalDate fecha, String primera) {}

    /** Lo que pinta el calendario de un rango. tramos y desdeHoy no dependen del rango: tramos desde 90 días atrás (la lista
     *  «Días marcados») y desdeHoy = días marcados de hoy en adelante (el número del interruptor). sinHorario incluye los
     *  fines de semana. */
    public record Calendario(List<LocalDate> ausencias, List<DiaTrabajado> trabajados, List<LocalDate> festivos,
                             List<LocalDate> sinHorario, List<Tramo> tramos, int desdeHoy) {}

    /** Cuerpo del PUT: días a marcar y a quitar. */
    public record Cambio(@Schema(nullable = true) List<LocalDate> marcar, @Schema(nullable = true) List<LocalDate> quitar) {}

    /** ¿Trabaja ese día? De lunes a viernes, no festivo, y con franja en su horario de esa fecha (1.11.x). */
    public static Predicate<LocalDate> laborable(Periodos periodos, Set<LocalDate> festivos) {
        return d -> CalendarioLaboral.esLaborable(d, festivos) && periodos.en(d).franjaDe(d.getDayOfWeek()) != null;
    }

    public static List<Tramo> tramos(Collection<LocalDate> dias, Predicate<LocalDate> laborable) {
        List<LocalDate> s = new ArrayList<>(new TreeSet<>(dias));
        List<Tramo> out = new ArrayList<>();
        int i = 0;
        while (i < s.size()) {
            int j = i;
            while (j + 1 < s.size() && soloNoLaborables(s.get(j), s.get(j + 1), laborable)) j++;
            out.add(new Tramo(s.get(i), s.get(j), j - i + 1));
            i = j + 1;
        }
        return out;
    }

    private static boolean soloNoLaborables(LocalDate a, LocalDate b, Predicate<LocalDate> laborable) {
        for (LocalDate d = a.plusDays(1); d.isBefore(b); d = d.plusDays(1)) if (laborable.test(d)) return false;
        return true;
    }

    /** El tramo que incluye hoy o el siguiente; null si no hay ninguno. */
    public static Tramo proximo(List<Tramo> tramos, LocalDate hoy) {
        return tramos.stream().filter(t -> !t.hasta().isBefore(hoy)).findFirst().orElse(null);
    }

    /** «el 15/12», «del 22/12 al 05/01 (9 días)», separados por «, ». Para el Log. */
    public static String texto(List<Tramo> tramos) {
        StringJoiner j = new StringJoiner(", ");
        for (Tramo t : tramos)
            j.add(t.dias() == 1 && t.desde().equals(t.hasta()) ? "el " + t.desde().format(DM)
                    : "del " + t.desde().format(DM) + " al " + t.hasta().format(DM) + " (" + t.dias() + " días)");
        return j.toString();
    }
}
