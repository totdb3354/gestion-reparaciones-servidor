package com.reparaciones.servidor.estadisticas;

import java.util.List;
import java.util.Map;

/** Lo que vale cada trabajo y los parámetros de la combinación (tabla Dificultad_puntos, valoración v7; spec §5.4). */
public record Valores(Map<String, Double> mapa) {

    public static final List<String> TAREAS = List.of("bateria", "chasis", "pantalla", "glass", "marco", "puerto_carga",
            "camara", "face_id", "digitalizador", "tapa", "otro", "pulido", "laser", "abrir", "cerrar", "revision");
    public static final List<String> COMBINACION = List.of("comb_segunda", "comb_bateria_chasis", "comb_tope_otro",
            "comb_tope_telefono", "union_dias");

    public Valores {
        mapa = Map.copyOf(mapa);
    }

    public double de(String clave) {
        Double v = mapa.get(clave);
        if (v == null) throw new IllegalStateException("Falta la clave «" + clave + "» en Dificultad_puntos");
        return v;
    }

    public int unionDias() {
        return (int) Math.round(de("union_dias"));
    }

    /** Los valores de la migración de la 1.15.0. Para las pruebas. */
    public static Valores v7() {
        return new Valores(Map.ofEntries(
                Map.entry("bateria", 1.0), Map.entry("chasis", 3.0), Map.entry("pantalla", 1.5), Map.entry("glass", 0.625),
                Map.entry("marco", 0.625), Map.entry("puerto_carga", 1.5), Map.entry("camara", 0.7), Map.entry("face_id", 1.0),
                Map.entry("digitalizador", 1.0), Map.entry("tapa", 1.0), Map.entry("otro", 0.75), Map.entry("pulido", 0.75),
                Map.entry("laser", 0.25), Map.entry("abrir", 0.375), Map.entry("cerrar", 0.375), Map.entry("revision", 0.2),
                Map.entry("comb_segunda", 0.5), Map.entry("comb_bateria_chasis", 0.25), Map.entry("comb_tope_otro", 1.5),
                Map.entry("comb_tope_telefono", 4.0), Map.entry("union_dias", 3.0)));
    }
}
