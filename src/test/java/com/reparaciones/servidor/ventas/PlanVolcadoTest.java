package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.pedidos.LecturaSimulador;
import com.reparaciones.servidor.pedidos.TablaHoja;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlanVolcadoTest {

    static final String AHORA = "15/12/2026 10:30:00";
    static final String IMEI = "359000000000009";
    static final String IMEI2 = "359000000000017";
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String SKU = "i14esim128RojoA100";
    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 14, 10, 0);

    // A Order id, F Cliente, G SKU, L IMEI (11), M Rectifica… (12), R (17, sin cabecera)
    static final Map<String, Integer> COLUMNAS = Map.of("Order id", 0, "Fecha", 3, "Cliente", 5, "SKU", 6, "IMEI", 11,
            LecturaSimulador.COLUMNA_M, 12);

    /** Fila de 18 celdas (hasta la R); {@code l} puede ser texto o numero. */
    static TablaHoja.Fila fila(int n, String pedido, String sku, Object l, String m, String r) {
        Object[] v = new Object[18];
        v[0] = pedido;
        v[3] = "14/12/2026";
        v[5] = "Cliente Uno SL";
        v[6] = sku;
        v[11] = l;
        v[12] = m;
        v[17] = r;
        List<JsonNode> celdas = new ArrayList<>();
        for (Object o : v) celdas.add(JSON.valueToTree(o == null ? "" : o));
        return new TablaHoja.Fila(n, celdas);
    }

    /** Fila corta (Sheets corta las vacias del final): sin M ni R. */
    static TablaHoja.Fila filaCorta(int n, String pedido, String sku, Object l) {
        List<JsonNode> celdas = new ArrayList<>(fila(n, pedido, sku, l, null, null).celdas().subList(0, 12));
        return new TablaHoja.Fila(n, celdas);
    }

    static TablaHoja tabla(TablaHoja.Fila... filas) {
        return new TablaHoja(COLUMNAS, List.of(filas));
    }

    static EstadoLinea linea(int id, String pedido, int ordenSku, String lHoja, boolean okHoja, String lErp, Boolean okErp) {
        return new EstadoLinea(id, 1, pedido, SKU, ordenSku, lHoja, okHoja, lErp, okErp, null, T, 0, null, null, null);
    }

    private static PlanVolcado.Paso uno(EstadoLinea e, TablaHoja t) {
        List<PlanVolcado.Paso> p = PlanVolcado.de(List.of(e), t, AHORA);
        assertEquals(1, p.size());
        return p.get(0);
    }

    /** C1: un IMEI nunca se escribe en una fila si ya esta en otra del mismo pedido. */
    @Test void noEscribeUnImeiQueYaEstaEnOtraFilaDelMismoPedido() {
        TablaHoja t = tabla(fila(2, "6606", SKU, Long.parseLong(IMEI), "", ""), fila(3, "6606", SKU, "", "", ""));
        PlanVolcado.Paso p = uno(linea(8, "6606", 2, "", false, IMEI, null), t);
        assertEquals(PlanVolcado.Motivo.IMEI_EN_OTRA_FILA, p.motivo());
        assertTrue(p.celdas().isEmpty());
    }

    @Test void niSiEstaEnOtraFilaAbiertaDeOtroPedido() {
        TablaHoja t = tabla(fila(2, "6600", SKU, IMEI, "", ""), fila(3, "6606", SKU, "", "", ""));
        assertEquals(PlanVolcado.Motivo.IMEI_EN_OTRA_FILA, uno(linea(8, "6606", 1, "", false, IMEI, null), t).motivo());
    }

    /** Un movil devuelto se puede vender otra vez: la fila de un pedido ya facturado (con «Fecha factura») no frena. */
    @Test void unaFilaFacturadaDeOtroPedidoConElImeiNoFrena() {
        Map<String, Integer> columnas = new HashMap<>(COLUMNAS);
        columnas.put("Fecha factura", 4);
        TablaHoja.Fila vieja = fila(2, "6600", SKU, IMEI, "", "");
        List<JsonNode> celdas = new ArrayList<>(vieja.celdas());
        celdas.set(4, JSON.valueToTree("10/12/2026"));
        TablaHoja t = new TablaHoja(columnas, List.of(new TablaHoja.Fila(2, celdas), fila(3, "6606", SKU, "", "", "")));
        PlanVolcado.Paso p = uno(linea(8, "6606", 1, "", false, IMEI, null), t);
        assertEquals(PlanVolcado.Motivo.ESCRIBIR, p.motivo());
        assertEquals(List.of(new PlanVolcado.Celda(3, "L", IMEI, null)), p.celdas());
    }

    @Test void dosPendientesConElMismoImeiNoSeEscribenNinguna() {
        TablaHoja t = tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6606", SKU, "", "", ""));
        List<PlanVolcado.Paso> p = PlanVolcado.de(List.of(linea(7, "6606", 1, "", false, IMEI, null),
                linea(8, "6606", 2, "", false, IMEI, null)), t, AHORA);
        assertEquals(List.of(PlanVolcado.Motivo.IMEI_EN_OTRA_FILA, PlanVolcado.Motivo.IMEI_EN_OTRA_FILA),
                p.stream().map(PlanVolcado.Paso::motivo).toList());
    }

    @Test void escribeLaLDeLaFilaDeSuHuellaAunqueHayaFilasNuevasEnMedio() {
        TablaHoja t = tabla(fila(2, "6606", SKU, "", "", ""),
                fila(3, "6607", SKU, "", "", ""),         // otro pedido metido en medio
                fila(4, "6606", "i13128NegroB", "", "", ""), // mismo pedido, otro SKU
                fila(5, "6606", SKU.toUpperCase(), "", "", ""));

        PlanVolcado.Paso p = uno(linea(7, "6606", 2, "", false, IMEI, null), t);

        assertEquals(PlanVolcado.Motivo.ESCRIBIR, p.motivo());
        assertEquals(List.of(new PlanVolcado.Celda(5, "L", IMEI, null)), p.celdas());
    }

    @Test void elOkLlevaFondoYLaRSoloSiEstabaVacia() {
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, IMEI, false, null, true), tabla(fila(2, "6606", SKU, IMEI, "", "")));
        assertEquals(PlanVolcado.Motivo.ESCRIBIR, p.motivo());
        assertEquals(List.of(new PlanVolcado.Celda(2, "M", "OK", "#B6D7A8"), new PlanVolcado.Celda(2, "R", AHORA, null)), p.celdas());

        PlanVolcado.Paso conR = uno(linea(7, "6606", 1, IMEI, false, null, true),
                tabla(fila(2, "6606", SKU, IMEI, "", "01/12/2026 09:00:00")));
        assertEquals(List.of(new PlanVolcado.Celda(2, "M", "OK", PlanVolcado.FONDO_OK)), conR.celdas());
    }

    @Test void laRSeEscribeSiLaFilaVieneCortadaAntesDeLaR() {
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, IMEI, false, null, true), tabla(filaCorta(2, "6606", SKU, IMEI)));
        assertEquals(List.of(new PlanVolcado.Celda(2, "M", "OK", "#B6D7A8"), new PlanVolcado.Celda(2, "R", AHORA, null)), p.celdas());
    }

    @Test void quitarElOkDejaLaMVaciaEnBlanco() {
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, IMEI, true, null, false), tabla(fila(2, "6606", SKU, IMEI, "OK", "01/12/2026 09:00:00")));
        assertEquals(PlanVolcado.Motivo.ESCRIBIR, p.motivo());
        assertEquals(List.of(new PlanVolcado.Celda(2, "M", "", "#FFFFFF")), p.celdas());
    }

    @Test void siLaLNoTieneLoUltimoVistoEsConflictoYNoSeEscribe() {
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, "", false, IMEI2, null), tabla(fila(2, "6606", SKU, IMEI, "", "")));
        assertEquals(PlanVolcado.Motivo.CONFLICTO, p.motivo());
        assertEquals("L", p.columnaConflicto());
        assertEquals(IMEI, p.valorHoja());
        assertTrue(p.celdas().isEmpty());
    }

    @Test void siLaMNoTieneLoUltimoVistoEsConflictoYNoSeEscribe() {
        // el ERP quiere la L, pero alguien quito el OK en la hoja: no se escribe nada en la fila
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, "", true, IMEI, null), tabla(fila(2, "6606", SKU, "", "", "")));
        assertEquals(PlanVolcado.Motivo.CONFLICTO, p.motivo());
        assertEquals("M", p.columnaConflicto());
        assertEquals("", p.valorHoja());
        assertTrue(p.celdas().isEmpty());
    }

    @Test void unCancelEnLaMNoEsConflicto() {
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, "", false, IMEI, null), tabla(fila(2, "6606", SKU, "", "cancelado", "")));
        assertEquals(PlanVolcado.Motivo.ESCRIBIR, p.motivo());
        assertEquals(List.of(new PlanVolcado.Celda(2, "L", IMEI, null)), p.celdas());
    }

    @Test void unCancelEnLaMNuncaSeTapaConElOk() {
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, IMEI, false, null, true), tabla(fila(2, "6606", SKU, IMEI, "Cancelado", "")));
        assertEquals(PlanVolcado.Motivo.NADA, p.motivo());
        assertTrue(p.celdas().isEmpty());
    }

    @Test void sinSuFilaEsNoEncontrada() {
        TablaHoja t = tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6607", SKU, "", "", ""));
        assertEquals(PlanVolcado.Motivo.NO_ENCONTRADA, uno(linea(7, "6606", 2, "", false, IMEI, null), t).motivo());
        assertEquals(PlanVolcado.Motivo.NO_ENCONTRADA, uno(linea(8, "6699", 1, "", false, IMEI, null), t).motivo());
    }

    @Test void elPedidoCortadoPorLaVentanaNoSeToca() {
        // la ventana empieza en la 500: el 6606 puede tener filas por encima, su orden por SKU no es fiable
        TablaHoja t = tabla(fila(500, "6606", SKU, "", "", ""), fila(501, "6606", SKU, "", "", ""), fila(502, "6607", SKU, "", "", ""));
        assertEquals(PlanVolcado.Motivo.NO_ENCONTRADA, uno(linea(7, "6606", 1, "", false, IMEI, null), t).motivo());
        assertEquals(PlanVolcado.Motivo.NO_ENCONTRADA, uno(linea(7, "6606", 2, "", false, IMEI, null), t).motivo());
        assertEquals(PlanVolcado.Motivo.ESCRIBIR, uno(linea(8, "6607", 1, "", false, IMEI, null), t).motivo());

        // con la hoja entera (desde la 2) no hay cortados
        TablaHoja entera = tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6607", SKU, "", "", ""));
        assertEquals(PlanVolcado.Motivo.ESCRIBIR, uno(linea(7, "6606", 1, "", false, IMEI, null), entera).motivo());
    }

    @Test void dosPendientesConLaMismaHuellaSonAmbiguas() {
        TablaHoja t = tabla(fila(2, "6606", SKU, "", "", ""));
        List<PlanVolcado.Paso> p = PlanVolcado.de(List.of(linea(7, "6606", 1, "", false, IMEI, null),
                linea(8, " 6606 ", 1, "", false, IMEI2, null)), t, AHORA);
        assertEquals(List.of(PlanVolcado.Motivo.AMBIGUA, PlanVolcado.Motivo.AMBIGUA), p.stream().map(PlanVolcado.Paso::motivo).toList());
        assertTrue(p.stream().allMatch(x -> x.celdas().isEmpty()));
    }

    @Test void loQueYaEstaEnLaHojaEsNada() {
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, IMEI, true, IMEI, true), tabla(fila(2, "6606", SKU, IMEI, "ok", "")));
        assertEquals(PlanVolcado.Motivo.NADA, p.motivo());
        assertTrue(p.celdas().isEmpty());
    }

    @Test void unImeiNumericoEnLaHojaSeComparaComoTexto() {
        // logistica teclea el IMEI como numero: Sheets lo devuelve como numero y debe casar con el texto del ERP
        TablaHoja t = tabla(fila(2, "6606", SKU, 359000000000009L, "", ""));
        assertEquals(PlanVolcado.Motivo.NADA, uno(linea(7, "6606", 1, IMEI, false, IMEI, null), t).motivo());
        PlanVolcado.Paso conflicto = uno(linea(7, "6606", 1, "", false, IMEI2, null), t);
        assertEquals(PlanVolcado.Motivo.CONFLICTO, conflicto.motivo());
        assertEquals(IMEI, conflicto.valorHoja());
    }

    @Test void siLaHojaYaTieneLoQueQuiereElErpNoEsConflicto() {
        // una escritura anterior llego pero no se pudo confirmar: la siguiente pasada no debe verlo como conflicto
        PlanVolcado.Paso p = uno(linea(7, "6606", 1, "", false, IMEI, true), tabla(fila(2, "6606", SKU, IMEI, "OK", "15/12/2026 10:00:00")));
        assertEquals(PlanVolcado.Motivo.NADA, p.motivo());
    }

    // ---- Entrega 2: las filas del ERP se buscan por su marca ----

    private static PlanVolcado.Paso conMarca(EstadoLinea e, TablaHoja t, Map<Integer, Integer> filaDeIdFila) {
        List<PlanVolcado.Paso> p = PlanVolcado.de(List.of(e), t, AHORA, filaDeIdFila);
        assertEquals(1, p.size());
        return p.get(0);
    }

    @Test void conMarcaUsaLaFilaDeLaMarca() {
        // por huella (orden 1) seria la fila 2; la marca dice la 3
        TablaHoja t = tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6606", SKU, "", "", ""));
        PlanVolcado.Paso p = conMarca(linea(7, "6606", 1, "", false, IMEI, null), t, Map.of(7, 3));
        assertEquals(PlanVolcado.Motivo.ESCRIBIR, p.motivo());
        assertEquals(List.of(new PlanVolcado.Celda(3, "L", IMEI, null)), p.celdas());
    }

    @Test void conMarcaPeroOtroPedidoEnEsaFilaEsNoEncontrada() {
        TablaHoja t = tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6607", SKU, "", "", ""));
        assertEquals(PlanVolcado.Motivo.NO_ENCONTRADA, conMarca(linea(7, "6606", 1, "", false, IMEI, null), t, Map.of(7, 3)).motivo());
        // ni la huella la salva: la marca manda
        assertEquals(PlanVolcado.Motivo.NO_ENCONTRADA, conMarca(linea(7, "6606", 1, "", false, IMEI, null),
                tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6606", "i13128NegroB", "", "", "")), Map.of(7, 3)).motivo());
    }

    @Test void conMarcaFueraDeLaVentanaEsNoEncontrada() {
        TablaHoja t = tabla(fila(500, "6606", SKU, "", "", ""), fila(501, "6607", SKU, "", "", ""));
        assertEquals(PlanVolcado.Motivo.NO_ENCONTRADA, conMarca(linea(7, "6606", 1, "", false, IMEI, null), t, Map.of(7, 3)).motivo());
    }

    @Test void conMarcaNoImportaQueElPedidoEsteCortadoPorLaVentana() {
        // la ventana empieza en la 500 con el 6606: por huella no se tocaria, pero la marca dice la fila exacta
        TablaHoja t = tabla(fila(500, "6606", SKU, "", "", ""), fila(501, "6606", SKU, "", "", ""));
        PlanVolcado.Paso p = conMarca(linea(7, "6606", 2, "", false, IMEI, null), t, Map.of(7, 501));
        assertEquals(List.of(new PlanVolcado.Celda(501, "L", IMEI, null)), p.celdas());
    }

    @Test void dosLineasConLaMismaFilaDeMarcaSonAmbiguas() {
        TablaHoja t = tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6606", SKU, "", "", ""));
        List<PlanVolcado.Paso> p = PlanVolcado.de(List.of(linea(7, "6606", 1, "", false, IMEI, null),
                linea(8, "6606", 2, "", false, IMEI2, null)), t, AHORA, Map.of(7, 3, 8, 3));
        assertEquals(List.of(PlanVolcado.Motivo.AMBIGUA, PlanVolcado.Motivo.AMBIGUA), p.stream().map(PlanVolcado.Paso::motivo).toList());
    }

    @Test void conMarcaElImeiRepetidoTambienSeComprueba() {
        TablaHoja t = tabla(fila(2, "6606", SKU, IMEI, "", ""), fila(3, "6606", SKU, "", "", ""));
        assertEquals(PlanVolcado.Motivo.IMEI_EN_OTRA_FILA,
                conMarca(linea(8, "6606", 2, "", false, IMEI, null), t, Map.of(8, 3)).motivo());
    }

    @Test void conLasColumnasMovidasNoSeEscribeNada() {
        Map<String, Integer> movidas = new HashMap<>(COLUMNAS);
        movidas.put("IMEI", 10); // alguien metio o quito una columna: la L ya no es el IMEI
        TablaHoja t = new TablaHoja(movidas, List.of(fila(2, "6606", SKU, "", "", "")));
        assertFalse(PlanVolcado.columnasEnSuSitio(t));
        assertTrue(PlanVolcado.columnasEnSuSitio(tabla()));
        assertEquals(PlanVolcado.Motivo.NO_ENCONTRADA, uno(linea(7, "6606", 1, "", false, IMEI, null), t).motivo());
    }
}
