package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.pedidos.ClienteSheets;
import com.reparaciones.servidor.pedidos.LecturaSimulador;
import com.reparaciones.servidor.pedidos.TablaHoja;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.reparaciones.servidor.ventas.PlanVolcadoTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VolcadorTest {

    private static final LocalDateTime AHORA_T = LocalDateTime.of(2026, 12, 15, 10, 30, 0);
    private static final String HOJA = "hoja-de-prueba";
    private static final String PESTANA = "Registro actividad";

    private final VentasDAO dao = mock(VentasDAO.class);
    private final ClienteSheets sheets = mock(ClienteSheets.class);
    private final HojaEscritura hoja = mock(HojaEscritura.class);
    private final HojaEstructura estructura = mock(HojaEstructura.class);
    private final CerrojoSimulador cerrojo = new CerrojoSimulador();

    private Volcador volcador(boolean escribir) {
        return new Volcador(new AjustesVentas(escribir, "", "Marketplace B2B SL", HOJA, PESTANA), dao, sheets, hoja, estructura, 5000,
                cerrojo);
    }

    /** Sin marcas mientras el test no diga otra cosa. */
    @BeforeEach void sinMarcas() throws Exception {
        when(estructura.marcas(any(), anyInt())).thenReturn(Marcas.unicas(Map.of()));
        // la base da por borrada la fila salvo que el test diga otra cosa (I-2)
        when(dao.borrada(anyInt(), any(), any())).thenReturn(true);
    }

    private void leer(TablaHoja primera, TablaHoja... siguientes) throws Exception {
        when(sheets.leerUltimas(HOJA, PESTANA, LecturaSimulador.FORMATO_FASE2, 5000)).thenReturn(primera, siguientes);
    }

    @Test void pendienteEscritaYConfirmadaQuedaVolcada() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, true);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(dao.contarPendientes()).thenReturn(1);
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", "")), tabla(fila(2, "6606", SKU, 359000000000009L, "OK", AHORA)));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(2, "L", IMEI, null),
                new PlanVolcado.Celda(2, "M", "OK", "#B6D7A8"), new PlanVolcado.Celda(2, "R", AHORA, null)));
        verify(dao).volcada(7, IMEI, true, IMEI, true);
        verify(dao, never()).fallo(anyInt(), any(), any());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
        assertEquals(AHORA_T, v.estado().ultimaPasada());
        assertEquals(AHORA_T, v.estado().ultimaBuena());
        assertNull(v.estado().ultimoError());
        assertEquals(1, v.estado().pendientes());
    }

    @Test void elIdDeLaPestanaSePideEnCadaPasada() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55, 56);
        TablaHoja vacia = tabla(fila(2, "6606", SKU, "", "", ""));
        TablaHoja escrita = tabla(fila(2, "6606", SKU, 359000000000009L, "", ""));
        leer(vacia, escrita, vacia, escrita);
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        v.pasada(AHORA_T.plusSeconds(20));

        verify(hoja, times(2)).idPestana(HOJA, PESTANA);
        verify(hoja).escribir(eq(HOJA), eq(55), anyList());
        verify(hoja).escribir(eq(HOJA), eq(56), anyList());
    }

    @Test void escribeJustoTrasLeerYApuntaDespues() throws Exception {
        EstadoLinea conflicto = linea(6, "6605", 1, "", false, IMEI2, null);
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(conflicto, e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // en la fila del 6605 alguien ha puesto otro IMEI: conflicto
        leer(tabla(fila(2, "6605", SKU, "359000000000025", "", ""), fila(3, "6606", SKU, "", "", "")),
                tabla(fila(2, "6605", SKU, "359000000000025", "", ""), fila(3, "6606", SKU, 359000000000009L, "", "")));

        volcador(true).pasada(AHORA_T);

        var orden = inOrder(hoja, sheets, dao);
        orden.verify(hoja).idPestana(HOJA, PESTANA);
        orden.verify(sheets).leerUltimas(HOJA, PESTANA, LecturaSimulador.FORMATO_FASE2, 5000);
        orden.verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(3, "L", IMEI, null)));
        orden.verify(dao).conflicto(6, "L", "359000000000025", AHORA_T);
        orden.verify(sheets).leerUltimas(HOJA, PESTANA, LecturaSimulador.FORMATO_FASE2, 5000);
        orden.verify(dao).volcada(7, IMEI, false, IMEI, null);
    }

    @Test void siLaFilaEscritaSeMovioSeAvisaConSuNumero() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // al releer, en la fila 2 hay otro pedido (la del 6606 ha bajado a la 3)
        leer(tabla(fila(2, "6606", SKU, "", "", "")),
                tabla(fila(2, "6610", SKU, 359000000000009L, "", ""), fila(3, "6606", SKU, "", "", "")));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao).fallo(7, "Se escribió en una fila que se movió: revisar la fila 2", AHORA_T);
        verify(dao, never()).fallo(7, "Escrito pero no se confirma", AHORA_T);
        verify(dao, never()).volcada(anyInt(), any(), anyBoolean(), any(), any());
        assertEquals("Se escribió en una fila que se movió: revisar la fila 2", v.estado().ultimoError());
    }

    @Test void conLaMCanceladaSoloSeEscribeLaL() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, true);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "cancelado", "")), tabla(fila(2, "6606", SKU, 359000000000009L, "cancelado", "")));

        volcador(true).pasada(AHORA_T);

        verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(2, "L", IMEI, null)));
        verify(dao).volcada(7, IMEI, true, IMEI, true);
    }

    @Test void conCabeceraEnLaRNoSeEscribe() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, true)));
        var conR = new java.util.HashMap<>(COLUMNAS);
        conR.put("Fecha OK", 17);
        leer(new TablaHoja(conR, List.of(fila(2, "6606", SKU, "", "", ""))));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        verify(dao, never()).fallo(anyInt(), any(), any());
        assertEquals("Las columnas del Simulador han cambiado: no se escribe", v.estado().ultimoError());
    }

    @Test void escritoPeroNoConfirmadoEsFallo() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // al releer, alguien ya ha puesto otra cosa en la L
        leer(tabla(fila(2, "6606", SKU, "", "", "")), tabla(fila(2, "6606", SKU, IMEI2, "", "")));

        volcador(true).pasada(AHORA_T);

        verify(hoja).escribir(eq(HOJA), eq(55), anyList());
        verify(dao).fallo(7, "Escrito pero no se confirma", AHORA_T);
        verify(dao, never()).volcada(anyInt(), any(), anyBoolean(), any(), any());
    }

    @Test void conflictoSeApuntaYNoSeEscribe() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI2, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        leer(tabla(fila(2, "6606", SKU, IMEI, "", "")));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflicto(7, "L", IMEI, AHORA_T);
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        verify(sheets, times(1)).leerUltimas(any(), any(), any(), anyInt());
    }

    @Test void sinFilaEsFalloYLoYaVolcadoQuedaVolcado() throws Exception {
        EstadoLinea perdida = linea(7, "6699", 1, "", false, IMEI, null);
        EstadoLinea hecha = linea(8, "6606", 1, "", false, IMEI, true);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(perdida, hecha));
        leer(tabla(fila(2, "6606", SKU, IMEI, "OK", AHORA)));

        volcador(true).pasada(AHORA_T);

        verify(dao).fallo(7, "No se encuentra la fila en el Simulador", AHORA_T);
        verify(dao).volcada(8, IMEI, true, IMEI, true);
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
    }

    @Test void sinPermisoDeEditorEsFalloConAviso() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", "")));
        doThrow(new IOException("Google Sheets respondió 403")).when(hoja).escribir(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao, never()).fallo(anyInt(), any(), any());
        verify(dao, never()).volcada(anyInt(), any(), anyBoolean(), any(), any());
        assertEquals("El ERP no puede escribir en el Simulador", v.estado().ultimoError());
        assertEquals(AHORA_T, v.estado().ultimaPasada());
        assertNull(v.estado().ultimaBuena());
    }

    /** I5: un fallo de Google al leer no es culpa de ninguna linea: no les cuenta un intento (no acaban en error final por una
     *  caida de Google); se para el volcador un rato. */
    @Test void unFalloAlLeerNoCuentaIntentoEnLasLineasYNoEscribe() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null), linea(8, "6607", 1, "", false, IMEI2, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets no respondió a tiempo"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao, never()).fallo(anyInt(), any(), any());
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        assertEquals("No se pudo leer el Simulador para volcar", v.estado().ultimoError());
    }

    @Test void un403AlLeerNoDiceQueNoPuedeEscribir() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets respondió 403"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        assertEquals("No se pudo leer el Simulador para volcar", v.estado().ultimoError());
    }

    @Test void un403AlPedirLaPestanaEsSinPermiso() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenThrow(new IOException("Google Sheets respondió 403"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verifyNoInteractions(sheets);
        verify(dao, never()).fallo(anyInt(), any(), any());
        assertEquals("El ERP no puede escribir en el Simulador", v.estado().ultimoError());
    }

    @Test void conLasColumnasMovidasNoSeEscribe() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        var movidas = new java.util.HashMap<>(COLUMNAS);
        movidas.put(LecturaSimulador.COLUMNA_M, 13);
        leer(new TablaHoja(movidas, List.of(fila(2, "6606", SKU, "", "", ""))));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        verify(dao, never()).fallo(anyInt(), any(), any());
        assertTrue(v.estado().ultimoError().contains("columnas"));
        assertNotNull(v.estado().ultimoError());
    }

    @Test void unErrorInesperadoNoSaleDeLaPasada() throws Exception {
        when(dao.pendientes(eq(200), any())).thenThrow(new IllegalStateException("base de datos caida"));
        Volcador v = volcador(true);
        assertDoesNotThrow(() -> v.pasada(AHORA_T));
        assertNotNull(v.estado().ultimoError());
    }

    @Test void interrumpidoRestauraLaInterrupcion() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new InterruptedException());
        try {
            volcador(true).pasada(AHORA_T);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
    }

    @Test void sinPendientesNoLeeLaHoja() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verifyNoInteractions(sheets, hoja, estructura);
        assertEquals(AHORA_T, v.estado().ultimaPasada());
        assertEquals(0, v.estado().pendientes());
    }

    @Test void apagadoNoHaceNada() {
        volcador(false).pasada(AHORA_T);
        verifyNoInteractions(dao, sheets, hoja, estructura);
    }

    /** I5: solo pide a la base las lineas que toca intentar ahora (la espera creciente la aplica la consulta). */
    @Test void soloPideLasQueTocaIntentarAhora() {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of());
        volcador(true).pasada(AHORA_T);
        verify(dao).pendientes(200, AHORA_T);
    }

    /** I5: un 429 (o un 5xx) de Google para todo el volcador un rato, sin contar intento a las lineas; despues vuelve a probar. */
    @Test void un429ParaElVolcadorUnRatoSinContarIntentos() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", "")));
        doThrow(new IOException("Google Sheets respondió 429")).when(hoja).escribir(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        v.pasada(AHORA_T.plusSeconds(20));
        v.pasada(AHORA_T.plusSeconds(40));

        verify(hoja, times(1)).escribir(any(), anyInt(), anyList());
        verify(dao, times(1)).pendientes(eq(200), any());
        verify(dao, never()).fallo(anyInt(), any(), any());
        assertNotNull(v.estado().ultimoError());

        v.pasada(AHORA_T.plusSeconds(61));
        verify(dao, times(2)).pendientes(eq(200), any());
    }

    @Test void un503AlLeerTambienParaElVolcador() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets respondió 503"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        v.pasada(AHORA_T.plusSeconds(20));

        verify(dao, times(1)).pendientes(eq(200), any());
        verify(dao, never()).fallo(anyInt(), any(), any());
    }

    /** I5: la pausa crece si Google sigue fallando (1 min, 2 min...) y se olvida tras una pasada buena. */
    @Test void laPausaCreceSiGoogleSigueFallando() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets respondió 503"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);                       // pausa 1 min
        v.pasada(AHORA_T.plusSeconds(61));       // falla otra vez: pausa 2 min
        v.pasada(AHORA_T.plusSeconds(61 + 100)); // aun en pausa
        verify(dao, times(2)).pendientes(eq(200), any());
        v.pasada(AHORA_T.plusSeconds(61 + 121));
        verify(dao, times(3)).pendientes(eq(200), any());
    }

    /** n2: una pasada con la cola vacia tambien olvida la pausa acumulada; un 429 suelto de dias despues pausa 1 min, no 30. */
    @Test void unaPasadaConLaColaVaciaOlvidaLaPausaAcumulada() throws Exception {
        List<EstadoLinea> una = List.of(linea(7, "6606", 1, "", false, IMEI, null));
        when(dao.pendientes(eq(200), any())).thenReturn(una, una, una, List.of(), una, una);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets respondió 503"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);                        // pausa 1 min
        v.pasada(AHORA_T.plusSeconds(61));        // pausa 2 min
        v.pasada(AHORA_T.plusSeconds(182));       // pausa 4 min
        v.pasada(AHORA_T.plusSeconds(423));       // cola vacia: se olvida
        v.pasada(AHORA_T.plusSeconds(424));       // un 503 suelto: pausa 1 min
        v.pasada(AHORA_T.plusSeconds(485));
        verify(dao, times(6)).pendientes(eq(200), any());
    }

    /** I5: un 400 en el lote (una celda mala) no frena a las demas: se reintenta linea a linea y solo falla la mala. */
    @Test void un400EnElLoteSeReintentaLineaALinea() throws Exception {
        EstadoLinea buena = linea(7, "6606", 1, "", false, IMEI, null);
        EstadoLinea mala = linea(8, "6607", 1, "", false, IMEI2, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(buena, mala));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        List<PlanVolcado.Celda> celdaBuena = List.of(new PlanVolcado.Celda(2, "L", IMEI, null));
        List<PlanVolcado.Celda> celdaMala = List.of(new PlanVolcado.Celda(3, "L", IMEI2, null));
        leer(tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6607", SKU, "", "", "")),
                tabla(fila(2, "6606", SKU, 359000000000009L, "", ""), fila(3, "6607", SKU, "", "", "")));
        doThrow(new IOException("Google Sheets respondió 400")).when(hoja).escribir(HOJA, 55, List.of(celdaBuena.get(0), celdaMala.get(0)));
        doThrow(new IOException("Google Sheets respondió 400")).when(hoja).escribir(HOJA, 55, celdaMala);
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja).escribir(HOJA, 55, celdaBuena);
        verify(dao).volcada(7, IMEI, false, IMEI, null);
        verify(dao).fallo(8, "Google rechazó lo que el ERP quería escribir en el Simulador (código 400)", AHORA_T);
        verify(dao, never()).fallo(eq(7), any(), any());
    }

    /** C1: el volcador nunca pone en una fila un IMEI que ya esta en otra del pedido. */
    @Test void unImeiQueYaEstaEnOtraFilaNoSeEscribeYEsFallo() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(8, "6606", 2, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, IMEI, "", ""), fila(3, "6606", SKU, "", "", "")));

        volcador(true).pasada(AHORA_T);

        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        verify(dao).fallo(8, Volcador.MSG_IMEI_EN_OTRA_FILA, AHORA_T);
    }

    // ---- Entrega 2: fase de estructura (filas que crea y gobierna el ERP) ----

    private static final String SKU2 = "i15Pro256NegroA";
    private static final LocalDate HOY = LocalDate.of(2026, 12, 15);
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Las de PlanVolcadoTest más B, C y H, en su sitio. */
    private static final Map<String, Integer> COLUMNAS_E = columnasE();

    private static Map<String, Integer> columnasE() {
        Map<String, Integer> c = new HashMap<>(COLUMNAS);
        c.put("Linea facturación", 1);
        c.put("Forma de pago", 2);
        c.put("Cantidad", 7);
        return c;
    }

    /** Fila hasta la R con B, C y H. */
    private static TablaHoja.Fila filaE(int n, String pedido, String sku, Object cantidad, Object l) {
        List<JsonNode> celdas = new ArrayList<>(fila(n, pedido, sku, l, "", "").celdas());
        celdas.set(1, JSON.valueToTree("Fra " + pedido));
        celdas.set(2, JSON.valueToTree("Transferencia"));
        celdas.set(7, JSON.valueToTree(cantidad));
        return new TablaHoja.Fila(n, celdas);
    }

    private static TablaHoja tablaE(TablaHoja.Fila... filas) {
        return new TablaHoja(COLUMNAS_E, List.of(filas));
    }

    private static VentaFila vf(int id, int idVenta, String orderId, String sku, int cantidad, int orden, VentaFila.EstadoFila estado,
                                String skuHoja, Integer cantidadHoja, boolean pendiente) {
        return new VentaFila(id, idVenta, orderId, 900 + id, sku, cantidad, orden, estado, skuHoja, cantidadHoja,
                pendiente ? AHORA_T.minusMinutes(1) : null, 0, null);
    }

    private static VentaFila crear(int id, int idVenta, String orderId, String sku, int orden) {
        return vf(id, idVenta, orderId, sku, 1, orden, VentaFila.EstadoFila.CREAR, null, null, true);
    }

    private void pedidoErp(int idVenta, String orderId) {
        when(dao.pedido(orderId)).thenReturn(new VentasDAO.Abiertos(List.of(new VentasDAO.PedidoAbierto(idVenta, orderId,
                "Cliente Uno SL", HOY, "ERP", null, null, null, null, null, null, null, false)), Map.of(), Map.of()));
    }

    @SafeVarargs
    private void marcas(Map<Integer, Integer> primera, Map<Integer, Integer>... siguientes) throws Exception {
        Marcas[] resto = new Marcas[siguientes.length];
        for (int i = 0; i < siguientes.length; i++) resto[i] = Marcas.unicas(siguientes[i]);
        when(estructura.marcas(HOJA, 55)).thenReturn(Marcas.unicas(primera), resto);
    }

    @SuppressWarnings("unchecked")
    private List<List<OpHoja>> aplicadas() throws Exception {
        ArgumentCaptor<List<OpHoja>> ops = ArgumentCaptor.forClass(List.class);
        verify(estructura, atLeast(0)).aplicar(eq(HOJA), eq(55), ops.capture());
        return ops.getAllValues();
    }

    @Test void unPedidoNuevoSeInsertaDebajoDeLaUltimaFilaYQuedaEnHoja() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        VentaFila c2 = crear(32, 9, "6610", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1, c2));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1, c2));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""), filaE(4, "6610", SKU, 1, ""),
                        filaE(5, "6610", SKU2, 1, "")));
        marcas(Map.of(), Map.of(31, 4, 32, 5));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        List<List<OpHoja>> ops = aplicadas();
        assertEquals(1, ops.size());
        assertEquals(1, ops.get(0).size());
        OpHoja.Insertar ins = assertInstanceOf(OpHoja.Insertar.class, ops.get(0).get(0));
        assertEquals(4, ins.fila());
        assertEquals(List.of(31, 32), ins.filas().stream().map(OpHoja.FilaNueva::idVFila).toList());
        assertEquals("6610", ins.filas().get(0).orderId());
        verify(dao).enHoja(31, SKU, 1);
        verify(dao).enHoja(32, SKU2, 1);
        verify(dao, never()).falloFila(anyInt(), any(), any());
        verify(dao, never()).renumerar(anyInt(), any(), any());
        assertNull(v.estado().ultimoError());
    }

    @Test void siElOrderIdYaEstaEnLaHojaSeRenumeraAntesDeEscribir() throws Exception {
        VentaFila c1 = crear(31, 9, "6606", SKU, 1);
        VentaFila renumerada = crear(31, 9, "6607", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1), List.of(renumerada));
        pedidoErp(9, "6606");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // el 6606 ya lo tiene una fila de la hoja (sin marca)
        leer(tablaE(filaE(2, "6606", SKU, 1, "")), tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, "")));
        marcas(Map.of(), Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        var orden = inOrder(dao, estructura);
        orden.verify(dao).renumerar(9, "6607", "6606");
        orden.verify(estructura).aplicar(eq(HOJA), eq(55), anyList());
        OpHoja.Insertar ins = assertInstanceOf(OpHoja.Insertar.class, aplicadas().get(0).get(0));
        assertEquals("6607", ins.filas().get(0).orderId());
        verify(dao).enHoja(31, SKU, 1);
    }

    @Test void unaFilaMalColocadaSeBorraYQuedaParaReintentar() throws Exception {
        VentaFila escrita = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, false);
        VentaFila nueva = crear(42, 7, "6606", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(nueva));
        when(dao.filasDeVenta(7)).thenReturn(List.of(escrita, nueva));
        pedidoErp(7, "6606");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // va detras de la 3; entretanto alguien mete una fila del 6650 y la nueva cae en la 5, entre ajenas
        leer(tablaE(filaE(2, "6600", SKU, 1, ""), filaE(3, "6606", SKU, 1, ""), filaE(4, "6601", SKU, 1, "")),
                tablaE(filaE(2, "6600", SKU, 1, ""), filaE(3, "6606", SKU, 1, ""), filaE(4, "6650", SKU, 1, ""),
                        filaE(5, "6606", SKU2, 1, ""), filaE(6, "6601", SKU, 1, "")),
                tablaE(filaE(2, "6600", SKU, 1, ""), filaE(3, "6606", SKU, 1, ""), filaE(4, "6650", SKU, 1, ""),
                        filaE(5, "6601", SKU, 1, "")));
        marcas(Map.of(41, 3), Map.of(41, 3, 42, 5), Map.of(41, 3, 42, 5), Map.of(41, 3));

        volcador(true).pasada(AHORA_T);

        List<List<OpHoja>> ops = aplicadas();
        assertEquals(2, ops.size());
        assertEquals(new OpHoja.Insertar(4, ((OpHoja.Insertar) ops.get(0).get(0)).filas()), ops.get(0).get(0));
        assertEquals(List.of(new OpHoja.Borrar(5)), ops.get(1));
        verify(dao).falloFila(42, Volcador.MSG_MAL_COLOCADA, AHORA_T);
        verify(dao, never()).enHoja(eq(42), any(), anyInt());
        verify(dao, never()).borrada(anyInt(), any(), any());
    }

    @Test void unChoqueDespuesDeEscribirRenumeraLasFilasPropias() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // a la vez, alguien escribe a mano otro 6610 justo debajo
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""), filaE(4, "6610", SKU, 1, ""),
                        filaE(5, "6610", SKU2, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""), filaE(4, "6611", SKU, 1, ""),
                        filaE(5, "6610", SKU2, 1, "")));
        marcas(Map.of(), Map.of(31, 4), Map.of(31, 4));

        volcador(true).pasada(AHORA_T);

        var orden = inOrder(dao, estructura);
        orden.verify(estructura).aplicar(eq(HOJA), eq(55), anyList());
        orden.verify(dao).renumerar(9, "6611", "6610");
        orden.verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Renumerar(4, "6611")));
        verify(dao).enHoja(31, SKU, 1);
    }

    @Test void lasCeldasDeUnaFilaDelErpSeEscribenEnLaFilaDeSuMarca() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // por huella (orden 1) seria la fila 2; la marca 41 (ID_FILA 7) dice la 3
        leer(tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6606", SKU, "", "", "")),
                tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6606", SKU, 359000000000009L, "", "")));
        marcas(Map.of(41, 3));
        when(dao.idFilaDeVFila(Set.of(41))).thenReturn(Map.of(41, 7));

        volcador(true).pasada(AHORA_T);

        verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(3, "L", IMEI, null)));
        verify(dao).volcada(7, IMEI, false, IMEI, null);
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
    }

    @Test void sinNadaPendienteNoLeeLaHojaNiLasMarcas() throws Exception {
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao).estructuraPendiente(200, AHORA_T);
        verifyNoInteractions(sheets, hoja, estructura);
        assertEquals(AHORA_T, v.estado().ultimaBuena());
    }

    @Test void unFalloDeGoogleEnLaEstructuraParaElVolcadorSinContarIntentos() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));
        marcas(Map.of());
        doThrow(new IOException("Google Sheets respondió 503")).when(estructura).aplicar(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        v.pasada(AHORA_T.plusSeconds(20));

        verify(estructura, times(1)).aplicar(any(), anyInt(), anyList());
        verify(dao, times(1)).estructuraPendiente(eq(200), any());
        verify(dao, never()).falloFila(anyInt(), any(), any());
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
        assertEquals("Google Sheets falló al escribir (código 503): se reintenta", v.estado().ultimoError());
    }

    @Test void un400EnLaEstructuraEsFalloDeLasFilasConOperacion() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        VentaFila yaEsta = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(yaEsta, c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        when(dao.filasDeVenta(7)).thenReturn(List.of(yaEsta));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));
        marcas(Map.of(41, 2));
        doThrow(new IOException("Google Sheets respondió 400")).when(estructura).aplicar(any(), anyInt(), anyList());

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(31, "Google rechazó lo que el ERP quería escribir en el Simulador (código 400)", AHORA_T);
        verify(dao).enHoja(41, SKU, 1);
        verify(dao, never()).falloFila(eq(41), any(), any());
        verify(sheets, times(1)).leerUltimas(any(), any(), any(), anyInt());
    }

    /** Minor-3 (2.ª ronda): lo que se guarda (y llega a la web en avisoHoja, ultimoError y el estado) es un texto fijo en
     *  castellano con solo el código, nunca el texto crudo del error (puede llevar la URL y el id de la hoja). */
    @Test void unErrorDeGoogleSeGuardaConUnMensajeFijoSinElTextoCrudo() throws Exception {
        String crudo = " https://sheets.googleapis.com/v4/spreadsheets/id-de-hoja-falsa:batchUpdate {\"error\": \"detalle\"}";
        assertEquals("Google rechazó lo que el ERP quería escribir en el Simulador (código 400)",
                Volcador.mensaje(new IOException("Google Sheets respondió 400" + crudo)));
        assertEquals("Google Sheets falló al escribir (código 503): se reintenta",
                Volcador.mensaje(new IOException("Google Sheets respondió 503" + crudo)));
        assertEquals("Google Sheets no respondió al escribir: se reintenta", Volcador.mensaje(new IOException("otra cosa" + crudo)));
        assertEquals("Google Sheets no respondió al escribir: se reintenta", Volcador.mensaje(new IOException()));
        assertEquals("Google Sheets no respondió al escribir: se reintenta",
                Volcador.mensaje(new IOException("Google Sheets no respondió a tiempo")));
        // m-B: un fallo de configuración no es «Google no respondió», y tampoco lleva el texto crudo (ruta o nombre de pestaña)
        String config = "Falta configuración para escribir en el Simulador (credenciales o pestaña): revisar los ajustes";
        assertEquals(config, Volcador.mensaje(new IOException("Falta el ajuste nsys.drive.credenciales")));
        assertEquals(config, Volcador.mensaje(new IOException("No existe la pestaña «Pestaña de prueba»")));
        assertEquals(config, Volcador.mensaje(new java.nio.file.NoSuchFileException("/ruta/de/prueba/credenciales.json")));

        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));
        marcas(Map.of());
        doThrow(new IOException("Google Sheets respondió 400" + crudo)).when(estructura).aplicar(any(), anyInt(), anyList());

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(31, "Google rechazó lo que el ERP quería escribir en el Simulador (código 400)", AHORA_T);
        verify(dao, never()).falloFila(anyInt(), contains("https"), any());
    }

    @Test void unErrorDeGoogleEnLasCeldasOEnElEstadoTampocoLlevaElTextoCrudo() throws Exception {
        String crudo = " https://sheets.googleapis.com/v4/spreadsheets/id-de-hoja-falsa:batchUpdate";
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", "")));
        doThrow(new IOException("Google Sheets respondió 400" + crudo)).doThrow(new IOException("Google Sheets respondió 503" + crudo))
                .when(hoja).escribir(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        verify(dao).fallo(7, "Google rechazó lo que el ERP quería escribir en el Simulador (código 400)", AHORA_T);

        v.pasada(AHORA_T.plusSeconds(30));
        assertEquals("Google Sheets falló al escribir (código 503): se reintenta", v.estado().ultimoError());
    }

    @Test void esperarEsFalloConElMensajeDeFueraDeLaVentana() throws Exception {
        // quiere cambiar la cantidad de una fila marcada en la 5, pero la ventana empieza en la 10
        VentaFila cambiar = vf(41, 7, "6606", SKU, 2, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(cambiar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(cambiar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(10, "6650", SKU, 1, ""), filaE(11, "6651", SKU, 1, "")));
        marcas(Map.of(41, 5));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(41, Volcador.MSG_FUERA_DE_VENTANA, AHORA_T);
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
    }

    @Test void unCambioSoloSeConfirmaSiGYHSeLeenComoSeQuieren() throws Exception {
        VentaFila cambiar = vf(41, 7, "6606", SKU2, 2, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        // Minor-7 (2.ª ronda): en conflicto, la fila ya no sale en la cola (SQL_ESTRUCTURA_PENDIENTE excluye CONFLICTO_EN): la pasada
        // siguiente no la ve. Vuelve cuando una persona pide otra vez el cambio (quererCambiar limpia el conflicto).
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(cambiar), List.of(), List.of(cambiar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(cambiar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        TablaHoja antes = tablaE(filaE(2, "6606", SKU, 1, ""));
        // primera pasada: la hoja no lo tiene al releer; tercera (ya pedido otra vez): alguien lo dejó a mano como lo quiere el ERP
        leer(antes, antes, tablaE(filaE(2, "6606", SKU2, 2, "")));
        marcas(Map.of(41, 2));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Cambiar(2, SKU2, 2)));
        // I-1: su fila marcada no muestra la G y la H escritas → se escribió en otra fila: conflicto, no se reintenta solo
        verify(dao).conflictoFila(41, "*", "2", AHORA_T);
        verify(dao, never()).falloFila(anyInt(), any(), any());
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());

        // en conflicto no sale en la cola: ni se lee la hoja ni se confirma nada
        v.pasada(AHORA_T.plusSeconds(20));

        verify(sheets, times(2)).leerUltimas(any(), any(), any(), anyInt());
        verify(estructura, times(1)).aplicar(any(), anyInt(), anyList());
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());

        // pedido otra vez: la G y la H se leen como las quiere el ERP → se confirma sin escribir
        v.pasada(AHORA_T.plusSeconds(40));

        verify(estructura, times(1)).aplicar(any(), anyInt(), anyList());
        verify(dao).enHoja(41, SKU2, 2);
    }

    @Test void unBorradoSoloSeConfirmaSiLaMarcaYaNoEsta() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        TablaHoja antes = tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6606", SKU2, 1, ""));
        leer(antes, tablaE(filaE(2, "6606", SKU2, 1, "")));
        // al leer, justo antes de escribir (I-1) y al releer
        marcas(Map.of(41, 2), Map.of(41, 2), Map.of());

        volcador(true).pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Borrar(2)));
        // arreglo del aviso 1 (Task 7): al darla por borrada se cierra tambien la Pedido_fila del movil (941)
        verify(dao).borrada(41, 941, AHORA_T);
        verify(dao, never()).falloFila(anyInt(), any(), any());
        verify(dao, never()).conflictoFila(anyInt(), any(), any(), any());
    }

    @Test void losDemasMotivosSeApuntanSinEscribir() throws Exception {
        VentaFila perdida = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        VentaFila conflicto = vf(42, 7, "6606", SKU2, 2, 2, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        // 43 es un complemento (sin ID_FILA): lo cambiado a mano se adopta; 45 es un móvil: no se adopta, es conflicto
        VentaFila adoptar = new VentaFila(43, 7, "6606", null, "GLS24", 1, 3, VentaFila.EstadoFila.EN_HOJA, "GLS24", 1,
                AHORA_T.minusMinutes(1), 0, null);
        VentaFila yaNoEsta = vf(44, 7, "6606", SKU, 1, 4, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        VentaFila movil = vf(45, 7, "6606", SKU, 1, 5, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(perdida, conflicto, adoptar, yaNoEsta, movil));
        when(dao.filasDeVenta(7)).thenReturn(List.of(perdida, conflicto, adoptar, yaNoEsta, movil));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // 42 quiere SKU2 x2 pero alguien cambio la G; en la 43 y en la 45 alguien puso 3 (el ERP no queria nada)
        leer(tablaE(filaE(2, "6606", "i13128NegroB", 1, ""), filaE(3, "6606", "GLS24", 3, ""), filaE(4, "6606", SKU, 3, "")));
        marcas(Map.of(42, 2, 43, 3, 45, 4));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(41, Volcador.MSG_MARCA_PERDIDA, AHORA_T);
        verify(dao).conflictoFila(42, "G", "i13128NegroB", AHORA_T);
        verify(dao).adoptarHoja(43, "GLS24", 3, "GLS24", 1);
        verify(dao).borrada(44, 944, AHORA_T);
        verify(dao).conflictoFila(45, "H", "3", AHORA_T);
        verify(dao, never()).adoptarHoja(eq(45), any(), anyInt(), any(), anyInt());
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(sheets, times(1)).leerUltimas(any(), any(), any(), anyInt());
    }

    /** Arreglo del aviso 1 (Task 7): un complemento por borrar que ya no esta se da por borrado sin cerrar ninguna Pedido_fila. */
    @Test void unComplementoQueYaNoEstaSeDaPorBorradoSinFilaDePedidos() throws Exception {
        VentaFila gls = new VentaFila(43, 7, "6606", null, "GLS24", 1, 3, VentaFila.EstadoFila.BORRAR, "GLS24", 1,
                AHORA_T.minusMinutes(1), 0, null);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(gls));
        when(dao.filasDeVenta(7)).thenReturn(List.of(gls));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));

        volcador(true).pasada(AHORA_T);

        verify(dao).borrada(43, null, AHORA_T);
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
    }

    @Test void conLasColumnasDeLaEstructuraMovidasNoSeToca() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        Map<String, Integer> movidas = new HashMap<>(COLUMNAS_E);
        movidas.put("Cantidad", 8);
        leer(new TablaHoja(movidas, List.of(filaE(2, "6606", SKU, 1, ""))));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(dao, never()).falloFila(anyInt(), any(), any());
        verify(dao, never()).renumerar(anyInt(), any(), any());
        assertEquals(Volcador.MSG_COLUMNAS_ESTRUCTURA, v.estado().ultimoError());
    }

    @Test void unaFilaCreadaConMarcaFueraDeSuPedidoNoSeDaPorBuena() throws Exception {
        // una pasada anterior la inserto pero no llego a confirmarla; ahora esta entre filas ajenas
        VentaFila escrita = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, false);
        VentaFila creada = crear(42, 7, "6606", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(creada));
        when(dao.filasDeVenta(7)).thenReturn(List.of(escrita, creada));
        pedidoErp(7, "6606");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6650", SKU, 1, ""), filaE(4, "6606", SKU2, 1, ""),
                filaE(5, "6651", SKU, 1, "")));
        // al leer, justo antes de escribir (I-1) y al releer
        marcas(Map.of(41, 2, 42, 4), Map.of(41, 2, 42, 4), Map.of(41, 2));

        volcador(true).pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Borrar(4)));
        verify(dao).falloFila(42, Volcador.MSG_MAL_COLOCADA, AHORA_T);
        verify(dao, never()).enHoja(eq(42), any(), anyInt());
    }

    @Test void unaFilaQuitadaEnElErpMientrasSeInsertabaSeBorraDeLaHoja() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        VentaFila c2 = crear(32, 9, "6610", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1, c2));
        // al releer, la 32 ya no esta en Venta_fila (alguien la quito)
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1, c2), List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6610", SKU, 1, ""), filaE(4, "6610", SKU2, 1, "")));
        marcas(Map.of(), Map.of(31, 3, 32, 4));

        volcador(true).pasada(AHORA_T);

        assertEquals(List.of(new OpHoja.Borrar(4)), aplicadas().get(1));
        verify(dao).enHoja(31, SKU, 1);
        verify(dao, never()).enHoja(eq(32), any(), anyInt());
        verify(dao, never()).falloFila(anyInt(), any(), any());
    }

    @Test void unaFilaPorCrearSinPedidoEsFalloYNoLeeLaHoja() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.pedido("6610")).thenReturn(new VentasDAO.Abiertos(List.of(), Map.of(), Map.of()));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(31, Volcador.MSG_SIN_PEDIDO, AHORA_T);
        verifyNoInteractions(sheets, hoja, estructura);
    }

    // ---- Arreglos tras la revision ----

    /** Choque de la Task 5: pedido nuevo 6610 insertado en la 4 y, a la vez, otro 6610 a mano en la 5. */
    private VentaFila choque(TablaHoja tercera) throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        TablaHoja antes = tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""));
        TablaHoja despues = tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""), filaE(4, "6610", SKU, 1, ""),
                filaE(5, "6610", SKU2, 1, ""));
        if (tercera == null) leer(antes, despues);
        else leer(antes, despues, tercera);
        marcas(Map.of(), Map.of(31, 4), Map.of(31, 4));
        return c1;
    }

    @Test void siLaRenumeracionDelChoqueNoSeVeAlReleerNoSeConfirma() throws Exception {
        choque(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""), filaE(4, "6610", SKU, 1, ""),
                filaE(5, "6610", SKU2, 1, "")));

        volcador(true).pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Renumerar(4, "6611")));
        verify(sheets, times(3)).leerUltimas(any(), any(), any(), anyInt());
        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    @Test void un400EnLaSegundaPeticionDeshaceLaRenumeracionYNoConfirma() throws Exception {
        choque(null);
        doNothing().doThrow(new IOException("Google Sheets respondió 400")).when(estructura).aplicar(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        var orden = inOrder(dao);
        orden.verify(dao).renumerar(9, "6611", "6610");
        orden.verify(dao).deshacerRenumerar(9, "6610", "6611");
        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
        verify(sheets, times(2)).leerUltimas(any(), any(), any(), anyInt());
        assertNull(v.estado().ultimoError());
    }

    @Test void unFalloDeGoogleEnLaSegundaPeticionDeshaceLaRenumeracionYParaElVolcador() throws Exception {
        choque(null);
        doNothing().doThrow(new IOException("Google Sheets respondió 503")).when(estructura).aplicar(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        v.pasada(AHORA_T.plusSeconds(20));

        verify(dao).renumerar(9, "6611", "6610");
        verify(dao).deshacerRenumerar(9, "6610", "6611");
        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
        verify(dao, times(1)).estructuraPendiente(eq(200), any());
        assertEquals("Google Sheets falló al escribir (código 503): se reintenta", v.estado().ultimoError());
    }

    @Test void unBorradoCompensatorioQueNoSeVeAlReleerNoEsMalColocadaSinoSinConfirmar() throws Exception {
        VentaFila escrita = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, false);
        VentaFila nueva = crear(42, 7, "6606", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(nueva));
        when(dao.filasDeVenta(7)).thenReturn(List.of(escrita, nueva));
        pedidoErp(7, "6606");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        TablaHoja mal = tablaE(filaE(2, "6600", SKU, 1, ""), filaE(3, "6606", SKU, 1, ""), filaE(4, "6650", SKU, 1, ""),
                filaE(5, "6606", SKU2, 1, ""), filaE(6, "6601", SKU, 1, ""));
        leer(tablaE(filaE(2, "6600", SKU, 1, ""), filaE(3, "6606", SKU, 1, ""), filaE(4, "6601", SKU, 1, "")), mal, mal);
        marcas(Map.of(41, 3), Map.of(41, 3, 42, 5), Map.of(41, 3, 42, 5));

        volcador(true).pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Borrar(5)));
        // I-1: borrada sin error y su marca sigue en la 5 → se borró otra fila: conflicto, no se reintenta sola
        verify(dao).conflictoFila(42, "*", "5", AHORA_T);
        verify(dao, never()).falloFila(eq(42), any(), any());
        verify(dao, never()).enHoja(eq(42), any(), anyInt());
    }

    /** Decision: solo se renumeran los pedidos que se crean enteros en esta pasada. Una linea añadida a un pedido ya en la hoja
     *  nunca lo renumera, aunque alguien haya escrito a mano una fila con su numero. */
    @Test void unaLineaAnadidaAUnPedidoExistenteNoLoRenumeraAunqueHayaUnaFilaAManoConSuNumero() throws Exception {
        VentaFila escrita = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, false);
        VentaFila nueva = crear(42, 7, "6606", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(nueva));
        when(dao.filasDeVenta(7)).thenReturn(List.of(escrita, nueva));
        pedidoErp(7, "6606");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6606", SKU, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6606", SKU2, 1, ""), filaE(4, "6606", SKU, 1, "")));
        marcas(Map.of(41, 2), Map.of(41, 2, 42, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao, never()).renumerar(anyInt(), any(), any());
        verify(estructura, times(1)).aplicar(any(), anyInt(), anyList());
        verify(dao).enHoja(42, SKU2, 1);
    }

    @Test void unaFilaPorBorrarConLaMarcaCopiadaNoSeDaPorBorrada() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6606", SKU, 1, "")));
        when(estructura.marcas(HOJA, 55)).thenReturn(new Marcas(Map.of(), Map.of(41, List.of(2, 3))));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(41, Volcador.MSG_MARCA_PERDIDA, AHORA_T);
        verify(dao, never()).borrada(anyInt(), any(), any());
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
    }

    @Test void unaFilaPorCrearConLaMarcaDuplicadaNoSeVuelveAInsertarNiSeRenumera() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        VentaFila c2 = crear(32, 9, "6610", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1, c2));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1, c2));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6610", SKU, 1, ""), filaE(3, "6610", SKU, 1, "")));
        when(estructura.marcas(HOJA, 55)).thenReturn(new Marcas(Map.of(), Map.of(31, List.of(2, 3))));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(31, Volcador.MSG_MARCA_PERDIDA, AHORA_T);
        verify(dao).falloFila(32, Volcador.MSG_MARCA_PERDIDA, AHORA_T);
        verify(dao, never()).renumerar(anyInt(), any(), any());
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
    }

    @Test void lasCeldasDeUnaFilaConLaMarcaDuplicadaNoSeEscribenPorHuella() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6606", SKU, "", "", "")));
        when(estructura.marcas(HOJA, 55)).thenReturn(new Marcas(Map.of(), Map.of(41, List.of(2, 3))));
        when(dao.idFilaDeVFila(Set.of(41))).thenReturn(Map.of(41, 7));

        volcador(true).pasada(AHORA_T);

        verify(dao).fallo(7, Volcador.MSG_NO_ENCONTRADA, AHORA_T);
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
    }

    @Test void lasCeldasDeUnaFilaDelErpSinMarcaNoSeEscribenPorHuella() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", "")));
        when(dao.idFilasDelErp(any())).thenReturn(Set.of(7));

        volcador(true).pasada(AHORA_T);

        verify(dao).fallo(7, Volcador.MSG_NO_ENCONTRADA, AHORA_T);
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
    }

    /** Estructura y celdas en la misma pasada: las celdas van sobre la hoja y las marcas releidas (la fila acaba de crearse). */
    @Test void lasCeldasDeUnaFilaRecienCreadaVanSobreLaHojaReleida() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(931, "6610", 1, "", false, IMEI, null)));
        when(dao.idFilasDelErp(any())).thenReturn(Set.of(931));
        when(dao.idFilaDeVFila(Set.of(31))).thenReturn(Map.of(31, 931));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6610", SKU, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6610", SKU, 1, 359000000000009L)));
        marcas(Map.of(), Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        var orden = inOrder(estructura, hoja, dao);
        orden.verify(estructura).aplicar(eq(HOJA), eq(55), anyList());
        orden.verify(dao).enHoja(31, SKU, 1);
        orden.verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(3, "L", IMEI, null)));
        verify(dao).volcada(931, IMEI, false, IMEI, null);
    }

    /** Si la estructura renumera un pedido, las lineas pendientes se vuelven a pedir (llevan el Order id). */
    @Test void trasRenumerarSeVuelvenAPedirLasLineasPendientes() throws Exception {
        VentaFila c1 = crear(31, 9, "6606", SKU, 1);
        VentaFila renumerada = crear(31, 9, "6607", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1), List.of(renumerada));
        pedidoErp(9, "6606");
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(931, "6606", 1, "", false, IMEI, null)),
                List.of(linea(931, "6607", 1, "", false, IMEI, null)));
        when(dao.idFilaDeVFila(Set.of(31))).thenReturn(Map.of(31, 931));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, 359000000000009L)));
        marcas(Map.of(), Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao, times(2)).pendientes(eq(200), any());
        verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(3, "L", IMEI, null)));
        verify(dao).volcada(931, IMEI, false, IMEI, null);
    }

    @Test void unaFilaBorradaCuyaMarcaReapareceTieneSuPropioMensaje() throws Exception {
        VentaFila borrada = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRADA, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrada));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrada));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));
        marcas(Map.of(41, 2));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(41, Volcador.MSG_MARCA_REAPARECE, AHORA_T);
    }

    /** Filas por crear ya marcadas (una pasada anterior las inserto y no llego a confirmarlas) y una fila ajena con su numero. */
    private void creadasConMarcaYChoque(TablaHoja relectura) throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6610", SKU2, 1, ""), filaE(3, "6610", SKU, 1, "")), relectura);
        marcas(Map.of(31, 3));
    }

    @Test void unPedidoYaInsertadoSinConfirmarQueChocaSeRenumeraYSoloSeConfirmaConElNumeroNuevo() throws Exception {
        creadasConMarcaYChoque(tablaE(filaE(2, "6610", SKU2, 1, ""), filaE(3, "6611", SKU, 1, "")));

        volcador(true).pasada(AHORA_T);

        var orden = inOrder(dao, estructura);
        orden.verify(dao).renumerar(9, "6611", "6610");
        orden.verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Renumerar(3, "6611")));
        orden.verify(dao).enHoja(31, SKU, 1);
        verify(sheets, times(2)).leerUltimas(any(), any(), any(), anyInt());
    }

    @Test void unPedidoYaInsertadoSinConfirmarQueChocaNoSeConfirmaSiLaANoTieneElNumeroNuevo() throws Exception {
        creadasConMarcaYChoque(tablaE(filaE(2, "6610", SKU2, 1, ""), filaE(3, "6610", SKU, 1, "")));

        volcador(true).pasada(AHORA_T);

        verify(dao).renumerar(9, "6611", "6610");
        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    @Test void unPedidoYaInsertadoSinConfirmarSinChoqueSeConfirmaSinEscribir() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU2, 1, ""), filaE(3, "6610", SKU, 1, "")));
        marcas(Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).enHoja(31, SKU, 1);
        verify(dao, never()).renumerar(anyInt(), any(), any());
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(sheets, times(1)).leerUltimas(any(), any(), any(), anyInt());
    }

    // ---- Una fila por crear solo se da por buena si su A es el Order id actual del pedido ----

    private static final TablaHoja CHOQUE_ANTES = tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""));
    private static final TablaHoja CHOQUE_DESPUES = tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""),
            filaE(4, "6610", SKU, 1, ""), filaE(5, "6610", SKU2, 1, ""));

    /** (a) La segunda peticion no responde pero Google la aplico: la base vuelve al 6610 y la hoja tiene el 6611. En la pasada
     *  siguiente el 6611 esta libre: se adopta y se confirma. */
    @Test void siLaHojaQuedoConElNumeroNuevoYLaBaseNoSeAdoptaEnLaPasadaSiguiente() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        VentaFila adoptada = crear(31, 9, "6611", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1), List.of(c1), List.of(c1), List.of(adoptada));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(CHOQUE_ANTES, CHOQUE_DESPUES, tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""),
                filaE(4, "6611", SKU, 1, ""), filaE(5, "6610", SKU2, 1, "")));
        marcas(Map.of(), Map.of(31, 4));
        doNothing().doThrow(new IOException("Google Sheets no respondió a tiempo")).when(estructura).aplicar(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        verify(dao).deshacerRenumerar(9, "6610", "6611");
        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());

        v.pasada(AHORA_T.plusSeconds(61));
        verify(dao, times(2)).renumerar(9, "6611", "6610");
        verify(dao).enHoja(31, SKU, 1);
        verify(estructura, times(2)).aplicar(any(), anyInt(), anyList());
    }

    /** (b) La segunda peticion llega pero al releer la A sigue con el 6610: la base se queda con el 6611 y la fila sin confirmar.
     *  En la pasada siguiente la hoja dice 6610, ocupado por la fila ajena: conflicto en la A, nunca confirmada. */
    @Test void siLaHojaSigueConElNumeroViejoYOcupadoEsConflictoEnLaA() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        VentaFila renumerada = crear(31, 9, "6611", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1), List.of(renumerada));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1), List.of(c1), List.of(renumerada));
        pedidoErp(9, "6610");
        pedidoErp(9, "6611");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(CHOQUE_ANTES, CHOQUE_DESPUES, CHOQUE_DESPUES, CHOQUE_DESPUES);
        marcas(Map.of(), Map.of(31, 4));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);

        v.pasada(AHORA_T.plusSeconds(20));
        verify(dao).conflictoFila(31, "A", "6610", AHORA_T.plusSeconds(20));
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
        verify(dao, times(1)).renumerar(anyInt(), any(), any());
    }

    /** (c) Alguien cambio a mano la A de una fila ya insertada por un numero libre: el ERP lo adopta. */
    @Test void unaAEscritaAManoConUnNumeroLibreSeAdopta() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        VentaFila adoptada = crear(31, 9, "7000", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1), List.of(adoptada));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU2, 1, ""), filaE(3, "7000", SKU, 1, "")));
        marcas(Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        var orden = inOrder(dao);
        orden.verify(dao).renumerar(9, "7000", "6610");
        orden.verify(dao).enHoja(31, SKU, 1);
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
    }

    @Test void unaAEscritaAManoQueNoEsUnNumeroLibreEsConflicto() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU2, 1, ""), filaE(3, "ABC", SKU, 1, "")));
        marcas(Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflictoFila(31, "A", "ABC", AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
        verify(dao, never()).renumerar(anyInt(), any(), any());
    }

    @Test void unNumeroDeOtroPedidoDelErpNoSeAdopta() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(dao.idVentaDe("7000")).thenReturn(java.util.Optional.of(12));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU2, 1, ""), filaE(3, "7000", SKU, 1, "")));
        marcas(Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflictoFila(31, "A", "7000", AHORA_T);
        verify(dao, never()).renumerar(anyInt(), any(), any());
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    /** Un choque sin ninguna fila propia que renumerar (su A cambiada a mano entre la escritura y la relectura) no cambia el
     *  numero en la base, y la fila no se confirma. */
    @Test void unChoqueSinFilasQueRenumerarNoCambiaLaBase() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(CHOQUE_ANTES, tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""), filaE(4, "6699", SKU, 1, ""),
                filaE(5, "6610", SKU2, 1, "")));
        marcas(Map.of(), Map.of(31, 4));

        volcador(true).pasada(AHORA_T);

        verify(dao, never()).renumerar(anyInt(), any(), any());
        verify(estructura, times(1)).aplicar(any(), anyInt(), anyList());
        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    /** En un pedido ya escrito, una fila por crear marcada con otra A no se confirma: conflicto en la A. */
    @Test void unaFilaPorCrearDeUnPedidoEscritoConOtraAEsConflicto() throws Exception {
        VentaFila escrita = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, false);
        VentaFila creada = crear(42, 7, "6606", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(creada));
        when(dao.filasDeVenta(7)).thenReturn(List.of(escrita, creada));
        pedidoErp(7, "6606");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6699", SKU2, 1, "")));
        marcas(Map.of(41, 2, 42, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflictoFila(42, "A", "6699", AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    // ---- Numeros de pedidos viejos del Simulador (solo en Pedido_fila) y fallos de la base al renumerar ----

    @Test void unNumeroDeUnPedidoViejoDelSimuladorNoSeAdopta() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(dao.pedidoSimuladorDeOtro("7000", 9)).thenReturn(true);
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU2, 1, ""), filaE(3, "7000", SKU, 1, "")));
        marcas(Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflictoFila(31, "A", "7000", AHORA_T);
        verify(dao, never()).renumerar(anyInt(), any(), any());
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    @Test void unChoqueSaltaLosNumerosDePedidosViejosDelSimulador() throws Exception {
        choque(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU, 1, ""), filaE(4, "6612", SKU, 1, ""),
                filaE(5, "6610", SKU2, 1, "")));
        when(dao.pedidoSimuladorDeOtro("6611", 9)).thenReturn(true);

        volcador(true).pasada(AHORA_T);

        verify(dao).renumerar(9, "6612", "6610");
        verify(dao, never()).renumerar(9, "6611", "6610");
        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Renumerar(4, "6612")));
        verify(dao).enHoja(31, SKU, 1);
    }

    @Test void unPedidoNuevoNoSeRenumeraAUnNumeroDeOtroPedido() throws Exception {
        VentaFila c1 = crear(31, 9, "6606", SKU, 1);
        VentaFila renumerada = crear(31, 9, "6609", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1), List.of(renumerada));
        pedidoErp(9, "6606");
        // el 6607 es de un pedido viejo del Simulador y el 6608 de otro pedido del ERP (ninguno en la ventana)
        when(dao.pedidoSimuladorDeOtro("6607", 9)).thenReturn(true);
        when(dao.idVentaDe("6608")).thenReturn(java.util.Optional.of(12));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")), tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6609", SKU, 1, "")));
        marcas(Map.of(), Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).renumerar(9, "6609", "6606");
        OpHoja.Insertar ins = assertInstanceOf(OpHoja.Insertar.class, aplicadas().get(0).get(0));
        assertEquals("6609", ins.filas().get(0).orderId());
        verify(dao).enHoja(31, SKU, 1);
    }

    @Test void siLaBaseNoDejaAdoptarElNumeroEsFalloYLosDemasPedidosSiguen() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        VentaFila otro = crear(51, 10, "6620", SKU2, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1, otro));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        when(dao.filasDeVenta(10)).thenReturn(List.of(otro));
        pedidoErp(9, "6610");
        pedidoErp(10, "6620");
        doThrow(new org.springframework.dao.DuplicateKeyException("uq_fila_pedido")).when(dao).renumerar(9, "7000", "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        TablaHoja antes = tablaE(filaE(2, "6606", SKU2, 1, ""), filaE(3, "7000", SKU, 1, ""));
        leer(antes, tablaE(filaE(2, "6606", SKU2, 1, ""), filaE(3, "7000", SKU, 1, ""), filaE(4, "6620", SKU2, 1, "")));
        marcas(Map.of(31, 3), Map.of(31, 3, 51, 4));

        volcador(true).pasada(AHORA_T);

        // m-2: un error de la base al adoptar un número libre no es un conflicto pegajoso: falla y se reintenta
        verify(dao).falloFila(31, Volcador.MSG_NUMERO_NO_GUARDADO, AHORA_T);
        verify(dao, never()).conflictoFila(anyInt(), any(), any(), any());
        verify(dao, never()).enHoja(eq(31), any(), anyInt());
        OpHoja.Insertar ins = assertInstanceOf(OpHoja.Insertar.class, aplicadas().get(0).get(0));
        assertEquals(1, ins.filas().size());
        assertEquals("6620", ins.filas().get(0).orderId());
        verify(dao).enHoja(51, SKU2, 1);
    }

    /** Carrera con la cancelación: el pedido 9 se cancela (su ORDER_ID pasa a lápida) entre el plan y el renumerar; el DAO no lo
     *  renumera (ConcurrencyFailureException) y el volcador no escribe nada de ese pedido: falla y se reintenta (ya cancelado). */
    @Test void siElPedidoSeCancelaEntreElPlanYElRenumerarNoSeEscribeNadaDeEl() throws Exception {
        VentaFila c1 = crear(31, 9, "6606", SKU, 1);
        VentaFila otro = crear(51, 10, "6620", SKU2, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1, otro));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        when(dao.filasDeVenta(10)).thenReturn(List.of(otro));
        pedidoErp(9, "6606");
        pedidoErp(10, "6620");
        doThrow(new org.springframework.dao.ConcurrencyFailureException("cancelado")).when(dao).renumerar(eq(9), any(), eq("6606"));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")), tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6620", SKU2, 1, "")));
        marcas(Map.of(), Map.of(51, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(31, Volcador.MSG_NUMERO_NO_GUARDADO, AHORA_T);
        verify(dao, never()).enHoja(eq(31), any(), anyInt());
        for (List<OpHoja> ops : aplicadas()) for (OpHoja op : ops) {
            OpHoja.Insertar ins = assertInstanceOf(OpHoja.Insertar.class, op);
            for (var f : ins.filas()) assertEquals("6620", f.orderId());
        }
    }

    @Test void siLaBaseNoDejaRenumerarAntesDeEscribirEsePedidoFallaYLosDemasSeEscriben() throws Exception {
        VentaFila c1 = crear(31, 9, "6606", SKU, 1);
        VentaFila otro = crear(51, 10, "6620", SKU2, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1, otro));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        when(dao.filasDeVenta(10)).thenReturn(List.of(otro));
        pedidoErp(9, "6606");
        pedidoErp(10, "6620");
        doThrow(new org.springframework.dao.DuplicateKeyException("uq_fila_pedido")).when(dao).renumerar(eq(9), any(), eq("6606"));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // el 6606 ya lo tiene una fila de la hoja (sin marca): el pedido 9 tendria que renumerarse
        leer(tablaE(filaE(2, "6606", SKU, 1, "")), tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6620", SKU2, 1, "")));
        marcas(Map.of(), Map.of(51, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(31, Volcador.MSG_NUMERO_NO_GUARDADO, AHORA_T);
        verify(dao, never()).enHoja(eq(31), any(), anyInt());
        List<List<OpHoja>> ops = aplicadas();
        assertEquals(1, ops.size());
        OpHoja.Insertar ins = assertInstanceOf(OpHoja.Insertar.class, ops.get(0).get(0));
        assertEquals(1, ins.filas().size());
        assertEquals("6620", ins.filas().get(0).orderId());
        verify(dao).enHoja(51, SKU2, 1);
    }

    @Test void siLaBaseNoDejaRenumerarUnChoqueSusFilasNoSeConfirman() throws Exception {
        choque(null);
        doThrow(new org.springframework.dao.DuplicateKeyException("uq_fila_pedido")).when(dao).renumerar(9, "6611", "6610");
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao).falloFila(31, Volcador.MSG_NUMERO_NO_GUARDADO, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
        verify(estructura, times(1)).aplicar(any(), anyInt(), anyList());
        verify(dao, never()).deshacerRenumerar(anyInt(), any(), any());
        assertNull(v.estado().ultimoError());
    }

    @Test void siNoSePuedeDeshacerLaRenumeracionLaFilaNoSeConfirmaYLaPasadaAcaba() throws Exception {
        choque(null);
        doNothing().doThrow(new IOException("Google Sheets respondió 400")).when(estructura).aplicar(any(), anyInt(), anyList());
        doThrow(new org.springframework.dao.QueryTimeoutException("bloqueo")).when(dao).deshacerRenumerar(9, "6610", "6611");
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
        assertNull(v.estado().ultimoError());
    }

    @Test void unaFilaYaMarcadaDeUnPedidoNuevoFueraDeLaVentanaEspera() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(10, "6606", SKU2, 1, ""), filaE(11, "6607", SKU, 1, "")));
        marcas(Map.of(31, 5));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(31, Volcador.MSG_FUERA_DE_VENTANA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    @Test void lasFilasSinMarcaDeUnPedidoConLaAEnConflictoFallanConOrderIdDistinto() throws Exception {
        // la 31 quedo en conflicto en la A (fuera de la cola); la 32 se anadio despues al mismo pedido
        VentaFila enConflicto = new VentaFila(31, 9, "6610", 931, SKU, 1, 1, VentaFila.EstadoFila.CREAR, null, null,
                AHORA_T.minusMinutes(5), 0, AHORA_T.minusMinutes(2));
        VentaFila c2 = crear(32, 9, "6610", SKU2, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c2));
        when(dao.filasDeVenta(9)).thenReturn(List.of(enConflicto, c2));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // el 7000 estaria libre, pero con una fila en conflicto no se adopta
        leer(tablaE(filaE(2, "6606", SKU2, 1, ""), filaE(3, "7000", SKU, 1, "")));
        marcas(Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(32, Volcador.MSG_ORDER_ID_DISTINTO, AHORA_T);
        verify(dao, never()).renumerar(anyInt(), any(), any());
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    @Test void apagadoNoBuscaMarcas() throws Exception {
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(crear(31, 9, "6610", SKU, 1)));
        volcador(false).pasada(AHORA_T);
        verifyNoInteractions(dao, sheets, hoja, estructura);
    }

    /** I1: con la lectura del Simulador en marcha (tiene el cerrojo), el volcador no hace nada y lo intenta en la pasada siguiente. */
    @Test void conLaLecturaEnMarchaNoHaceNada() throws Exception {
        java.util.concurrent.CountDownLatch dentro = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch salir = new java.util.concurrent.CountDownLatch(1);
        Thread lectura = new Thread(() -> cerrojo.con(() -> {
            dentro.countDown();
            try {
                salir.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        lectura.start();
        try {
            assertTrue(dentro.await(5, java.util.concurrent.TimeUnit.SECONDS));
            volcador(true).pasada(AHORA_T);
            verifyNoInteractions(dao, sheets, hoja, estructura);
        } finally {
            salir.countDown();
            lectura.join(5000);
        }
    }

    // ---- Revision final de la entrega 2 ----

    /** I-2: un móvil quitado cuya fila ya tiene un IMEI en la L no se borra de la hoja: conflicto en la L. */
    @Test void unMovilQuitadoConImeiEnLaLNoSeBorraEsConflicto() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, 359000000000009L)));
        marcas(Map.of(41, 2));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflictoFila(41, "L", "359000000000009", AHORA_T);
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(dao, never()).borrada(anyInt(), any(), any());
    }

    /** I-2: si al darla por borrada su Pedido_fila tiene un IMEI (picado en el ERP después de quitarla), la base no la da por
     *  borrada y la fila queda en conflicto en la L (no se reintenta sola). */
    @Test void unMovilQuitadoConImeiPicadoEnElErpQuedaEnConflicto() throws Exception {
        VentaFila yaNoEsta = vf(44, 7, "6606", SKU, 1, 4, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(yaNoEsta));
        when(dao.filasDeVenta(7)).thenReturn(List.of(yaNoEsta));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6607", SKU2, 1, "")));
        when(dao.borrada(44, 944, AHORA_T)).thenReturn(false);

        volcador(true).pasada(AHORA_T);

        verify(dao).borrada(44, 944, AHORA_T);
        verify(dao).conflictoFila(44, "L", null, AHORA_T);
        verify(dao, never()).falloFila(anyInt(), any(), any());
    }

    /** Important-3 (2.ª ronda): el IMEI se picó en el ERP después de quitar la línea (su Pedido_fila lo tiene o su Venta_linea lo
     *  quiere en la L) y aún no está en la hoja: la fila de la hoja no se borra; conflicto en la L, sin operación. */
    @Test void unMovilQuitadoConImeiPuestoEnElErpNoSeBorraDeLaHoja() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(dao.bloqueosDeBorrar(Set.of(941))).thenReturn(Map.of(941, "L"));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));
        marcas(Map.of(41, 2));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflictoFila(41, "L", "", AHORA_T);
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(dao, never()).borrada(anyInt(), any(), any());
    }

    /** Important-3: lo mismo con el OK puesto en el ERP (OK_ERP) después de quitarla: conflicto en la M. */
    @Test void unMovilQuitadoConElOkPuestoEnElErpNoSeBorraDeLaHoja() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(dao.bloqueosDeBorrar(Set.of(941))).thenReturn(Map.of(941, "M"));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));
        marcas(Map.of(41, 2));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflictoFila(eq(41), eq("M"), any(), eq(AHORA_T));
        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(dao, never()).borrada(anyInt(), any(), any());
    }

    /** T7-1: una fila por borrar cuya marca se ha perdido con la fila aún en la hoja (misma A y G, sin marca) no se da por
     *  borrada: no se encuentra (la lectura la recrearía). */
    @Test void unaFilaPorBorrarSinMarcaPeroConSuFilaEnLaHojaNoSeDaPorBorrada() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(41, Volcador.MSG_MARCA_PERDIDA, AHORA_T);
        verify(dao, never()).borrada(anyInt(), any(), any());
    }

    // ---- I-1: borrar o cambiar por número de fila de una lectura vieja ----

    /** Un borrado cuya fila se ha movido entre la lectura y la escritura (alguien insertó o borró filas encima) no se escribe: se
     *  reintenta en la pasada siguiente. */
    @Test void unBorradoCuyaFilaSeMovioAntesDeEscribirNoSeEscribe() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU2, 1, "")));
        marcas(Map.of(41, 2), Map.of(41, 3));

        volcador(true).pasada(AHORA_T);

        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(dao).falloFila(41, Volcador.MSG_MOVIDA_ANTES, AHORA_T);
        verify(dao, never()).borrada(anyInt(), any(), any());
        verify(dao, never()).conflictoFila(anyInt(), any(), any(), any());
    }

    /** Con todas las filas objetivo movidas no se escribe nada. */
    @Test void siTodasLasFilasSeMovieronNoSeEscribeNada() throws Exception {
        VentaFila cambiar = vf(41, 7, "6606", SKU2, 2, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        VentaFila borrar = vf(42, 7, "6606", SKU2, 1, 2, VentaFila.EstadoFila.BORRAR, SKU2, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(cambiar, borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(cambiar, borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6606", SKU2, 1, "")));
        // alguien insertó una fila encima entre la lectura y la escritura: las dos bajan una
        marcas(Map.of(41, 2, 42, 3), Map.of(41, 3, 42, 4));

        volcador(true).pasada(AHORA_T);

        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(dao).falloFila(41, Volcador.MSG_MOVIDA_ANTES, AHORA_T);
        verify(dao).falloFila(42, Volcador.MSG_MOVIDA_ANTES, AHORA_T);
    }

    /** De dos operaciones, la de la fila que no se ha movido sí se escribe. */
    @Test void laOperacionDeUnaFilaQueNoSeMovioSiSeEscribe() throws Exception {
        VentaFila cambiar = vf(41, 7, "6606", SKU2, 2, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        VentaFila borrar = vf(42, 7, "6606", SKU2, 1, 2, VentaFila.EstadoFila.BORRAR, SKU2, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(cambiar, borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(cambiar, borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(4, "6606", SKU2, 1, "")),
                tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6650", SKU, 1, "")));
        // alguien borró la 3 entre medias: la 42 sube a la 3; la 41 sigue en la 2
        marcas(Map.of(41, 2, 42, 4), Map.of(41, 2, 42, 3), Map.of(41, 2, 42, 3));

        volcador(true).pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Cambiar(2, SKU2, 2)));
        verify(dao).falloFila(42, Volcador.MSG_MOVIDA_ANTES, AHORA_T);
        verify(dao, never()).borrada(anyInt(), any(), any());
        verify(dao, times(1)).falloFila(anyInt(), any(), any());
    }

    /** Un borrado escrito cuya marca sigue en la hoja al releer: Google borró otra fila. Conflicto (no se reintenta solo). */
    @Test void unBorradoCuyaMarcaSigueTrasEscribirEsPosibleFilaEquivocada() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU2, 1, "")), tablaE(filaE(2, "6606", SKU, 1, "")));
        marcas(Map.of(41, 2));

        volcador(true).pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Borrar(2)));
        verify(dao).conflictoFila(41, "*", "2", AHORA_T);
        verify(dao, never()).falloFila(anyInt(), any(), any());
        verify(dao, never()).borrada(anyInt(), any(), any());
    }

    /** Minor-2 (2.ª ronda): la marca se movió entre la comprobación y la escritura; el cambio fue a la fila 2 (de otro pedido) y la
     *  fila del ERP está ahora en la 3. Se guarda la fila escrita y la de la marca, no solo la de la marca. */
    @Test void unCambioEnUnaFilaEquivocadaGuardaLaFilaEscritaYLaDeSuMarca() throws Exception {
        VentaFila cambiar = vf(41, 7, "6606", SKU2, 2, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(cambiar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(cambiar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6699", SKU, 1, "")),
                tablaE(filaE(2, "6699", SKU2, 2, ""), filaE(3, "6606", SKU, 1, "")));
        // al leer, justo antes de escribir y al releer (alguien metió una fila encima justo al escribir)
        marcas(Map.of(41, 2), Map.of(41, 2), Map.of(41, 3));

        volcador(true).pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Cambiar(2, SKU2, 2)));
        verify(dao).conflictoFila(41, "*", "2/3", AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    @Test void unBorradoEnUnaFilaEquivocadaGuardaLaFilaEscritaYLaDeSuMarca() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6607", SKU2, 1, "")),
                tablaE(filaE(2, "6607", SKU2, 1, ""), filaE(3, "6606", SKU, 1, "")));
        marcas(Map.of(41, 2), Map.of(41, 2), Map.of(41, 3));

        volcador(true).pasada(AHORA_T);

        verify(estructura).aplicar(HOJA, 55, List.of(new OpHoja.Borrar(2)));
        verify(dao).conflictoFila(41, "*", "2/3", AHORA_T);
        verify(dao, never()).borrada(anyInt(), any(), any());
    }

    /** Un cambio escrito cuya fila marcada ya no está (o no se ve) no es fila equivocada: sin confirmar, se reintenta. */
    @Test void unCambioCuyaMarcaYaNoSeVeAlReleerQuedaSinConfirmar() throws Exception {
        VentaFila cambiar = vf(41, 7, "6606", SKU2, 2, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(cambiar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(cambiar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        TablaHoja antes = tablaE(filaE(2, "6606", SKU, 1, ""));
        leer(antes, antes);
        marcas(Map.of(41, 2), Map.of(41, 2), Map.of());

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(41, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).conflictoFila(anyInt(), any(), any(), any());
    }

    /** Si una fila del arreglo (segunda petición) se ha movido, no se arregla nada: se deshace la renumeración de la base y sus
     *  filas no se confirman (la pasada siguiente decide). */
    @Test void siUnaFilaDelArregloSeMovioNoSeEscribeLaSegundaPeticionYSeDeshaceLaRenumeracion() throws Exception {
        choque(null);
        marcas(Map.of(), Map.of(31, 4), Map.of(31, 5));

        volcador(true).pasada(AHORA_T);

        verify(estructura, times(1)).aplicar(any(), anyInt(), anyList());
        verify(dao).renumerar(9, "6611", "6610");
        verify(dao).deshacerRenumerar(9, "6610", "6611");
        verify(dao).falloFila(31, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(anyInt(), any(), anyInt());
    }

    /** Si falla la búsqueda de marcas de justo antes de escribir, no se escribe y el volcador para (como al leer). */
    @Test void unFalloAlBuscarLasMarcasAntesDeEscribirParaElVolcadorSinEscribir() throws Exception {
        VentaFila borrar = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.BORRAR, SKU, 1, true);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(borrar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(borrar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")));
        when(estructura.marcas(HOJA, 55)).thenReturn(Marcas.unicas(Map.of(41, 2))).thenThrow(new IOException("Google Sheets respondió 503"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(estructura, never()).aplicar(any(), anyInt(), anyList());
        verify(dao, never()).borrada(anyInt(), any(), any());
        verify(dao, never()).falloFila(anyInt(), any(), any());
        assertEquals(Volcador.MSG_NO_LEE, v.estado().ultimoError());
    }

    // ---- m-1: una fila por crear solo se da por escrita con la G y la H de la hoja ----

    /** Una fila por crear ya marcada (insertada en una pasada que no llegó a confirmarla) cuya G no es la del ERP: se apunta lo que
     *  hay en la hoja (no se da por escrita con el SKU del ERP); la pasada siguiente la cambia. */
    @Test void unaFilaPorCrearYaMarcadaConOtroSkuEnLaHojaApuntaLoDeLaHoja() throws Exception {
        VentaFila escrita = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, false);
        VentaFila creada = crear(42, 7, "6606", SKU, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(creada));
        when(dao.filasDeVenta(7)).thenReturn(List.of(escrita, creada));
        pedidoErp(7, "6606");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6606", SKU2, 1, "")));
        marcas(Map.of(41, 2, 42, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).enHoja(42, SKU2, 1);
        verify(dao, never()).enHoja(42, SKU, 1);
    }

    /** Sin una cantidad que se pueda leer en la H, no se confirma: se reintenta. */
    @Test void unaFilaPorCrearYaMarcadaSinCantidadEnLaHojaNoSeConfirma() throws Exception {
        VentaFila escrita = vf(41, 7, "6606", SKU, 1, 1, VentaFila.EstadoFila.EN_HOJA, SKU, 1, false);
        VentaFila creada = crear(42, 7, "6606", SKU, 2);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(creada));
        when(dao.filasDeVenta(7)).thenReturn(List.of(escrita, creada));
        pedidoErp(7, "6606");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6606", SKU, "", "")));
        marcas(Map.of(41, 2, 42, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).falloFila(42, Volcador.MSG_NO_CONFIRMA, AHORA_T);
        verify(dao, never()).enHoja(eq(42), any(), anyInt());
    }

    /** Una fila insertada que al releer tiene otra G (alguien la cambió al momento) se apunta con lo de la hoja. */
    @Test void unaFilaInsertadaQueAlReleerTieneOtraGSeApuntaConLoDeLaHoja() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", SKU, 1, "")), tablaE(filaE(2, "6606", SKU, 1, ""), filaE(3, "6610", SKU2, 1, "")));
        marcas(Map.of(), Map.of(31, 3));

        volcador(true).pasada(AHORA_T);

        verify(dao).enHoja(31, SKU2, 1);
        verify(dao, never()).enHoja(31, SKU, 1);
    }

    /** Lo adoptado lleva lo que vio el plan (la guarda de la base). */
    @Test void adoptarPasaLoQueVioElPlan() throws Exception {
        VentaFila adoptar = new VentaFila(43, 7, "6606", null, "GLS24", 1, 3, VentaFila.EstadoFila.EN_HOJA, "GLS24", 1,
                AHORA_T.minusMinutes(1), 0, null);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(adoptar));
        when(dao.filasDeVenta(7)).thenReturn(List.of(adoptar));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tablaE(filaE(2, "6606", "GLS72", 2, "")));
        marcas(Map.of(43, 2));

        volcador(true).pasada(AHORA_T);

        verify(dao).adoptarHoja(43, "GLS72", 2, "GLS24", 1);
    }

    // ---- m-4: un fallo inesperado en la estructura no para las celdas ----

    @Test void unFalloInesperadoEnLaEstructuraNoParaLasCeldas() throws Exception {
        VentaFila c1 = crear(31, 9, "6610", SKU, 1);
        when(dao.estructuraPendiente(eq(200), any())).thenReturn(List.of(c1));
        when(dao.filasDeVenta(9)).thenReturn(List.of(c1));
        pedidoErp(9, "6610");
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        TablaHoja antes = tablaE(filaE(2, "6606", SKU, 1, ""));
        leer(antes, antes, tablaE(filaE(2, "6606", SKU, 1, 359000000000009L)));
        doThrow(new IllegalStateException("fallo de la base")).when(estructura).aplicar(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(2, "L", IMEI, null)));
        verify(dao).volcada(7, IMEI, false, IMEI, null);
        assertEquals(Volcador.MSG_FALLO_ESTRUCTURA, v.estado().ultimoError());
    }

    /** m-4: la traza del log lleva la clase y dónde, nunca el mensaje (puede llevar datos de la hoja). */
    @Test void laTrazaDelLogNoLlevaElMensaje() {
        String t = Volcador.traza(new IllegalStateException("359000000000009 Cliente Uno SL", new java.sql.SQLException("x")));
        assertTrue(t.startsWith("java.lang.IllegalStateException | "), t);
        assertTrue(t.contains("VolcadorTest"), t);
        assertTrue(t.contains("causa: java.sql.SQLException"), t);
        assertFalse(t.contains("359000000000009") || t.contains("Cliente"), t);
    }
}
