package com.reparaciones.servidor.estadisticas;

/** Grupo del técnico (Tecnico.PAPEL_ESTADISTICA; spec 2026-12-17-carga-por-puntos §9.3, D12 y D13; Imad 18/12 y 21/12):
 *  un solo equipo, el Taller, y el apoyo aparte, como las horas extra. Lo usan las estadísticas de la 1.15.0 y el
 *  rendimiento. Glass, marco y láser se igualan cada mes con la reparación (§10.3), así que no hay «línea de cristal». */
public enum Papel {
    TALLER, APOYO;

    /** Entra en el rendimiento del equipo: nivel, media, mejor, mediana, objetivo, colores y ritmo. */
    public boolean cuentaEnEquipo() { return this == TALLER; }

    /** Lo guardado en Tecnico.PAPEL_ESTADISTICA u Objetivo_mes.PAPEL; null (sin fila) es Taller, el valor por defecto.
     *  Un valor desconocido es un error. */
    public static Papel de(String guardado) { return guardado == null ? TALLER : valueOf(guardado); }
}
