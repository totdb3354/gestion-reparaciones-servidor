package com.reparaciones.servidor.estadisticas;

import java.time.LocalDateTime;

/** Una fila de la consulta: una pieza de un trabajo cerrado R, G o P (o el trabajo sin piezas, con tipo null).
 *  {@code cierre} ya en hora de Madrid. */
public record FilaTrabajo(String idRep, int idTec, String imei, LocalDateTime cierre, String tipo, String observaciones) {
    public char clase() { return idRep.charAt(0); }
}
