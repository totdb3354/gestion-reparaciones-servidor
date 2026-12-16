package com.reparaciones.servidor.pedidos;

import java.util.List;

/** Qué columnas se leen de una pestaña, por el nombre de su cabecera (fila 1): las que tiene que haber y las que se leen si están.
 *  {@code ultimaColumnaMinima}: posición (desde 0) de la última columna que se pide como mínimo aunque no tenga cabecera
 *  (18 = S); 0 si no hace falta. */
public record FormatoHoja(List<String> obligatorias, List<String> opcionales, int ultimaColumnaMinima) {
    public FormatoHoja(List<String> obligatorias, List<String> opcionales) {
        this(obligatorias, opcionales, 0);
    }
}
