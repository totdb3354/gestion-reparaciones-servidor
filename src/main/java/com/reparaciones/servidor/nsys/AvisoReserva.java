package com.reparaciones.servidor.nsys;

import io.swagger.v3.oas.annotations.media.Schema;

/** 1.2.0: el aviso de la fila de Pedidos de una reserva, para colorear RESERVADO en Stock; los trabajos van en MovilStock.trabajos. */
public record AvisoReserva(@Schema(nullable = true) String nivel, @Schema(nullable = true) String motivo,
                           @Schema(nullable = true) String sim, boolean na, boolean ms, @Schema(nullable = true) String dato) {}
