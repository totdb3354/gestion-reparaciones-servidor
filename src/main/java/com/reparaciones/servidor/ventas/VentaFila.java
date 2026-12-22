package com.reparaciones.servidor.ventas;

import java.time.LocalDateTime;

/** Una fila de «Registro actividad» que crea y gobierna el ERP (tabla Venta_fila). {@code conflictoCol} y {@code conflictoHoja}:
 *  la columna en conflicto (A, G, H, L, M o «*» = posible fila equivocada) y lo que había en la hoja (en «*», el número de fila, o «escrita/marca» si se escribió en una y su marca está en otra);
 *  {@code ultimoError}: el último fallo al escribirla. {@code forzarBorrado}: una persona la volvió a quitar cuando no se encontraba
 *  su marca (error final): si sigue sin marca, se da por borrada aunque quede una fila sin marca de su pedido y su SKU. */
public record VentaFila(int idVFila, int idVenta, String orderId, Integer idFila, String sku, int cantidad, int orden,
                        EstadoFila estado, String skuHoja, Integer cantidadHoja, LocalDateTime pendienteDesde, int intentos,
                        LocalDateTime conflictoEn, String conflictoCol, String conflictoHoja, String ultimoError, boolean forzarBorrado) {
    public enum EstadoFila { CREAR, EN_HOJA, BORRAR, BORRADA }

    /** Sin quitar sin marca. */
    public VentaFila(int idVFila, int idVenta, String orderId, Integer idFila, String sku, int cantidad, int orden,
                     EstadoFila estado, String skuHoja, Integer cantidadHoja, LocalDateTime pendienteDesde, int intentos,
                     LocalDateTime conflictoEn, String conflictoCol, String conflictoHoja, String ultimoError) {
        this(idVFila, idVenta, orderId, idFila, sku, cantidad, orden, estado, skuHoja, cantidadHoja, pendienteDesde, intentos,
                conflictoEn, conflictoCol, conflictoHoja, ultimoError, false);
    }

    /** Sin el detalle del conflicto ni el último error. */
    public VentaFila(int idVFila, int idVenta, String orderId, Integer idFila, String sku, int cantidad, int orden,
                     EstadoFila estado, String skuHoja, Integer cantidadHoja, LocalDateTime pendienteDesde, int intentos,
                     LocalDateTime conflictoEn) {
        this(idVFila, idVenta, orderId, idFila, sku, cantidad, orden, estado, skuHoja, cantidadHoja, pendienteDesde, intentos,
                conflictoEn, null, null, null, false);
    }

    public boolean pendiente() { return pendienteDesde != null; }

    public boolean esMovil() { return idFila != null; }
}
