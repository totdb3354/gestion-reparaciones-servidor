package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

/** Cuerpo de POST /api/ventas/simulador/lineas/{idFila}/conflicto: HOJA (vale lo del Simulador) o ERP (se vuelve a escribir lo del ERP). */
public record PeticionConflicto(@Schema(nullable = true, allowableValues = {"HOJA", "ERP"}) String quedarse) {}
