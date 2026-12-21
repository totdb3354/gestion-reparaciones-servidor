package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Schema;

import com.reparaciones.servidor.util.Horario;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;

/** Rendimiento a lo largo del día (spec §5.8; programa externo indicadores.ritmo_del_dia), con la franja de cada técnico. */
public final class RitmoDelDia {

    private RitmoDelDia() {}

    public static final int SEMANAS = 8, MIN_DIAS = 8, MIN_DIAS_MES = 10, MIN_DIAS_ULTIMA = 4;
    public static final double MAX_TANDA = 0.6;
    static final int MANANA_A = 8 * 60 + 30, MANANA_B = 14 * 60, MEDIODIA_B = 15 * 60, FIN_DIA = 24 * 60;

    @Schema(name = "FranjaRitmo")
    public record Franja(String hora, double puntosPorHora, double horasPresencia) {}
    @Schema(name = "FilaRitmo")
    public record Fila(@Schema(nullable = true) Integer idTec, String nombre, boolean fiable, @Schema(nullable = true) String motivo, @Schema(nullable = true) Double manana, @Schema(nullable = true) Double mediodia, @Schema(nullable = true) Double tarde,
                       @Schema(nullable = true) Double tardeFrenteManana, int dias) {}
    @Schema(name = "MesRitmo")
    public record Mes(String mes, @Schema(nullable = true) Double manana, @Schema(nullable = true) Double tarde, @Schema(nullable = true) Double tardeFrenteManana, int dias) {}
    @Schema(name = "UltimaHoraRitmo")
    public record UltimaHora(@Schema(nullable = true) Integer idTec, String nombre, @Schema(nullable = true) String ultimaMediana, @Schema(nullable = true) Double pctSinCierreDesde1700,
                             @Schema(nullable = true) Double pctSinCierreDesde1730, @Schema(nullable = true) Double puntosHora1718, @Schema(nullable = true) Double puntosHora173018, @Schema(nullable = true) Double frenteManana, int dias) {}
    @Schema(name = "RitmoDia")
    public record Resultado(List<Franja> curva, Fila taller, List<Fila> tecnicos, List<Mes> meses, UltimaHora ultimaTaller,
                            List<UltimaHora> ultimaTecnicos) {}

    /** hashCode y equals a mano (el mismo hash que el del record): los de los record van por MethodHandle y son lentos
     *  hasta que la JVM los compila, y aquí se llaman por cada evento. */
    private record Clave(int idTec, LocalDate dia) {
        @Override public int hashCode() { return 31 * idTec + dia.hashCode(); }
        @Override public boolean equals(Object o) { return o instanceof Clave c && c.idTec == idTec && c.dia.equals(dia); }
    }
    private record Dia(int ini, double[] puntos, double[] trabajo, int ultimo) {}

    private static int minuto(java.time.LocalTime t) { return t.getHour() * 60 + t.getMinute(); }

    /** Su clave en la memoria de la foto. */
    static final String CLAVE = "ritmo";

    public static Resultado calcular(Foto f) {
        return f.memo(CLAVE, () -> calcularSinMemo(f));
    }

