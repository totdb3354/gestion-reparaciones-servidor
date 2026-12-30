package com.reparaciones.servidor.avisos;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AvisoEscriturasTallerFilterTest {

    private final AvisosTaller avisos = mock(AvisosTaller.class);
    private final AvisoEscriturasTallerFilter filtro = new AvisoEscriturasTallerFilter(avisos);

    private void pasar(String metodo, String ruta, int estado) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(metodo, ruta);
        MockHttpServletResponse res = new MockHttpServletResponse();
        FilterChain cadena = (rq, rs) -> ((MockHttpServletResponse) rs).setStatus(estado);
        filtro.doFilter(req, res, cadena);
    }

    @Test void entregarAGlassConExitoAvisa() throws Exception {
        pasar("PATCH", "/api/reparaciones/asignaciones/A20261130_1/entrega-glass", 200);
        verify(avisos).avisarCambio();
    }

    @Test void borrarConNoContentAvisa() throws Exception {
        pasar("DELETE", "/api/pulidos/asignaciones/AP20261130_1", 204);
        verify(avisos).avisarCambio();
    }

    @Test void unaLecturaNoAvisa() throws Exception {
        pasar("GET", "/api/reparaciones/asignaciones", 200);
        verifyNoInteractions(avisos);
    }

    @Test void unErrorNoAvisa() throws Exception {
        pasar("PATCH", "/api/reparaciones/asignaciones/A1/entrega-glass", 409);
        pasar("POST", "/api/glass/asignaciones", 500);
        verifyNoInteractions(avisos);
    }

    @Test void unaRutaQueNoEsDelTallerNoAvisa() throws Exception {
        pasar("PUT", "/api/pedidos/filas/12", 200);
        pasar("POST", "/api/clientes", 201);
        verifyNoInteractions(avisos);
    }

    @Test void elBorradorDelFormularioNoAvisa() throws Exception {
        pasar("PUT", "/api/reparaciones/A20261130_1/borrador", 204);
        pasar("DELETE", "/api/reparaciones/A20261130_1/borrador", 204);
        verifyNoInteractions(avisos);
    }

    @Test void unCalculoNoAvisa() throws Exception {
        pasar("POST", "/api/glass/prediccion", 200);
        verifyNoInteractions(avisos);
    }

    /** Cambian las horas o quién viene hoy: el % del panel y el de la barra del técnico (1.21.0). */
    @Test void elHorarioYLasAusenciasDeUnaPersonaAvisan() throws Exception {
        pasar("PUT", "/api/usuarios/7/horario/2026-12-16", 200);
        pasar("DELETE", "/api/usuarios/7/horario/2026-12-16", 204);
        pasar("PUT", "/api/usuarios/7/ausencias", 200);
        verify(avisos, times(3)).avisarCambio();
    }

    /** El grupo, lo que vale cada trabajo y lo que se estima de cada asignación también mueven ese %. */
    @Test void elGrupoYLosPuntosAvisan() throws Exception {
        pasar("PUT", "/api/usuarios/7/papel-estadistica", 204);
        pasar("PUT", "/api/rendimiento/puntos-fila", 204);
        pasar("PUT", "/api/rendimiento/estimacion", 204);
        pasar("PUT", "/api/valores-dificultad", 200);
        verify(avisos, times(4)).avisarCambio();
    }

    @Test void loDemasDeRendimientoYLosErroresNoAvisan() throws Exception {
        pasar("PUT", "/api/rendimiento/objetivos", 204);                 // sus parámetros entran el día 1
        pasar("POST", "/api/rendimiento/objetivos/previa", 200);
        pasar("POST", "/api/rendimiento/calculadora", 200);
        pasar("GET", "/api/rendimiento/puntos-fila", 200);
        pasar("GET", "/api/rendimiento/estimacion", 200);
        pasar("GET", "/api/valores-dificultad", 200);
        pasar("PUT", "/api/usuarios/7/papel-estadistica", 422);
        pasar("PUT", "/api/rendimiento/puntos-fila", 422);
        pasar("PUT", "/api/rendimiento/estimacion", 403);
        pasar("PUT", "/api/valores-dificultad", 422);
        pasar("PUT", "/api/rendimiento/puntos-fila/x", 200);
        pasar("PUT", "/api/valores-dificultad/x", 200);
        verifyNoInteractions(avisos);
    }

    @Test void loDemasDeUsuariosNoAvisa() throws Exception {
        pasar("GET", "/api/usuarios/7/horario", 200);
        pasar("GET", "/api/usuarios/7/ausencias", 200);
        pasar("PUT", "/api/usuarios/7/horario/2026-12-16", 422);
        pasar("PUT", "/api/usuarios/7/ausencias", 403);
        pasar("POST", "/api/usuarios", 201);
        pasar("PUT", "/api/usuarios/7/roles", 200);
        pasar("PATCH", "/api/usuarios/7/activar", 200);
        pasar("DELETE", "/api/usuarios/7", 204);
        pasar("PUT", "/api/usuarios/x/ausencias", 200);
        pasar("PUT", "/api/usuarios/7/ausenciasX", 200);
        verifyNoInteractions(avisos);
    }

    @Test void rutasDelTaller() {
        // la salida del día (1.20.0): los demás paneles de carga se refrescan al guardarla
        assertTrue(AvisoEscriturasTallerFilter.esEscrituraDelTaller("PUT", "/api/tecnicos/21/salidas"));
        for (String r : new String[] {"/api/reparaciones", "/api/glass/asignaciones", "/api/pulidos/asignaciones/AP1",
                "/api/asignaciones/lote", "/api/solicitudes/3", "/api/solicitudes-stock/4", "/api/reparacion-componentes/R1/incidencia",
                "/api/telefonos/351111112222333/observacion", "/api/tecnicos/4/glass"})
            assertTrue(AvisoEscriturasTallerFilter.esEscrituraDelTaller("POST", r), r);
        assertFalse(AvisoEscriturasTallerFilter.esEscrituraDelTaller("POST", "/api/reparacionesX"));
        assertFalse(AvisoEscriturasTallerFilter.esEscrituraDelTaller("POST", "/api/eventos"));
        assertFalse(AvisoEscriturasTallerFilter.esEscrituraDelTaller("HEAD", "/api/reparaciones"));
    }
}
