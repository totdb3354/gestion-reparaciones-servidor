package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

/** Cuerpo de PUT /api/ventas/simulador/lineas/{idFila}/ok: true da el OK (exige el IMEI), false lo quita. Obligatorio (nulo es 400). */
public record PeticionOk(@Schema(nullable = true) Boolean ok) {}
