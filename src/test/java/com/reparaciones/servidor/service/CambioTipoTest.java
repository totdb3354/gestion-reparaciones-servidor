package com.reparaciones.servidor.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 1.7.0: por qué una asignación abierta no puede cambiar de tipo (spec 2026-12-14-cambiar-tipo-asignacion, «La regla»). */
class CambioTipoTest {

    private static CambioTipo.Estado limpia(TipoTrabajo origen) {
        return new CambioTipo.Estado(origen, false, 0, false, null, false);
    }

    @Test void unaLimpiaSeDejaEnLosDosSentidos() {
        assertNull(CambioTipo.motivo(limpia(TipoTrabajo.REPARACION)));
        assertNull(CambioTipo.motivo(limpia(TipoTrabajo.GLASS)));
    }

    @Test void cadaBloqueoConSuTexto() {
        assertEquals("Está «por cerrar»: el técnico ya lo dio por terminado.",
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.REPARACION, true, 0, false, null, false)));
        assertEquals("Tiene una solicitud de pieza pendiente. Resuélvela o recházala antes.",
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.REPARACION, false, 2, false, null, false)));
        assertEquals("La glass ya está entregada.",
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.GLASS, false, 0, true, null, false)));
        assertEquals("Este móvil ya tiene una glass abierta.",
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.REPARACION, false, 0, false, null, true)));
        assertEquals("Este móvil ya tiene una reparación abierta.",
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.GLASS, false, 0, false, null, true)));
        assertEquals("Viene de una incidencia de R20261201_3: su tipo lo marca el trabajo original.",
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.REPARACION, false, 0, false, "R20261201_3", false)));
    }

    @Test void laEntregaSoloCuentaEnUnaGlass() {
        assertNull(CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.REPARACION, false, 0, true, null, false)));
    }

    @Test void conVariosGanaElPrimeroDelOrden() {
        assertEquals(CambioTipo.POR_CERRAR,
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.GLASS, true, 1, true, "G20261201_1", true)));
        assertEquals(CambioTipo.SOLICITUD,
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.GLASS, false, 1, true, "G20261201_1", true)));
        assertEquals(CambioTipo.ENTREGADA,
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.GLASS, false, 0, true, "G20261201_1", true)));
        assertEquals(CambioTipo.YA_HAY_REPARACION,
                CambioTipo.motivo(new CambioTipo.Estado(TipoTrabajo.GLASS, false, 0, false, "G20261201_1", true)));
    }

    @Test void prefijoDelIdNuevo() {
        assertEquals("A", CambioTipo.prefijo(TipoTrabajo.REPARACION));
        assertEquals("AG", CambioTipo.prefijo(TipoTrabajo.GLASS));
        assertThrows(IllegalArgumentException.class, () -> CambioTipo.prefijo(TipoTrabajo.PULIDO));
    }
}
