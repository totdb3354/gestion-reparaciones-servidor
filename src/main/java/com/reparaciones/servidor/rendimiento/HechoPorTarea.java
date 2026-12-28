package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.estadisticas.Tareas;
import com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha;

import java.util.*;

/**
 * «Hecho hoy» de la burbuja del panel de carga (spec 2026-12-28-salida-del-dia §8.2.4): lo que un técnico ha guardado hoy,
 * contado por pieza o tarea. Cada evento (una pieza o tarea de un trabajo cerrado, ya sin duplicados, como en Rendimiento)
 * cuenta 1, dé los puntos que dé. Una línea por etiqueta, en un orden fijo (no por cantidad: así no bailan entre refrescos).
 * Puro.
 */
public final class HechoPorTarea {

    private HechoPorTarea() {}

    /** La línea de cada tarea. Abrir, cerrar y abrir y cerrar van juntas; pulido y «pulir» también; los tres «otro», en «Otro». */
    static final Map<Tarea, String> ETIQUETA = new EnumMap<>(Map.ofEntries(
            Map.entry(Tarea.BATERIA, "Batería"),
            Map.entry(Tarea.CHASIS, "Chasis"),
            Map.entry(Tarea.PANTALLA, "Pantalla"),
            Map.entry(Tarea.PUERTO_CARGA, "Puerto de carga"),
            Map.entry(Tarea.CAMARA, "Cámara"),
            Map.entry(Tarea.FACE_ID, "Face ID"),
            Map.entry(Tarea.DIGITALIZADOR, "Digitalizador"),
            Map.entry(Tarea.TAPA, "Tapa"),
            Map.entry(Tarea.GLASS, "Glass"),
            Map.entry(Tarea.MARCO, "Marco"),
            Map.entry(Tarea.PULIDO, "Pulido"),
            Map.entry(Tarea.PULIR, "Pulido"),
            Map.entry(Tarea.LASER, "Láser"),
            Map.entry(Tarea.ABRIR, "Abrir y cerrar"),
            Map.entry(Tarea.CERRAR, "Abrir y cerrar"),
            Map.entry(Tarea.ABRIR_CERRAR, "Abrir y cerrar"),
            Map.entry(Tarea.OTRO, "Otro"),
            Map.entry(Tarea.SIN_COMENTARIO, "Otro"),
            Map.entry(Tarea.OTRO_REFURBISH, "Otro")));

    /** Orden fijo de las líneas: las piezas de una reparación, glass, pulido y las tareas. */
    static final List<String> ORDEN = List.of("Batería", "Chasis", "Pantalla", "Puerto de carga", "Cámara", "Face ID",
            "Digitalizador", "Tapa", "Glass", "Marco", "Pulido", "Láser", "Abrir y cerrar", "Otro");

    private static final String OTRO = "Otro";

    /** Un detalle de «otro» que se enseña: no el texto libre que no se reconoce («otro: …») ni «pieza desconocida». */
    private static boolean seEnsena(String detalle) {
        return detalle != null && !detalle.startsWith(Tareas.OTRO_SIN_RECONOCER) && !detalle.equals(Tareas.PIEZA_DESCONOCIDA);
    }

    /** Las líneas de los eventos de un técnico, ya filtrados por día y alcance. Sin líneas a 0. */
    public static List<TareaHecha> lineas(List<Evento> eventos) {
        Map<String, Integer> cuantas = new HashMap<>();
        SortedSet<String> detalles = new TreeSet<>();
        for (Evento e : eventos) {
            cuantas.merge(ETIQUETA.get(e.tarea()), 1, Integer::sum);
            if (e.tarea() == Tarea.OTRO && seEnsena(e.detalle())) detalles.add(e.detalle());
        }
        List<TareaHecha> out = new ArrayList<>();
        for (String etiqueta : ORDEN) {
            Integer n = cuantas.get(etiqueta);
            if (n == null) continue;
            String detalle = etiqueta.equals(OTRO) && !detalles.isEmpty() ? String.join(", ", detalles) : null;
            out.add(new TareaHecha(etiqueta, n, detalle));
        }
        return out;
    }
}
