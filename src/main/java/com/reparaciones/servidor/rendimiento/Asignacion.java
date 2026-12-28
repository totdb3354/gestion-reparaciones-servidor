package com.reparaciones.servidor.rendimiento;

import java.time.LocalDateTime;

/** Una asignación A, AG o AP. Fechas en hora de Madrid; cerrada = null si sigue abierta. */
public record Asignacion(String idRep, int idTec, String imei, LocalDateTime asignada, LocalDateTime cerrada,
                         TipoAsignacion tipo, boolean enEspera, boolean conCliente) {}
