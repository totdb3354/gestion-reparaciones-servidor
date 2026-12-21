package com.reparaciones.servidor.ventas;

import java.time.LocalDateTime;

/** Una fila de «Registro actividad» que crea y gobierna el ERP (tabla Venta_fila). */
public record VentaFila(int idVFila, int idVenta, String orderId, Integer idFila, String sku, int cantidad, int orden,
                        EstadoFila estado, String skuHoja, Integer cantidadHoja, LocalDateTime pendienteDesde, int intentos,
                        LocalDateTime conflictoEn) {
    public enum EstadoFila { CREAR, EN_HOJA, BORRAR, BORRADA }

    public boolean pendiente() { return pendienteDesde != null; }

    public boolean esMovil() { return idFila != null; }
}
