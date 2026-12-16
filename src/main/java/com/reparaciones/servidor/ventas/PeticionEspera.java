package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

/** Cuerpo de PUT /api/ventas/simulador/pedidos/{orderId}/espera: true pone el pedido en espera, false la quita. Obligatorio (nulo es 400). */
public record PeticionEspera(@Schema(nullable = true) Boolean espera) {}
