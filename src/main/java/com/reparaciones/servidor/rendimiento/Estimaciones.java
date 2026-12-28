package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;

import java.util.*;

/** Lo hecho en cada asignación y la media real por tipo (spec 2026-12-17-carga-por-puntos §6 y §10.2). Puro. */
public final class Estimaciones {

    private Estimaciones() {}

    /** Margen después del cierre: «Terminar asignación» guarda las filas y cierra en la misma transacción. */
    public static final int MARGEN_CIERRE_SEG = 60;

    public record Media(double media, int casos) {}

    public static double hechoEn(Asignacion a, List<Evento> eventos) {
        double s = 0;
        for (Evento e : eventos) if (es(a, e)) s += e.puntos();
        return s;
    }

    static boolean es(Asignacion a, Evento e) {
        if (e.idTec() != a.idTec() || e.clase() != a.tipo().clase() || !e.imei().equals(a.imei())) return false;
        if (e.cierre().isBefore(a.asignada())) return false;
        return a.cerrada() == null || !e.cierre().isAfter(a.cerrada().plusSeconds(MARGEN_CIERRE_SEG));
    }

    /** Media de lo hecho por tipo, sin las asignaciones que se cerraron sin ningún punto (no reparable, reasignada…). */
    public static Map<TipoAsignacion, Media> medias(List<Asignacion> cerradas, List<Evento> eventos) {
        Map<String, List<Evento>> porTecImei = new HashMap<>();
        for (Evento e : eventos) porTecImei.computeIfAbsent(e.idTec() + "|" + e.imei(), k -> new ArrayList<>()).add(e);
        Map<TipoAsignacion, double[]> acc = new EnumMap<>(TipoAsignacion.class);
        for (Asignacion a : cerradas) {
            double h = hechoEn(a, porTecImei.getOrDefault(a.idTec() + "|" + a.imei(), List.of()));
            if (h <= 0) continue;
            double[] x = acc.computeIfAbsent(a.tipo(), k -> new double[2]);
            x[0] += h;
            x[1]++;
        }
        Map<TipoAsignacion, Media> out = new EnumMap<>(TipoAsignacion.class);
        acc.forEach((t, x) -> out.put(t, new Media(x[0] / x[1], (int) x[1])));
        return out;
    }
}
