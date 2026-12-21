package com.reparaciones.servidor.model;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** Respuesta del login. Mismo JSON que el Map anterior; tipada para el contrato OpenAPI. Desde la 1.4.0 lleva
 *  {@code roles} (los efectivos: con ADMIN va también LOGISTICA) y {@code nombre} (nombre visible de la persona);
 *  {@code rol} es el equivalente de la 1.3.1, solo para poder volver atrás (spec 2026-12-03 §5.3). {@code color} es el
 *  color de la cuenta, null si no ha elegido (azul; spec 2026-12-18-color-cuenta). */
public record LoginResponse(int idUsu, String nombreUsuario, String rol,
                            @Schema(nullable = true) Integer idTec, String token,
                            boolean passwordTemporal, String nombre, List<String> roles,
                            @Schema(nullable = true) String color) {}
