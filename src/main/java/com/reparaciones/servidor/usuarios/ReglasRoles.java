package com.reparaciones.servidor.usuarios;

import com.reparaciones.servidor.security.Rol;

import java.util.Set;

/**
 * Reglas de la gestión de usuarios con roles que se suman (spec 2026-12-03 §5.5). Puras: cada una devuelve el mensaje
 * del rechazo (409, o 422 en {@link #validar}) o null si se puede. Quien llama sabe el estado de la base.
 */
public final class ReglasRoles {

    public static final String MSG_SIN_ROLES      = "Elige al menos un rol.";
    public static final String MSG_QUITARSE_ADMIN = "No puedes quitarte el rol de administrador a ti mismo.";
    public static final String MSG_ULTIMO_ADMIN   = "Tiene que quedar al menos un administrador activo.";
    public static final String MSG_DESACTIVARSE   = "No puedes desactivar tu propia cuenta.";
    public static final String MSG_ELIMINARSE     = "No puedes eliminar tu propia cuenta.";

    private ReglasRoles() {}

    public static String validar(Set<Rol> roles) {
        return roles.isEmpty() ? MSG_SIN_ROLES : null;
    }

    /**
     * @param objetivo            usuario al que se le cambian los roles
     * @param quien               usuario que los cambia
     * @param pendientes          trabajos sin terminar en su ficha de técnico (reparaciones, glass y pulidos)
     * @param otrosAdminsActivos  administradores activos distintos del objetivo
     * @param objetivoActivo      si el objetivo está activo
     */
    public static String comprobarCambio(int objetivo, int quien, Set<Rol> antes, Set<Rol> despues, int pendientes,
                                         int otrosAdminsActivos, boolean objetivoActivo) {
        if (antes.contains(Rol.TECNICO) && !despues.contains(Rol.TECNICO) && pendientes > 0) {
            return pendientes == 1
                    ? "Tiene 1 trabajo sin terminar: reasígnalo antes de quitarle Técnico."
                    : "Tiene " + pendientes + " trabajos sin terminar: reasígnalos antes de quitarle Técnico.";
        }
        boolean quitaAdmin = antes.contains(Rol.ADMIN) && !despues.contains(Rol.ADMIN);
        if (quitaAdmin && objetivo == quien) return MSG_QUITARSE_ADMIN;
        if (quitaAdmin && objetivoActivo && otrosAdminsActivos == 0) return MSG_ULTIMO_ADMIN;
        return null;
    }

    public static String comprobarDesactivar(int objetivo, int quien, boolean objetivoEsAdmin, int otrosAdminsActivos) {
        if (objetivo == quien) return MSG_DESACTIVARSE;
        if (objetivoEsAdmin && otrosAdminsActivos == 0) return MSG_ULTIMO_ADMIN;
        return null;
    }

    public static String comprobarEliminar(int objetivo, int quien, boolean objetivoEsAdminActivo, int otrosAdminsActivos) {
        if (objetivo == quien) return MSG_ELIMINARSE;
        if (objetivoEsAdminActivo && otrosAdminsActivos == 0) return MSG_ULTIMO_ADMIN;
        return null;
    }
}
