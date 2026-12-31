package com.reparaciones.servidor.rendimiento;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** El redondeo del panel (spec 2026-12-29-progreso-tecnicos §3 y D3). */
class FotoDiaTest {

    @Test void redondeaComoElPanel() {
        assertEquals(100, FotoDia.redondeado(99.5));
        assertEquals(99, FotoDia.redondeado(99.49));
        assertEquals(99, FotoDia.redondeado(99.496));     // con dos decimales sería 99,50 y contaría sin haber llegado
        assertEquals(0, FotoDia.redondeado(0));
        assertEquals(152, FotoDia.redondeado(151.7));
    }
}
