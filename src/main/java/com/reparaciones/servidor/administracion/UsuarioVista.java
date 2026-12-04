package com.reparaciones.servidor.administracion;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** Una persona en Gestión › Usuarios (1.4.0): sus roles marcados (ADMIN sin la LOGISTICA que incluye) y, si tiene ficha
 *  de técnico, sus marcas de glass y estadísticas. */
public record UsuarioVista(int idUsu, String nombre, String nombreUsuario, List<String> roles, boolean activo,
                           @Schema(nullable = true) Integer idTec,
                           @Schema(nullable = true) Boolean esGlass,
                           @Schema(nullable = true) Boolean esEstadistica) {}
