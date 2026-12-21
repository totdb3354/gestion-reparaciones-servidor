package com.reparaciones.servidor.ventas;

import java.time.LocalDate;
import java.util.List;

/** Una operación de estructura en «Registro actividad». Filas 1-based (1 = cabecera). */
public sealed interface OpHoja {

    /** Fila de referencia para ordenar las operaciones de mayor a menor. En {@link Insertar} es la fila donde cae la primera fila nueva. */
    int fila();

    /** Las filas nuevas ocupan fila, fila+1, ... */
    record Insertar(int fila, List<FilaNueva> filas) implements OpHoja {}

    record Borrar(int fila) implements OpHoja {}

    /** G y H. */
    record Cambiar(int fila, String sku, int cantidad) implements OpHoja {}

    /** A. */
    record Renumerar(int fila, String orderId) implements OpHoja {}

    /** Lo que se escribe en una fila nueva (columnas de COLUMNAS_FILA_NUEVA) y su marca. */
    record FilaNueva(int idVFila, String orderId, String lineaFact, String formaPago, LocalDate fecha, String cliente,
                     String sku, int cantidad) {}
}
