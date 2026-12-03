package com.reparaciones.servidor.security;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Regla única de las escrituras del formulario (spec web-formulario 2026-09-19 §5.1): el técnico de cada
 * trabajo es el del token y solo se trabaja sobre asignaciones propias. Igual para TECNICO y SUPERTECNICO.
 * El {@code idTec} que envíe el cliente en el cuerpo no interviene: los controllers usan el valor que
 * devuelve {@link #tecnicoEfectivo}.
 */
public final class PropiedadAsignacion {

    public static final String MSG_NO_ES_TUYA        = "Solo puedes trabajar sobre tus propias asignaciones";
    public static final String MSG_SOLO_LOGISTICA = "Solo logística puede corregir una reparación ya hecha";

    private PropiedadAsignacion() {}

    /**
     * @param principal   usuario del token (las rutas exigen sesión, nunca es nulo)
     * @param idTecDueno  ID_TEC de la asignación ({@code null} si la asignación no existe)
     * @return el técnico efectivo (siempre el del token)
     * @throws ResponseStatusException 403 (MSG_NO_ES_TUYA) si el token no tiene técnico o la asignación es de otro.
     *         Si {@code idTecDueno} es null NO lanza: deja que el DAO responda su 409 de "ya eliminada o completada".
     */
    public static int tecnicoEfectivo(UsuarioPrincipal principal, Integer idTecDueno) {
        Integer propio = principal.getIdTec();
        // 1.3.0: el trabajo propio es del rol TECNICO; una ficha de técnico sin el rol (un admin migrado) no basta.
        if (propio == null || !principal.tiene(Rol.TECNICO) || (idTecDueno != null && !idTecDueno.equals(propio))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_NO_ES_TUYA);
        }
        return propio;
    }

    /** @throws ResponseStatusException 403 (MSG_NO_ES_TUYA) sin el rol TECNICO o sin ficha de técnico: no tiene trabajo
     *  propio. Para comprobarlo antes de leer la asignación (1.3.0). */
    public static void exigirTrabajoPropio(UsuarioPrincipal principal) {
        if (principal.getIdTec() == null || !principal.tiene(Rol.TECNICO)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_NO_ES_TUYA);
        }
    }

    /** @throws ResponseStatusException 403 (MSG_SOLO_LOGISTICA) sin LOGISTICA (antes: si no era SUPERTECNICO; desde la
     *  1.3.0 también puede el ADMIN, que la incluye). */
    public static void exigirLogistica(UsuarioPrincipal principal) {
        if (!principal.tiene(Rol.LOGISTICA)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, MSG_SOLO_LOGISTICA);
        }
    }
}
