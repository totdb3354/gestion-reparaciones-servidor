package com.reparaciones.servidor.rendimiento;

import java.time.LocalDate;

/** El resultado de un día cerrado de un técnico, tal como lo enseñaba el panel (tabla {@code Progreso_dia}, spec
 *  2026-12-29-progreso-tecnicos §3). pct y pctPendiente van ya redondeados con {@link #redondeado}; puntos y cien son internos: nunca
 *  viajan a la vista del técnico. */
public record FotoDia(int idTec, LocalDate fecha, int pct, int pctPendiente, boolean conObjetivo, double horas, double puntos,
                      double cien) {

    /** El redondeo del panel de carga ({@code Math.round} de la web): 99,5 es 100 y 99,49 es 99. */
    public static int redondeado(double pct) {
        return (int) Math.round(pct);
    }
}
