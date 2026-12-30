package com.reparaciones.servidor.rendimiento;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

/** El orden de la tarea de cada hora (spec 2026-12-29-progreso-tecnicos §3.1). */
class TareaRendimientoTest {

    final CierreDias cierre = mock(CierreDias.class);
    final RendimientoService servicio = mock(RendimientoService.class);
    final TareaRendimiento tarea = new TareaRendimiento(cierre, servicio);

    /** El día 1, el último del mes se cierra antes de que la calibración y la igualación cambien la tabla de puntos. */
    @Test void primeroCierraLosDiasYLuegoVaLoDelMes() {
        tarea.ejecutar();
        InOrder orden = inOrder(cierre, servicio);
        orden.verify(cierre).cerrarPendientes();
        orden.verify(servicio).tareaHoraria();
        orden.verifyNoMoreInteractions();
    }

    /** cerrarPendientes no debe lanzar; si aun así lo hace, el taller no se queda sin los objetivos del mes. */
    @Test void loDelMesSigueAunqueElCierreFalle() {
        doThrow(new IllegalStateException("raro")).when(cierre).cerrarPendientes();
        assertThrows(IllegalStateException.class, tarea::ejecutar);
        verify(servicio).tareaHoraria();
    }
}
