package com.reparaciones.servidor.pedidos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.ventas.AjustesVentas;
import com.reparaciones.servidor.ventas.EstadoLinea;
import com.reparaciones.servidor.ventas.PlanVolcado;
import com.reparaciones.servidor.ventas.SincroVentas;
import com.reparaciones.servidor.ventas.VentasDAO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** C1 (revision final de la fase 2): dos lineas del mismo pedido y SKU. Logistica pica el IMEI en la primera; la lectura (con el
 *  IMEI pendiente de volcar y ya volcado) debe emparejar cada fila del ERP con su linea de la hoja siempre igual: sin «IMEI repetido»
 *  en la otra, sin cambiar el ORDEN_SKU entre lecturas y sin conflictos. Lectura real ({@link LecturaSimulador} + {@link SincroVentas})
 *  sobre una base en memoria. */
class SimuladorFase2ParejasTest {

    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 14, 10, 0);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CLIENTE = "Cliente Uno SL";
    private static final String SKU = "i13-128-A";
    private static final String X = "359000000000011";
    private static final Map<String, Integer> COLUMNAS = Map.ofEntries(Map.entry("Order id", 0), Map.entry("Linea facturación", 1),
            Map.entry("Forma de pago", 2), Map.entry("Fecha", 3), Map.entry("Fecha factura", 4), Map.entry("Cliente", 5),
            Map.entry("SKU", 6), Map.entry("Cantidad", 7), Map.entry("Precio", 8), Map.entry("IVA", 9), Map.entry("IMEI", 11),
            Map.entry(LecturaSimulador.COLUMNA_M, 12), Map.entry("IMPORTE ADEUDADO", 13));

    /** La hoja: fila real → celdas (A..S). */
    private final Map<Integer, Object[]> hoja = new LinkedHashMap<>();
    /** Pedido_fila del Simulador. */
    private final Map<Integer, FilaPedido> filas = new LinkedHashMap<>();
    private final List<Integer> enRevision = new ArrayList<>();
    private final ClienteSheets sheets = mock(ClienteSheets.class);
    private final FilasDAO filasDao = mock(FilasDAO.class);
    private final VentasEnMemoria ventas = new VentasEnMemoria();

    /** Venta_linea en memoria: lo justo para la lectura y el volcado. */
    static final class VentasEnMemoria extends VentasDAO {
        final Map<Integer, EstadoLinea> lineas = new LinkedHashMap<>();
        /** Order id → cliente de cada cabecera guardada por la lectura. */
        final Map<String, String> cabeceras = new LinkedHashMap<>();
        /** Pedidos del ERP aun sin ninguna fila en la hoja y sus filas de movil por crear. */
        final java.util.Set<String> porEscribir = new java.util.LinkedHashSet<>();
        final java.util.Set<Integer> porCrear = new java.util.LinkedHashSet<>();

        VentasEnMemoria() { super(mock(JdbcTemplate.class)); }

        @Override public java.util.Set<String> pedidosErpPorEscribir() { return java.util.Set.copyOf(porEscribir); }
        @Override public java.util.Set<Integer> filasPorCrear() { return java.util.Set.copyOf(porCrear); }

        @Override public List<EstadoLinea> estadosDePedidos(Collection<String> orderIds) {
            return lineas.values().stream().filter(e -> orderIds.contains(e.orderId())).toList();
        }
        @Override public int guardarCabecera(Cabecera c, LocalDateTime ahora) {
            cabeceras.put(c.orderId(), c.cliente());
            return 4;
        }
        @Override public void guardarComplementos(int idVenta, List<Complemento> lista) {}
        @Override public void guardarLinea(int idVenta, LineaLeida l, String lHoja, boolean okHoja) {
            EstadoLinea e = lineas.get(l.idFila());
            if (e == null) lineas.put(l.idFila(), new EstadoLinea(l.idFila(), idVenta, "6605", l.sku(), l.ordenSku(), lHoja, okHoja,
                    null, null, null, null, 0, null, null, null));
            else lineas.put(l.idFila(), new EstadoLinea(e.idFila(), idVenta, e.orderId(), l.sku(), l.ordenSku(), e.lHoja(), e.okHoja(),
                    e.lErp(), e.okErp(), e.okEn(), e.pendienteDesde(), e.intentos(), e.conflictoEn(), e.conflictoHoja(), e.conflictoCol()));
        }
        @Override public void adoptar(int idFila, String lHoja, boolean okHoja) {
            EstadoLinea e = lineas.get(idFila);
            lineas.put(idFila, new EstadoLinea(e.idFila(), e.idVenta(), e.orderId(), e.sku(), e.ordenSku(), lHoja, okHoja, e.lErp(),
                    e.okErp(), e.okEn(), e.pendienteDesde(), e.intentos(), e.conflictoEn(), e.conflictoHoja(), e.conflictoCol()));
        }
        @Override public void conflicto(int idFila, String columna, String valorHoja, LocalDateTime ahora) {
            EstadoLinea e = lineas.get(idFila);
            if (e.conflictoEn() != null) return;
            lineas.put(idFila, new EstadoLinea(e.idFila(), e.idVenta(), e.orderId(), e.sku(), e.ordenSku(), e.lHoja(), e.okHoja(),
                    e.lErp(), e.okErp(), e.okEn(), e.pendienteDesde(), e.intentos(), ahora, valorHoja, columna));
        }
        @Override public void quererL(int idFila, String l, LocalDateTime ahora) {
            EstadoLinea e = lineas.get(idFila);
            lineas.put(idFila, new EstadoLinea(e.idFila(), e.idVenta(), e.orderId(), e.sku(), e.ordenSku(), e.lHoja(), e.okHoja(), l,
                    e.okErp(), e.okEn(), e.pendienteDesde() == null ? ahora : e.pendienteDesde(), e.intentos(), e.conflictoEn(),
                    e.conflictoHoja(), e.conflictoCol()));
        }
        /** El volcado hecho: L_HOJA = lo escrito y sin pendiente. */
        void volcada(int idFila, String l) {
            EstadoLinea e = lineas.get(idFila);
            lineas.put(idFila, new EstadoLinea(e.idFila(), e.idVenta(), e.orderId(), e.sku(), e.ordenSku(), l, e.okHoja(), e.lErp(),
                    e.okErp(), e.okEn(), null, 0, e.conflictoEn(), e.conflictoHoja(), e.conflictoCol()));
        }
    }

    private static FilaPedido fila(int id, int pos, String imei, LocalDateTime cerradaEn, String marca, String nota) {
        return new FilaPedido(id, AHORA.toLocalDate(), CLIENTE, SKU, imei, "6605", AHORA.toLocalDate(), SincroSimulador.ORIGEN,
                Canal.SIMULADOR, pos, cerradaEn, null, null, null, null, null, null, null, null, marca, nota, null, null, null, null,
                null, null, null, null, null, null, null, null);
    }

    private void fila(int n, String imei) {
        Object[] v = new Object[19];
        v[0] = "6605"; v[1] = "X"; v[2] = "Transferencia"; v[3] = "14/12/2026"; v[5] = CLIENTE; v[6] = SKU; v[7] = 1; v[8] = 280;
        v[11] = imei;
        hoja.put(n, v);
    }

    private TablaHoja tabla() {
        List<TablaHoja.Fila> l = new ArrayList<>();
        for (var e : hoja.entrySet()) {
            List<JsonNode> celdas = new ArrayList<>();
            for (Object o : e.getValue()) celdas.add(JSON.valueToTree(o == null ? "" : o));
            l.add(new TablaHoja.Fila(e.getKey(), celdas));
        }
        return new TablaHoja(COLUMNAS, l);
    }

    private void preparar() throws Exception {
        // Pedido 6605 con dos lineas del mismo SKU: filas 2 y 3 de la hoja (hoja entera), ID 1 y 2 en el ERP, ya seguidas.
        fila(2, "");
        fila(3, "");
        filas.put(1, fila(1, 1, null, null, null, null));
        filas.put(2, fila(2, 2, null, null, null, null));
        ventas.lineas.put(1, new EstadoLinea(1, 4, "6605", SKU, 1, "", false, null, null, null, null, 0, null, null, null));
        ventas.lineas.put(2, new EstadoLinea(2, 4, "6605", SKU, 2, "", false, null, null, null, null, 0, null, null, null));

        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenAnswer(i -> tabla());
        when(filasDao.deSimulador(any())).thenAnswer(i -> new ArrayList<>(filas.values()));
        when(filasDao.imeiEnOtraFilaSimulador(anyString(), anyInt(), any())).thenAnswer(i -> filas.values().stream()
                .anyMatch(f -> f.id() != (int) i.getArgument(1) && i.getArgument(0).equals(f.imei())));
        doAnswer(i -> {
            int id = i.getArgument(0);
            FilaPedido f = filas.get(id);
            String imei = i.getArgument(1);
            if (f.viva()) filas.put(id, fila(id, f.posicion(), imei != null ? imei : f.imei(), AHORA, f.marca(), f.marcaNota()));
            return null;
        }).when(filasDao).cerrarSimulador(anyInt(), any(), any());
        doAnswer(i -> {
            if ("EN_REVISION".equals(i.getArgument(1))) enRevision.add(i.getArgument(0));
            return null;
        }).when(filasDao).notaSimulador(anyInt(), any(), any(), any());
    }

    private void comprobarParejas(String cuando) {
        assertTrue(enRevision.isEmpty(), cuando + ": ninguna fila en «IMEI repetido»");
        assertEquals(1, ventas.lineas.get(1).ordenSku(), cuando + ": el ID 1 sigue siendo la primera linea del SKU");
        assertEquals(2, ventas.lineas.get(2).ordenSku(), cuando + ": el ID 2 sigue siendo la segunda");
        assertNull(ventas.lineas.get(1).conflictoEn(), cuando + ": sin conflicto en el ID 1");
        assertNull(ventas.lineas.get(2).conflictoEn(), cuando + ": sin conflicto en el ID 2");
        assertNull(filas.get(2).imei(), cuando + ": el ID 2 sigue sin IMEI");
        assertTrue(filas.get(2).viva(), cuando + ": el ID 2 sigue pendiente");
        verify(filasDao, never()).cerrarSimulador(eq(2), any(), any());
    }

    @Test void picarLaPrimeraDeDosLineasDelMismoSkuNoCambiaLasParejasEnNingunaLectura() throws Exception {
        preparar();
        SincroVentas sincro = new SincroVentas(new AjustesVentas(true, "Reventa Dos SL", "Marketplace B2B SL", "hoja-de-prueba",
                "Registro actividad"), ventas, sheets);
        LecturaSimulador lectura = new LecturaSimulador(sheets, filasDao, true, "hoja-de-prueba", "Registro actividad", "", 14, 5000, sincro);

        // Logistica pica X en la primera linea (ID 1): la fila lo lleva y sigue viva; ventas lo apunta para la L.
        filas.put(1, fila(1, 1, X, null, null, null));
        sincro.imeiPuesto(1, X, 3, AHORA);

        // 1. Lectura con X aun pendiente de volcar (la hoja no lo tiene): el plan lo ve por antesDePlanificar.
        assertNull(lectura.pasada(AHORA));
        comprobarParejas("lectura con X pendiente");
        assertEquals(X, filas.get(1).imei());

        // 2. El volcador escribe X: en la fila de la hoja del ID 1 (la 2), nunca en la otra.
        List<PlanVolcado.Paso> pasos = PlanVolcado.de(List.of(ventas.lineas.get(1)), tabla(), "14/12/2026 10:00:00");
        assertEquals(1, pasos.size());
        assertEquals(PlanVolcado.Motivo.ESCRIBIR, pasos.get(0).motivo());
        assertEquals(List.of(new PlanVolcado.Celda(2, "L", X, null)), pasos.get(0).celdas());
        hoja.get(2)[11] = Long.parseLong(X);
        ventas.volcada(1, X);

        // 3. Varias lecturas con X ya en la hoja: siempre las mismas parejas; el ID 1 queda cerrado con X.
        for (int i = 1; i <= 3; i++) {
            assertNull(lectura.pasada(AHORA.plusMinutes(5L * i)));
            comprobarParejas("lectura " + i + " con X volcado");
            assertEquals(X, filas.get(1).imei());
            assertFalse(filas.get(1).viva());
        }
        // Nada pendiente que pudiera escribir X en la otra fila.
        assertNull(ventas.lineas.get(1).pendienteDesde());
        assertNull(ventas.lineas.get(2).lErp());
    }

    private static FilaPedido filaDe(int id, String pedido, String plataforma, String sku, int pos) {
        return new FilaPedido(id, AHORA.toLocalDate(), plataforma, sku, null, pedido, AHORA.toLocalDate(), SincroSimulador.ORIGEN,
                Canal.SIMULADOR, pos, null);
    }

    /** C-1 (revision final de la entrega 2): el ERP crea el pedido 6605 (su movil aun por crear en la hoja) y, antes de que el
     *  volcador lo escriba, un script escribe su propio 6605 con otro cliente y otro SKU. La lectura no mete nada del script bajo el
     *  pedido del ERP ni le cambia la cabecera; cuando el volcador renumera el del ERP (6605 → 6606), la fila del script entra sola
     *  como el pedido 6605 y la del ERP sigue en el 6606. */
    @Test void unPedidoDeScriptConElNumeroDeUnPedidoDelErpPorEscribirNoSeFundeConEl() throws Exception {
        String otroSku = "i15-256-B";
        filas.put(1, filaDe(1, "6605", CLIENTE, SKU, 1));
        ventas.porEscribir.add("6605");
        ventas.porCrear.add(1);
        Object[] v = new Object[19];
        v[0] = "6605"; v[1] = "X"; v[2] = "Transferencia"; v[3] = "14/12/2026"; v[5] = "Cliente Dos SL"; v[6] = otroSku; v[7] = 1;
        v[11] = "";
        hoja.put(2, v);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenAnswer(i -> tabla());
        when(filasDao.deSimulador(any())).thenAnswer(i -> new ArrayList<>(filas.values()));
        int[] siguiente = {100};
        doAnswer(i -> {
            for (FilaPedido f : i.<List<FilaPedido>>getArgument(0)) {
                int id = siguiente[0]++;
                filas.put(id, filaDe(id, f.pedido(), f.plataforma(), f.sku(), f.posicion()));
            }
            return null;
        }).when(filasDao).insertar(anyList());
        SincroVentas sincro = new SincroVentas(new AjustesVentas(true, "Reventa Dos SL", "Marketplace B2B SL", "hoja-de-prueba",
                "Registro actividad"), ventas, sheets);
        LecturaSimulador lectura = new LecturaSimulador(sheets, filasDao, true, "hoja-de-prueba", "Registro actividad", "", 14, 5000, sincro);

        // 1. El lector pasa antes que el volcador: nada del script entra bajo el 6605 del ERP ni toca su cabecera; no en silencio:
        // la lectura avisa de que hay un pedido retenido (Important-1, 2.ª ronda).
        assertNotNull(lectura.pasada(AHORA));
        assertNotNull(lectura.pasada(AHORA.plusMinutes(1)));
        verify(filasDao, never()).insertar(anyList());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
        assertTrue(ventas.cabeceras.isEmpty(), ventas.cabeceras.toString());
        assertTrue(ventas.lineas.isEmpty(), ventas.lineas.toString());

        // 2. El volcador ve el 6605 ocupado por el script y renumera el del ERP: 6605 → 6606 (cabecera y su Pedido_fila).
        filas.put(1, filaDe(1, "6606", CLIENTE, SKU, 1));
        ventas.porEscribir.clear();
        ventas.porEscribir.add("6606");

        // 3. La lectura siguiente da de alta la fila del script como el pedido 6605, con su cliente; la del ERP sigue en el 6606.
        assertNull(lectura.pasada(AHORA.plusMinutes(2)));
        List<FilaPedido> delScript = filas.values().stream().filter(f -> f.id() >= 100).toList();
        assertEquals(1, delScript.size());
        assertEquals("6605", delScript.get(0).pedido());
        assertEquals(otroSku, delScript.get(0).sku());
        assertEquals("Cliente Dos SL", ventas.cabeceras.get("6605"));
        assertEquals("6606", filas.get(1).pedido());
        assertTrue(filas.get(1).viva());
    }
}
