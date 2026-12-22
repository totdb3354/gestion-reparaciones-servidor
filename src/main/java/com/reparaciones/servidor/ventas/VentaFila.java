package com.reparaciones.servidor.ventas;

import java.time.LocalDateTime;

/** Una fila de «Registro actividad» que crea y gobierna el ERP (tabla Venta_fila). {@code conflictoCol} y {@code conflictoHoja}:
 *  la columna en conflicto (A, G, H, L, M o «*» = posible fila equivocada) y lo que había en la hoja (en «*», el número de fila, o «escrita/marca» si se escribió en una y su marca está en otra);
 *  {@code ultimoError}: el último fallo al escribirla. */
public record VentaFila(int idVFila, int idVenta, String orderId, Integer idFila, String sku, int cantidad, int orden,
                        EstadoFila estado, String skuHoja, Integer cantidadHoja, LocalDateTime pendienteDesde, int intentos,
                        LocalDateTime conflictoEn, String conflictoCol, String conflictoHoja, String ultimoError) {
    public enum EstadoFila { CREAR, EN_HOJA, BORRAR, BORRADA }

    /** Sin el detalle del conflicto ni el último error. */
    public VentaFila(int idVFila, int idVenta, String orderId, Integer idFila, String sku, int cantidad, int orden,
                     EstadoFila estado, String skuHoja, Integer cantidadHoja, LocalDateTime pendienteDesde, int intentos,
                     LocalDateTime conflictoEn) {
        this(idVFila, idVenta, orderId, idFila, sku, cantidad, orden, estado, skuHoja, cantidadHoja, pendienteDesde, intentos,
                conflictoEn, null, null, null);
    }

    public boolean pendiente() { return pendienteDesde != null; }

    public boolean esMovil() { return idFila != null; }
}
