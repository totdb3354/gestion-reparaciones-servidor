package com.reparaciones.servidor.estadisticas;

import java.util.Set;

/** De quién son unos indicadores: un técnico, un apoyo, el equipo (grupo Taller, sin el apoyo) o el taller entero
 *  ({@code tecnicos} null). */
public record Ambito(String id, String nombre, Tipo tipo, Set<Integer> tecnicos, String grupo) {
    public enum Tipo { TECNICO, APOYO, GRUPO, TALLER }
}
