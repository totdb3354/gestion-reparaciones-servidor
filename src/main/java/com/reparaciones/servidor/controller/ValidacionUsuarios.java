package com.reparaciones.servidor.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;


/** Reglas del alta de usuarios y técnicos y del cambio de contraseña que hasta el sub-proyecto 6 solo aplicaba el
 *  cliente JavaFX (spec 6 §4.1, §4.2 y §4.4). Mismos textos que el cliente cuando existen. Un 422 se lanza siempre
 *  antes de escribir y de registrar log. La usan UsuarioController y AuthController. */
public final class ValidacionUsuarios {

    private ValidacionUsuarios() {}

    public static final String MSG_CAMPOS         = "Todos los campos son obligatorios.";
    public static final String MSG_USUARIO_LARGO  = "El nombre de usuario no puede superar 50 caracteres.";
    public static final String MSG_TECNICO_LARGO  = "El nombre del técnico no puede superar 100 caracteres.";
    public static final String MSG_NOMBRE_LARGO   = "El nombre no puede superar 100 caracteres.";
    public static final String MSG_ROL            = "Rol no permitido.";

    static final String MSG_NO_ENCONTRADO  = "Técnico no encontrado.";
    static final String MSG_RELLENA        = "Rellena todos los campos.";

    /** 409 del borrado con datos asociados: el mismo texto que la cabecera del aviso del cliente (RegisterController :224). */
    public static String msgTieneReferencias(String nombreTecnico) {
        return "\"" + nombreTecnico + "\" tiene reparaciones asociadas.";
    }

    /** Orden del alta: campos → 50 → 100 → rol; para en el primero. Los nombres llegan ya recortados (null si venían
     *  null). La contraseña ya no llega: la genera el servidor. {@code rol} null vale TECNICO. */
    static void validarAlta(String nombreTecnico, String nombreUsuario, String rol) {
        if (vacio(nombreTecnico) || vacio(nombreUsuario)) throw regla(MSG_CAMPOS);
        if (nombreUsuario.length() > 50) throw regla(MSG_USUARIO_LARGO);
        if (nombreTecnico.length() > 100) throw regla(MSG_TECNICO_LARGO);
        if (rol != null && !esRolDeAltaAntigua(rol)) throw regla(MSG_ROL);
    }

    /** Alta de la pantalla de Técnicos (hasta la 1.4.0): los dos roles del combo, técnico o supertécnico (nombres de la
     *  1.3.1); ADMIN no se crea desde ahí. */
    static boolean esRolDeAltaAntigua(String rol) {
        try {
            return !com.reparaciones.servidor.security.RolesEfectivos.desdeAntiguo(rol)
                    .contains(com.reparaciones.servidor.security.Rol.ADMIN);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Alta de Gestión › Usuarios (1.4.0): campos → 50 → 100. Los nombres llegan ya recortados. */
    public static void validarNombres(String nombre, String nombreUsuario) {
        if (vacio(nombre) || vacio(nombreUsuario)) throw regla(MSG_CAMPOS);
        if (nombreUsuario.length() > 50) throw regla(MSG_USUARIO_LARGO);
        if (nombre.length() > 100) throw regla(MSG_NOMBRE_LARGO);
    }

    /** Cambiar contraseña: alguna vacía o ausente → "Rellena todos los campos.". El resto de reglas de la nueva las
     *  aplica {@link com.reparaciones.servidor.security.PoliticaPassword}. La confirmación no llega al servidor. */
    static void validarCambioPassword(String passwordActual, String passwordNueva) {
        if (vacio(passwordActual) || vacio(passwordNueva)) throw regla(MSG_RELLENA);
    }

    private static boolean vacio(String s) {
        return s == null || s.isEmpty();
    }

    public static ResponseStatusException regla(String mensaje) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, mensaje);
    }
}
