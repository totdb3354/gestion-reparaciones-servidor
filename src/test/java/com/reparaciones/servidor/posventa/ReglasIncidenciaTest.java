package com.reparaciones.servidor.posventa;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Reglas de la app externa (spec 2026-12-09 §6): mismos umbrales, textos y casos de borde. */
class ReglasIncidenciaTest {

    static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 10, 9, 30);

    @ParameterizedTest
    @CsvSource({
            "abierta, cliente, 7, ",
            "abierta, cliente, 8, Lleva 8 días esperando el móvil",
            "abierta, recogida_pendiente, 1, ",
            "abierta, recogida_pendiente, 2, Lleva 2 días sin pedir la recogida",
            "abierta, recogida_pedida, 8, Lleva 8 días esperando el móvil",
            "llegada, cliente, 2, ",
            "llegada, cliente, 3, Lleva 3 días sin revisar",
            "reparacion, cliente, 3, ",
            "reparacion, cliente, 4, Lleva 4 días en reparación",
            "pieza, cliente, 10, ",
            "pieza, cliente, 11, Lleva 11 días esperando una pieza",
            "cliente, cliente, 5, ",
            "cliente, cliente, 6, Lleva 6 días esperando al cliente",
            "devolver, cliente, 2, ",
            "devolver, cliente, 3, Lleva 3 días sin enviarse",
            "enviada, cliente, 90, ",
            "cerrada, cliente, 90, ",
    })
    void avisoPorTardeEnSuBorde(String estado, String comoLlega, int dias, String esperado) {
        Optional<String> a = ReglasIncidencia.aviso(estado, comoLlega, AHORA.minusDays(dias), false, false, AHORA);
        assertEquals(Optional.ofNullable(esperado), a);
    }

    @Test void unDiaQueNoEstaCompletoNoCuenta() {
        assertEquals(Optional.empty(), ReglasIncidencia.aviso("llegada", "cliente", AHORA.minusDays(3).plusMinutes(1), false, false, AHORA));
    }

    @Test void atascadaArchivoOSinFechaNoAvisan() {
        LocalDateTime viejo = AHORA.minusDays(40);
        assertTrue(ReglasIncidencia.aviso("reparacion", "cliente", viejo, true, false, AHORA).isEmpty());
        assertTrue(ReglasIncidencia.aviso("reparacion", "cliente", viejo, false, true, AHORA).isEmpty());
        assertTrue(ReglasIncidencia.aviso("reparacion", "cliente", null, false, false, AHORA).isEmpty());
        assertTrue(ReglasIncidencia.aviso("raro", "cliente", viejo, false, false, AHORA).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
            "abierta, recogida_pendiente, false, TOCA", "abierta, cliente, false, ESPERA", "abierta, recogida_pedida, false, ESPERA",
            "llegada, cliente, false, TOCA", "reparacion, cliente, false, TOCA", "pieza, cliente, false, PIEZA",
            "cliente, cliente, false, CLIENTE", "devolver, cliente, false, TOCA", "abierta, cliente, true, TOCA",
            "reparacion, cliente, true, TOCA",
    })
    void aQuienLeToca(String estado, String comoLlega, boolean atascada, String esperado) {
        assertEquals(esperado, ReglasIncidencia.quienToca(estado, comoLlega, atascada));
    }

    @Test void unaFinalNoLeTocaANadie() {
        assertNull(ReglasIncidencia.quienToca("enviada", "cliente", false));
        assertNull(ReglasIncidencia.quienToca("cerrada", "cliente", true));
    }

    @Test void laGarantiaSonDoceMesesDesdeLaCompraHastaElDiaDeCreacion() {
        LocalDate compra = LocalDate.of(2025, 12, 10);
        assertFalse(ReglasIncidencia.fueraDeGarantia(compra, LocalDateTime.of(2026, 12, 10, 23, 0)));
        assertTrue(ReglasIncidencia.fueraDeGarantia(compra, LocalDateTime.of(2026, 12, 11, 0, 0)));
        assertNull(ReglasIncidencia.fueraDeGarantia(null, AHORA));
        assertNull(ReglasIncidencia.fueraDeGarantia(compra, null));
    }

    @Test void sinVentaEsPedidoVacioOProf() {
        assertTrue(ReglasIncidencia.sinVenta(null));
        assertTrue(ReglasIncidencia.sinVenta(" "));
        assertTrue(ReglasIncidencia.sinVenta("PROF"));
        assertFalse(ReglasIncidencia.sinVenta("Web 123"));
    }

    @Test void losDiasNuncaSonNegativos() {
        assertEquals(0, ReglasIncidencia.dias(AHORA.plusDays(2), AHORA));
        assertEquals(3, ReglasIncidencia.dias(AHORA.minusDays(3), AHORA));
    }

    @Test void textosDeEstadosYSoluciones() {
        assertEquals("Lista para devolver", ReglasIncidencia.TEXTO_ESTADO.get("devolver"));
        assertEquals("Rechazada (plazo / manipulado)", ReglasIncidencia.TEXTO_SOLUCION.get("rechazada"));
        assertEquals(8, ReglasIncidencia.ESTADOS.size());
    }
}
