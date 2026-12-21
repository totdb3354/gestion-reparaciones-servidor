package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Schema;

/** Indicadores de un ámbito en un periodo (spec §5.6). Sin redondear: la web da el formato. */
@Schema(name = "KpiEstadisticas")
public record Kpi(int telefonos, int telefonosTotal, int telefonosSoloExtra, int telefonosExtra, int telefonosApoyo,
                  double jornadas, double horasOrdinarias, double puntos, double puntosExtra, double horasExtra,
                  int tecnicosConExtra, int diasTrabajados, int diasConTrabajo, int diasConExtra,
                  @Schema(nullable = true) Double telPorJornada, @Schema(nullable = true) Double puntosPorTelefono, @Schema(nullable = true) Double puntosPorJornada, @Schema(nullable = true) Double puntosPorHora,
                  @Schema(nullable = true) Double puntosPorHoraExtra, @Schema(nullable = true) Double pctPuntosExtra) {

    public static final Kpi VACIO = new Kpi(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null, null, null, null, null);
}
