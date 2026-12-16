package com.reparaciones.servidor.model;

import java.util.List;

/**
 * Carga diaria por técnico en los dos alcances a la vez (spec 3a §5): la ventana del cliente
 * alterna Pedidos|Total sin volver al servidor, así que se mandan juntos.
 */
public record CargaTecnicosRespuesta(List<FilaCarga> pedidos, List<FilaCarga> total) {

    /** Una fila: el técnico y sus porcentajes del día ya escalados a SU jornada de hoy. horasHoy: esas horas (0 = no
     *  trabaja hoy); horarioPropio: si hoy tiene un horario propio en vez del del taller (1.11.0). */
    public record FilaCarga(int idTec, String nombre, double pctHecho, double pctPendiente,
                            DesgloseDto hecho, DesgloseDto pendiente, boolean sinJornada,
                            double horasHoy, boolean horarioPropio) {}

    /** Recuento por tipo de trabajo dentro de un tramo (hecho o pendiente). */
    public record DesgloseDto(int normales, int chasis, int porCerrar, int glass, int enEsperaPieza) {}
}
