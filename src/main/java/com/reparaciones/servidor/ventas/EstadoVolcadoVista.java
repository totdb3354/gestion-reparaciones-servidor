package com.reparaciones.servidor.ventas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/** Como va el volcado a la hoja. {@code escribir}: fase 2 encendida. {@code ultimaLectura}: ultima lectura buena de Pedidos (que
 *  lee el Simulador). {@code pendientes}: lineas por volcar en la ultima pasada; {@code pendientesViejas}: las que llevan mas de
 *  15 minutos esperando (lineas y filas del ERP por crear, borrar o cambiar en la hoja). */
public record EstadoVolcadoVista(boolean escribir, @Schema(nullable = true) LocalDateTime ultimaLectura,
                                 @Schema(nullable = true) LocalDateTime ultimaPasadaBuena, @Schema(nullable = true) String ultimoError,
                                 int pendientes, int pendientesViejas) {}
