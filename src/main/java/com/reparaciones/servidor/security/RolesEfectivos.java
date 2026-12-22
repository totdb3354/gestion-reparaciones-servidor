package com.reparaciones.servidor.security;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Reglas de los roles que se suman (spec 2026-12-03 §3.2 y §4). Es el único sitio que sabe que ADMIN incluye LOGISTICA y RENDIMIENTO
 * (y nunca TECNICO) y cómo se traduce el rol único de antes: la columna {@code Usuario.ROL} y el claim «rol» de los
 * tokens de la 1.3.1, que se siguen escribiendo para poder volver atrás. Puro.
 */
public final class RolesEfectivos {

    private RolesEfectivos() {}

    /** Roles con los que se decide qué puede hacer alguien: los marcados y, si está ADMIN, también LOGISTICA y RENDIMIENTO. */
    public static Set<Rol> efectivos(Set<Rol> marcados) {
        EnumSet<Rol> r = marcados.isEmpty() ? EnumSet.noneOf(Rol.class) : EnumSet.copyOf(marcados);
        if (r.contains(Rol.ADMIN)) {
            r.add(Rol.LOGISTICA);
            r.add(Rol.RENDIMIENTO);
        }
        return Collections.unmodifiableSet(r);
    }

    /** Roles marcados equivalentes al rol único de la 1.3.1. */
    public static Set<Rol> desdeAntiguo(String rol) {
        if (rol == null) throw new IllegalArgumentException("Rol antiguo nulo");
        return switch (rol) {
            case "TECNICO" -> EnumSet.of(Rol.TECNICO);
            case "SUPERTECNICO" -> EnumSet.of(Rol.TECNICO, Rol.LOGISTICA);
            case "ADMIN" -> EnumSet.of(Rol.ADMIN);
            default -> throw new IllegalArgumentException("Rol antiguo desconocido: " + rol);
        };
    }

    /**
     * Valor de la columna {@code Usuario.ROL} (y del claim «rol») para poder volver a la 1.3.1. Solo LOGISTICA va como
     * SUPERTECNICO: en la 1.3.1, sin ficha de técnico, no recibe trabajo ni ve «Pendientes».
     */
    public static String haciaAntiguo(Set<Rol> marcados) {
        if (marcados.isEmpty()) throw new IllegalArgumentException("Sin roles");
        if (marcados.contains(Rol.ADMIN)) return "ADMIN";
        if (marcados.contains(Rol.LOGISTICA)) return "SUPERTECNICO";
        return "TECNICO";
    }

    /** Roles a partir de sus nombres; un nombre desconocido (también SUPERTECNICO, que ya no es un rol) es un error. */
    public static Set<Rol> desdeTextos(Collection<String> textos) {
        EnumSet<Rol> r = EnumSet.noneOf(Rol.class);
        for (String t : textos) {
            try {
                r.add(Rol.valueOf(t));
            } catch (IllegalArgumentException | NullPointerException e) {
                throw new IllegalArgumentException("Rol desconocido: " + t);
            }
        }
        return r;
    }
}
