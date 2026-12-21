package com.reparaciones.servidor.controller;

import java.util.List;

/**
 * Colores de la cuenta (spec 2026-12-18-color-cuenta): los 6 ids que acepta {@code PUT /api/usuarios/yo/color}. «azul» es el
 * de siempre y se guarda como NULL (no ha elegido). La web tiene la misma lista en {@code shared/tema/colores.ts}.
 */
public final class ColoresCuenta {

    public static final String POR_DEFECTO = "azul";
    public static final List<String> IDS = List.of("azul", "verde", "petroleo", "granate", "berenjena", "grafito");
    public static final String MSG_NO_VALIDO = "Color no válido.";

    private ColoresCuenta() {}

    public static boolean valido(String color) {
        return color != null && IDS.contains(color);
    }

    /** Lo que se guarda en Usuario.COLOR: null para el azul. */
    public static String aGuardar(String color) {
        return POR_DEFECTO.equals(color) ? null : color;
    }
}