    private static Resultado calcularSinMemo(Foto f) {
        LocalDate hoy = f.hoy(), ayer = hoy.minusDays(1), desde8 = ayer.minusDays(7L * SEMANAS - 1);   // el día sin acabar no entra (corte = último día completo, como el programa externo)
        Set<Integer> tecs = f.tecnicos().values().stream()
                .filter(t -> t.papel() == Papel.REPARACION || t.papel() == Papel.CRISTAL || t.papel() == Papel.POSVENTA)
                .map(TecnicoEst::idTec).collect(Collectors.toSet());
        // primer cierre y puntos de cada teléfono, por técnico y día
        Map<Clave, Map<String, double[]>> tel = new HashMap<>();
        for (var dia : f.porDia().headMap(hoy, false).entrySet()) {
            if (dia.getKey().getDayOfWeek().getValue() > 4) continue;    // de lunes a jueves
            for (Evento e : dia.getValue()) {
                if (e.extra() || !tecs.contains(e.idTec())) continue;
                int m = minuto(e.cierre().toLocalTime());
                if (m == 0) continue;
                tel.computeIfAbsent(new Clave(e.idTec(), e.dia()), k -> new HashMap<>())
                        .merge(e.imei(), new double[]{m, e.puntos()}, (a, b) -> new double[]{Math.min(a[0], b[0]), a[1] + b[1]});
            }
        }
        Map<Integer, int[]> tanda = new HashMap<>();                 // {mismo minuto que el anterior, teléfonos}
        Map<Clave, TreeMap<Integer, Double>> porMinuto = new HashMap<>();
        for (var en : tel.entrySet()) {
            List<double[]> l = new ArrayList<>(en.getValue().values());
            l.sort(Comparator.comparingDouble(x -> x[0]));
            int[] c = tanda.computeIfAbsent(en.getKey().idTec(), k -> new int[2]);
            TreeMap<Integer, Double> tm = new TreeMap<>();
            for (int i = 0; i < l.size(); i++) {
                c[1]++;
                if (i > 0 && l.get(i)[0] == l.get(i - 1)[0]) c[0]++;
                tm.merge((int) l.get(i)[0], l.get(i)[1], Double::sum);
            }
            porMinuto.put(en.getKey(), tm);
        }
        Map<Clave, Dia> porDia = new HashMap<>(), ultima = new HashMap<>();
        for (var en : porMinuto.entrySet()) {
            Horario h = f.horarios().de(en.getKey().idTec(), en.getKey().dia());
            DayOfWeek dw = en.getKey().dia().getDayOfWeek();
            Horario.Franja fr = h.franjaDe(dw);
            if (fr == null) continue;
            Dia d = unDia(fr, en.getValue(), null);
            if (d != null) porDia.put(en.getKey(), d);
            if ((dw == DayOfWeek.MONDAY || dw == DayOfWeek.TUESDAY) && !h.propio()) {
                Dia d2 = unDia(fr, en.getValue(), 15 * 60);
                if (d2 != null) ultima.put(en.getKey(), d2);
            }
        }
        Map<Integer, Boolean> fiable = new HashMap<>();
        Map<Integer, String> motivo = new HashMap<>();
        for (int t : tecs) {
            long n = porDia.keySet().stream().filter(k -> k.idTec() == t && !k.dia().isBefore(desde8)).count();
            int[] c = tanda.getOrDefault(t, new int[2]);
            double pct = c[1] == 0 ? 0 : c[0] / (double) c[1];
            fiable.put(t, n >= MIN_DIAS && pct <= MAX_TANDA);
            motivo.put(t, pct > MAX_TANDA ? "cierra por tandas" : "menos de " + MIN_DIAS + " jornadas completas");
        }
        List<Fila> filas = new ArrayList<>();
        List<UltimaHora> ultimas = new ArrayList<>();
        for (int t : tecs.stream().sorted(Comparator.comparing(f::nombre)).toList()) {
            List<Clave> cl = porDia.keySet().stream().filter(k -> k.idTec() == t && !k.dia().isBefore(desde8)).toList();
            if (cl.isEmpty()) continue;
            filas.add(fila(t, f.nombre(t), fiable.get(t), fiable.get(t) ? "" : motivo.get(t), acumular(porDia, cl), cl.size()));
            List<Clave> ul = ultima.keySet().stream().filter(k -> k.idTec() == t && !k.dia().isBefore(desde8)).toList();
            ultimas.add(ultimaHora(t, f.nombre(t), ultima, ul));
        }
        Set<Integer> fiables = tecs.stream().filter(fiable::get).collect(Collectors.toSet());
        List<Clave> clT = porDia.keySet().stream().filter(k -> fiables.contains(k.idTec()) && !k.dia().isBefore(desde8)).toList();
        double[][] acT = acumular(porDia, clT);
        List<Franja> curva = new ArrayList<>();
        for (int s = MANANA_A; s < 18 * 60; s += 30) {
            double h = suma(acT[1], s, s + 30) / 60;
            if (h > 0) curva.add(new Franja(String.format("%02d:%02d", s / 60, s % 60), suma(acT[0], s, s + 30) / h, h));
        }
        Fila taller = fila(null, "Todo el taller", true, "", acT, clT.size());
        List<Mes> meses = new ArrayList<>();
        Map<YearMonth, List<Clave>> porMes = porDia.keySet().stream().filter(k -> fiables.contains(k.idTec()))
                .collect(Collectors.groupingBy(k -> YearMonth.from(k.dia()), TreeMap::new, Collectors.toList()));
        for (var en : porMes.entrySet()) {
            if (en.getValue().size() < MIN_DIAS_MES) continue;
            double[][] ac = acumular(porDia, en.getValue());
            Double m = tasa(ac, MANANA_A, MANANA_B), t = tasa(ac, MEDIODIA_B, FIN_DIA);
            if (m == null || t == null) continue;
            meses.add(new Mes(en.getKey().toString(), m, t, (t / m - 1) * 100, en.getValue().size()));
        }
        // Deliberado: la última hora del taller suma también a los no fiables (anotan por tandas), como el programa externo
        // (indicadores.py, ritmo_del_dia: «el taller: todos los técnicos con jornada completa, aunque anoten por tandas»).
        List<Clave> ulT = ultima.keySet().stream().filter(k -> !k.dia().isBefore(desde8)).toList();
        return new Resultado(curva, taller, filas, meses, ultimaHora(null, "Todo el taller", ultima, ulT), ultimas);
    }

