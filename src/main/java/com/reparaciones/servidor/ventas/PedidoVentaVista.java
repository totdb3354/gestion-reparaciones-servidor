package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** Un pedido del «Registro actividad» como bloque de la vista Simulador: cabecera, lineas de movil y complementos. */
public record PedidoVentaVista(String orderId, String cliente, @Schema(nullable = true) LocalDate fecha, String origen,
                               @Schema(nullable = true) String idMarketplace, @Schema(nullable = true) String lineaFact,
                               @Schema(nullable = true) String formaPago, boolean facturado, boolean enEspera,
                               @Schema(nullable = true) String nota, List<LineaVentaVista> lineas, List<ComplementoVista> complementos) {}
