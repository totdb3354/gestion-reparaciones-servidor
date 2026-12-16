package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

/** Cuerpo de PUT /api/ventas/simulador/lineas/{idFila}/nota (hasta 60, no un IMEI) y de PUT .../pedidos/{orderId}/nota (hasta 200).
 *  Se recorta; nula o vacia la quita. */
public record PeticionNota(@Schema(nullable = true) String nota) {}
