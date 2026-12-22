package com.reparaciones.servidor.estadisticas;

import java.util.List;

/** Qué línea ocupó un día de un técnico (spec 2026-12-17-carga-por-puntos §10.3): reparación (10 % o menos de sus puntos en
 *  glass, marco o láser), glass (90 % o más en la línea de glass: glass, marco, láser y lo que acompaña a un trabajo G) o
 *  mixto. Lo usan la igualación (rendimiento.IgualacionGlass) y la fila «Cristal» de la calibración. Puro. */
public final class DiaDeLinea {

    private DiaDeLinea() {}

    public enum Tipo { REPARACION, GLASS, MIXTO }

    public static final double MIN_JORNADAS_DIA = 0.5;
    public static final double MAX_GLASS_EN_REPARACION = 0.10;
    public static final double MIN_LINEA_GLASS = 0.90;

    public static boolean esGlass(Evento e) {
        return e.tarea() == Tarea.GLASS || e.tarea() == Tarea.MARCO || e.tarea() == Tarea.LASER;
    }

    public static boolean deLineaGlass(Evento e) { return esGlass(e) || e.clase() == 'G'; }

    /** Los eventos de horario laboral de un técnico en un día y sus jornadas de horario; null si no cuenta (menos de media
     *  jornada o sin puntos). */
    public static Tipo de(List<Evento> delDia, double jornadas) {
        if (jornadas < MIN_JORNADAS_DIA) return null;
        double total = 0, glass = 0, linea = 0;
        for (Evento e : delDia) {
            total += e.puntos();
            if (esGlass(e)) glass += e.puntos();
            if (deLineaGlass(e)) linea += e.puntos();
        }
        if (total <= 0) return null;
        if (glass / total <= MAX_GLASS_EN_REPARACION) return Tipo.REPARACION;
        if (linea / total >= MIN_LINEA_GLASS) return Tipo.GLASS;
        return Tipo.MIXTO;
    }
}
