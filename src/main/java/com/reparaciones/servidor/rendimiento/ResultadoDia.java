package com.reparaciones.servidor.rendimiento;

/** Qué hace un día cerrado con la racha (spec 2026-12-29-progreso-tecnicos §4). Solo SUMA suma y solo CORTA corta; los demás son
 *  neutros y dicen por qué. Puro. */
public enum ResultadoDia {
    SUMA, CORTA, TERMINADO, NO_VINO, FESTIVO, NO_LABORABLE, SIN_OBJETIVO, SIN_FOTO;

    public boolean neutro() {
        return this != SUMA && this != CORTA;
    }

    /** Lo que se sabe hoy de ese día para ese técnico: festivo, con franja en su horario (de lunes a viernes) y si no vino. */
    public record Situacion(boolean festivo, boolean conFranja, boolean ausente) {}

    /** @param foto la del día, o null si no se guardó */
    public static ResultadoDia de(Situacion s, FotoDia foto) {
        if (!s.conFranja()) return NO_LABORABLE;
        if (s.festivo()) return FESTIVO;
        if (s.ausente()) return NO_VINO;
        if (foto == null) return SIN_FOTO;
        if (!foto.conObjetivo()) return SIN_OBJETIVO;
        if (foto.pct() >= 100) return SUMA;
        return foto.pctPendiente() == 0 ? TERMINADO : CORTA;
    }
}
