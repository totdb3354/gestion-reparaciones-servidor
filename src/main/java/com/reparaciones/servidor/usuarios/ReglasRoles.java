package com.reparaciones.servidor.usuarios;

import com.reparaciones.servidor.security.Rol;

import java.util.Set;

/**
 * Reglas de la gestión de usuarios con roles que se suman (spec 2026-12-03 §5.5). Puras: cada una devuelve el mensaje
 * del rechazo o null si se puede.
 *
 * El rol ADMIN no se gestiona desde la aplicación (decisión del 04/12/2026, como hasta ahora, que no se creaba desde
 * ella): ni se da ni se quita, y a un admin no se le desactiva ni se le elimina. Se hace a mano, con el procedimiento
 * documentado. A un admin sí se le puede añadir o quitar TECNICO.
 */
public final class ReglasRoles {

    public static final String MSG_SIN_ROLES   = "Elige al menos un rol.";
    public static final String MSG_ADMIN_FUERA = "El rol de administrador no se da ni se quita desde la aplicación.";
    public static final String MSG_ADMIN_FIJO  = "Un administrador no se desactiva ni se elimina desde la aplicación.";

    private ReglasRoles() {}

    /** Alta: al menos un rol, y ninguno ADMIN. */
    public static String validarAlta(Set<Rol> roles) {
        if (roles.isEmpty()) return MSG_SIN_ROLES;
        if (roles.contains(Rol.ADMIN)) return MSG_ADMIN_FUERA;
        return null;
    }

    /**
     * @param pendientes trabajos sin terminar en su ficha de técnico (reparaciones, glass y pulidos)
     */
    public static String comprobarCambio(Set<Rol> antes, Set<Rol> despues, int pendientes) {
        if (despues.isEmpty()) return MSG_SIN_ROLES;
        if (antes.contains(Rol.ADMIN) != despues.contains(Rol.ADMIN)) return MSG_ADMIN_FUERA;
        if (antes.contains(Rol.TECNICO) && !despues.contains(Rol.TECNICO) && pendientes > 0) {
            return pendientes == 1
                    ? "Tiene 1 trabajo sin terminar: reasígnalo antes de quitarle Técnico."
                    : "Tiene " + pendientes + " trabajos sin terminar: reasígnalos antes de quitarle Técnico.";
        }
        return null;
    }

    /** Desactivar o eliminar: nunca a un admin (tampoco a uno mismo, que siempre es admin: solo ellos gestionan). */
    public static String comprobarDesactivarOEliminar(Set<Rol> marcados) {
        return marcados.contains(Rol.ADMIN) ? MSG_ADMIN_FIJO : null;
    }
}
