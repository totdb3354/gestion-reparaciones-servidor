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

    public record Parametros(double pesoMedia, double pesoMejor, double minEquipo, double minObjetivo) {
        public static Parametros porDefecto() { return new Parametros(10, 20, 60, 20); }
    }

    /** Lo de un técnico en un periodo: puntos y jornadas en horario laboral; puntos y horas fuera de él. */
    public record Ritmo(double puntos, double jornadas, double puntosExtra, double horasExtra) {
        public Double porJornada() { return jornadas > 0 ? puntos / jornadas : null; }
    }

    /** nivel = el suyo, o la mediana del taller si usaMediana. Media, mejor y objetivo solo en el equipo (Taller). */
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
        return ritmo(marcados, horarios, festivos, desde, hasta, DiasAusente.NINGUNO);
    }

    /** Ritmo por técnico entre dos días (incluidos). Un día que no viene (spec §7 y §17) no es jornada, y lo que tenga ese
     *  día (solo puede venir de editar) no entra en su nivel ni en sus horas extra: sus puntos van a puntosExtra, que es lo
     *  que no cuenta en el nivel pero sí en lo que genera el taller. */
    public static Map<Integer, Ritmo> ritmo(List<Evento> marcados, Jornadas.Horarios horarios, Set<LocalDate> festivos,
                                            LocalDate desde, LocalDate hasta, DiasAusente ausente) {
        List<Evento> cuentan = new ArrayList<>();
        Map<Integer, double[]> acc = new HashMap<>();
        for (Evento e : marcados) {
            if (e.dia().isBefore(desde) || e.dia().isAfter(hasta)) continue;
            double[] a = acc.computeIfAbsent(e.idTec(), k -> new double[4]);
            boolean noVino = ausente.en(e.idTec(), e.dia());
            if (noVino || e.extra()) a[2] += e.puntos();
            else a[0] += e.puntos();
            if (!noVino) cuentan.add(e);
        }
        for (Jornadas.DiaJornada d : Jornadas.jornadas(cuentan, horarios))
            acc.computeIfAbsent(d.idTec(), k -> new double[4])[1] += d.jornadas();
        for (Jornadas.HorasExtra h : Jornadas.horasExtra(cuentan, horarios, festivos))
            acc.computeIfAbsent(h.idTec(), k -> new double[4])[3] += h.horas();
        Map<Integer, Ritmo> out = new HashMap<>();
        acc.forEach((id, a) -> out.put(id, new Ritmo(a[0], a[1], a[2], a[3])));
        return out;
    }

    /** Un nivel con su papel y jornadas, para elegir la mediana del taller. */
    public record Propio(Papel papel, double nivel, double jornadas) {}

    /**
     * Mediana del taller (spec §7): niveles del equipo (Taller) con minEquipo jornadas o más; si nadie llega, los del equipo
     * con nivel propio. El apoyo nunca entra. null si no hay ninguno.
     */
    public static Double medianaTaller(Collection<Propio> propios, double minEquipo) {
        List<Propio> rc = propios.stream().filter(x -> x.papel().cuentaEnEquipo() && x.jornadas() > 0 && x.nivel() > 0).toList();
        List<Double> equipo = rc.stream().filter(x -> x.jornadas() >= minEquipo).map(Propio::nivel).toList();
        return mediana(equipo.isEmpty() ? rc.stream().map(Propio::nivel).toList() : equipo);
    }

    /** Un nivel por técnico de {@code papeles} (los activos), ordenados por id. */
    public static List<Nivel> calcular(Map<Integer, Ritmo> ritmos, Map<Integer, Papel> papeles, Parametros p) {
        Map<Integer, Double> propio = new HashMap<>();
        papeles.forEach((id, papel) -> {
            Ritmo r = ritmos.get(id);
            if (r != null && r.jornadas() > 0 && r.puntos() > 0) propio.put(id, r.puntos() / r.jornadas());   // nivel 0 = sin nivel propio
        });
        List<Propio> propios = new ArrayList<>();
        propio.forEach((id, n) -> propios.add(new Propio(papeles.get(id), n, ritmos.get(id).jornadas())));
        Double med = medianaTaller(propios, p.minEquipo());
        double mediana = med == null ? 0 : med;
        List<Nivel> out = new ArrayList<>();
        for (var en : papeles.entrySet()) {
            int id = en.getKey();
            Papel papel = en.getValue();
            double jornadas = ritmos.containsKey(id) ? ritmos.get(id).jornadas() : 0;
            Double n = propio.get(id);
            if (n == null || !papel.cuentaEnEquipo()) {
                out.add(new Nivel(id, papel, mediana, jornadas, true, null, null, null));
                continue;
            }
            // Solo cuentan para el equipo quienes tienen minEquipo jornadas o más (spec §8)
            List<Integer> resto = propio.keySet().stream()
                    .filter(o -> o != id && papeles.get(o) == Papel.TALLER && ritmos.get(o).jornadas() >= p.minEquipo()).toList();
            Double media = resto.isEmpty() ? null : resto.stream().mapToDouble(propio::get).average().orElseThrow();
            Double mejor = resto.stream().map(propio::get).max(Double::compare).orElse(null);
            Double obj = null;
            if (jornadas >= p.minObjetivo()) {
                double o = n;
                if (media != null && media > n) o += p.pesoMedia() / 100 * (media - n);
                if (mejor != null && mejor > n) o += p.pesoMejor() / 100 * (mejor - n);
                obj = o;
            }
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
