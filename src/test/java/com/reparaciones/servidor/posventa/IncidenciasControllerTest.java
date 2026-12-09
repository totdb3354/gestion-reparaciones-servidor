package com.reparaciones.servidor.posventa;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Delegación en el servicio y 404 de la ficha (1.6.0). Mockito sin Spring. */
class IncidenciasControllerTest {

    private final IncidenciasService servicio = mock(IncidenciasService.class);
    private final IncidenciasController ctl = new IncidenciasController(servicio);

    @Test void listaDelega() {
        var lista = mock(VistasIncidencias.Lista.class);
        when(servicio.lista()).thenReturn(lista);
        assertSame(lista, ctl.lista());
    }

    @Test void fichaDelega() {
        var ficha = mock(VistasIncidencias.Ficha.class);
        when(servicio.ficha(7)).thenReturn(Optional.of(ficha));
        assertSame(ficha, ctl.ficha(7));
    }

    @Test void fichaInexistenteEs404() {
        when(servicio.ficha(9)).thenReturn(Optional.empty());
        var e = assertThrows(ResponseStatusException.class, () -> ctl.ficha(9));
        assertEquals(HttpStatus.NOT_FOUND, e.getStatusCode());
        assertEquals("Esa incidencia no existe.", e.getReason());
    }

    @Test void contadorImportacionesEImeisDelegan() {
        var c = new VistasIncidencias.Contador(3);
        var imp = mock(VistasIncidencias.Importaciones.class);
        var imeis = List.of(new VistasIncidencias.ImeiAbierto("3500000000000", 1, "A-1", "abierta"));
        when(servicio.contador()).thenReturn(c);
        when(servicio.importaciones()).thenReturn(imp);
        when(servicio.imeisAbiertos()).thenReturn(imeis);
        assertSame(c, ctl.contador());
        assertSame(imp, ctl.importaciones());
        assertSame(imeis, ctl.imeisAbiertos());
    }
}
