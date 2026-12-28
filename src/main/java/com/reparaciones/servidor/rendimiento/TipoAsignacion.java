package com.reparaciones.servidor.rendimiento;

/** Tipos de asignación con estimación propia (spec 2026-12-17-carga-por-puntos §6). La clase es la de los trabajos que deja. */
public enum TipoAsignacion {
    NORMAL('R'), CHASIS('R'), GLASS('G'), PULIDO('P');

    private final char clase;

    TipoAsignacion(char clase) { this.clase = clase; }

    public char clase() { return clase; }

    public static TipoAsignacion de(String idRep, boolean esChasis) {
        if (idRep.startsWith("AG")) return GLASS;
        if (idRep.startsWith("AP")) return PULIDO;
        return esChasis ? CHASIS : NORMAL;
    }
}
