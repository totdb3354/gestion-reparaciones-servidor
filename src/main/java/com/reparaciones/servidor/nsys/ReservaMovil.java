package com.reparaciones.servidor.nsys;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

/** La reserva de Pedidos de un movil del stock (1.1.0, «Ver reservados»): el pedido (Amazon sin asociar: nulo), el cliente (webs y
 *  Simulador: el de la fila; Amazon: nulo), el canal de la fila, cuando se reservo y (1.2.0) el aviso
 *  de su fila de Pedidos (nulo si no hay nada que avisar). */
public record ReservaMovil(@Schema(nullable = true) String pedido, @Schema(nullable = true) String cliente,
                           @Schema(nullable = true) String canal, LocalDateTime desde,
                           @Schema(nullable = true) AvisoReserva aviso) {}
