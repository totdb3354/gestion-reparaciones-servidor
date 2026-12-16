package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;

/** Una linea que no es un movil (envio, garantia, caja): solo se enseña. */
public record ComplementoVista(String sku, @Schema(nullable = true) Integer cantidad, @Schema(nullable = true) BigDecimal precio) {}
