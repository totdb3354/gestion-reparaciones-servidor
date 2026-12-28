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
