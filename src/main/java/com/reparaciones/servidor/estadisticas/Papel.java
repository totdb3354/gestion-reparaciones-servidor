package com.reparaciones.servidor.estadisticas;

/** Grupo del técnico en estadísticas (Tecnico.PAPEL_ESTADISTICA; spec §9.3, decisión de Imad del 18/12): todos en un solo
 *  equipo (Taller) y el apoyo aparte, como las horas extra. */
public enum Papel {
    TALLER, APOYO;

    /** Entra en el rendimiento del equipo: nivel propio, media, mejor, mediana, objetivo y colores. */
    public boolean cuentaEnEquipo() { return this == TALLER; }
}
