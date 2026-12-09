package com.reparaciones.servidor.posventa;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EmparejadorTest {

    private final Emparejador emp = new Emparejador(
            Map.of(3, "Técnico Ana", 4, "Técnico Luis", 5, "Repetido", 6, "repetido"),
            Map.of(1, "Taller Externo Uno (taller externo)"),
            Map.of(10, List.of("Ana Logística", "ana.log"), 11, List.of("Pablo", "pablo")),
            Set.of("Web", "Excel", "Bot"));

    @Test void normalizaSinMayusculasAcentosSignosNiEspaciosDobles() {
        assertEquals("tecnico ana", Nombres.normalizar("  TÉCNICO   Ana. "));
        assertEquals("taller externo uno taller externo", Nombres.normalizar("Taller Externo Uno (taller externo)"));
        assertEquals("", Nombres.normalizar(null));
    }

    @Test void casaConUnTecnicoDelErp() {
        assertEquals(new Emparejador.Reparador(3, null, "tecnico ANA"), emp.reparador("tecnico ANA"));
        assertTrue(emp.reparador("Técnico Luis").emparejado());
    }

    @Test void casaConUnTallerExterno() {
        assertEquals(new Emparejador.Reparador(null, 1, "Taller externo uno (Taller externo)"), emp.reparador("Taller externo uno (Taller externo)"));
    }

    @Test void sinCasarOAmbiguoQuedaComoTexto() {
        assertEquals(new Emparejador.Reparador(null, null, "Técnico Z"), emp.reparador("Técnico Z"));
        assertFalse(emp.reparador("REPETIDO").emparejado());
        assertNull(emp.reparador(null));
        assertNull(emp.reparador("  "));
    }

    @Test void personasPorNombreOUsuarioYLasFirmasNoSonPersonas() {
        assertEquals(10, emp.usuario("ana logistica"));
        assertEquals(10, emp.usuario("ANA.LOG"));
        assertEquals(11, emp.usuario("Pablo"));
        assertNull(emp.usuario("Becario"));
        assertNull(emp.usuario("web"));
        assertTrue(emp.esFirma("WEB"));
        assertFalse(emp.esFirma("Pablo"));
    }
}
