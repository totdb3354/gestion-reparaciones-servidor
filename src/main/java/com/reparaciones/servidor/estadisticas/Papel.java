package com.reparaciones.servidor.estadisticas;

/** Papel en estadísticas de cada técnico (Tecnico.PAPEL_ESTADISTICA; spec D4). */
public enum Papel {
    REPARACION, CRISTAL, POSVENTA, APOYO, NO_CUENTA;

    /** Tiene objetivo y color de ritmo y entra en las medias de ritmo de su grupo. */
    public boolean cuentaEnRitmo() { return this == REPARACION || this == CRISTAL; }

    /** Grupo de comparación: «cristal», «reparacion» (también la posventa) o null (apoyo, no cuenta). */
    public String grupo() {
        return switch (this) {
            case CRISTAL -> "cristal";
            case REPARACION, POSVENTA -> "reparacion";
            default -> null;
        };
    }
}
