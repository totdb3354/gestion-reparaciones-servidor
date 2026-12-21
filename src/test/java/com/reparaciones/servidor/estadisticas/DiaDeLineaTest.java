package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Qué línea ocupó un día de un técnico (spec 2026-12-17-carga-por-puntos §10.3). */
class DiaDeLineaTest {

    static final LocalDate DIA = LocalDate.of(2026, 12, 14);

    static Evento ev(Tarea t, char clase, double puntos) {
        return new Evento(1, "350000000000001", DIA.atTime(11, 0), t, null, null, clase, null, "R1", null, false, puntos);
    }

    @Test void conPocoGlassEsUnDiaDeReparacion() {
        assertEquals(DiaDeLinea.Tipo.REPARACION, DiaDeLinea.de(List.of(ev(Tarea.BATERIA, 'R', 9.5), ev(Tarea.GLASS, 'G', 0.5)), 1));
    }

    @Test void conLaLineaDeGlassCasiEnteraEsUnDiaDeGlass() {
        // glass 8,5 y el abrir de un trabajo G 1: 95 % en la línea de glass, aunque el glass solo sea el 85 %
        assertEquals(DiaDeLinea.Tipo.GLASS, DiaDeLinea.de(List.of(ev(Tarea.GLASS, 'G', 8.5), ev(Tarea.ABRIR, 'G', 1),
                ev(Tarea.BATERIA, 'R', 0.5)), 1));
    }

    @Test void mitadYMitadEsMixto() {
        assertEquals(DiaDeLinea.Tipo.MIXTO, DiaDeLinea.de(List.of(ev(Tarea.BATERIA, 'R', 5), ev(Tarea.GLASS, 'G', 5)), 1));
    }

    @Test void menosDeMediaJornadaNoCuenta() {
        assertNull(DiaDeLinea.de(List.of(ev(Tarea.BATERIA, 'R', 5)), 0.4));
    }

    @Test void sinPuntosNoCuenta() {
        assertNull(DiaDeLinea.de(List.of(ev(Tarea.BATERIA, 'R', 0)), 1));
        assertNull(DiaDeLinea.de(List.of(), 1));
    }

    @Test void laLineaDeGlassEsGlassMarcoLaserYLoQueAcompanaAUnTrabajoG() {
        assertTrue(DiaDeLinea.esGlass(ev(Tarea.LASER, 'G', 1)));
        assertFalse(DiaDeLinea.esGlass(ev(Tarea.ABRIR, 'G', 1)));
        assertTrue(DiaDeLinea.deLineaGlass(ev(Tarea.ABRIR, 'G', 1)));
        assertFalse(DiaDeLinea.deLineaGlass(ev(Tarea.ABRIR, 'R', 1)));
    }
}
