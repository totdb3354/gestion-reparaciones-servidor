package com.reparaciones.servidor.security;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static com.reparaciones.servidor.security.Rol.ADMIN;
import static com.reparaciones.servidor.security.Rol.LOGISTICA;
import static com.reparaciones.servidor.security.Rol.RENDIMIENTO;
import static com.reparaciones.servidor.security.Rol.TECNICO;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Reglas de los roles que se suman (spec 2026-12-03 §3.2 y §4). */
class RolesEfectivosTest {

    @Test
    void adminIncluyeLogisticaPeroNoTecnico() {
        assertEquals(EnumSet.of(ADMIN, LOGISTICA, RENDIMIENTO), RolesEfectivos.efectivos(Set.of(ADMIN)));
        assertEquals(EnumSet.of(ADMIN, LOGISTICA, RENDIMIENTO, TECNICO), RolesEfectivos.efectivos(Set.of(ADMIN, TECNICO)));
    }

    @Test
    void sinAdminLosEfectivosSonLosMarcados() {
        assertEquals(EnumSet.of(TECNICO), RolesEfectivos.efectivos(Set.of(TECNICO)));
        assertEquals(EnumSet.of(TECNICO, LOGISTICA), RolesEfectivos.efectivos(Set.of(TECNICO, LOGISTICA)));
        assertEquals(EnumSet.of(LOGISTICA), RolesEfectivos.efectivos(Set.of(LOGISTICA)));
        assertEquals(EnumSet.noneOf(Rol.class), RolesEfectivos.efectivos(Set.of()));
    }

    @Test
    void desdeElRolAntiguo() {
        assertEquals(EnumSet.of(TECNICO), RolesEfectivos.desdeAntiguo("TECNICO"));
        assertEquals(EnumSet.of(TECNICO, LOGISTICA), RolesEfectivos.desdeAntiguo("SUPERTECNICO"));
        assertEquals(EnumSet.of(ADMIN), RolesEfectivos.desdeAntiguo("ADMIN"));
        assertThrows(IllegalArgumentException.class, () -> RolesEfectivos.desdeAntiguo("OTRO"));
        assertThrows(IllegalArgumentException.class, () -> RolesEfectivos.desdeAntiguo(null));
    }

    @Test
    void haciaElRolAntiguo() {
        assertEquals("ADMIN", RolesEfectivos.haciaAntiguo(Set.of(ADMIN)));
        assertEquals("ADMIN", RolesEfectivos.haciaAntiguo(Set.of(ADMIN, TECNICO)));
        assertEquals("SUPERTECNICO", RolesEfectivos.haciaAntiguo(Set.of(TECNICO, LOGISTICA)));
        assertEquals("SUPERTECNICO", RolesEfectivos.haciaAntiguo(Set.of(LOGISTICA)));
        assertEquals("TECNICO", RolesEfectivos.haciaAntiguo(Set.of(TECNICO)));
        assertThrows(IllegalArgumentException.class, () -> RolesEfectivos.haciaAntiguo(Set.of()));
    }

    @Test
    void desdeTextos() {
        assertEquals(EnumSet.of(TECNICO, ADMIN), RolesEfectivos.desdeTextos(List.of("ADMIN", "TECNICO")));
        assertThrows(IllegalArgumentException.class, () -> RolesEfectivos.desdeTextos(List.of("SUPERTECNICO")));
    }
}
