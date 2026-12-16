package com.reparaciones.servidor.ventas;

import java.time.LocalDateTime;

/** Lo que el ERP sabe de una linea frente a la hoja (fila de Venta_linea). */
public record EstadoLinea(int idFila, int idVenta, String orderId, String sku, int ordenSku,
                          String lHoja, boolean okHoja, String lErp, Boolean okErp, LocalDateTime okEn,
                          LocalDateTime pendienteDesde, int intentos, LocalDateTime conflictoEn, String conflictoHoja,
                          String conflictoCol) {
    public boolean pendiente() { return pendienteDesde != null; }
    public boolean enConflicto() { return conflictoEn != null; }
}
