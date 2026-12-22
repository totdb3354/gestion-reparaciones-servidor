package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/** Una linea que no es un movil (envio, garantia, caja). {@code idVFila}: su fila del ERP (nulo si no es de un pedido del ERP);
 *  {@code porCrear}: aun no esta en la hoja. */
public record ComplementoVista(String sku, @Schema(nullable = true) Integer cantidad, @Schema(nullable = true) BigDecimal precio,
                               @Schema(nullable = true) Integer idVFila, boolean porCrear) {}