    static Dia unDia(Horario.Franja fr, TreeMap<Integer, Double> puntos, Integer minimoFin) {
        int ini = minuto(fr.entrada()), fin = minuto(fr.salida());
        List<Integer> ts = new ArrayList<>(puntos.keySet());
        int primero = ts.get(0), ultimo = ts.get(ts.size() - 1);
        if (primero > 10 * 60 || ultimo < (minimoFin == null ? fin - 75 : minimoFin)) return null;
        int largo = fin - ini > 6 * 60 ? 30 : 0;
        double com0 = 14 * 60, com1 = 14 * 60 + largo;
        int mejor = 0;
        for (int i = 0; i + 1 < ts.size(); i++) {
            int a = ts.get(i), b = ts.get(i + 1);
            if (a >= 12 * 60 + 30 && b <= 16 * 60 + 30 && b - a >= largo && b - a > mejor) {
                mejor = b - a;
                double c = a + (b - a - largo) / 2.0;
                com0 = c;
                com1 = c + largo;
            }
        }
        int n = fin - ini;
        double[] trabajo = new double[n];
        Arrays.fill(trabajo, 1);
        int lo = (int) Math.max(com0 - ini, 0), hi = (int) Math.min(com1 - ini, n);
        for (int i = lo; i < hi; i++) trabajo[i] = 0;
        double[] pts = new double[n];
        int prev = ini;
        for (var en : puntos.entrySet()) {
            int t = en.getKey();
            double p = en.getValue();
            int a = Math.max(prev, ini), b = Math.min(Math.max(t, ini + 1), fin);
            if (b <= a) a = Math.max(ini, b - 5);
            double s = 0;
            for (int i = a; i < b; i++) s += trabajo[i - ini];
            for (int i = a; i < b; i++) pts[i - ini] += s == 0 ? p / (b - a) : p * trabajo[i - ini] / s;
            prev = Math.max(prev, t);
        }
        return new Dia(ini, pts, trabajo, ultimo);
    }

    /** {puntos[1440], presencia[1440]} sumando los días dados. */
    private static double[][] acumular(Map<Clave, Dia> porDia, Collection<Clave> claves) {
        double[] pts = new double[FIN_DIA], pres = new double[FIN_DIA];
        for (Clave k : claves) {
            Dia d = porDia.get(k);
            for (int i = 0; i < d.puntos().length; i++) {
                pts[d.ini() + i] += d.puntos()[i];
                pres[d.ini() + i] += d.trabajo()[i];
            }
        }
        return new double[][]{pts, pres};
    }

    private static double suma(double[] v, int a, int b) {
        double s = 0;
        for (int i = a; i < b && i < v.length; i++) s += v[i];
        return s;
    }

    private static Double tasa(double[][] ac, int a, int b) {
        double h = suma(ac[1], a, b) / 60;
        return h > 0 ? suma(ac[0], a, b) / h : null;
    }

    private static Fila fila(Integer idTec, String nombre, boolean fiable, String motivo, double[][] ac, int dias) {
        Double m = tasa(ac, MANANA_A, MANANA_B), md = tasa(ac, MANANA_B, MEDIODIA_B), t = tasa(ac, MEDIODIA_B, FIN_DIA);
        return new Fila(idTec, nombre, fiable, motivo, m, md, t, m != null && t != null && m > 0 ? (t / m - 1) * 100 : null, dias);
    }

    private static UltimaHora ultimaHora(Integer idTec, String nombre, Map<Clave, Dia> ultima, List<Clave> cl) {
        if (cl.size() < MIN_DIAS_ULTIMA) return new UltimaHora(idTec, nombre, null, null, null, null, null, null, cl.size());
        double[] ult = cl.stream().mapToDouble(k -> ultima.get(k).ultimo()).sorted().toArray();
        double med = ult.length % 2 == 1 ? ult[ult.length / 2] : (ult[ult.length / 2 - 1] + ult[ult.length / 2]) / 2;
        String mediana = String.format("%02d:%02d", (int) (med / 60), (int) (med % 60));
        double antes1700 = Arrays.stream(ult).filter(x -> x < 17 * 60).count() * 100.0 / ult.length;
        double antes1730 = Arrays.stream(ult).filter(x -> x < 17 * 60 + 30).count() * 100.0 / ult.length;
        double[][] ac = acumular(ultima, cl);
        Double h1718 = tasa(ac, 17 * 60, 18 * 60), h173018 = tasa(ac, 17 * 60 + 30, 18 * 60), man = tasa(ac, MANANA_A, MANANA_B);
        Double frente = h1718 != null && man != null && man > 0 ? (h1718 / man - 1) * 100 : null;
        return new UltimaHora(idTec, nombre, mediana, antes1700, antes1730, h1718, h173018, frente, cl.size());
    }
}
