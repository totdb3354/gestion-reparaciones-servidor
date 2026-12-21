package com.reparaciones.servidor.estadisticas;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Un trabajo hecho a un teléfono (spec §5.1): lo que cuenta y puntúa. repTec/repTel, extra y puntos los ponen
 *  Reparaciones, Jornadas y Puntos. */
public record Evento(int idTec, String imei, LocalDateTime cierre, Tarea tarea, String detalle, String pieza, char clase,
                     String modelo, String repTec, String repTel, boolean extra, double puntos) {

    public LocalDate dia() { return cierre.toLocalDate(); }

    public Evento conReparacion(String repTec, String repTel) {
        return new Evento(idTec, imei, cierre, tarea, detalle, pieza, clase, modelo, repTec, repTel, extra, puntos);
    }

    public Evento conExtra(boolean extra) {
        return new Evento(idTec, imei, cierre, tarea, detalle, pieza, clase, modelo, repTec, repTel, extra, puntos);
    }

    public Evento conPuntos(double puntos) {
        return new Evento(idTec, imei, cierre, tarea, detalle, pieza, clase, modelo, repTec, repTel, extra, puntos);
    }

    public Evento conTarea(Tarea tarea) {
        return new Evento(idTec, imei, cierre, tarea, detalle, pieza, clase, modelo, repTec, repTel, extra, puntos);
    }
}
