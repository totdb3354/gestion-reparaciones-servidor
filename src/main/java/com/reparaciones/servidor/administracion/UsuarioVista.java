package com.reparaciones.servidor.administracion;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** Una persona en Gestión › Usuarios (1.4.0): sus roles marcados (ADMIN sin la LOGISTICA que incluye) y, si tiene ficha
 *  de técnico, su marca de glass y su papel en estadísticas (1.15.0). Desde la 1.11.0, si hoy tiene un horario propio, desde cuándo y sus
 *  días (dos campos sueltos y no un objeto: un $ref no puede ser nulo en el contrato OpenAPI 3.0). */
public record UsuarioVista(int idUsu, String nombre, String nombreUsuario, List<String> roles, boolean activo,
                           @Schema(nullable = true) Integer idTec,
                           @Schema(nullable = true) Boolean esGlass,
                           @Schema(nullable = true, allowableValues = {"REPARACION", "CRISTAL", "POSVENTA", "APOYO", "NO_CUENTA"})
                           String papelEstadistica,
                           @Schema(nullable = true) java.time.LocalDate horarioDesde,
                           @Schema(nullable = true) List<DiaHorario> horarioDias) {

    /** La misma persona con su horario propio vigente hoy. */
    public UsuarioVista conHorario(java.time.LocalDate desde, List<DiaHorario> dias) {
        return new UsuarioVista(idUsu, nombre, nombreUsuario, roles, activo, idTec, esGlass, papelEstadistica, desde, dias);
    }
}
