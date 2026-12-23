package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

/**
 * Racha y mejor semana de cada técnico (spec 2026-12-23-objetivo-por-racha §2). Puro.
 * La serie de un técnico son sus días con jornada, en orden: los días sin jornada (fin de semana, vacaciones, días que no
 * viene, días sin cierres en su horario) no están, así que no cortan la racha.
 */
public final class Rachas {

    private Rachas() {}

    /** Días con jornada que necesita una semana para contar (§2.2): días, no jornadas (una semana de 6 h son 3,75). */
    public static final int MIN_DIAS_SEMANA = 4;

    /** Un día con jornada: sus puntos en horario y sus jornadas (horas de su horario ese día ÷ 8). */
    public record Dia(LocalDate dia, double puntos, double jornadas) {}

    /** Un tramo: media (puntos ÷ jornadas), primer y último día (en la semana, su lunes y su último día) y días con jornada. */
    public record Tramo(double media, LocalDate desde, LocalDate hasta, int dias) {}

    /** Por técnico, sus días con jornada entre dos días (incluidos), sin los días que no viene, en orden de fecha. */
    public static Map<Integer, List<Dia>> dias(List<Evento> marcados, Jornadas.Horarios horarios, LocalDate desde,
                                                LocalDate hasta, DiasAusente ausente) {
        List<Evento> cuentan = new ArrayList<>();
        Map<Integer, Map<LocalDate, Double>> puntos = new HashMap<>();
        for (Evento e : marcados) {
            if (e.dia().isBefore(desde) || e.dia().isAfter(hasta) || ausente.en(e.idTec(), e.dia())) continue;
            cuentan.add(e);
            if (!e.extra()) puntos.computeIfAbsent(e.idTec(), k -> new HashMap<>()).merge(e.dia(), e.puntos(), Double::sum);
        }
        Map<Integer, List<Dia>> out = new HashMap<>();
        for (Jornadas.DiaJornada d : Jornadas.jornadas(cuentan, horarios)) {
            if (d.jornadas() <= 0) continue;
            double p = puntos.getOrDefault(d.idTec(), Map.of()).getOrDefault(d.dia(), 0.0);
            out.computeIfAbsent(d.idTec(), k -> new ArrayList<>()).add(new Dia(d.dia(), p, d.jornadas()));
        }
        out.values().forEach(l -> l.sort(Comparator.comparing(Dia::dia)));
        return out;
    }

    /** La mejor media de días seguidos que juntan n jornadas o más (§2.1). Empate: la más reciente. Vacío si no llega a n. */
    public static Optional<Tramo> racha(List<Dia> dias, double n) {
        Tramo mejor = null;
        int j = 0;
        double p = 0, jor = 0;
        for (int i = 0; i < dias.size(); i++) {
            while (j < dias.size() && jor < n - 1e-9) {
                p += dias.get(j).puntos();
                jor += dias.get(j).jornadas();
                j++;
            }
            if (jor < n - 1e-9) break;
            double media = p / jor;
            if (mejor == null || media > mejor.media() - 1e-9)
                mejor = new Tramo(media, dias.get(i).dia(), dias.get(j - 1).dia(), j - i);
            p -= dias.get(i).puntos();
            jor -= dias.get(i).jornadas();
        }
        return Optional.ofNullable(mejor);
    }

    /** La semana (de lunes a domingo) con más puntos por jornada y MIN_DIAS_SEMANA días con jornada o más (§2.2).
     *  Empate: la más reciente. Vacío si ninguna vale. */
    public static Optional<Tramo> mejorSemana(List<Dia> dias) {
        Map<LocalDate, List<Dia>> porSemana = new TreeMap<>();
        for (Dia d : dias) porSemana.computeIfAbsent(d.dia().with(DayOfWeek.MONDAY), k -> new ArrayList<>()).add(d);
        Tramo mejor = null;
        for (var en : porSemana.entrySet()) {
            List<Dia> s = en.getValue();
            if (s.size() < MIN_DIAS_SEMANA) continue;
            double p = 0, jor = 0;
            for (Dia d : s) {
                p += d.puntos();
                jor += d.jornadas();
            }
            double media = p / jor;
            if (mejor == null || media > mejor.media() - 1e-9)
                mejor = new Tramo(media, en.getKey(), s.get(s.size() - 1).dia(), s.size());
        }
        return Optional.ofNullable(mejor);
    }
}
