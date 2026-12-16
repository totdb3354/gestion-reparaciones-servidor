package com.reparaciones.servidor.ventas;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class ComparadorHojaTest {

    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 14, 10, 0);

    private static EstadoLinea estado(String lHoja, boolean okHoja, String lErp, Boolean okErp, boolean pendiente, boolean conflicto) {
        return new EstadoLinea(1, 1, "6605", "i14esim128RojoA100", 1, lHoja, okHoja, lErp, okErp, null,
                pendiente ? T : null, 0, conflicto ? T : null, conflicto ? "359000000000009" : null, conflicto ? "L" : null);
    }

    /** I4: una L de la hoja mas larga que la columna se compara recortada (como se guardo): quedarse con ella no vuelve a abrir
     *  el conflicto en la lectura siguiente. */
    @Test void unaLLargaSeComparaRecortadaComoSeGuardo() {
        String larga = "x".repeat(70);
        var d = ComparadorHoja.decidir(estado("x".repeat(60), false, "x".repeat(60), null, false, false), new ComparadorHoja.Vista(larga, ""));
        assertNull(d.conflicto());
        assertTrue(d.adoptar());
    }

    @Test void sinTocarPorElErpSeAdoptaLoDeLaHojaSinConflicto() {
        var d = ComparadorHoja.decidir(estado("", false, null, null, false, false), new ComparadorHoja.Vista("359000000000001", "OK"));
        assertEquals("359000000000001", d.lPlan());
        assertEquals("OK", d.mPlan());
        assertTrue(d.adoptar());
        assertNull(d.conflicto());
    }

    @Test void pendienteDeVolcarElPlanVeLoDelErpYNoSeAdoptaNada() {
        var d = ComparadorHoja.decidir(estado("", false, "359000000000001", true, true, false), new ComparadorHoja.Vista("", ""));
        assertEquals("359000000000001", d.lPlan());
        assertEquals("OK", d.mPlan());
        assertFalse(d.adoptar());
        assertNull(d.conflicto());
    }

    @Test void laHojaIgualALoUltimoVistoNoEsConflicto() {
        var d = ComparadorHoja.decidir(estado("359000000000001", true, "359000000000001", true, false, false),
                new ComparadorHoja.Vista(" 359000000000001 ", "ok"));
        assertNull(d.conflicto());
        assertEquals("359000000000001", d.lPlan());
    }

    @Test void cambiarEnLaHojaLaLQueEscribioElErpEsConflictoYElPlanSigueViendoLoDelErp() {
        var d = ComparadorHoja.decidir(estado("359000000000001", false, "359000000000001", null, false, false),
                new ComparadorHoja.Vista("359000000000009", ""));
        assertEquals("L", d.conflicto());
        assertEquals("359000000000009", d.conflictoHoja());
        assertEquals("359000000000001", d.lPlan());
        assertFalse(d.adoptar());
    }

    @Test void quitarEnLaHojaElOkQuePusoElErpEsConflictoDeLaM() {
        var d = ComparadorHoja.decidir(estado("359000000000001", true, "359000000000001", true, false, false),
                new ComparadorHoja.Vista("359000000000001", ""));
        assertEquals("M", d.conflicto());
        assertEquals("", d.conflictoHoja());
        assertEquals("OK", d.mPlan());
    }

    @Test void unCancelEnLaMLoMandaLaHojaAunqueElErpPusieraOk() {
        var d = ComparadorHoja.decidir(estado("359000000000001", true, "359000000000001", true, false, false),
                new ComparadorHoja.Vista("359000000000001", "cancelado"));
        assertNull(d.conflicto());
        assertEquals("cancelado", d.mPlan());
        assertTrue(d.adoptar());
    }

    @Test void conUnConflictoAbiertoElPlanSigueViendoLoDelErpYNoSeApuntaOtro() {
        var d = ComparadorHoja.decidir(estado("359000000000001", false, "359000000000001", null, false, true),
                new ComparadorHoja.Vista("359000000000777", ""));
        assertNull(d.conflicto());
        assertEquals("359000000000001", d.lPlan());
        assertFalse(d.adoptar());
    }

    @Test void laMQueElErpNoTocoSeAdoptaAunqueLaLSeaDelErp() {
        var d = ComparadorHoja.decidir(estado("359000000000001", false, "359000000000001", null, false, false),
                new ComparadorHoja.Vista("359000000000001", "OK"));
        assertNull(d.conflicto());
        assertTrue(d.adoptar());
        assertEquals("OK", d.mPlan());
    }

    @Test void cancelarYLuegoVaciarLaMDeUnOkDelErpEsConflicto() {
        var d = ComparadorHoja.decidir(estado("359000000000001", false, "359000000000001", true, false, false),
                new ComparadorHoja.Vista("359000000000001", ""));
        assertEquals("M", d.conflicto());
        assertEquals("", d.conflictoHoja());
        assertEquals("OK", d.mPlan());
        assertFalse(d.adoptar());
    }

    @Test void siLaHojaYaTieneLoQueQuiereElErpNoEsConflictoAunqueLoUltimoVistoSeaViejo() {
        var d = ComparadorHoja.decidir(estado("", false, "359000000000001", null, false, false),
                new ComparadorHoja.Vista("359000000000001", ""));
        assertNull(d.conflicto());
        assertTrue(d.adoptar());
    }

    @Test void quitarElOkDesdeElErpYQueLaHojaSigaConOkEsConflicto() {
        var d = ComparadorHoja.decidir(estado("", false, null, false, false, false),
                new ComparadorHoja.Vista("", "OK"));
        assertEquals("M", d.conflicto());
        assertEquals("OK", d.conflictoHoja());
    }

    @Test void elConflictoDeLaMGuardaElTextoDeLaHoja() {
        var d = ComparadorHoja.decidir(estado("", false, null, true, false, false),
                new ComparadorHoja.Vista("", "pendiente"));
        assertEquals("M", d.conflicto());
        assertEquals("pendiente", d.conflictoHoja());
    }
}
