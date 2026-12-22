package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/** Una linea que no es un movil (envio, garantia, caja). {@code idVFila}: su fila del ERP (nulo si no es de un pedido del ERP);
 *  {@code porCrear}: aun no esta en la hoja; {@code porBorrar}: se ha quitado y el volcador aun no la ha borrado de la hoja (como en
 *  {@link LineaVentaVista}). {@code avisoHoja}: como en {@link LineaVentaVista}; un complemento quitado solo sale si lo tiene
 *  (conflicto o error final al borrarlo de la hoja), para que se vea y se pueda volver a quitar. Si la web lo devuelve al editar, se
 *  ignora. */
public record ComplementoVista(String sku, @Schema(nullable = true) Integer cantidad, @Schema(nullable = true) BigDecimal precio,
                               @Schema(nullable = true) Integer idVFila, boolean porCrear, boolean porBorrar,
                               @Schema(nullable = true) String avisoHoja) {}
