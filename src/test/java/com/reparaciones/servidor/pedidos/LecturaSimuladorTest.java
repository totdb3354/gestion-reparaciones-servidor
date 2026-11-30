package com.reparaciones.servidor.pedidos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class LecturaSimuladorTest {

    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 11, 30, 10, 0);
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ClienteSheets sheets = mock(ClienteSheets.class);
    private final FilasDAO dao = mock(FilasDAO.class);

    private LecturaSimulador activa() {
        return new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "Cli", 14, 5000);
    }

    private static JsonNode c(Object o) {
        return JSON.valueToTree(o);
    }

    private static TablaHoja.Fila fila(int n, Object... celdas) {
        return new TablaHoja.Fila(n, Arrays.stream(celdas).map(LecturaSimuladorTest::c).toList());
    }

    private static TablaHoja hoja(TablaHoja.Fila... filas) {
        return new TablaHoja(Map.of("Order id", 0, "Fecha", 1, "Cliente", 2, "SKU", 3, "IMEI", 4), List.of(filas));
    }

    private static FilaPedido viva(int id, String pedido, int pos) {
        return new FilaPedido(id, AHORA.toLocalDate(), "Cli", "i13128AzulA", null, pedido, AHORA.toLocalDate(),
                SincroSimulador.ORIGEN, Canal.SIMULADOR, pos, null, null, null, null);
    }

    @Test void apagadaNoLeeNada() {
        new LecturaSimulador(sheets, dao, false, "h", "Registro actividad", "Cli", 14, 5000).pasada(AHORA);
        verifyNoInteractions(sheets, dao);
    }

    @Test void sinHojaOSinClienteNoHaceNada() {
        new LecturaSimulador(sheets, dao, true, "", "Registro actividad", "Cli", 14, 5000).pasada(AHORA);
        new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", " ", 14, 5000).pasada(AHORA);
        verifyNoInteractions(sheets, dao);
    }

    @Test void insertaElPedidoNuevoYCierraConSuImeiLaLineaQueYaLoTenia() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(10, 6572.0, "", "Cli", "i13128AzulA", ""),
                fila(11, 6572.0, "", "Cli", "i13128AzulA", 356001112223331L)));
        when(dao.deSimulador(any())).thenReturn(List.of())
                .thenReturn(List.of(viva(11, "6572", 1), viva(12, "6572", 2)));
        assertNull(activa().pasada(AHORA));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FilaPedido>> ins = ArgumentCaptor.forClass(List.class);
        verify(dao).insertar(ins.capture());
        assertEquals(2, ins.getValue().size());
        verify(dao).cerrarSimulador(12, "356001112223331", AHORA);
        verify(dao, never()).cerrarSimulador(eq(11), any(), any());
    }

    @Test void siElSheetFallaDevuelveElAvisoYNoTocaLaBase() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("x"));
        assertEquals(LecturaSimulador.AVISO, activa().pasada(AHORA));
        verify(dao, never()).insertar(any());
    }

    @Test void insertadaConMarcaLaMarcaTrasInsertar() throws Exception {
        // una linea pendiente hace entrar el pedido; la otra, con texto, llega marcada
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(10, "6573", "", "Cli", "i13128AzulA", ""),
                fila(11, "6573", "", "Cli", "i13128AzulA", "cancelar")));
        when(dao.deSimulador(any())).thenReturn(List.of())
                .thenReturn(List.of(viva(21, "6573", 1), viva(22, "6573", 2)));
        assertNull(activa().pasada(AHORA));
        InOrder orden = inOrder(dao);
        orden.verify(dao).insertar(any());
        orden.verify(dao).notaSimulador(eq(22), eq("CANCELADO"), startsWith("Simulador: "), eq(AHORA));
    }

    @Test void unImeiRepetidoEnUnaInsertadaNoSePoneYDejaAviso() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(9, "6572", "", "Cli", "i13128AzulA", ""),
                fila(10, "6572", "", "Cli", "i13128AzulA", "356001112223331")));
        when(dao.deSimulador(any())).thenReturn(List.of()).thenReturn(List.of(viva(11, "6572", 1), viva(12, "6572", 2)));
        when(dao.imeiEnOtraFilaSimulador("356001112223331", 12)).thenReturn(true);
        String aviso = activa().pasada(AHORA);
        assertTrue(aviso.contains("IMEI repetido en el Simulador"));
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
    }

    @Test void unCierreConImeiRepetidoSeSaltaYElRestoSigue() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(10, "6572", "", "Cli", "i13128AzulA", 356001112223331L),
                fila(11, "6574", "", "Cli", "i13128AzulA", 356001112223332L)));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(5, "6572", 1), viva(6, "6574", 1)));
        when(dao.imeiEnOtraFilaSimulador("356001112223331", 5)).thenReturn(true);
        String aviso = activa().pasada(AHORA);
        assertEquals("IMEI repetido en el Simulador", aviso);
        verify(dao, never()).cerrarSimulador(eq(5), any(), any());
        verify(dao).cerrarSimulador(6, "356001112223332", AHORA);
    }

    @Test void elOrdenDeAplicarSueltaImeisAntesDeCerrar() throws Exception {
        // la fila 7, cerrada con un IMEI, ya no tiene linea; la linea de 6575 cierra la viva 8
        FilaPedido cerrada = new FilaPedido(7, AHORA.toLocalDate(), "Cli", "i13128AzulA", "356001112223339", "6576",
                AHORA.toLocalDate(), SincroSimulador.ORIGEN, Canal.SIMULADOR, 1, AHORA.minusDays(1), null, null, null);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(10, "6575", "", "Cli", "i13128AzulA", 356001112223331L)));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(8, "6575", 1), cerrada));
        assertNull(activa().pasada(AHORA));
        InOrder orden = inOrder(dao);
        orden.verify(dao).quitarImeiSimulador(7, AHORA);
        orden.verify(dao).cerrarSimulador(8, "356001112223331", AHORA);
    }

    @Test void unFalloDeLaBaseDevuelveElAviso() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(fila(10, "6572", "", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("x"));
        assertEquals(LecturaSimulador.AVISO, activa().pasada(AHORA));
    }

    @Test void insertarRecibeLasFilasSinImei() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(10, "6572", "", "Cli", "i13128AzulA", ""),
                fila(11, "6572", "", "Cli", "i13128AzulA", "356001112223331")));
        when(dao.deSimulador(any())).thenReturn(List.of()).thenReturn(List.of(viva(11, "6572", 1), viva(12, "6572", 2)));
        assertNull(activa().pasada(AHORA));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FilaPedido>> ins = ArgumentCaptor.forClass(List.class);
        verify(dao).insertar(ins.capture());
        assertEquals(2, ins.getValue().size());
        for (FilaPedido f : ins.getValue()) assertNull(f.imei());
        verify(dao).cerrarSimulador(12, "356001112223331", AHORA);
    }

    @Test void dosNuevasConElMismoImeiSoloLaPrimeraLoRecibe() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(10, "6572", "", "Cli", "i13128AzulA", "356001112223331"),
                fila(11, "6572", "", "Cli", "i13128AzulA", "356001112223331"),
                fila(12, "6572", "", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of())
                .thenReturn(List.of(viva(11, "6572", 1), viva(12, "6572", 2), viva(13, "6572", 3)));
        // al comprobar la segunda, la primera ya lo tiene
        when(dao.imeiEnOtraFilaSimulador("356001112223331", 12)).thenReturn(true);
        String aviso = activa().pasada(AHORA);
        assertTrue(aviso.contains("IMEI repetido en el Simulador"));
        verify(dao).cerrarSimulador(11, "356001112223331", AHORA);
        verify(dao, never()).cerrarSimulador(eq(12), any(), any());
    }

    @Test void unCierreRechazadoNoQuitaLaMarcaDeLaFila() throws Exception {
        FilaPedido marcada = new FilaPedido(5, AHORA.toLocalDate(), "Cli", "i13128AzulA", null, "6572", AHORA.toLocalDate(),
                SincroSimulador.ORIGEN, Canal.SIMULADOR, 1, null, null, null, null, null, null, null, null, null,
                "CANCELADO", "Simulador: cancelar", AHORA.minusDays(1), "Simulador", null, null, null, null, null, null, null);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(10, "6572", "", "Cli", "i13128AzulA", 356001112223331L)));
        when(dao.deSimulador(any())).thenReturn(List.of(marcada));
        when(dao.imeiEnOtraFilaSimulador("356001112223331", 5)).thenReturn(true);
        assertEquals("IMEI repetido en el Simulador", activa().pasada(AHORA));
        verify(dao, never()).cerrarSimulador(eq(5), any(), any());
        verify(dao, never()).notaSimulador(eq(5), any(), any(), any());
    }

    @Test void elImeiNumericoSeLeeComoEnteroTambienConDecimales() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(10, "6572", "", "Cli", "i13128AzulA", 356001112223331L),
                fila(11, "6574", "", "Cli", "i13128AzulA", 356001112223332.0)));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(5, "6572", 1), viva(6, "6574", 1)));
        assertNull(activa().pasada(AHORA));
        verify(dao).cerrarSimulador(5, "356001112223331", AHORA);
        verify(dao).cerrarSimulador(6, "356001112223332", AHORA);
    }
}
