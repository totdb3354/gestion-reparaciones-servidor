package com.reparaciones.servidor.administracion;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static com.reparaciones.servidor.security.Rol.ADMIN;
import static com.reparaciones.servidor.security.Rol.LOGISTICA;
import static com.reparaciones.servidor.security.Rol.TECNICO;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Reglas de la gestión de usuarios con roles que se suman (spec 2026-12-03 §5.5). Los administradores no se gestionan
 *  desde la aplicación: el rol ADMIN no se da, y sobre un admin no se cambia nada. */
class ReglasRolesTest {

    @Test void sinRolesNoVale() {
        assertEquals(ReglasRoles.MSG_SIN_ROLES, ReglasRoles.validarAlta(Set.of()));
        assertNull(ReglasRoles.validarAlta(Set.of(LOGISTICA)));
    }

    @Test void elAltaNoCreaAdmins() {
        assertEquals(ReglasRoles.MSG_ADMIN_FUERA, ReglasRoles.validarAlta(Set.of(ADMIN)));
        assertEquals(ReglasRoles.MSG_ADMIN_FUERA, ReglasRoles.validarAlta(Set.of(ADMIN, TECNICO)));
    }

    @Test void noSeDaAdminNiSeTocaAUnAdmin() {
        assertEquals(ReglasRoles.MSG_ADMIN_FUERA, ReglasRoles.comprobarCambio(Set.of(LOGISTICA), Set.of(LOGISTICA, ADMIN), 0));
        assertEquals(ReglasRoles.MSG_ADMIN_FIJO, ReglasRoles.comprobarCambio(Set.of(ADMIN), Set.of(LOGISTICA), 0));
        // Tampoco se le añade TECNICO: sobre un admin no se cambia nada.
        assertEquals(ReglasRoles.MSG_ADMIN_FIJO, ReglasRoles.comprobarCambio(Set.of(ADMIN), Set.of(ADMIN, TECNICO), 0));
    }

    @Test void sinRolesTampocoAlCambiar() {
        assertEquals(ReglasRoles.MSG_SIN_ROLES, ReglasRoles.comprobarCambio(Set.of(TECNICO), Set.of(), 0));
    }

    @Test void quitarTecnicoConTrabajoPendienteNoSeDeja() {
        assertEquals("Tiene 3 trabajos sin terminar: reasígnalos antes de quitarle Técnico.",
                ReglasRoles.comprobarCambio(Set.of(TECNICO, LOGISTICA), Set.of(LOGISTICA), 3));
        assertEquals("Tiene 1 trabajo sin terminar: reasígnalo antes de quitarle Técnico.",
                ReglasRoles.comprobarCambio(Set.of(TECNICO), Set.of(LOGISTICA), 1));
        assertNull(ReglasRoles.comprobarCambio(Set.of(TECNICO, LOGISTICA), Set.of(LOGISTICA), 0));
        // Mantener TECNICO con trabajo pendiente no molesta.
        assertNull(ReglasRoles.comprobarCambio(Set.of(TECNICO), Set.of(TECNICO, LOGISTICA), 4));
    }

    @Test void aUnAdminNoSeLeDesactivaNiSeLeElimina() {
        assertEquals(ReglasRoles.MSG_ADMIN_FIJO, ReglasRoles.comprobarQueNoEsAdmin(Set.of(ADMIN)));
        assertEquals(ReglasRoles.MSG_ADMIN_FIJO, ReglasRoles.comprobarQueNoEsAdmin(Set.of(ADMIN, TECNICO)));
        assertNull(ReglasRoles.comprobarQueNoEsAdmin(Set.of(TECNICO, LOGISTICA)));
    }
}
