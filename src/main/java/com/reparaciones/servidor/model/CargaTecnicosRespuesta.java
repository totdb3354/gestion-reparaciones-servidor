package com.reparaciones.servidor.model;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Carga diaria por técnico en los dos alcances a la vez (spec 3a §5): la ventana del cliente
 * alterna Pedidos|Total sin volver al servidor, así que se mandan juntos.
 */
public record CargaTecnicosRespuesta(List<FilaCarga> pedidos, List<FilaCarga> total) {

    /** Una fila: el técnico y sus porcentajes del día ya escalados a SU jornada de hoy. horasHoy: esas horas (0 = no
     *  trabaja hoy); horarioPropio: si hoy tiene un horario propio (1.11.0). Desde la carga por puntos (spec
     *  2026-12-17-carga-por-puntos §11.4), los % salen de los puntos; los cinco últimos campos solo van con el rol
     *  RENDIMIENTO (null para los demás). ausente: hoy no viene (spec §12.1); va con los % a 0 y sin puntos. */
    public record FilaCarga(int idTec, String nombre, double pctHecho, double pctPendiente,
                            DesgloseDto hecho, DesgloseDto pendiente, boolean sinJornada,
                            double horasHoy, boolean horarioPropio,
                            @Schema(nullable = true) Double puntosHecho,
                            @Schema(nullable = true) Double puntosPendiente,
                            @Schema(nullable = true) Double puntosCien,
                            @Schema(nullable = true) Double objetivoDia,
                            @Schema(nullable = true) Boolean usaMediana,
                            boolean ausente) {}

    /** Recuento por tipo de trabajo dentro de un tramo (hecho o pendiente). */
    public record DesgloseDto(int normales, int chasis, int porCerrar, int glass, int enEsperaPieza) {}
}
