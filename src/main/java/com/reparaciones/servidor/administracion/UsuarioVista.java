package com.reparaciones.servidor.administracion;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** Una persona en Gestión › Usuarios (1.4.0): sus roles marcados (ADMIN sin la LOGISTICA que incluye) y, si tiene ficha
 *  de técnico, su marca de glass y su papel en estadísticas (1.15.0; el grupo del rendimiento, Taller o Apoyo, sale de él
 *  hasta que las estadísticas pasen a un solo equipo: spec 2026-12-17-carga-por-puntos §9.3). Desde la 1.11.0, si hoy
 *  tiene un horario propio, desde cuándo y sus días (dos campos sueltos y no un objeto: un $ref no puede ser nulo en el
 *  contrato OpenAPI 3.0). Con la carga por puntos, si hoy no viene y su próximo tramo de días que no viene (§17), también
 *  en campos sueltos. {@code ausenciaDesde} empieza como muy pronto hoy, a propósito: la lista lee los días de hoy en
 *  adelante, así que un tramo que empezó antes sale desde hoy («no viene hasta el …»). No es el principio real del tramo;
 *  ese está en el calendario ({@code GET /api/usuarios/{idUsu}/ausencias}). */
public record UsuarioVista(int idUsu, String nombre, String nombreUsuario, List<String> roles, boolean activo,
                           @Schema(nullable = true) Integer idTec,
                           @Schema(nullable = true) Boolean esGlass,
                           @Schema(nullable = true, allowableValues = {"REPARACION", "CRISTAL", "POSVENTA", "APOYO", "NO_CUENTA"})
                           String papelEstadistica,
                           @Schema(nullable = true) java.time.LocalDate horarioDesde,
                           @Schema(nullable = true) List<DiaHorario> horarioDias,
                           boolean ausenteHoy,
                           @Schema(nullable = true) java.time.LocalDate ausenciaDesde,
                           @Schema(nullable = true) java.time.LocalDate ausenciaHasta) {

    /** La misma persona con su horario propio vigente hoy. */
    public UsuarioVista conHorario(java.time.LocalDate desde, List<DiaHorario> dias) {
        return new UsuarioVista(idUsu, nombre, nombreUsuario, roles, activo, idTec, esGlass, papelEstadistica,
                desde, dias, ausenteHoy, ausenciaDesde, ausenciaHasta);
    }

    /** La misma persona con sus días que no viene: si hoy está marcado y el tramo de hoy o el siguiente (spec
     *  2026-12-17-carga-por-puntos §17). */
    public UsuarioVista conAusencia(boolean hoy, java.time.LocalDate desde, java.time.LocalDate hasta) {
        return new UsuarioVista(idUsu, nombre, nombreUsuario, roles, activo, idTec, esGlass, papelEstadistica,
                horarioDesde, horarioDias, hoy, desde, hasta);
    }
}
