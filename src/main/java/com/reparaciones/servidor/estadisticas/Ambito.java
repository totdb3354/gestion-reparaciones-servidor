package com.reparaciones.servidor.estadisticas;

import java.util.Set;

/** De quién son unos indicadores: un técnico, un apoyo, un grupo (sin la posventa) o el taller ({@code tecnicos} null). */
public record Ambito(String id, String nombre, Tipo tipo, Set<Integer> tecnicos, String grupo) {
    public enum Tipo { TECNICO, APOYO, GRUPO, TALLER }
}
