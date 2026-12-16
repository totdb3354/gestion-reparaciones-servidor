package com.reparaciones.servidor.estadisticas;

/** Indicadores de un ámbito en un periodo (spec §5.6). Sin redondear: la web da el formato. */
public record Kpi(int telefonos, int telefonosTotal, int telefonosSoloExtra, int telefonosExtra, int telefonosApoyo,
                  double jornadas, double horasOrdinarias, double puntos, double puntosExtra, double horasExtra,
                  int tecnicosConExtra, int diasTrabajados, int diasConTrabajo, int diasConExtra,
                  Double telPorJornada, Double puntosPorTelefono, Double puntosPorJornada, Double puntosPorHora,
                  Double puntosPorHoraExtra, Double pctPuntosExtra) {

    public static final Kpi VACIO = new Kpi(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, null, null, null, null, null);
}
