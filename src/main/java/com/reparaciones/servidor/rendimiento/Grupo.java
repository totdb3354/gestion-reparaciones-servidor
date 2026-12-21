package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Papel;

/** Grupo del técnico en el rendimiento (spec 2026-12-17-carga-por-puntos §9.3, D12 y D13; decisión de Imad del 18/12):
 *  todos en un solo equipo (Taller) y el apoyo aparte, como las horas extra.
 *
 *  <p>PUENTE hasta que las Estadísticas de la 1.15.0 pasen a un solo equipo: la columna {@code Tecnico.PAPEL_ESTADISTICA}
 *  guarda aún los cinco papeles de {@link Papel} y el grupo sale de ellos ({@link #de}). Esa tarea convierte la columna a
 *  {@code ENUM('TALLER','APOYO')}, deja un solo enum y borra {@link #de(String)} para los cinco valores. */
public enum Grupo {
    TALLER, APOYO;

    /** Entra en el rendimiento del equipo: nivel propio, media, mejor, mediana, objetivo y colores. */
    public boolean cuentaEnEquipo() { return this == TALLER; }

    /** El grupo de un papel: reparación y cristal son el taller; apoyo, posventa (fuera hasta que el ERP tenga las
     *  revisiones) y «no cuenta» van con el apoyo (§9.3). */
    public static Grupo de(Papel p) {
        return p == Papel.REPARACION || p == Papel.CRISTAL ? TALLER : APOYO;
    }

    /** El grupo de lo guardado en la columna o en {@code Objetivo_mes.PAPEL}: {@code TALLER} o {@code APOYO} tal cual, uno
     *  de los cinco papeles de la 1.15.0 por {@link #de(Papel)}, y {@code null} (sin fila) como el valor por defecto,
     *  Taller. Un valor desconocido es un error. */
    public static Grupo de(String guardado) {
        if (guardado == null) return TALLER;
        for (Grupo g : values()) if (g.name().equals(guardado)) return g;
        return de(Papel.valueOf(guardado));
    }
}
