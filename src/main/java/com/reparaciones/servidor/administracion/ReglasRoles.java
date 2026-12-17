package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.security.Rol;

import java.util.Set;

/**
 * Reglas de la gestión de usuarios con roles que se suman (spec 2026-12-03 §5.5). Puras: cada una devuelve el mensaje
 * del rechazo o null si se puede.
 *
 * Los administradores no se gestionan desde la aplicación (decisión del 04/12/2026; como hasta ahora, que ni se creaban
 * ni salían en la lista): el rol ADMIN no se da, y sobre un admin no se cambia nada (roles, activo, borrado). Se hace a
 * mano, con el procedimiento documentado.
 */
public final class ReglasRoles {

    public static final String MSG_SIN_ROLES   = "Elige al menos un rol.";
    public static final String MSG_ADMIN_FUERA = "El rol de administrador no se da desde la aplicación.";
    public static final String MSG_ADMIN_FIJO  = "Un administrador se gestiona fuera de la aplicación.";

    public static final String MSG_RENDIMIENTO_CON_TECNICO =
            "Rendimiento no se puede dar a un técnico: los técnicos no ven los puntos.";

    private ReglasRoles() {}

    /** Alta: al menos un rol, ninguno ADMIN y nunca TECNICO con RENDIMIENTO. */
    public static String validarAlta(Set<Rol> roles) {
        if (roles.isEmpty()) return MSG_SIN_ROLES;
        if (roles.contains(Rol.ADMIN)) return MSG_ADMIN_FUERA;
        if (roles.contains(Rol.TECNICO) && roles.contains(Rol.RENDIMIENTO)) return MSG_RENDIMIENTO_CON_TECNICO;
        return null;
    }

    /**
     * @param pendientes trabajos sin terminar en su ficha de técnico (reparaciones, glass y pulidos)
     */
    public static String comprobarCambio(Set<Rol> antes, Set<Rol> despues, int pendientes) {
        if (antes.contains(Rol.ADMIN)) return MSG_ADMIN_FIJO;
        if (despues.isEmpty()) return MSG_SIN_ROLES;
        if (despues.contains(Rol.ADMIN)) return MSG_ADMIN_FUERA;
        if (despues.contains(Rol.TECNICO) && despues.contains(Rol.RENDIMIENTO)) return MSG_RENDIMIENTO_CON_TECNICO;
        if (antes.contains(Rol.TECNICO) && !despues.contains(Rol.TECNICO) && pendientes > 0) {
            return pendientes == 1
                    ? "Tiene 1 trabajo sin terminar: reasígnalo antes de quitarle Técnico."
                    : "Tiene " + pendientes + " trabajos sin terminar: reasígnalos antes de quitarle Técnico.";
        }
        return null;
    }

    /** Activar, desactivar o eliminar: nunca a un admin (tampoco a uno mismo, que siempre es admin: solo ellos gestionan). */
    public static String comprobarQueNoEsAdmin(Set<Rol> marcados) {
        return marcados.contains(Rol.ADMIN) ? MSG_ADMIN_FIJO : null;
    }
}
