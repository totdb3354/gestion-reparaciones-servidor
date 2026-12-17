package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Papel;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * Nivel de cada técnico (su 100 %) y objetivo del mes (spec 2026-12-17-carga-por-puntos §7 y §8). Puro.
 * Nivel = puntos en horario laboral / jornadas de 8 h en horario laboral, en los 6 meses anteriores al día 1 del mes.
 */
public final class Niveles {

    private Niveles() {}

    /** Antes de esta fecha el ERP no tenía todas las reparaciones. */
    public static final LocalDate SUELO = LocalDate.of(2026, 7, 6);
    public static final int MESES = 6;

    public record Parametros(double pesoMedia, double pesoMejor, double minMejor, double minObjetivo) {
        public static Parametros porDefecto() { return new Parametros(10, 20, 40, 20); }
    }

    /** Lo de un técnico en un periodo: puntos y jornadas en horario laboral; puntos y horas fuera de él. */
    public record Ritmo(double puntos, double jornadas, double puntosExtra, double horasExtra) {
        public Double porJornada() { return jornadas > 0 ? puntos / jornadas : null; }
    }

    /** nivel = el suyo, o la mediana del taller si usaMediana. Media, mejor y objetivo solo en Reparación y Cristal. */
    public record Nivel(int idTec, Papel papel, double nivel, double jornadas, boolean usaMediana,
                        Double mediaGrupo, Double mejorGrupo, Double objetivo) {}

    public static LocalDate desde(YearMonth mes) {
        LocalDate d = mes.atDay(1).minusMonths(MESES);
        return d.isBefore(SUELO) ? SUELO : d;
    }

    public static LocalDate hasta(YearMonth mes) {
        return mes.atDay(1).minusDays(1);
    }

    /** Ritmo por técnico entre dos días (incluidos). Los eventos ya llevan puntos y la marca de hora extra. */
    public static Map<Integer, Ritmo> ritmo(List<Evento> marcados, Jornadas.Horarios horarios, Set<LocalDate> festivos,
                                            LocalDate desde, LocalDate hasta) {
        List<Evento> en = marcados.stream().filter(e -> !e.dia().isBefore(desde) && !e.dia().isAfter(hasta)).toList();
        Map<Integer, double[]> acc = new HashMap<>();
        for (Evento e : en) {
            double[] a = acc.computeIfAbsent(e.idTec(), k -> new double[4]);
            if (e.extra()) a[2] += e.puntos(); else a[0] += e.puntos();
        }
        for (Jornadas.DiaJornada d : Jornadas.jornadas(en, horarios))
            acc.computeIfAbsent(d.idTec(), k -> new double[4])[1] += d.jornadas();
        for (Jornadas.HorasExtra h : Jornadas.horasExtra(en, horarios, festivos))
            acc.computeIfAbsent(h.idTec(), k -> new double[4])[3] += h.horas();
        Map<Integer, Ritmo> out = new HashMap<>();
        acc.forEach((id, a) -> out.put(id, new Ritmo(a[0], a[1], a[2], a[3])));
        return out;
    }

    /** Un nivel por técnico de {@code papeles} (los activos), ordenados por id. */
    public static List<Nivel> calcular(Map<Integer, Ritmo> ritmos, Map<Integer, Papel> papeles, Parametros p) {
        Map<Integer, Double> propio = new HashMap<>();
        papeles.forEach((id, papel) -> {
            Ritmo r = ritmos.get(id);
            if (r != null && r.jornadas() > 0 && r.jornadas() >= p.minObjetivo()) propio.put(id, r.puntos() / r.jornadas());
        });
        Double med = mediana(propio.entrySet().stream()
                .filter(e -> papeles.get(e.getKey()).cuentaEnRitmo()).map(Map.Entry::getValue).toList());
        double mediana = med == null ? 0 : med;
        List<Nivel> out = new ArrayList<>();
        for (var en : papeles.entrySet()) {
            int id = en.getKey();
            Papel papel = en.getValue();
            double jornadas = ritmos.containsKey(id) ? ritmos.get(id).jornadas() : 0;
            Double n = propio.get(id);
            if (n == null || papel == Papel.NO_CUENTA) {
                out.add(new Nivel(id, papel, mediana, jornadas, true, null, null, null));
                continue;
            }
            if (!papel.cuentaEnRitmo()) {
                out.add(new Nivel(id, papel, n, jornadas, false, null, null, null));
                continue;
            }
            List<Integer> resto = propio.keySet().stream().filter(o -> o != id && papeles.get(o) == papel).toList();
            Double media = resto.isEmpty() ? null : resto.stream().mapToDouble(propio::get).average().orElseThrow();
            Double mejor = resto.stream().filter(o -> ritmos.get(o).jornadas() >= p.minMejor()).map(propio::get)
                    .max(Double::compare).orElse(null);
            double obj = n;
            if (media != null && media > n) obj += p.pesoMedia() / 100 * (media - n);
            if (mejor != null && mejor > n) obj += p.pesoMejor() / 100 * (mejor - n);
            out.add(new Nivel(id, papel, n, jornadas, false, media, mejor, obj));
        }
        out.sort(Comparator.comparingInt(Nivel::idTec));
        return out;
    }

    public static Double mediana(Collection<Double> valores) {
        if (valores.isEmpty()) return null;
        double[] s = valores.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        return s.length % 2 == 1 ? s[s.length / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2;
    }
}
