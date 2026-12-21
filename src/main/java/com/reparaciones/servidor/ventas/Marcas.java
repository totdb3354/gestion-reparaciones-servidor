package com.reparaciones.servidor.ventas;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Las marcas del ERP en «Registro actividad»: {@code filas} = ID_VFILA con una sola marca → su fila (1-based);
 *  {@code ambiguas} = ID_VFILA con más de una marca (una fila copiada a mano arrastra la marca) → todas sus filas. Una marca
 *  ambigua no es «no está»: la fila existe, pero no se sabe cuál es la buena, y el ERP no toca ninguna. */
public record Marcas(Map<Integer, Integer> filas, Map<Integer, List<Integer>> ambiguas) {

    public Marcas {
        filas = Map.copyOf(filas);
        ambiguas = Map.copyOf(ambiguas);
    }

    /** Sin ambiguas. */
    public static Marcas unicas(Map<Integer, Integer> filas) {
        return new Marcas(filas, Map.of());
    }

    /** La fila tiene alguna marca en la hoja (única o duplicada). */
    public boolean presente(int idVFila) {
        return filas.containsKey(idVFila) || ambiguas.containsKey(idVFila);
    }

    /** Todas las filas con alguna marca del ERP (con repeticiones si una fila tiene varias). */
    public List<Integer> todasLasFilas() {
        List<Integer> r = new ArrayList<>(filas.values());
        for (List<Integer> l : ambiguas.values()) r.addAll(l);
        return r;
    }

    public boolean vacia() {
        return filas.isEmpty() && ambiguas.isEmpty();
    }
}
