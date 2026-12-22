package com.reparaciones.servidor.security;

import com.reparaciones.servidor.administracion.ReglasRoles;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.*;

/** Rol RENDIMIENTO (spec 2026-12-17-carga-por-puntos §9.1). */
class RolRendimientoTest {

    @Test void elAdminTieneRendimientoSinMarcarlo() {
        assertEquals(EnumSet.of(Rol.ADMIN, Rol.LOGISTICA, Rol.RENDIMIENTO), RolesEfectivos.efectivos(EnumSet.of(Rol.ADMIN)));
    }

    @Test void rendimientoSoloNoDaLogistica() {
        assertEquals(EnumSet.of(Rol.RENDIMIENTO), RolesEfectivos.efectivos(EnumSet.of(Rol.RENDIMIENTO)));
    }

    @Test void rendimientoYTecnicoSeJuntan() {
        assertNull(ReglasRoles.validarAlta(EnumSet.of(Rol.TECNICO, Rol.RENDIMIENTO)));
        assertNull(ReglasRoles.comprobarCambio(EnumSet.of(Rol.TECNICO), EnumSet.of(Rol.TECNICO, Rol.RENDIMIENTO), 4));
        assertNull(ReglasRoles.comprobarCambio(EnumSet.of(Rol.LOGISTICA), EnumSet.of(Rol.TECNICO, Rol.RENDIMIENTO), 0));
        assertNull(ReglasRoles.validarAlta(EnumSet.of(Rol.LOGISTICA, Rol.RENDIMIENTO)));
        assertNull(ReglasRoles.comprobarCambio(EnumSet.of(Rol.LOGISTICA), EnumSet.of(Rol.RENDIMIENTO), 0));
    }

    @Test void tecnicoConRendimientoTieneLosDosRoles() {
        assertEquals(EnumSet.of(Rol.TECNICO, Rol.RENDIMIENTO),
                RolesEfectivos.efectivos(EnumSet.of(Rol.TECNICO, Rol.RENDIMIENTO)));
    }

    @Test void haciaElRolAntiguoRendimientoNoDaPermisos() {
        // Al volver a la 1.3.1 (columna Usuario.ROL), quien solo tiene RENDIMIENTO queda como TECNICO sin ficha: no gestiona nada.
        assertEquals("TECNICO", RolesEfectivos.haciaAntiguo(EnumSet.of(Rol.RENDIMIENTO)));
        assertEquals("SUPERTECNICO", RolesEfectivos.haciaAntiguo(EnumSet.of(Rol.LOGISTICA, Rol.RENDIMIENTO)));
    }

    @Test void elNombreSeLeeDeLaBase() {
        assertEquals(EnumSet.of(Rol.RENDIMIENTO), RolesEfectivos.desdeTextos(java.util.List.of("RENDIMIENTO")));
    }

    @Test void unTokenDeAdminDevuelveSoloAdminComoMarcado() {
        var claims = io.jsonwebtoken.Jwts.claims().add("roles", java.util.List.of("ADMIN", "LOGISTICA", "RENDIMIENTO")).build();
        assertEquals(EnumSet.of(Rol.ADMIN), JwtAuthFilter.marcadosDelToken(claims));
    }

    @Test void unTokenDeRendimientoConservaRendimiento() {
        var claims = io.jsonwebtoken.Jwts.claims().add("roles", java.util.List.of("LOGISTICA", "RENDIMIENTO")).build();
        assertEquals(EnumSet.of(Rol.LOGISTICA, Rol.RENDIMIENTO), JwtAuthFilter.marcadosDelToken(claims));
    }
}
