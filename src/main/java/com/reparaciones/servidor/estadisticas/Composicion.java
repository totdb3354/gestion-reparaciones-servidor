package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.LinkedHashMap;
import java.util.Map;

/** «De dónde salen los puntos»: puntos por jornada por tipo de trabajo; la suma es los puntos por jornada (spec §4.4;
 *  programa externo indicadores.composicion_puntos). */
public final class Composicion {

    private Composicion() {}

    @Schema(name = "BarraPuntos")
    public record Barra(String ambitoId, String nombre, boolean media, double total, Map<String, Double> porCategoria) {}

    public static Barra de(Foto f, Ambito a, Indicadores.Seleccion s, boolean media) {
        Kpi k = Indicadores.kpi(f, a, s);
        Map<String, Double> m = new LinkedHashMap<>();
        for (String c : Tarea.CATEGORIAS) m.put(c, 0.0);
        if (k.jornadas() <= 0) return new Barra(a.id(), a.nombre(), media, 0, m);
        for (Evento e : Indicadores.ritmo(f, a, s)) m.merge(e.tarea().categoria(), e.puntos() / k.jornadas(), Double::sum);
        double total = m.values().stream().mapToDouble(Double::doubleValue).sum();
        return new Barra(a.id(), a.nombre(), media, total, m);
    }
}
