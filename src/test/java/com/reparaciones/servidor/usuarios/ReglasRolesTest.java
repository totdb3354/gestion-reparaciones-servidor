package com.reparaciones.servidor.usuarios;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static com.reparaciones.servidor.security.Rol.ADMIN;
import static com.reparaciones.servidor.security.Rol.LOGISTICA;
import static com.reparaciones.servidor.security.Rol.TECNICO;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Reglas de la gestión de usuarios con roles que se suman (spec 2026-12-03 §5.5). Persona 7 = quien cambia. */
class ReglasRolesTest {

    @Test void sinRolesNoVale() {
        assertEquals(ReglasRoles.MSG_SIN_ROLES, ReglasRoles.validar(Set.of()));
        assertNull(ReglasRoles.validar(Set.of(LOGISTICA)));
    }

    @Test void quitarTecnicoConTrabajoPendienteNoSeDeja() {
        assertEquals("Tiene 3 trabajos sin terminar: reasígnalos antes de quitarle Técnico.",
                ReglasRoles.comprobarCambio(5, 7, Set.of(TECNICO, LOGISTICA), Set.of(LOGISTICA), 3, 1, true));
        assertEquals("Tiene 1 trabajo sin terminar: reasígnalo antes de quitarle Técnico.",
                ReglasRoles.comprobarCambio(5, 7, Set.of(TECNICO), Set.of(LOGISTICA), 1, 1, true));
        assertNull(ReglasRoles.comprobarCambio(5, 7, Set.of(TECNICO, LOGISTICA), Set.of(LOGISTICA), 0, 1, true));
        // Mantener TECNICO con trabajo pendiente no molesta.
        assertNull(ReglasRoles.comprobarCambio(5, 7, Set.of(TECNICO), Set.of(TECNICO, LOGISTICA), 4, 1, true));
    }

    @Test void nadieSeQuitaAdminASiMismo() {
        assertEquals(ReglasRoles.MSG_QUITARSE_ADMIN,
                ReglasRoles.comprobarCambio(7, 7, Set.of(ADMIN), Set.of(LOGISTICA), 0, 3, true));
        assertNull(ReglasRoles.comprobarCambio(7, 7, Set.of(ADMIN), Set.of(ADMIN, TECNICO), 0, 0, true));
    }

    @Test void tieneQueQuedarUnAdminActivo() {
        assertEquals(ReglasRoles.MSG_ULTIMO_ADMIN,
                ReglasRoles.comprobarCambio(5, 7, Set.of(ADMIN), Set.of(LOGISTICA), 0, 0, true));
        assertNull(ReglasRoles.comprobarCambio(5, 7, Set.of(ADMIN), Set.of(LOGISTICA), 0, 1, true));
        // Si ya estaba desactivado, quitarle ADMIN no deja a nadie sin admin activo.
        assertNull(ReglasRoles.comprobarCambio(5, 7, Set.of(ADMIN), Set.of(LOGISTICA), 0, 0, false));
    }

    @Test void desactivar() {
        assertEquals(ReglasRoles.MSG_DESACTIVARSE, ReglasRoles.comprobarDesactivar(7, 7, true, 5));
        assertEquals(ReglasRoles.MSG_ULTIMO_ADMIN, ReglasRoles.comprobarDesactivar(5, 7, true, 0));
        assertNull(ReglasRoles.comprobarDesactivar(5, 7, true, 1));
        assertNull(ReglasRoles.comprobarDesactivar(5, 7, false, 0));
    }

    @Test void eliminar() {
        assertEquals(ReglasRoles.MSG_ELIMINARSE, ReglasRoles.comprobarEliminar(7, 7, false, 5));
        assertEquals(ReglasRoles.MSG_ULTIMO_ADMIN, ReglasRoles.comprobarEliminar(5, 7, true, 0));
        assertNull(ReglasRoles.comprobarEliminar(5, 7, false, 0));
    }
}
