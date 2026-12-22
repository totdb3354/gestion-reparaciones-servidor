package com.reparaciones.servidor.pedidos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    private LecturaSimulador lectura(ParticipanteSimulador p) {
        return new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "Marketplace B2B SL", 14, 5000, p);
    }

    /** Linea de hoy con las columnas Order id, Fecha, Cliente, SKU, IMEI. */
    private static TablaHoja.Fila filaF2(int n, String pedido, String cliente, String sku, String imei) {
        long serie = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.of(1899, 12, 30), AHORA.toLocalDate());
        return fila(n, pedido, serie, cliente, sku, imei);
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

    private static TablaHoja hojaConM(TablaHoja.Fila... filas) {
        return new TablaHoja(Map.of("Order id", 0, "Fecha", 1, "Cliente", 2, "SKU", 3, "IMEI", 4, LecturaSimulador.COLUMNA_M, 5),
                List.of(filas));
    }

    private static FilaPedido viva(int id, String pedido, int pos) {
        return new FilaPedido(id, AHORA.toLocalDate(), "Cli", "i13128AzulA", null, pedido, AHORA.toLocalDate(),
                SincroSimulador.ORIGEN, Canal.SIMULADOR, pos, null, null, null, null);
    }

    /** Un participante simulado que corre la lectura en {@link ParticipanteSimulador#enExclusiva} (como el real). */
    private static ParticipanteSimulador participante() {
        ParticipanteSimulador p = mock(ParticipanteSimulador.class);
        when(p.enExclusiva(any())).thenAnswer(i -> ((java.util.function.Supplier<?>) i.getArgument(0)).get());
        return p;
    }

    /** I1: con la fase 2, leer la hoja, compararla con ventas y aplicar va todo dentro de la exclusiva de ventas (el volcador no
     *  escribe entre medias). */
    @Test void conFase2TodaLaPasadaVaDentroDeLaExclusiva() throws Exception {
        boolean[] dentro = {false};
        List<String> pasos = new java.util.ArrayList<>();
        ParticipanteSimulador p = mock(ParticipanteSimulador.class);
        when(p.fase2()).thenReturn(true);
        when(p.excluidos()).thenReturn(List.of());
        when(p.enExclusiva(any())).thenAnswer(i -> {
            dentro[0] = true;
            try {
                return ((java.util.function.Supplier<?>) i.getArgument(0)).get();
            } finally {
                dentro[0] = false;
            }
        });
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenAnswer(i -> {
            pasos.add("leer:" + dentro[0]);
            return hoja(filaF2(2, "6605", "Marketplace B2B SL", "i14esim128RojoA100", ""));
        });
        when(p.antesDePlanificar(anyList(), any(), any())).thenAnswer(i -> {
            pasos.add("antes:" + dentro[0]);
            return i.getArgument(0);
        });
        doAnswer(i -> pasos.add("despues:" + dentro[0])).when(p).despuesDeAplicar(anyList(), anyMap(), any(), any());
        assertNull(lectura(p).pasada(AHORA));
        assertEquals(List.of("leer:true", "antes:true", "despues:true"), pasos);
    }

    @Test void sinFase2NoPideLaExclusiva() throws Exception {
        ParticipanteSimulador p = mock(ParticipanteSimulador.class);
        when(p.fase2()).thenReturn(false);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(filaF2(2, "6605", "Cli", "i14esim128RojoA100", "")));
        new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "Cli", 14, 5000, p).pasada(AHORA);
        verify(p, never()).enExclusiva(any());
        verify(sheets).leerUltimas(any(), any(), any(), anyInt());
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
                fila(2, 6572.0, "", "Cli", "i13128AzulA", ""),
                fila(3, 6572.0, "", "Cli", "i13128AzulA", 356001112223331L)));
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
                fila(2, "6573", "", "Cli", "i13128AzulA", ""),
                fila(3, "6573", "", "Cli", "i13128AzulA", "cancelar")));
        when(dao.deSimulador(any())).thenReturn(List.of())
                .thenReturn(List.of(viva(21, "6573", 1), viva(22, "6573", 2)));
        assertNull(activa().pasada(AHORA));
        InOrder orden = inOrder(dao);
        orden.verify(dao).insertar(any());
        orden.verify(dao).notaSimulador(eq(22), eq("CANCELADO"), startsWith("Simulador: "), eq(AHORA));
    }

    @Test void unImeiRepetidoEnUnaInsertadaNoSePoneYDejaAviso() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", ""),
                fila(3, "6572", "", "Cli", "i13128AzulA", "356001112223331")));
        when(dao.deSimulador(any())).thenReturn(List.of()).thenReturn(List.of(viva(11, "6572", 1), viva(12, "6572", 2)));
        when(dao.imeiEnOtraFilaSimulador(eq("356001112223331"), eq(12), any())).thenReturn(true);
        String aviso = activa().pasada(AHORA);
        assertTrue(aviso.contains("IMEI repetido en el Simulador"));
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(dao).notaSimulador(12, "EN_REVISION", "Simulador: IMEI repetido", AHORA);
    }

    @Test void unCierreConImeiRepetidoSeSaltaYElRestoSigue() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", 356001112223331L),
                fila(3, "6574", "", "Cli", "i13128AzulA", 356001112223332L)));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(5, "6572", 1), viva(6, "6574", 1)));
        when(dao.imeiEnOtraFilaSimulador(eq("356001112223331"), eq(5), any())).thenReturn(true);
        String aviso = activa().pasada(AHORA);
        assertEquals("IMEI repetido en el Simulador", aviso);
        verify(dao, never()).cerrarSimulador(eq(5), any(), any());
        verify(dao).cerrarSimulador(6, "356001112223332", AHORA);
        // la fila deja de reservar un segundo movil mientras alguien lo mira
        verify(dao).notaSimulador(5, "EN_REVISION", "Simulador: IMEI repetido", AHORA);
    }

    @Test void elOrdenDeAplicarSueltaImeisAntesDeCerrar() throws Exception {
        // la fila 7, cerrada con un IMEI, ya no tiene linea; la linea de 6575 cierra la viva 8
        FilaPedido cerrada = new FilaPedido(7, AHORA.toLocalDate(), "Cli", "i13128AzulA", "356001112223339", "6576",
                AHORA.toLocalDate(), SincroSimulador.ORIGEN, Canal.SIMULADOR, 1, AHORA.minusDays(1), null, null, null);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6575", "", "Cli", "i13128AzulA", 356001112223331L)));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(8, "6575", 1), cerrada));
        LecturaSimulador l = activa();
        assertNull(l.pasada(AHORA));
        // la primera pasada no quita nada: hace falta que falte en dos lecturas buenas seguidas
        verify(dao, never()).quitarImeiSimulador(anyInt(), any());
        clearInvocations(dao);
        assertNull(l.pasada(AHORA));
        InOrder orden = inOrder(dao);
        orden.verify(dao).quitarImeiSimulador(7, AHORA);
        orden.verify(dao).cerrarSimulador(8, "356001112223331", AHORA);
    }

    @Test void unFalloDeLaBaseDevuelveElAviso() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(fila(2, "6572", "", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("x"));
        assertEquals(LecturaSimulador.AVISO, activa().pasada(AHORA));
    }

    @Test void insertarRecibeLasFilasSinImei() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", ""),
                fila(3, "6572", "", "Cli", "i13128AzulA", "356001112223331")));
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
                fila(2, "6572", "", "Cli", "i13128AzulA", "356001112223331"),
                fila(3, "6572", "", "Cli", "i13128AzulA", "356001112223331"),
                fila(4, "6572", "", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of())
                .thenReturn(List.of(viva(11, "6572", 1), viva(12, "6572", 2), viva(13, "6572", 3)));
        // al comprobar la segunda, la primera ya lo tiene
        when(dao.imeiEnOtraFilaSimulador(eq("356001112223331"), eq(12), any())).thenReturn(true);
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
                fila(2, "6572", "", "Cli", "i13128AzulA", 356001112223331L)));
        when(dao.deSimulador(any())).thenReturn(List.of(marcada));
        when(dao.imeiEnOtraFilaSimulador(eq("356001112223331"), eq(5), any())).thenReturn(true);
        assertEquals("IMEI repetido en el Simulador", activa().pasada(AHORA));
        verify(dao, never()).cerrarSimulador(eq(5), any(), any());
        // no se quita la marca: se cambia por la del IMEI repetido
        verify(dao, never()).notaSimulador(eq(5), isNull(), any(), any());
        verify(dao).notaSimulador(5, "EN_REVISION", "Simulador: IMEI repetido", AHORA);
    }

    @Test void laMarcaDelImeiRepetidoSeQuedaEnLaPasadaSiguiente() throws Exception {
        FilaPedido marcada = new FilaPedido(5, AHORA.toLocalDate(), "Cli", "i13128AzulA", null, "6572", AHORA.toLocalDate(),
                SincroSimulador.ORIGEN, Canal.SIMULADOR, 1, null, null, null, null, null, null, null, null, null,
                "EN_REVISION", "Simulador: IMEI repetido", AHORA.minusMinutes(5), null, null, null, null, null, null, null, null,
                null, null, null);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", 356001112223331L)));
        when(dao.deSimulador(any())).thenReturn(List.of(marcada));
        when(dao.imeiEnOtraFilaSimulador(eq("356001112223331"), eq(5), any())).thenReturn(true);
        assertEquals("IMEI repetido en el Simulador", activa().pasada(AHORA));
        verify(dao, never()).cerrarSimulador(eq(5), any(), any());
        // ni se quita ni se vuelve a poner (no se llena el historial cada 5 minutos)
        verify(dao, never()).notaSimulador(eq(5), any(), any(), any());
    }

    @Test void elImeiRepetidoSoloMiraLasAbiertasYLasCerradasRecientes() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", 356001112223331L)));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(5, "6572", 1)));
        assertNull(activa().pasada(AHORA));
        verify(dao).imeiEnOtraFilaSimulador("356001112223331", 5, AHORA.toLocalDate().minusDays(VistaFilas.DIAS_PUESTOS));
        verify(dao).cerrarSimulador(5, "356001112223331", AHORA);
    }

    @Test void elImeiNumericoSeLeeComoEnteroTambienConDecimales() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", 356001112223331L),
                fila(3, "6574", "", "Cli", "i13128AzulA", 356001112223332.0)));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(5, "6572", 1), viva(6, "6574", 1)));
        assertNull(activa().pasada(AHORA));
        verify(dao).cerrarSimulador(5, "356001112223331", AHORA);
        verify(dao).cerrarSimulador(6, "356001112223332", AHORA);
    }
    // ---------------------------------------------------------------- dos lecturas seguidas y ventana

    private static FilaPedido vivaDel(int id, String pedido, java.time.LocalDate fecha) {
        return new FilaPedido(id, fecha, "Cli", "i13128AzulA", null, pedido, fecha, SincroSimulador.ORIGEN, Canal.SIMULADOR, 1,
                null, null, null, null);
    }

    @Test void unaLineaBorradaSoloSeCierraSiFaltaEnDosLecturasBuenasSeguidas() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(fila(2, "6572", "", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(4, "6572", 1), viva(5, "6500", 1)));
        LecturaSimulador l = activa();
        assertNull(l.pasada(AHORA));
        verify(dao, never()).cerrarSimulador(anyInt(), isNull(), any());
        assertNull(l.pasada(AHORA));
        verify(dao).cerrarSimulador(5, null, AHORA);
        verify(dao, never()).cerrarSimulador(eq(4), any(), any());
    }

    @Test void unaLecturaFallidaReiniciaLaCuentaDeLasBorradas() throws Exception {
        TablaHoja buena = hoja(fila(2, "6572", "", "Cli", "i13128AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(buena).thenThrow(new IOException("x"))
                .thenReturn(buena).thenReturn(buena);
        when(dao.deSimulador(any())).thenReturn(List.of(viva(4, "6572", 1), viva(5, "6500", 1)));
        LecturaSimulador l = activa();
        assertNull(l.pasada(AHORA));
        assertEquals(LecturaSimulador.AVISO, l.pasada(AHORA));
        assertNull(l.pasada(AHORA));
        verify(dao, never()).cerrarSimulador(anyInt(), isNull(), any());
        assertNull(l.pasada(AHORA));
        verify(dao).cerrarSimulador(5, null, AHORA);
    }

    @Test void losCierresConImeiYLasAltasNoEsperanALaSegundaLectura() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", 356001112223331L),
                fila(3, "6573", "", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(4, "6572", 1))).thenReturn(List.of(viva(6, "6573", 1)));
        assertNull(activa().pasada(AHORA));
        verify(dao).cerrarSimulador(4, "356001112223331", AHORA);
        verify(dao).insertar(any());
    }

    @Test void laVentanaSeLeeDeLaHojaPrimeraFilaYFechaMasAntigua() throws Exception {
        // se leyeron de la 4000 en adelante (no la hoja entera): 6570 esta cortado y lo anterior al 28/11 puede estar fuera
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(4000, "6570", "28/11/2026", "Cli", "i13128AzulA", ""),
                fila(4001, "6572", "29/11/2026", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(4, "6572", 1), vivaDel(5, "6500", AHORA.toLocalDate().minusDays(20)),
                vivaDel(6, "6501", AHORA.toLocalDate())));
        LecturaSimulador l = activa();
        l.pasada(AHORA);
        l.pasada(AHORA);
        verify(dao, never()).insertar(any());
        verify(dao, never()).cerrarSimulador(eq(5), any(), any());
        verify(dao).cerrarSimulador(6, null, AHORA);
    }

    @Test void losPedidosQueSePidenSonSoloLosDelCliente() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", ""),
                fila(3, "9001", "", "Otro", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(4, "6572", 1)));
        activa().pasada(AHORA);
        verify(dao).deSimulador(java.util.Set.of("6572"));
    }

    @Test void unPedidoQueNoSePuedeDarDeAltaNoFrenaALosDemas() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                fila(2, "6572", "", "Cli", "i13128AzulA", ""),
                fila(3, "6573", "", "Cli", "i13128AzulA", "cancelar"),
                fila(4, "6573", "", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of()).thenReturn(List.of(viva(21, "6573", 1), viva(22, "6573", 2)));
        doThrow(new org.springframework.dao.DataIntegrityViolationException("x")).doNothing().when(dao).insertar(any());
        String aviso = activa().pasada(AHORA);
        assertEquals(LecturaSimulador.AVISO_ALTA, aviso);
        verify(dao, times(2)).insertar(any());
        verify(dao).notaSimulador(eq(21), eq("CANCELADO"), startsWith("Simulador: "), eq(AHORA));
    }

    @Test void laColumnaMEsOpcional() {
        assertEquals(List.of("Order id", "Fecha", "Cliente", "SKU", "IMEI"), LecturaSimulador.FORMATO.obligatorias());
        assertEquals(List.of("Rectifica a factura (si procede)"), LecturaSimulador.FORMATO.opcionales());
        assertEquals(0, LecturaSimulador.FORMATO.ultimaColumnaMinima());
    }

    @Test void unaLineaCanceladaEnLaMSeCierraEnLaSegundaLecturaYSuPedidoSePide() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hojaConM(
                fila(2, "6572", "", "Cli", "i13128AzulA", "", "OK"),
                fila(3, "6582", "", "Cli", "i13128AzulA", "", "cancelado")));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(4, "6572", 1), viva(5, "6582", 1)));
        LecturaSimulador l = activa();
        assertNull(l.pasada(AHORA));
        verify(dao, never()).cerrarSimulador(anyInt(), isNull(), any());
        assertNull(l.pasada(AHORA));
        verify(dao).cerrarSimulador(5, null, AHORA);
        verify(dao, never()).cerrarSimulador(eq(4), any(), any());
        verify(dao, atLeastOnce()).deSimulador(argThat(c -> new HashSet<>(c).equals(Set.of("6572", "6582"))));
    }

    @Test void sinLaColumnaMSeLeeComoAntes() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(fila(2, "6582", "", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(5, "6582", 1)));
        LecturaSimulador l = activa();
        assertNull(l.pasada(AHORA));
        assertNull(l.pasada(AHORA));
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
    }

    @Test void conFase2LeeTodosLosClientesMenosLosExcluidosYLlamaAlParticipante() throws Exception {
        ParticipanteSimulador p = participante();
        when(p.fase2()).thenReturn(true);
        when(p.excluidos()).thenReturn(List.of("Reventa BV"));
        when(p.antesDePlanificar(anyList(), any(), any())).thenAnswer(i -> i.getArgument(0));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                filaF2(2, "6605", "Marketplace B2B SL", "i14esim128RojoA100", ""),
                filaF2(3, "6606", "Cliente Uno SL", "i15esim512VerdeA", ""),
                filaF2(4, "6607", "Reventa BV", "i13128RosaA100", "")));
        LecturaSimulador l = lectura(p);
        assertNull(l.pasada(AHORA));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FilaPedido>> insertadas = ArgumentCaptor.forClass(List.class);
        verify(dao, times(2)).insertar(insertadas.capture());
        assertEquals(Set.of("6605", "6606"), insertadas.getAllValues().stream().flatMap(List::stream)
                .map(FilaPedido::pedido).collect(java.util.stream.Collectors.toSet()));
        verify(p).despuesDeAplicar(anyList(), anyMap(), any(), eq(AHORA));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<String>> pedidos = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(dao, atLeastOnce()).deSimulador(pedidos.capture());
        assertFalse(pedidos.getAllValues().get(0).contains("6607"));
    }

    @Test void sinFase2NoLlamaAlParticipanteYSoloLeeElClienteDelAjuste() throws Exception {
        ParticipanteSimulador p = participante();
        when(p.fase2()).thenReturn(false);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                filaF2(2, "6605", "Marketplace B2B SL", "i14esim128RojoA100", ""),
                filaF2(3, "6606", "Cliente Uno SL", "i15esim512VerdeA", "")));
        assertNull(lectura(p).pasada(AHORA));
        verify(p, never()).antesDePlanificar(anyList(), any(), any());
        verify(p, never()).despuesDeAplicar(anyList(), anyMap(), any(), any());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<FilaPedido>> insertadas = ArgumentCaptor.forClass(List.class);
        verify(dao).insertar(insertadas.capture());
        assertEquals("6605", insertadas.getValue().get(0).pedido());
    }

    @Test void conFase2LasColumnasDeVentasSonOpcionales() {
        assertEquals(List.of("Rectifica a factura (si procede)", "Linea facturación", "Forma de pago", "Fecha factura",
                "Cantidad", "Precio", "IVA", "IMPORTE ADEUDADO"), LecturaSimulador.FORMATO_FASE2.opcionales());
        assertEquals(18, LecturaSimulador.FORMATO_FASE2.ultimaColumnaMinima());
    }

    @Test void elFormatoQueSePideDependeDeLaFase2() throws Exception {
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja());
        ParticipanteSimulador off = mock(ParticipanteSimulador.class);
        when(off.fase2()).thenReturn(false);
        lectura(off).pasada(AHORA);
        ArgumentCaptor<FormatoHoja> f = ArgumentCaptor.forClass(FormatoHoja.class);
        verify(sheets).leerUltimas(any(), any(), f.capture(), anyInt());
        assertSame(LecturaSimulador.FORMATO, f.getValue());
        ParticipanteSimulador on = participante();
        when(on.fase2()).thenReturn(true);
        when(on.excluidos()).thenReturn(List.of());
        when(on.antesDePlanificar(anyList(), any(), any())).thenAnswer(i -> i.getArgument(0));
        lectura(on).pasada(AHORA);
        ArgumentCaptor<FormatoHoja> f2 = ArgumentCaptor.forClass(FormatoHoja.class);
        verify(sheets, times(2)).leerUltimas(any(), any(), f2.capture(), anyInt());
        assertSame(LecturaSimulador.FORMATO_FASE2, f2.getAllValues().get(1));
    }

    @Test void siVentasFallaAntesDePlanificarNoSePlanificaYAvisa() throws Exception {
        ParticipanteSimulador p = participante();
        when(p.fase2()).thenReturn(true);
        when(p.excluidos()).thenReturn(List.of());
        when(p.antesDePlanificar(anyList(), any(), any())).thenThrow(new IllegalStateException("x"));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                filaF2(2, "6605", "Marketplace B2B SL", "i14esim128RojoA100", "")));
        assertEquals(LecturaSimulador.AVISO, lectura(p).pasada(AHORA));
        verify(dao, never()).insertar(anyList());
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(p, never()).despuesDeAplicar(anyList(), anyMap(), any(), any());
    }

    @Test void conFase2NoHaceFaltaElClienteDelAjuste() throws Exception {
        ParticipanteSimulador p = participante();
        when(p.fase2()).thenReturn(true);
        when(p.excluidos()).thenReturn(List.of());
        when(p.antesDePlanificar(anyList(), any(), any())).thenAnswer(i -> i.getArgument(0));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja());
        new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "", 14, 5000, p).pasada(AHORA);
        verify(sheets).leerUltimas(any(), any(), any(), anyInt());
    }

    @Test void siVentasFallaTrasAplicarLaLecturaSigueYAvisa() throws Exception {
        ParticipanteSimulador p = participante();
        when(p.fase2()).thenReturn(true);
        when(p.excluidos()).thenReturn(List.of());
        when(p.antesDePlanificar(anyList(), any(), any())).thenAnswer(i -> i.getArgument(0));
        doThrow(new IllegalStateException("x")).when(p).despuesDeAplicar(anyList(), anyMap(), any(), any());
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                filaF2(2, "6605", "Marketplace B2B SL", "i14esim128RojoA100", "")));
        String aviso = lectura(p).pasada(AHORA);
        assertEquals("No se pudo poner al dia Ventas", aviso);
        verify(dao).insertar(anyList());
    }

    @Test void despuesDeAplicarRecibeLaFilaDeLaHojaYElIdDeLaInsertada() throws Exception {
        ParticipanteSimulador p = participante();
        when(p.fase2()).thenReturn(true);
        when(p.excluidos()).thenReturn(List.of());
        when(p.antesDePlanificar(anyList(), any(), any())).thenAnswer(i -> i.getArgument(0));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                filaF2(2, "6605", "Marketplace B2B SL", "i14esim128RojoA100", "")));
        when(dao.deSimulador(any())).thenReturn(List.of()).thenReturn(List.of(viva(77, "6605", 1)));
        assertNull(lectura(p).pasada(AHORA));
        verify(p).despuesDeAplicar(anyList(), eq(Map.of(2, 77)), any(), eq(AHORA));
    }

    // ---- Entrega 2: filas del ERP (marcadas y por crear) ----

    private static FilaPedido vivaDe(int id, String pedido, int pos) {
        return new FilaPedido(id, AHORA.toLocalDate(), "Marketplace B2B SL", "i13128AzulA", null, pedido, AHORA.toLocalDate(),
                SincroSimulador.ORIGEN, Canal.SIMULADOR, pos, null, null, null, null);
    }

    private static ParticipanteSimulador conFase2() {
        ParticipanteSimulador p = participante();
        when(p.fase2()).thenReturn(true);
        when(p.excluidos()).thenReturn(List.of());
        when(p.antesDePlanificar(anyList(), any(), any())).thenAnswer(i -> i.getArgument(0));
        return p;
    }

    @Test void sinFase2NoPideLasFilasDelErp() throws Exception {
        ParticipanteSimulador p = mock(ParticipanteSimulador.class);
        when(p.fase2()).thenReturn(false);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(filaF2(2, "6605", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(7, "6605", 1)));
        new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "Cli", 14, 5000, p).pasada(AHORA);
        verify(p, never()).filasMarcadas(any());
        verify(p, never()).filasAmbiguas(any());
        verify(p, never()).protegidas();
    }

    /** Las marcas y las protegidas se piden una vez por pasada, dentro de la exclusiva y con la misma tabla leida. */
    @Test void lasFilasDelErpSePidenDentroDeLaExclusivaConLaTablaLeida() throws Exception {
        boolean[] dentro = {false};
        List<String> pasos = new java.util.ArrayList<>();
        ParticipanteSimulador p = conFase2();
        doAnswer(i -> {
            dentro[0] = true;
            try {
                return ((java.util.function.Supplier<?>) i.getArgument(0)).get();
            } finally {
                dentro[0] = false;
            }
        }).when(p).enExclusiva(any());
        TablaHoja t = hoja(filaF2(2, "6605", "Marketplace B2B SL", "i13128AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(t);
        when(p.filasMarcadas(any())).thenAnswer(i -> {
            pasos.add("marcadas:" + dentro[0] + ":" + (i.getArgument(0) == t));
            return Map.of();
        });
        when(p.filasAmbiguas(any())).thenAnswer(i -> {
            pasos.add("ambiguas:" + dentro[0] + ":" + (i.getArgument(0) == t));
            return Set.of();
        });
        when(p.protegidas()).thenAnswer(i -> {
            pasos.add("protegidas:" + dentro[0]);
            return Set.of();
        });
        lectura(p).pasada(AHORA);
        assertEquals(List.of("marcadas:true:true", "ambiguas:true:true", "protegidas:true"), pasos);
    }

    /** La marca manda sobre el orden y una fila del ERP por crear (sin linea en la hoja) no se cierra en dos lecturas seguidas. */
    @Test void conFase2EmparejaPorLaMarcaYNoCierraLasProtegidas() throws Exception {
        ParticipanteSimulador p = conFase2();
        TablaHoja t = hoja(filaF2(2, "6605", "Marketplace B2B SL", "i13128AzulA", ""),
                filaF2(3, "6605", "Marketplace B2B SL", "i13128AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(t);
        when(p.filasMarcadas(t)).thenReturn(Map.of(2, 8, 3, 7));
        when(p.protegidas()).thenReturn(Set.of(9));
        when(dao.deSimulador(any())).thenReturn(List.of(vivaDe(7, "6605", 1), vivaDe(8, "6605", 2), vivaDe(9, "6606", 1)));
        LecturaSimulador l = lectura(p);
        assertNull(l.pasada(AHORA));
        assertNull(l.pasada(AHORA));
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(dao, never()).insertar(anyList());
        verify(p, times(2)).despuesDeAplicar(anyList(), eq(Map.of(2, 8, 3, 7)), any(), eq(AHORA));
    }

    /** Sin protegerla, la misma fila se cerraria en la segunda lectura (el test de arriba no pasa por casualidad). */
    @Test void sinProtegerlaLaFilaQueFaltaSeCierraEnLaSegundaLectura() throws Exception {
        ParticipanteSimulador p = conFase2();
        TablaHoja t = hoja(filaF2(2, "6605", "Marketplace B2B SL", "i13128AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(t);
        when(dao.deSimulador(any())).thenReturn(List.of(vivaDe(7, "6605", 1), vivaDe(9, "6606", 1)));
        LecturaSimulador l = lectura(p);
        l.pasada(AHORA);
        l.pasada(AHORA);
        verify(dao).cerrarSimulador(9, null, AHORA);
    }

    /** Las filas de la hoja con una marca ambigua (copiadas a mano) no entran como nuevas. */
    @Test void unaFilaConMarcaAmbiguaNoSeDaDeAlta() throws Exception {
        ParticipanteSimulador p = conFase2();
        TablaHoja t = hoja(filaF2(2, "6605", "Marketplace B2B SL", "i13128AzulA", ""),
                filaF2(3, "6605", "Marketplace B2B SL", "i13128AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(t);
        when(p.filasAmbiguas(t)).thenReturn(Set.of(2, 3));
        when(p.protegidas()).thenReturn(Set.of(7));
        when(dao.deSimulador(any())).thenReturn(List.of(vivaDe(7, "6605", 1)));
        LecturaSimulador l = lectura(p);
        assertNull(l.pasada(AHORA));
        assertNull(l.pasada(AHORA));
        verify(dao, never()).insertar(anyList());
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
    }

    /** Si no se pueden saber las filas por crear, no se planifica: podria cerrar una linea del ERP que aun no esta en la hoja. */
    @Test void siFallanLasProtegidasNoSePlanificaYAvisa() throws Exception {
        ParticipanteSimulador p = conFase2();
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                filaF2(2, "6605", "Marketplace B2B SL", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of(vivaDe(7, "6605", 1), vivaDe(9, "6606", 1)));
        when(p.protegidas()).thenThrow(new IllegalStateException("x"));
        assertEquals(LecturaSimulador.AVISO, lectura(p).pasada(AHORA));
        verify(dao, never()).insertar(anyList());
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(p, never()).despuesDeAplicar(anyList(), anyMap(), any(), any());
    }

    /** Revision: las protegidas se piden despues de leer las filas existentes (una fila creada entre medias sale en las dos),
     *  todavia dentro de la exclusiva. */
    @Test void lasProtegidasSePidenDespuesDeLasFilasExistentes() throws Exception {
        boolean[] dentro = {false};
        ParticipanteSimulador p = conFase2();
        doAnswer(i -> {
            dentro[0] = true;
            try {
                return ((java.util.function.Supplier<?>) i.getArgument(0)).get();
            } finally {
                dentro[0] = false;
            }
        }).when(p).enExclusiva(any());
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                filaF2(2, "6605", "Marketplace B2B SL", "i13128AzulA", "")));
        boolean[] protegidasDentro = {false};
        when(p.protegidas()).thenAnswer(i -> {
            protegidasDentro[0] = dentro[0];
            return Set.of();
        });
        lectura(p).pasada(AHORA);
        InOrder orden = inOrder(dao, p);
        orden.verify(p).filasMarcadas(any());
        orden.verify(dao).deSimulador(any());
        orden.verify(p).protegidas();
        assertTrue(protegidasDentro[0]);
    }

    /** Revision (decision del controlador): si no se pueden buscar las marcas, la pasada para con el aviso y la cuenta de las
     *  borradas vuelve a empezar, como cualquier lectura fallida. */
    @Test void siFallanLasMarcasNoSePlanificaYLaCuentaDeBorradasEmpiezaDeNuevo() throws Exception {
        ParticipanteSimulador p = conFase2();
        TablaHoja t = hoja(filaF2(2, "6605", "Marketplace B2B SL", "i13128AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(t);
        when(dao.deSimulador(any())).thenReturn(List.of(vivaDe(7, "6605", 1), vivaDe(9, "6606", 1)));
        when(p.filasMarcadas(any())).thenReturn(Map.of()).thenThrow(new IllegalStateException("marcas")).thenReturn(Map.of());
        LecturaSimulador l = lectura(p);
        assertNull(l.pasada(AHORA));                               // la 9 falta por primera vez
        assertEquals(LecturaSimulador.AVISO, l.pasada(AHORA));     // sin marcas: para
        verify(p, times(1)).despuesDeAplicar(anyList(), anyMap(), any(), any());
        assertNull(l.pasada(AHORA));                               // vuelve a ser la primera vez
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
        assertNull(l.pasada(AHORA));
        verify(dao).cerrarSimulador(9, null, AHORA);
    }

    /** Revision: un pedido cuyas lineas esperan a una fila del ERP por crear se avisa en el registro una vez (sin el pedido: solo
     *  ids de fila y cantidades), no en cada pasada. */
    @Test void unPedidoEnEsperaSeAvisaUnaVez() throws Exception {
        ch.qos.logback.classic.Logger registro = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(LecturaSimulador.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> eventos = new ch.qos.logback.core.read.ListAppender<>();
        eventos.start();
        registro.addAppender(eventos);
        try {
            ParticipanteSimulador p = conFase2();
            when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(
                    filaF2(2, "6605", "Marketplace B2B SL", "i13128AzulA", "")));
            when(dao.deSimulador(any())).thenReturn(List.of(vivaDe(7, "6605", 1)));
            when(p.protegidas()).thenReturn(Set.of(7));
            LecturaSimulador l = lectura(p);
            assertNull(l.pasada(AHORA));
            assertNull(l.pasada(AHORA));
            verify(dao, never()).insertar(anyList());
            List<String> avisos = eventos.list.stream()
                    .filter(e -> e.getLevel().isGreaterOrEqual(ch.qos.logback.classic.Level.INFO))
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .filter(m -> m.contains("esperan")).toList();
            assertEquals(1, avisos.size(), avisos.toString());
            assertFalse(avisos.get(0).contains("6605"), "el registro no lleva el pedido");
            assertTrue(avisos.get(0).contains("7"));
        } finally {
            registro.detachAppender(eventos);
        }
    }

    // ---- Revision final de la entrega 2 ----

    /** C-1: un pedido del ERP aun sin filas en la hoja deja su numero en espera: la linea de un script con ese numero (otro SKU)
     *  no se da de alta bajo el y no se cierra nada suyo, por muchas lecturas que pasen. */
    @Test void unPedidoDelErpPorEscribirNoSeTocaEnLaLectura() throws Exception {
        ParticipanteSimulador p = conFase2();
        TablaHoja t = hoja(filaF2(2, "6605", "Cliente Dos SL", "i15256AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(t);
        when(p.protegidas()).thenReturn(Set.of(7));
        when(p.pedidosPorEscribir()).thenReturn(Set.of("6605"));
        when(dao.deSimulador(any())).thenReturn(List.of(vivaDe(7, "6605", 1)));
        LecturaSimulador l = lectura(p);
        // Important-1 (2.ª ronda): no en silencio: la lectura lo dice en su aviso (solo el recuento)
        assertEquals("1 pedido(s) del Simulador sin dar de alta: su número es el de un pedido del ERP aún sin escribir", l.pasada(AHORA));
        assertEquals("1 pedido(s) del Simulador sin dar de alta: su número es el de un pedido del ERP aún sin escribir", l.pasada(AHORA));
        verify(dao, never()).insertar(anyList());
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(p, times(2)).despuesDeAplicar(anyList(), eq(Map.of()), any(), eq(AHORA));
    }

    /** Important-1 (2.ª ronda): el registro lo dice una vez mientras siga igual, con el recuento y sin el número del pedido. */
    @Test void unPedidoRetenidoSeAvisaEnElRegistroUnaVezSinElPedido() throws Exception {
        ch.qos.logback.classic.Logger registro = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(LecturaSimulador.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> eventos = new ch.qos.logback.core.read.ListAppender<>();
        eventos.start();
        registro.addAppender(eventos);
        try {
            ParticipanteSimulador p = conFase2();
            when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(filaF2(2, "6605", "Cliente Dos SL", "i15256AzulA", "")));
            when(p.pedidosPorEscribir()).thenReturn(Set.of("6605"));
            when(dao.deSimulador(any())).thenReturn(List.of());
            LecturaSimulador l = lectura(p);
            l.pasada(AHORA);
            l.pasada(AHORA);
            List<String> avisos = eventos.list.stream()
                    .filter(e -> e.getLevel().isGreaterOrEqual(ch.qos.logback.classic.Level.WARN))
                    .map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .filter(m -> m.contains("pedido del ERP")).toList();
            assertEquals(1, avisos.size(), avisos.toString());
            assertFalse(avisos.get(0).contains("6605"), "el registro no lleva el pedido");
            assertTrue(avisos.get(0).contains("1 pedido"), avisos.get(0));
        } finally {
            registro.detachAppender(eventos);
        }
    }

    /** I-4: con el interruptor de escribir apagado pero con filas del ERP vivas (se apago con la cola sin vaciar), la lectura sigue
     *  respetando sus marcas y sus protegidas: una fila por crear no se cierra y la linea de una fila marcada se empareja por la
     *  marca. Sin exclusiva y sin ventas (no hay volcador). */
    @Test void conElInterruptorApagadoYFilasDelErpVivasSeRespetanSusMarcasYProtegidas() throws Exception {
        ParticipanteSimulador p = mock(ParticipanteSimulador.class);
        when(p.fase2()).thenReturn(false);
        when(p.respetaFilasDelErp()).thenReturn(true);
        TablaHoja t = hoja(filaF2(2, "6605", "Cli", "i13128AzulA", ""), filaF2(3, "6605", "Cli", "i13128AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(t);
        when(p.filasMarcadas(t)).thenReturn(Map.of(2, 8, 3, 7));
        when(p.protegidas()).thenReturn(Set.of(9));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(7, "6605", 1), viva(8, "6605", 2), viva(9, "6606", 1)));
        LecturaSimulador l = new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "Cli", 14, 5000, p);
        assertNull(l.pasada(AHORA));
        assertNull(l.pasada(AHORA));
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(dao, never()).insertar(anyList());
        verify(p, times(2)).filasMarcadas(t);
        verify(p, times(2)).pedidosPorEscribir();
        verify(p, never()).enExclusiva(any());
        verify(p, never()).antesDePlanificar(anyList(), any(), any());
        verify(p, never()).despuesDeAplicar(anyList(), anyMap(), any(), any());
        // el formato y los clientes siguen siendo los de la fase 1
        verify(sheets, times(2)).leerUltimas("h", "Registro actividad", LecturaSimulador.FORMATO, 5000);
    }

    /** I-4: si no se puede saber si hay filas del ERP vivas, no se planifica (podria cerrar una por crear). */
    @Test void conElInterruptorApagadoSiFallaLaConsultaDeFilasDelErpNoSePlanifica() throws Exception {
        ParticipanteSimulador p = mock(ParticipanteSimulador.class);
        when(p.fase2()).thenReturn(false);
        when(p.respetaFilasDelErp()).thenThrow(new IllegalStateException("base"));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(hoja(filaF2(2, "6605", "Cli", "i13128AzulA", "")));
        when(dao.deSimulador(any())).thenReturn(List.of(viva(9, "6606", 1)));
        assertEquals(LecturaSimulador.AVISO,
                new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "Cli", 14, 5000, p).pasada(AHORA));
        verify(dao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(dao, never()).insertar(anyList());
    }

    /** I-4: con el interruptor apagado desde el principio (ninguna fila del ERP), la lectura con ventas hace exactamente lo mismo
     *  que sin ventas (la de antes de la entrega): mismas altas y mismos cierres, y ni marcas ni nada de ventas. */
    @Test void conElInterruptorApagadoDesdeElPrincipioTodoSigueComoAntes() throws Exception {
        TablaHoja t = hoja(filaF2(2, "6572", "Cli", "i13128AzulA", ""), filaF2(3, "6573", "Cli", "i13128AzulA", ""),
                filaF2(4, "6574", "Otro SL", "i13128AzulA", ""));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenReturn(t);
        when(dao.deSimulador(any())).thenReturn(List.of(viva(4, "6572", 1), viva(5, "6500", 1)));

        List<String> sinVentas = interacciones(new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "Cli", 14, 5000));

        com.reparaciones.servidor.ventas.VentasDAO ventasDao = mock(com.reparaciones.servidor.ventas.VentasDAO.class);
        com.reparaciones.servidor.ventas.HojaEscritura hojaEscritura = mock(com.reparaciones.servidor.ventas.HojaEscritura.class);
        com.reparaciones.servidor.ventas.HojaEstructura hojaEstructura = mock(com.reparaciones.servidor.ventas.HojaEstructura.class);
        com.reparaciones.servidor.ventas.SincroVentas ventas = new com.reparaciones.servidor.ventas.SincroVentas(
                new com.reparaciones.servidor.ventas.AjustesVentas(false, "", "Cli", "h", "Registro actividad"), ventasDao, sheets,
                new com.reparaciones.servidor.ventas.CerrojoSimulador(), hojaEscritura, hojaEstructura, dao);
        List<String> conVentas = interacciones(new LecturaSimulador(sheets, dao, true, "h", "Registro actividad", "Cli", 14, 5000, ventas));

        assertEquals(sinVentas, conVentas);
        assertTrue(sinVentas.stream().anyMatch(s -> s.startsWith("insertar")), sinVentas.toString());
        assertTrue(sinVentas.stream().anyMatch(s -> s.startsWith("cerrarSimulador")), sinVentas.toString());
        verifyNoInteractions(hojaEscritura, hojaEstructura);
        verify(ventasDao, atLeastOnce()).hayFilasDelErpVivas();
        verifyNoMoreInteractions(ventasDao);
    }

    /** Dos lecturas seguidas con la hoja y la base del test; las llamadas a FilasDAO, en orden, como texto. */
    private List<String> interacciones(LecturaSimulador l) {
        clearInvocations(dao, sheets);
        l.pasada(AHORA);
        l.pasada(AHORA);
        return mockingDetails(dao).getInvocations().stream().map(i -> i.getMethod().getName() + i.getArguments().length
                + java.util.Arrays.deepToString(i.getArguments())).toList();
    }
}
