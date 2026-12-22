package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.pedidos.ClienteSheets;
import com.reparaciones.servidor.pedidos.LecturaSimulador;
import com.reparaciones.servidor.pedidos.SincroSimulador;
import com.reparaciones.servidor.pedidos.TablaHoja;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SincroVentasTest {

    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 14, 10, 0);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MARKETPLACE = "Marketplace B2B SL";
    private static final String CLIENTE = "Cliente Uno SL";
    private static final String REVENTA = "Reventa Dos SL";

    // A Order id, B Linea facturación, C Forma de pago, D Fecha, E Fecha factura, F Cliente, G SKU, H Cantidad, I Precio, J IVA,
    // K (sin uso), L IMEI, M Rectifica…, N IMPORTE ADEUDADO, O-R (sin uso), S (indice 18, sin cabecera)
    private static final Map<String, Integer> COLUMNAS = Map.ofEntries(Map.entry("Order id", 0), Map.entry("Linea facturación", 1),
            Map.entry("Forma de pago", 2), Map.entry("Fecha", 3), Map.entry("Fecha factura", 4), Map.entry("Cliente", 5),
            Map.entry("SKU", 6), Map.entry("Cantidad", 7), Map.entry("Precio", 8), Map.entry("IVA", 9), Map.entry("IMEI", 11),
            Map.entry(LecturaSimulador.COLUMNA_M, 12), Map.entry("IMPORTE ADEUDADO", 13));

    private final VentasDAO dao = mock(VentasDAO.class);
    private final ClienteSheets sheets = mock(ClienteSheets.class);

    private SincroVentas sincro(boolean escribir) {
        return new SincroVentas(new AjustesVentas(escribir, REVENTA, MARKETPLACE, "hoja-de-prueba", "Registro actividad"), dao, sheets);
    }

    /** Una fila de 19 celdas. */
    private static TablaHoja.Fila fila(int n, String pedido, String cliente, String sku, Object cantidad, Object precio, String imei,
                                      String m, Object importe, String s) {
        Object[] v = new Object[19];
        v[0] = pedido;
        v[1] = "X";
        v[2] = "Transferencia";
        v[3] = "14/12/2026";
        v[4] = "";
        v[5] = cliente;
        v[6] = sku;
        v[7] = cantidad;
        v[8] = precio;
        v[9] = 21;
        v[11] = imei;
        v[12] = m;
        v[13] = importe;
        v[18] = s;
        List<JsonNode> celdas = new ArrayList<>();
        for (Object o : v) celdas.add(JSON.valueToTree(o == null ? "" : o));
        return new TablaHoja.Fila(n, celdas);
    }

    /** Hoja entera: empieza en la fila 2 (con una fila vacia de relleno si hace falta), asi ningun pedido esta partido. */
    private static TablaHoja tabla(TablaHoja.Fila... filas) {
        List<TablaHoja.Fila> l = new ArrayList<>();
        if (filas[0].numero() > 2) l.add(fila(2, "", "", "", "", "", "", "", "", ""));
        l.addAll(List.of(filas));
        return new TablaHoja(COLUMNAS, l);
    }

    /** Ventana de lectura tal cual: la primera fila es la de la primera fila dada. */
    private static TablaHoja ventana(TablaHoja.Fila... filas) {
        return new TablaHoja(COLUMNAS, List.of(filas));
    }

    /** La linea como la arma LecturaSimulador. */
    private static SincroSimulador.Linea linea(TablaHoja t, TablaHoja.Fila f) {
        String imei = TablaHoja.texto(t.celda(f, "IMEI"));
        return new SincroSimulador.Linea(f.numero(), TablaHoja.texto(t.celda(f, "Order id")), LocalDate.of(2026, 12, 14),
                TablaHoja.texto(t.celda(f, "Cliente")), TablaHoja.texto(t.celda(f, "SKU")), imei == null ? "" : imei,
                TablaHoja.texto(t.celda(f, LecturaSimulador.COLUMNA_M)));
    }

    private static List<SincroSimulador.Linea> lineas(TablaHoja t) {
        return t.filas().stream().filter(f -> TablaHoja.texto(t.celda(f, "Order id")) != null).map(f -> linea(t, f)).toList();
    }

    private static EstadoLinea estado(int idFila, String orderId, String sku, int ordenSku, String lHoja, boolean okHoja,
                                      String lErp, Boolean okErp, boolean pendiente) {
        return new EstadoLinea(idFila, 4, orderId, sku, ordenSku, lHoja, okHoja, lErp, okErp, null, pendiente ? AHORA : null, 0,
                null, null, null);
    }

    @Test void apagadoNoTocaNada() {
        SincroVentas s = sincro(false);
        TablaHoja t = tabla(fila(10, "6605", MARKETPLACE, "i14esim128RojoA100", 1, 280, "", "", "mp-ejemplo-0001", ""));
        List<SincroSimulador.Linea> ls = lineas(t);
        assertFalse(s.fase2());
        assertSame(ls, s.antesDePlanificar(ls, t, AHORA));
        s.despuesDeAplicar(ls, Map.of(10, 7), t, AHORA);
        s.imeiPuesto(7, "359000000000001", 3, AHORA);
        assertTrue(s.seguidas(List.of(7)).isEmpty());
        verifyNoInteractions(dao);
    }

    @Test void conFase2LasSeguidasLasDiceElDao() {
        SincroVentas s = sincro(true);
        when(dao.seguidas(List.of(7, 8))).thenReturn(Set.of(7));
        assertEquals(Set.of(7), s.seguidas(List.of(7, 8)));
    }

    @Test void fase2YExcluidosVienenDeLosAjustes() {
        SincroVentas s = sincro(true);
        assertTrue(s.fase2());
        assertEquals(List.of(REVENTA), s.excluidos());
    }

    @Test void despuesDeAplicarGuardaCabeceraConOrigenMarketplaceYElIdDeLaN() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(
                fila(10, "6605", MARKETPLACE, "i14esim128RojoA100", 1, 280, "", "", "mp-ejemplo-0001", ""),
                fila(11, "6605", MARKETPLACE, "GLS24", 1, 5, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(4);

        s.despuesDeAplicar(lineas(t), Map.of(10, 7), t, AHORA);

        verify(dao).guardarCabecera(new VentasDAO.Cabecera("6605", MARKETPLACE, LocalDate.of(2026, 12, 14), "X", "Transferencia",
                "MARKETPLACE", "mp-ejemplo-0001", null), AHORA);
        verify(dao).guardarComplementos(4, List.of(new VentasDAO.Complemento(11, "GLS24", 1, new BigDecimal("5"))));
        verify(dao).guardarLinea(4, new VentasDAO.LineaLeida(7, "i14esim128RojoA100", 1, new BigDecimal("280"), null), "", false);
        verify(dao, never()).adoptar(anyInt(), any(), anyBoolean());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
    }

    @Test void unPedidoConLaSQueEmpiezaPorWebEsDeOrigenWeb() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(
                fila(10, "6610", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(11, "6610", CLIENTE, "i15esim512VerdeA", 1, 400, "", "", "", "WEB 123 | SIN EXTRAS"));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(5);

        s.despuesDeAplicar(lineas(t), Map.of(10, 7, 11, 8), t, AHORA);

        verify(dao).guardarCabecera(argThat(c -> c.orderId().equals("6610") && c.origen().equals("WEB")), eq(AHORA));
        verify(dao).guardarComplementos(5, List.of());
    }

    @Test void unPedidoDeOtroClienteSinSEsDeOrigenHoja() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(10, "6611", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(5);

        s.despuesDeAplicar(lineas(t), Map.of(10, 7), t, AHORA);

        verify(dao).guardarCabecera(new VentasDAO.Cabecera("6611", CLIENTE, LocalDate.of(2026, 12, 14), "X", "Transferencia",
                "HOJA", null, null), AHORA);
    }

    @Test void unaNQueEsUnImporteNoEsElIdDelMarketplace() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(10, "6605", MARKETPLACE, "i14esim128RojoA100", 1, 280, "", "", 120.5, ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(4);

        s.despuesDeAplicar(lineas(t), Map.of(10, 7), t, AHORA);

        verify(dao).guardarCabecera(argThat(c -> c.idMarketplace() == null && c.origen().equals("MARKETPLACE")), eq(AHORA));
    }

    @Test void antesDePlanificarPoneLoDelErpEnLasPendientesYApuntaLosConflictos() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(
                fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(21, "6606", CLIENTE, "i15esim512VerdeA", 1, 400, "359000000000009", "", "", ""));
        when(dao.estadosDePedidos(argThat(c -> c != null && c.size() == 1 && c.contains("6606")))).thenReturn(List.of(
                estado(7, "6606", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true),
                estado(8, "6606", "i15esim512VerdeA", 1, "359000000000002", false, "359000000000002", null, false)));

        List<SincroSimulador.Linea> r = s.antesDePlanificar(lineas(t), t, AHORA);

        assertEquals(2, r.size());
        assertEquals("359000000000001", r.get(0).imeiOTexto());
        assertEquals(20, r.get(0).fila());
        assertEquals("6606", r.get(0).orderId());
        assertEquals(CLIENTE, r.get(0).cliente());
        assertEquals("i14esim128RojoA100", r.get(0).sku());
        assertEquals("359000000000002", r.get(1).imeiOTexto()); // el plan sigue viendo lo del ERP
        verify(dao).conflicto(8, "L", "359000000000009", AHORA);
        verify(dao, never()).conflicto(eq(7), any(), any(), any());
        verify(dao, times(1)).estadosDePedidos(any());
    }

    @Test void antesDePlanificarCuentaElOrdenPorSkuDentroDelPedidoContandoLasAnuladas() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(
                fila(20, "6607", CLIENTE, "i14esim128RojoA100", 1, 280, "", "cancelado", "", ""),
                fila(21, "6607", CLIENTE, "I14ESIM128ROJOA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(9, "6607", "i14esim128RojoA100", 2, "", false, "359000000000003", null, true)));

        List<SincroSimulador.Linea> r = s.antesDePlanificar(lineas(t), t, AHORA);

        assertEquals("", r.get(0).imeiOTexto());
        assertEquals("cancelado", r.get(0).m());
        assertEquals("359000000000003", r.get(1).imeiOTexto());
    }

    @Test void antesDePlanificarSinEstadoDejaLaLineaComoLlego() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(20, "6608", CLIENTE, "i14esim128RojoA100", 1, 280, "359000000000004", "OK", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        List<SincroSimulador.Linea> ls = lineas(t);

        List<SincroSimulador.Linea> r = s.antesDePlanificar(ls, t, AHORA);

        assertEquals(ls, r);
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
    }

    @Test void unaLineaDeUnClienteExcluidoNoSeTocaNiSeGuarda() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(30, "6609", REVENTA, "i14esim128RojoA100", 1, 280, "359000000000005", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(12, "6609", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true)));
        List<SincroSimulador.Linea> ls = lineas(t);

        List<SincroSimulador.Linea> r = s.antesDePlanificar(ls, t, AHORA);
        s.despuesDeAplicar(r, Map.of(30, 12), t, AHORA);

        assertEquals(ls, r);
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
        verify(dao, never()).guardarCabecera(any(), any());
        verify(dao, never()).guardarComplementos(anyInt(), any());
        verify(dao, never()).guardarLinea(anyInt(), any(), any(), anyBoolean());
    }

    @Test void despuesDeAplicarAdoptaLoQueTrajoLaHojaNoLoQueVioElPlan() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(40, "6612", CLIENTE, "i14esim128RojoA100", 1, 280, "359000000000006", "OK", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(15, "6612", "i14esim128RojoA100", 1, "", false, null, null, false)));
        when(dao.guardarCabecera(any(), any())).thenReturn(6);
        // el plan vio otra cosa (p. ej. tras antesDePlanificar): lo que vale es la tabla
        List<SincroSimulador.Linea> vistas = List.of(new SincroSimulador.Linea(40, "6612", LocalDate.of(2026, 12, 14), CLIENTE,
                "i14esim128RojoA100", "359000000000999", null));

        s.despuesDeAplicar(vistas, Map.of(40, 15), t, AHORA);

        verify(dao).guardarLinea(6, new VentasDAO.LineaLeida(15, "i14esim128RojoA100", 1, new BigDecimal("280"), null),
                "359000000000006", true);
        verify(dao).adoptar(15, "359000000000006", true);
    }

    @Test void despuesDeAplicarNoAdoptaUnaLineaPendiente() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(40, "6612", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(15, "6612", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true)));
        when(dao.guardarCabecera(any(), any())).thenReturn(6);

        s.despuesDeAplicar(lineas(t), Map.of(40, 15), t, AHORA);

        verify(dao).guardarLinea(eq(6), any(), eq(""), eq(false));
        verify(dao, never()).adoptar(anyInt(), any(), anyBoolean());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
    }

    @Test void unPedidoSinLineasEnElErpNoSeGuarda() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(40, "6613", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(6);

        s.despuesDeAplicar(lineas(t), new HashMap<>(), t, AHORA);

        verify(dao, never()).guardarCabecera(any(), any());
        verify(dao, never()).guardarComplementos(anyInt(), any());
        verify(dao, never()).guardarLinea(anyInt(), any(), any(), anyBoolean());
    }

    private TablaHoja ventanaPartida() {
        return ventana(
                fila(1000, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(1001, "6606", CLIENTE, "i14esim128RojoA100", 1, 290, "", "", "", ""),
                fila(1002, "6607", CLIENTE, "i15esim512VerdeA", 1, 400, "", "", "", ""));
    }

    @Test void elPedidoPartidoPorLaVentanaNoSeTocaAntesDePlanificar() {
        SincroVentas s = sincro(true);
        TablaHoja t = ventanaPartida();
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(7, "6606", "i14esim128RojoA100", 1, "", false, "359000000000001", null, false),
                estado(9, "6607", "i15esim512VerdeA", 1, "", false, "359000000000007", null, true)));
        List<SincroSimulador.Linea> ls = lineas(t);

        List<SincroSimulador.Linea> r = s.antesDePlanificar(ls, t, AHORA);

        assertEquals(ls.get(0), r.get(0));
        assertEquals(ls.get(1), r.get(1));
        assertEquals("359000000000007", r.get(2).imeiOTexto());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
    }

    @Test void elPedidoPartidoPorLaVentanaNoSeTocaDespuesDeAplicar() {
        SincroVentas s = sincro(true);
        TablaHoja t = ventanaPartida();
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(6);

        s.despuesDeAplicar(lineas(t), Map.of(1000, 7, 1001, 8, 1002, 9), t, AHORA);

        verify(dao, times(1)).guardarCabecera(argThat(c -> c.orderId().equals("6607")), eq(AHORA));
        verify(dao, never()).guardarCabecera(argThat(c -> c.orderId().equals("6606")), any());
        verify(dao, times(1)).guardarLinea(anyInt(), any(), any(), anyBoolean());
        verify(dao, never()).adoptar(anyInt(), any(), anyBoolean());
    }

    @Test void conLaHojaEnteraNoHayPedidoPartido() {
        SincroVentas s = sincro(true);
        TablaHoja t = ventana(fila(2, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(6);

        s.despuesDeAplicar(lineas(t), Map.of(2, 7), t, AHORA);

        verify(dao).guardarCabecera(argThat(c -> c.orderId().equals("6606")), eq(AHORA));
    }

    @Test void unaHuellaRepetidaSeIgnora() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "359000000000009", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(7, "6606", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true),
                estado(8, "6606", "i14esim128RojoA100", 1, "", false, "359000000000002", null, true)));
        List<SincroSimulador.Linea> ls = lineas(t);

        List<SincroSimulador.Linea> r = s.antesDePlanificar(ls, t, AHORA);

        assertEquals(ls, r);
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
    }

    @Test void despuesDeAplicarGuardaElOrdenPorSkuContandoLasAnuladas() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(
                fila(50, "6614", CLIENTE, "i14esim128RojoA100", 1, 280, "", "cancelado", "", ""),
                fila(51, "6614", CLIENTE, "i14esim128RojoA100", 1, 290, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(6);

        s.despuesDeAplicar(lineas(t), Map.of(51, 21), t, AHORA);

        verify(dao).guardarLinea(6, new VentasDAO.LineaLeida(21, "i14esim128RojoA100", 2, new BigDecimal("290"), null), "", false);
    }

    private static final String NOTA = "El marketplace pide 227 €, tarifa 228 €: −11 € de tarifa";

    @Test void laNotaDeTarifaDeLaGVaComoAvisoDePrecio() throws Exception {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(
                fila(10, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(11, "6605", CLIENTE, "i15esim512VerdeA", 1, 400, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(4);
        when(sheets.notas("hoja-de-prueba", "Registro actividad", "G", 2, 11)).thenReturn(Map.of(10, NOTA, 11, "otra cosa"));

        s.despuesDeAplicar(lineas(t), Map.of(10, 7, 11, 8), t, AHORA);

        verify(dao).guardarLinea(4, new VentasDAO.LineaLeida(7, "i14esim128RojoA100", 1, new BigDecimal("280"), NOTA), "", false);
        verify(dao).guardarLinea(4, new VentasDAO.LineaLeida(8, "i15esim512VerdeA", 1, new BigDecimal("400"), null), "", false);
    }

    @Test void unFalloAlLeerLasNotasNoParaLaLectura() throws Exception {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(10, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(any(), any())).thenReturn(4);
        when(sheets.notas(any(), any(), any(), anyInt(), anyInt())).thenThrow(new java.io.IOException("x"));

        s.despuesDeAplicar(lineas(t), Map.of(10, 7), t, AHORA);

        verify(dao).guardarLinea(4, new VentasDAO.LineaLeida(7, "i14esim128RojoA100", 1, new BigDecimal("280"), null), "", false);
    }

    @Test void sinFase2OSinPedidosQueTratarNoSeLeenLasNotas() throws Exception {
        TablaHoja t = tabla(fila(10, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        sincro(false).despuesDeAplicar(lineas(t), Map.of(10, 7), t, AHORA);
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        sincro(true).despuesDeAplicar(lineas(t), new HashMap<>(), t, AHORA);
        verifyNoInteractions(sheets);
    }

    @Test void imeiPuestoConFase2LoQuiereEnLaL() {
        SincroVentas s = sincro(true);
        s.imeiPuesto(7, "359000000000001", 3, AHORA);
        verify(dao).quererL(7, "359000000000001", AHORA);
    }

    /** I2: quitar el IMEI quita tambien el OK (la L vacia y la M sin OK van juntas a la hoja). */
    @Test void imeiQuitadoConFase2QuiereLaLVaciaYSinOk() {
        SincroVentas s = sincro(true);
        s.imeiPuesto(7, null, 3, AHORA);
        verify(dao).quitarImei(7, AHORA);
        verify(dao, never()).quererL(anyInt(), any(), any());
    }

    /** I1: la lectura con la fase 2 va con el cerrojo del volcador; sin fase 2, sin cerrojo. */
    @Test void laLecturaVaConElCerrojoDelVolcador() {
        CerrojoSimulador cerrojo = new CerrojoSimulador();
        SincroVentas s = new SincroVentas(new AjustesVentas(true, REVENTA, MARKETPLACE, "hoja-de-prueba", "Registro actividad"), dao,
                sheets, cerrojo);
        assertTrue(s.enExclusiva(cerrojo::ocupado));
        assertFalse(cerrojo.ocupado());
        SincroVentas apagada = new SincroVentas(new AjustesVentas(false, REVENTA, MARKETPLACE, "hoja-de-prueba", "Registro actividad"), dao,
                sheets, cerrojo);
        assertFalse(apagada.enExclusiva(cerrojo::ocupado));
    }

    /** I4: un pedido que no se puede guardar no frena a los de detras; al final se avisa. */
    @Test void unPedidoQueNoSeGuardaNoFrenaALosDemas() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(
                fila(10, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(11, "6606", CLIENTE, "i15esim512VerdeA", 1, 400, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of());
        when(dao.guardarCabecera(argThat(c -> c != null && "6605".equals(c.orderId())), any())).thenThrow(new IllegalStateException("x"));
        when(dao.guardarCabecera(argThat(c -> c != null && "6606".equals(c.orderId())), any())).thenReturn(5);

        assertThrows(IllegalStateException.class, () -> s.despuesDeAplicar(lineas(t), Map.of(10, 7, 11, 8), t, AHORA));

        verify(dao).guardarLinea(eq(5), argThat(l -> l.idFila() == 8), eq(""), eq(false));
        verify(dao, never()).guardarLinea(eq(4), any(), any(), anyBoolean());
    }

    // ---- Entrega 2: filas del ERP (marcadas y por crear) ----

    private final HojaEscritura hojaEscritura = mock(HojaEscritura.class);
    private final HojaEstructura hojaEstructura = mock(HojaEstructura.class);
    private final com.reparaciones.servidor.pedidos.FilasDAO filasDao = mock(com.reparaciones.servidor.pedidos.FilasDAO.class);

    private SincroVentas conHojas(boolean escribir) {
        return new SincroVentas(new AjustesVentas(escribir, REVENTA, MARKETPLACE, "hoja-de-prueba", "Registro actividad"), dao, sheets,
                new CerrojoSimulador(), hojaEscritura, hojaEstructura, filasDao);
    }

    /** Fila de Pedidos del Simulador: viva (imei null y sin cerrar), cerrada con IMEI o cerrada sin IMEI. */
    private static com.reparaciones.servidor.pedidos.FilaPedido filaPedido(int id, String pedido, String imei, boolean cerrada) {
        return new com.reparaciones.servidor.pedidos.FilaPedido(id, AHORA.toLocalDate(), CLIENTE, "i14esim128RojoA100", imei, pedido,
                AHORA.toLocalDate(), SincroSimulador.ORIGEN, com.reparaciones.servidor.pedidos.Canal.SIMULADOR, 1,
                cerrada ? AHORA : null);
    }

    @Test void protegidasSonLasPorCrear() {
        when(dao.filasPorCrear()).thenReturn(Set.of(5, 6));
        assertEquals(Set.of(5, 6), conHojas(true).protegidas());
    }

    @Test void filasMarcadasCruzaMarcasConIdFila() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(hojaEscritura.idPestana("hoja-de-prueba", "Registro actividad")).thenReturn(42);
        // la 13 es un complemento: idFilaDeVFila solo devuelve las de movil
        when(hojaEstructura.marcas("hoja-de-prueba", 42)).thenReturn(Marcas.unicas(Map.of(11, 5, 12, 6, 13, 7)));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(11, 101, 12, 102));
        assertEquals(Map.of(5, 101, 6, 102), s.filasMarcadas(t));
        assertEquals(Set.of(), s.filasAmbiguas(t));
        // una sola busqueda por pasada (misma tabla)
        assertEquals(Map.of(5, 101, 6, 102), s.filasMarcadas(t));
        verify(hojaEscritura, times(1)).idPestana(any(), any());
        verify(hojaEstructura, times(1)).marcas(any(), anyInt());
        // otra pasada (otra tabla) vuelve a buscar
        s.filasMarcadas(tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", "")));
        verify(hojaEstructura, times(2)).marcas(any(), anyInt());
    }

    /** Marca duplicada (fila copiada a mano): sus filas se dan como ambiguas, no como marcadas, y su ID_FILA queda protegido. */
    @Test void lasMarcasAmbiguasSonFilasAmbiguasYSuIdFilaQuedaProtegido() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas("hoja-de-prueba", 0)).thenReturn(new Marcas(Map.of(11, 5), Map.of(14, List.of(8, 9))));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(11, 101, 14, 104));
        when(dao.filasPorCrear()).thenReturn(Set.of(6));
        assertEquals(Map.of(5, 101), s.filasMarcadas(t));
        assertEquals(Set.of(8, 9), s.filasAmbiguas(t));
        assertEquals(Set.of(6, 104), s.protegidas());
    }

    /** Dos marcas unicas en la misma fila: no se sabe cual es; la fila es ambigua y las dos filas del ERP quedan protegidas. */
    @Test void dosMarcasEnLaMismaFilaLaHacenAmbigua() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(3);
        when(hojaEstructura.marcas("hoja-de-prueba", 3)).thenReturn(Marcas.unicas(Map.of(11, 5, 12, 5, 13, 6)));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(11, 101, 12, 102, 13, 103));
        assertEquals(Map.of(6, 103), s.filasMarcadas(t));
        assertEquals(Set.of(5), s.filasAmbiguas(t));
        assertEquals(Set.of(101, 102), s.protegidas());
    }

    /** Arreglo del aviso 1 (Task 7): una fila con la marca de una Venta_fila ya BORRADA (p. ej. una copia a mano de la fila
     *  borrada) se salta como una ambigua: ni se empareja ni entra como nueva (reservaria un movil). Su ID_FILA ya esta cerrada:
     *  no se protege. */
    @Test void unaFilaConLaMarcaDeUnaFilaBorradaSeSalta() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas("hoja-de-prueba", 0)).thenReturn(Marcas.unicas(Map.of(11, 5, 12, 6)));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(11, 101, 12, 102));
        when(dao.vfilasBorradas(any())).thenReturn(Set.of(12));
        assertEquals(Map.of(5, 101), s.filasMarcadas(t));
        assertEquals(Set.of(6), s.filasAmbiguas(t));
        assertEquals(Set.of(), s.protegidas());
    }

    /** Lápida: las filas con la marca de una fila (móvil o complemento) de un pedido cancelado con lápida aún no BORRADA son
     *  ignoradas (también las de una marca repetida); las demás marcas, las de un pedido vivo por borrar incluidas, siguen igual. */
    @Test void lasFilasDeUnPedidoConLapidaSonIgnoradas() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        // 11 móvil y 13 complemento de un pedido con lápida, 14 repetida de ese pedido; 12 móvil de un pedido vivo
        when(hojaEstructura.marcas("hoja-de-prueba", 0)).thenReturn(new Marcas(Map.of(11, 5, 12, 6, 13, 7), Map.of(14, List.of(8, 9))));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(11, 101, 12, 102, 14, 104));
        when(dao.vfilasDeLapida(any())).thenReturn(Set.of(11, 13, 14));
        assertEquals(Set.of(5, 7, 8, 9), s.filasIgnoradas(t));
        assertEquals(Map.of(5, 101, 6, 102), s.filasMarcadas(t));
        verify(dao).vfilasDeLapida(Set.of(11, 12, 13, 14));
        verify(hojaEstructura, times(1)).marcas(any(), anyInt());
    }

    /** Sin respetar las filas del ERP (fase 2 apagada y ninguna viva) no se buscan: ninguna ignorada. */
    @Test void sinRespetarLasFilasDelErpNingunaIgnorada() {
        SincroVentas s = conHojas(false);
        when(dao.hayFilasDelErpVivas()).thenReturn(false);
        assertEquals(Set.of(), s.filasIgnoradas(tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""))));
        verify(dao, never()).vfilasDeLapida(any());
    }

    /** Arreglo del aviso 1 (Task 7): una fila por borrar (BORRAR, aun en la hoja; su Pedido_fila sigue viva) sigue emparejando por
     *  su marca: mientras el volcador no la borra no entra como nueva. Solo cuentan las BORRADA. */
    @Test void unaFilaPorBorrarSigueEmparejandoPorSuMarca() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas("hoja-de-prueba", 0)).thenReturn(Marcas.unicas(Map.of(11, 5, 12, 6)));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(11, 101, 12, 102));
        when(dao.vfilasBorradas(any())).thenReturn(Set.of());
        assertEquals(Map.of(5, 101, 6, 102), s.filasMarcadas(t));
        assertEquals(Set.of(), s.filasAmbiguas(t));
        verify(dao).vfilasBorradas(Set.of(11, 12));
    }

    /** Revision de la Task 7: una linea quitada (Venta_fila en BORRAR o BORRADA) no entra en las huellas. La hoja cuenta sin ella,
     *  asi que el movil anadido despues tiene su mismo orden por SKU (2) y no deben chocar como huella repetida. */
    @Test void unaLineaQuitadaNoEntraEnLasHuellas() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(
                fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(21, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(101, "6606", "i14esim128RojoA100", 1, "", false, null, null, false),
                estado(102, "6606", "i14esim128RojoA100", 2, "", false, "359000000000002", null, true),
                estado(500, "6606", "i14esim128RojoA100", 2, "", false, "359000000000005", null, true)));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas(any(), anyInt())).thenReturn(Marcas.unicas(Map.of()));
        when(dao.idFilasQuitadas(any())).thenReturn(Set.of(102));

        List<SincroSimulador.Linea> r = s.antesDePlanificar(lineas(t), t, AHORA);

        // la segunda fila del SKU es la del movil nuevo (500), no una huella repetida que se ignora
        assertEquals("359000000000005", r.get(1).imeiOTexto());
        verify(dao).idFilasQuitadas(List.of(101, 102, 500));
    }

    /** Revision (decision del controlador): si falla la busqueda de marcas, la lectura para (lanza); el fallo vale para toda la
     *  pasada (no se vuelve a pedir) y la siguiente pasada vuelve a buscar. */
    @Test void siFallaLaBusquedaDeMarcasLaPasadaPara() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(42);
        when(hojaEstructura.marcas(any(), anyInt())).thenThrow(new java.io.IOException("HTTP 500"));
        assertThrows(IllegalStateException.class, () -> s.filasMarcadas(t));
        assertThrows(IllegalStateException.class, () -> s.filasAmbiguas(t));
        assertThrows(IllegalStateException.class, () -> s.antesDePlanificar(lineas(t), t, AHORA));
        verify(hojaEstructura, times(1)).marcas(any(), anyInt());
        TablaHoja otra = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        assertThrows(IllegalStateException.class, () -> s.filasMarcadas(otra));
        verify(hojaEstructura, times(2)).marcas(any(), anyInt());
    }

    /** Revision: una fila con una marca unica (11) y una marca doble (14): no esta marcada, es ambigua y las dos filas del ERP
     *  quedan protegidas. */
    @Test void unaFilaConMarcaUnicaYMarcaDobleProtegeLasDos() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas(any(), anyInt())).thenReturn(new Marcas(Map.of(11, 5), Map.of(14, List.of(5, 9))));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(11, 101, 14, 104));
        assertEquals(Map.of(), s.filasMarcadas(t));
        assertEquals(Set.of(5, 9), s.filasAmbiguas(t));
        assertTrue(s.protegidas().containsAll(Set.of(101, 104)), s.protegidas().toString());
    }

    /** Revision: como el paso 0 del plan, una marca hacia una fila cerrada sin IMEI no da a la linea el estado de esa fila. */
    @Test void antesDePlanificarNoUsaLaMarcaHaciaUnaCerradaSinImei() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(8, "6606", "i14esim128RojoA100", 2, "", false, "359000000000001", null, true)));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas(any(), anyInt())).thenReturn(Marcas.unicas(Map.of(31, 20)));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(31, 8));
        when(filasDao.porIds(any())).thenReturn(List.of(filaPedido(8, "6606", null, true)));

        List<SincroSimulador.Linea> r = s.antesDePlanificar(lineas(t), t, AHORA);

        assertEquals("", r.get(0).imeiOTexto());
        // con la fila viva si
        when(filasDao.porIds(any())).thenReturn(List.of(filaPedido(8, "6606", null, false)));
        TablaHoja otra = tabla(fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        assertEquals("359000000000001", s.antesDePlanificar(lineas(otra), otra, AHORA).get(0).imeiOTexto());
    }

    /** Revision: dos filas de la hoja con marca hacia el mismo ID_FILA: el estado solo va a la primera; la otra sigue por huella. */
    @Test void antesDePlanificarDosMarcasHaciaLaMismaFilaSoloLaPrimera() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(
                fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(21, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(7, "6606", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true),
                estado(8, "6606", "i14esim128RojoA100", 2, "", false, null, null, false)));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas(any(), anyInt())).thenReturn(Marcas.unicas(Map.of(31, 20, 32, 21)));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(31, 7, 32, 7));
        when(filasDao.porIds(any())).thenReturn(List.of(filaPedido(7, "6606", null, false)));

        List<SincroSimulador.Linea> r = s.antesDePlanificar(lineas(t), t, AHORA);

        assertEquals("359000000000001", r.get(0).imeiOTexto());
        assertEquals("", r.get(1).imeiOTexto());
    }

    /** Revision: por huella, una linea sin marca nunca toma el estado de una fila protegida (por crear o de marca doble): el plan
     *  no la empareja con ella. */
    @Test void antesDePlanificarPorHuellaNoUsaUnaFilaProtegida() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "359000000000009", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(7, "6606", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true)));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas(any(), anyInt())).thenReturn(new Marcas(Map.of(), Map.of()));
        when(dao.filasPorCrear()).thenReturn(Set.of(7));

        List<SincroSimulador.Linea> r = s.antesDePlanificar(lineas(t), t, AHORA);

        assertEquals("359000000000009", r.get(0).imeiOTexto());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
    }

    /** Sin fase 2 y sin filas del ERP vivas (interruptor apagado desde el principio): ni marcas ni protegidas, y de la base solo se
     *  pregunta si hay filas del ERP (I-4). */
    @Test void sinFase2NiMarcasNiProtegidasYNadaSeConsulta() {
        SincroVentas s = conHojas(false);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        assertFalse(s.respetaFilasDelErp());
        assertEquals(Map.of(), s.filasMarcadas(t));
        assertEquals(Set.of(), s.filasAmbiguas(t));
        assertEquals(Set.of(), s.protegidas());
        assertEquals(Set.of(), s.pedidosPorEscribir());
        verifyNoInteractions(hojaEscritura, hojaEstructura);
        verify(dao, atLeastOnce()).hayFilasDelErpVivas();
        verifyNoMoreInteractions(dao);
    }

    @Test void guardaElMayorOrderIdNumericoLeido() {
        SincroVentas s = conHojas(true);
        assertTrue(s.ultimoMayorOrderId().isEmpty());
        TablaHoja t = tabla(
                fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(3, "70001", REVENTA, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(4, "A99999", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(5, "1234567890", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(6, " 0099 ", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        s.despuesDeAplicar(lineas(t), Map.of(), t, AHORA);
        assertEquals(java.util.OptionalInt.of(70001), s.ultimoMayorOrderId());
        TablaHoja sinNumeros = tabla(fila(2, "A1", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        s.despuesDeAplicar(lineas(sinNumeros), Map.of(), sinNumeros, AHORA);
        assertTrue(s.ultimoMayorOrderId().isEmpty());
    }

    /** Lo que quiere el ERP va a la linea de su marca, no a la de su huella (las dos del mismo SKU, en otro orden): asi el plan,
     *  que empareja por la marca, ve en cada linea lo de su fila. */
    @Test void antesDePlanificarUsaLaMarcaAntesQueLaHuella() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(
                fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""),
                fila(21, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(7, "6606", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true),
                estado(8, "6606", "i14esim128RojoA100", 2, "", false, null, null, false)));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas(any(), anyInt())).thenReturn(Marcas.unicas(Map.of(31, 20, 32, 21)));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(31, 8, 32, 7));
        when(filasDao.porIds(any())).thenReturn(List.of(filaPedido(7, "6606", null, false), filaPedido(8, "6606", null, false)));

        List<SincroSimulador.Linea> r = s.antesDePlanificar(lineas(t), t, AHORA);

        assertEquals("", r.get(0).imeiOTexto());
        assertEquals("359000000000001", r.get(1).imeiOTexto());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
        // la misma busqueda vale para el resto de la pasada
        assertEquals(Map.of(20, 8, 21, 7), s.filasMarcadas(t));
        verify(hojaEstructura, times(1)).marcas(any(), anyInt());
    }

    /** Una linea con marca ambigua (copiada a mano) no se compara: ni recibe lo del ERP ni apunta conflictos. */
    @Test void antesDePlanificarNoTocaLasLineasConMarcaAmbigua() throws Exception {
        SincroVentas s = conHojas(true);
        TablaHoja t = tabla(fila(20, "6606", CLIENTE, "i14esim128RojoA100", 1, 280, "359000000000009", "", "", ""));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(7, "6606", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true)));
        when(hojaEscritura.idPestana(any(), any())).thenReturn(0);
        when(hojaEstructura.marcas(any(), anyInt())).thenReturn(new Marcas(Map.of(), Map.of(31, List.of(20, 40))));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(31, 7));

        List<SincroSimulador.Linea> r = s.antesDePlanificar(lineas(t), t, AHORA);

        assertEquals("359000000000009", r.get(0).imeiOTexto());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
    }

    // ---- Revision final de la entrega 2 ----

    /** C-1: un pedido del ERP aun sin filas en la hoja deja su Order id en espera tambien al poner al dia ventas: las filas que un
     *  script haya escrito con ese numero no tocan su cabecera (cliente, fecha) ni se le enlazan como lineas. */
    @Test void unPedidoDelErpPorEscribirNoSePoneAlDiaConLasFilasDeLaHoja() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(10, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.pedidosErpPorEscribir()).thenReturn(Set.of("6605"));
        s.despuesDeAplicar(lineas(t), Map.of(10, 7), t, AHORA);
        verify(dao, never()).guardarCabecera(any(), any());
        verify(dao, never()).guardarLinea(anyInt(), any(), any(), anyBoolean());
        verify(dao, never()).guardarComplementos(anyInt(), anyList());
        assertEquals(Set.of("6605"), s.pedidosPorEscribir());
    }

    /** C-1: antes de planificar, las lineas de un pedido del ERP por escribir tampoco se comparan con lo que quiere el ERP. */
    @Test void antesDePlanificarNoComparaUnPedidoDelErpPorEscribir() {
        SincroVentas s = sincro(true);
        TablaHoja t = tabla(fila(10, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "359000000000009", "", "", ""));
        when(dao.pedidosErpPorEscribir()).thenReturn(Set.of("6605"));
        when(dao.estadosDePedidos(any())).thenReturn(List.of(
                estado(7, "6605", "i14esim128RojoA100", 1, "", false, "359000000000001", null, true)));
        List<SincroSimulador.Linea> ls = lineas(t);
        List<SincroSimulador.Linea> r = s.antesDePlanificar(ls, t, AHORA);
        assertEquals("359000000000009", r.get(0).imeiOTexto());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
    }

    /** I-4: con el interruptor de escribir apagado pero con filas del ERP vivas (cola sin vaciar), las marcas, las protegidas y los
     *  pedidos por escribir se siguen dando a la lectura. */
    @Test void conElInterruptorApagadoYFilasDelErpVivasSeDanMarcasYProtegidas() throws Exception {
        SincroVentas s = conHojas(false);
        TablaHoja t = tabla(fila(2, "6605", CLIENTE, "i14esim128RojoA100", 1, 280, "", "", "", ""));
        when(dao.hayFilasDelErpVivas()).thenReturn(true);
        when(hojaEscritura.idPestana("hoja-de-prueba", "Registro actividad")).thenReturn(42);
        when(hojaEstructura.marcas("hoja-de-prueba", 42)).thenReturn(Marcas.unicas(Map.of(11, 5)));
        when(dao.idFilaDeVFila(any())).thenReturn(Map.of(11, 101));
        when(dao.filasPorCrear()).thenReturn(Set.of(6));
        when(dao.pedidosErpPorEscribir()).thenReturn(Set.of("7001"));
        assertTrue(s.respetaFilasDelErp());
        assertEquals(Map.of(5, 101), s.filasMarcadas(t));
        assertEquals(Set.of(), s.filasAmbiguas(t));
        assertEquals(Set.of(6), s.protegidas());
        assertEquals(Set.of("7001"), s.pedidosPorEscribir());
        assertFalse(s.fase2());
    }
}
