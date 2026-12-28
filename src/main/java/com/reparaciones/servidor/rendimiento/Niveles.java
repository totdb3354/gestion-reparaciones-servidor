package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Papel;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/**
 * Nivel de cada técnico (su 100 %) y objetivo del mes (spec 2026-12-17-carga-por-puntos §7 y §8; regla del objetivo por
 * racha, mejor semana y referencia del mejor: spec 2026-12-23-objetivo-por-racha §2-§4). Puro.
 * Nivel = puntos en horario laboral / jornadas de 8 h en horario laboral, en el año anterior al día 1 del mes.
 */
public final class Niveles {

    private Niveles() {}

    /** Antes de esta fecha el ERP no tenía todas las reparaciones. */
    public static final LocalDate SUELO = LocalDate.of(2026, 7, 6);
    /** Nivel, racha y mejor semana: el último año (spec 2026-12-23-objetivo-por-racha §2). */
    public static final int MESES = 12;
    /** Calibración, igualación de glass y estimación por asignación: siguen con 6 meses (spec §5). */
    public static final int MESES_TABLA = 6;

    /** pesoMejor = peso de la referencia del mejor; minObjetivo = jornadas seguidas de la racha, que son también el mínimo
     *  para tener objetivo (spec §6). Los nombres se quedan para no cambiar la API ni las claves de Parametro. */
    public record Parametros(double pesoMedia, double pesoMejor, double minEquipo, double minObjetivo) {
        public static Parametros porDefecto() { return new Parametros(10, 25, 60, 20); }
    }

    /** Lo de un técnico en un periodo: puntos y jornadas en horario laboral; puntos y horas fuera de él. */
    public record Ritmo(double puntos, double jornadas, double puntosExtra, double horasExtra) {
        public Double porJornada() { return jornadas > 0 ? puntos / jornadas : null; }
    }

    /** nivel = el suyo, o la mediana del taller si usaMediana. mediaGrupo = media de rachas de los que cuentan en el equipo;
     *  mejorGrupo = racha del mejor; referencia = (mejor semana del mejor + su racha) ÷ 2, nunca menos que su racha. Racha,
     *  semana y objetivo solo en el equipo (Taller). */
    public record Nivel(int idTec, Papel papel, double nivel, double jornadas, boolean usaMediana,
                        Double mediaGrupo, Double mejorGrupo, Double objetivo,
                        Rachas.Tramo racha, Rachas.Tramo semana, Double referencia, Integer idMejor) {}

    public static LocalDate desde(YearMonth mes) { return conSuelo(mes.atDay(1).minusMonths(MESES)); }

    public static LocalDate desdeTabla(YearMonth mes) { return conSuelo(mes.atDay(1).minusMonths(MESES_TABLA)); }

    private static LocalDate conSuelo(LocalDate d) { return d.isBefore(SUELO) ? SUELO : d; }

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

    /** Un nivel por técnico de {@code papeles} (los activos), ordenados por id (spec 2026-12-23-objetivo-por-racha §2-§4). */
    public static List<Nivel> calcular(Map<Integer, Ritmo> ritmos, Map<Integer, List<Rachas.Dia>> dias,
                                       Map<Integer, Papel> papeles, Parametros p) {
        Map<Integer, Double> propio = new HashMap<>();
        papeles.forEach((id, papel) -> {
            Ritmo r = ritmos.get(id);
            if (r != null && r.jornadas() > 0 && r.puntos() > 0) propio.put(id, r.puntos() / r.jornadas());   // nivel 0 = sin nivel propio
        });
        List<Propio> propios = new ArrayList<>();
        propio.forEach((id, n) -> propios.add(new Propio(papeles.get(id), n, ritmos.get(id).jornadas())));
        Double med = medianaTaller(propios, p.minEquipo());
        double mediana = med == null ? 0 : med;

        Map<Integer, Rachas.Tramo> racha = new HashMap<>(), semana = new HashMap<>();
        for (var en : papeles.entrySet()) {
            int id = en.getKey();
            if (!en.getValue().cuentaEnEquipo() || !propio.containsKey(id)) continue;
            List<Rachas.Dia> d = dias.getOrDefault(id, List.of());
            Rachas.racha(d, p.minObjetivo()).ifPresent(t -> racha.put(id, t));
            Rachas.mejorSemana(d).ifPresent(t -> semana.put(id, t));
        }
        // Cuentan en el equipo (spec §3): Taller, con racha y minEquipo jornadas o más en el año
        List<Integer> cuentan = racha.keySet().stream().filter(id -> ritmos.get(id).jornadas() >= p.minEquipo()).sorted().toList();
        Double media = cuentan.isEmpty() ? null : cuentan.stream().mapToDouble(id -> racha.get(id).media()).average().orElseThrow();
        Integer idMejor = cuentan.stream().max(Comparator.<Integer>comparingDouble(id -> racha.get(id).media())
                .thenComparingDouble(id -> ritmos.get(id).jornadas())
                .thenComparing(Comparator.<Integer>reverseOrder())).orElse(null);
        Double rMejor = idMejor == null ? null : racha.get(idMejor).media();
        Double ref = null;
        if (idMejor != null) {
            Rachas.Tramo s = semana.get(idMejor);
            ref = s == null ? rMejor : Math.max((s.media() + rMejor) / 2, rMejor);
        }

        List<Nivel> out = new ArrayList<>();
        for (var en : papeles.entrySet()) {
            int id = en.getKey();
            Papel papel = en.getValue();
            double jornadas = ritmos.containsKey(id) ? ritmos.get(id).jornadas() : 0;
            Double n = propio.get(id);
            if (n == null || !papel.cuentaEnEquipo()) {
                out.add(new Nivel(id, papel, mediana, jornadas, true, null, null, null, null, null, null, null));
                continue;
            }
            Rachas.Tramo r = racha.get(id);
            Double obj = null;
            if (r != null) {
                double o = r.media();
                if (media != null && media > r.media()) o += p.pesoMedia() / 100 * (media - r.media());
                if (ref != null && ref > r.media()) o += p.pesoMejor() / 100 * (ref - r.media());
                obj = o;
            }
            out.add(new Nivel(id, papel, n, jornadas, false, media, rMejor, obj, r, semana.get(id), ref, idMejor));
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
