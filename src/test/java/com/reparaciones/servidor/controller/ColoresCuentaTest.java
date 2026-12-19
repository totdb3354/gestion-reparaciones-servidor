package com.reparaciones.servidor.controller;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ColoresCuentaTest {

    @Test void losSeisIdsEnSuOrden() {
        assertEquals(List.of("azul", "verde", "petroleo", "granate", "berenjena", "grafito"), ColoresCuenta.IDS);
    }

    @Test void soloValenLosSeis() {
        for (String id : ColoresCuenta.IDS) assertTrue(ColoresCuenta.valido(id), id);
        assertFalse(ColoresCuenta.valido(null));
        assertFalse(ColoresCuenta.valido(""));
        assertFalse(ColoresCuenta.valido("Verde"));
        assertFalse(ColoresCuenta.valido("rojo"));
    }

    @Test void elAzulSeGuardaComoNull() {
        assertNull(ColoresCuenta.aGuardar("azul"));
        assertEquals("granate", ColoresCuenta.aGuardar("granate"));
    }
}
