package com.reparaciones.servidor.pedidos;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.nsys.NsysDAO;
import com.reparaciones.servidor.ventas.AjustesVentas;
import com.reparaciones.servidor.ventas.AltaPedidos;
import com.reparaciones.servidor.ventas.EstadoLinea;
import com.reparaciones.servidor.ventas.PlanVolcado;
import com.reparaciones.servidor.ventas.SincroVentas;
import com.reparaciones.servidor.ventas.VentaFila;
import com.reparaciones.servidor.ventas.VentasDAO;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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

        /** Un pedido del ERP (ID_VENTA 9) para cancelarlo con {@link AltaPedidos} (Important-2): su número, su cliente, sus Venta_fila
         *  y si está cancelado; {@code renombrarFilas} cambia el PEDIDO de sus Pedido_fila (número de antes, número nuevo). */
        String erpNumero;
        String erpCliente;
        boolean erpCancelado;
        final Map<Integer, VentaFila> erpFilas = new LinkedHashMap<>();
        java.util.function.BiConsumer<String, String> renombrarFilas = (antes, despues) -> {};

        VentasEnMemoria() { super(mock(JdbcTemplate.class)); }

        private boolean esErp(String orderId) { return erpNumero != null && erpNumero.equals(orderId); }

        @Override public Optional<Integer> idVentaDe(String orderId) { return esErp(orderId) ? Optional.of(9) : Optional.empty(); }
        @Override public void bloquearPedido(int idVenta) {}
        @Override public Abiertos pedido(String orderId) {
            if (!esErp(orderId)) return new Abiertos(List.of(), Map.of(), Map.of());
            return new Abiertos(List.of(new PedidoAbierto(9, erpNumero, erpCliente, AHORA.toLocalDate(), "ERP", null, null, null, null,
                    null, null, null, erpCancelado)), Map.of(), Map.of());
        }
        @Override public List<VentaFila> filasDeVenta(int idVenta) { return idVenta == 9 ? List.copyOf(erpFilas.values()) : List.of(); }
        @Override public void quererBorrar(int idVFila, LocalDateTime ahora) {
            VentaFila f = erpFilas.get(idVFila);
            erpFilas.put(idVFila, new VentaFila(f.idVFila(), f.idVenta(), f.orderId(), f.idFila(), f.sku(), f.cantidad(), f.orden(),
                    VentaFila.EstadoFila.BORRAR, f.skuHoja(), f.cantidadHoja(), ahora, 0, null));
            porCrear.remove(f.idFila());
            if (erpFilas.values().stream().noneMatch(x -> x.estado() == VentaFila.EstadoFila.CREAR)) porEscribir.remove(erpNumero);
        }
        @Override public void cancelar(int idVenta, LocalDateTime ahora) { if (idVenta == 9) erpCancelado = true; }
        @Override public String liberarNumero(int idVenta, String orderId) {
            if (idVenta != 9 || !esErp(orderId)) return null;
            erpNumero = VentasDAO.lapida(orderId, idVenta);
            renombrarFilas.accept(orderId, erpNumero);
            return erpNumero;
        }

        @Override public Map<Integer, Integer> idFilaDeVFila(Collection<Integer> idsVFila) {
            Map<Integer, Integer> r = new LinkedHashMap<>();
            for (Integer v : idsVFila) {
                VentaFila f = erpFilas.get(v);
                if (f != null && f.idFila() != null) r.put(v, f.idFila());
            }
            return r;
        }
        @Override public java.util.Set<Integer> vfilasBorradas(Collection<Integer> idsVFila) {
            java.util.Set<Integer> r = new java.util.LinkedHashSet<>();
            for (Integer v : idsVFila) {
                VentaFila f = erpFilas.get(v);
                if (f != null && f.estado() == VentaFila.EstadoFila.BORRADA) r.add(v);
            }
            return r;
        }

        /** Las del pedido del ERP si está cancelado con lápida y aún no BORRADA. */
        @Override public java.util.Set<Integer> vfilasDeLapida(Collection<Integer> idsVFila) {
            java.util.Set<Integer> r = new java.util.LinkedHashSet<>();
            if (!erpCancelado || VentasDAO.numeroDeLapida(erpNumero) == null) return r;
            for (Integer v : idsVFila) {
                VentaFila f = erpFilas.get(v);
                if (f != null && f.estado() != VentaFila.EstadoFila.BORRADA) r.add(v);
            }
            return r;
        }

        @Override public java.util.Set<String> pedidosErpPorEscribir() { return java.util.Set.copyOf(porEscribir); }
        @Override public java.util.Set<Integer> filasPorCrear() { return java.util.Set.copyOf(porCrear); }

        @Override public List<EstadoLinea> estadosDePedidos(Collection<String> orderIds) {
            return lineas.values().stream().filter(e -> orderIds.contains(e.orderId())).toList();
        }
        @Override public int guardarCabecera(Cabecera c, LocalDateTime ahora) {
            // como el ON DUPLICATE KEY de la base: la cabecera de un pedido del ERP con ese número se queda con su cliente
            if (esErp(c.orderId())) {
                cabeceras.put(c.orderId(), erpCliente);
                return 9;
            }
            cabeceras.put(c.orderId(), c.cliente());
            return 4;
        }
        /** ID_VENTA → los complementos que guardó la lectura (la lista entera, como la base). */
        final Map<Integer, List<Complemento>> complementos = new LinkedHashMap<>();
        @Override public void guardarComplementos(int idVenta, List<Complemento> lista) { complementos.put(idVenta, List.copyOf(lista)); }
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

    /** Important-2 (2.ª ronda): el ERP crea el 6605 (su móvil aún por crear en la hoja), un script escribe su propio 6605 con otro
     *  cliente (retenido: no entra) y una persona cancela el del ERP antes de que el volcador lo escriba. El número queda libre en la
     *  misma transacción (lápida en el pedido y su Pedido_fila): la lectura siguiente da de alta el 6605 del script como un pedido suyo,
     *  con su cliente, en vez de meterlo bajo la cabecera cancelada del ERP (que se quedaría con el cliente del ERP y oculto). */
    @Test void unPedidoDelErpCanceladoSinEscribirSueltaSuNumeroYElDelScriptEntraComoUnPedidoSuyo() throws Exception {
        String otroSku = "i15-256-B";
        filas.put(1, filaDe(1, "6605", CLIENTE, SKU, 1));
        ventas.erpNumero = "6605";
        ventas.erpCliente = CLIENTE;
        ventas.erpFilas.put(31, new VentaFila(31, 9, "6605", 1, SKU, 1, 1, VentaFila.EstadoFila.CREAR, null, null, AHORA, 0, null));
        ventas.porEscribir.add("6605");
        ventas.porCrear.add(1);
        ventas.renombrarFilas = (antes, despues) -> filas.replaceAll((id, f) -> antes.equals(f.pedido())
                ? filaDe(id, despues, f.plataforma(), f.sku(), f.posicion()) : f);
        Object[] v = new Object[19];
        v[0] = "6605"; v[1] = "X"; v[2] = "Transferencia"; v[3] = "14/12/2026"; v[5] = "Cliente Dos SL"; v[6] = otroSku; v[7] = 1;
        v[11] = "";
        hoja.put(2, v);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenAnswer(i -> tabla());
        // como la base: solo las Pedido_fila de los números pedidos
        when(filasDao.deSimulador(any())).thenAnswer(i -> {
            Collection<String> pedidos = i.getArgument(0);
            return filas.values().stream().filter(f -> pedidos.contains(f.pedido())).collect(java.util.stream.Collectors.toList());
        });
        int[] siguiente = {100};
        doAnswer(i -> {
            for (FilaPedido f : i.<List<FilaPedido>>getArgument(0)) {
                int id = siguiente[0]++;
                filas.put(id, filaDe(id, f.pedido(), f.plataforma(), f.sku(), f.posicion()));
            }
            return null;
        }).when(filasDao).insertar(anyList());
        AjustesVentas ajustes = new AjustesVentas(true, "Reventa Dos SL", "Marketplace B2B SL", "hoja-de-prueba", "Registro actividad");
        SincroVentas sincro = new SincroVentas(ajustes, ventas, sheets);
        LecturaSimulador lectura = new LecturaSimulador(sheets, filasDao, true, "hoja-de-prueba", "Registro actividad", "", 14, 5000, sincro);

        // 1. Retenido mientras el del ERP está por escribir.
        assertNotNull(lectura.pasada(AHORA));
        verify(filasDao, never()).insertar(anyList());

        // 2. Una persona cancela el del ERP antes de que el volcador lo escriba (el servicio real).
        AltaPedidos alta = new AltaPedidos(ventas, filasDao, mock(NsysDAO.class), sincro, ajustes, mock(PlatformTransactionManager.class));
        assertEquals(0, alta.cancelar("6605", 3));
        assertTrue(ventas.erpCancelado);
        assertNotEquals("6605", ventas.erpNumero);
        assertEquals(ventas.erpNumero, filas.get(1).pedido(), "su Pedido_fila suelta también el número");

        // 3. La lectura siguiente da de alta el 6605 del script como un pedido suyo, con su cliente.
        assertNull(lectura.pasada(AHORA.plusMinutes(2)));
        List<FilaPedido> delScript = filas.values().stream().filter(f -> f.id() >= 100).toList();
        assertEquals(1, delScript.size());
        assertEquals("6605", delScript.get(0).pedido());
        assertEquals(otroSku, delScript.get(0).sku());
        assertEquals(1, delScript.get(0).posicion(), "un pedido nuevo, no una línea más del pedido del ERP");
        assertEquals("Cliente Dos SL", ventas.cabeceras.get("6605"));
        assertTrue(filas.get(1).viva(), "la del ERP la cierra el volcador al darla por borrada");
    }

    /** I-A: el pedido 6605 del ERP con dos móviles ya insertados en la hoja (filas 2 y 3, con su marca) pero sin confirmar (CREAR, sin
     *  SKU_HOJA: p. ej. la relectura dio un 5xx). Una persona lo cancela: lápida en el pedido y en su Pedido_fila, sus Venta_fila a
     *  BORRAR. Si el lector pasa antes que el volcador, las filas marcadas siguen en la hoja con la A = 6605. {@code conScript}: un
     *  script escribe además su propio 6605 en la fila 4. */
    private LecturaSimulador canceladoConFilasMarcadasEnLaHoja(boolean conScript, String otroSku) throws Exception {
        filas.put(1, filaDe(1, "6605", CLIENTE, SKU, 1));
        filas.put(2, filaDe(2, "6605", CLIENTE, SKU, 2));
        ventas.erpNumero = "6605";
        ventas.erpCliente = CLIENTE;
        ventas.erpFilas.put(31, new VentaFila(31, 9, "6605", 1, SKU, 1, 1, VentaFila.EstadoFila.CREAR, null, null, AHORA, 0, null));
        ventas.erpFilas.put(32, new VentaFila(32, 9, "6605", 2, SKU, 1, 2, VentaFila.EstadoFila.CREAR, null, null, AHORA, 0, null));
        ventas.porEscribir.add("6605");
        ventas.porCrear.add(1);
        ventas.porCrear.add(2);
        ventas.renombrarFilas = (antes, despues) -> filas.replaceAll((id, f) -> antes.equals(f.pedido())
                ? filaDe(id, despues, f.plataforma(), f.sku(), f.posicion()) : f);
        fila(2, "");
        fila(3, "");
        if (conScript) {
            Object[] v = new Object[19];
            v[0] = "6605"; v[1] = "X"; v[2] = "Transferencia"; v[3] = "14/12/2026"; v[5] = "Cliente Dos SL"; v[6] = otroSku; v[7] = 1;
            v[11] = "";
            hoja.put(4, v);
        }
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenAnswer(i -> tabla());
        when(filasDao.deSimulador(any())).thenAnswer(i -> {
            Collection<String> pedidos = i.getArgument(0);
            return filas.values().stream().filter(f -> pedidos.contains(f.pedido())).collect(java.util.stream.Collectors.toList());
        });
        when(filasDao.porIds(any())).thenAnswer(i -> {
            Collection<Integer> ids = i.getArgument(0);
            return filas.values().stream().filter(f -> ids.contains(f.id())).collect(java.util.stream.Collectors.toList());
        });
        int[] siguiente = {100};
        doAnswer(i -> {
            for (FilaPedido f : i.<List<FilaPedido>>getArgument(0)) {
                int id = siguiente[0]++;
                filas.put(id, filaDe(id, f.pedido(), f.plataforma(), f.sku(), f.posicion()));
            }
            return null;
        }).when(filasDao).insertar(anyList());
        // las marcas del ERP en la hoja: ID_VFILA 31 en la fila 2 y 32 en la 3
        com.reparaciones.servidor.ventas.HojaEscritura escritura = mock(com.reparaciones.servidor.ventas.HojaEscritura.class);
        com.reparaciones.servidor.ventas.HojaEstructura estructura = mock(com.reparaciones.servidor.ventas.HojaEstructura.class);
        when(escritura.idPestana(any(), any())).thenReturn(7);
        when(estructura.marcas(any(), anyInt())).thenReturn(new com.reparaciones.servidor.ventas.Marcas(Map.of(31, 2, 32, 3), Map.of()));
        AjustesVentas ajustes = new AjustesVentas(true, "Reventa Dos SL", "Marketplace B2B SL", "hoja-de-prueba", "Registro actividad");
        SincroVentas sincro = new SincroVentas(ajustes, ventas, sheets, new com.reparaciones.servidor.ventas.CerrojoSimulador(),
                escritura, estructura, filasDao);

        // Una persona cancela el pedido del ERP (el servicio real): nunca confirmado en la hoja → suelta su número.
        AltaPedidos alta = new AltaPedidos(ventas, filasDao, mock(NsysDAO.class), sincro, ajustes, mock(PlatformTransactionManager.class));
        assertEquals(0, alta.cancelar("6605", 3));
        assertNotEquals("6605", ventas.erpNumero);
        assertEquals(ventas.erpNumero, filas.get(1).pedido(), "sus Pedido_fila sueltan también el número");
        assertTrue(ventas.porEscribir.isEmpty());
        return new LecturaSimulador(sheets, filasDao, true, "hoja-de-prueba", "Registro actividad", "", 14, 5000, sincro);
    }

    /** I-A: las filas marcadas del pedido cancelado no crean ni se unen a un pedido nuevo: solo entra la línea del script, como la
     *  posición 1 de un 6605 suyo, con su cliente. */
    @Test void lasFilasMarcadasDeUnPedidoCanceladoConLapidaNoEntranEnElPedidoNuevoDelScript() throws Exception {
        String otroSku = "i15-256-B";
        LecturaSimulador lectura = canceladoConFilasMarcadasEnLaHoja(true, otroSku);

        assertNull(lectura.pasada(AHORA.plusMinutes(2)));
        List<FilaPedido> nuevas = filas.values().stream().filter(f -> f.id() >= 100).toList();
        assertEquals(1, nuevas.size(), "solo la línea del script: " + nuevas);
        assertEquals("6605", nuevas.get(0).pedido());
        assertEquals(otroSku, nuevas.get(0).sku());
        assertEquals(1, nuevas.get(0).posicion(), "la primera posición de un pedido suyo");
        assertEquals("Cliente Dos SL", ventas.cabeceras.get("6605"));
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
    }

    /** I-A: sin script, las filas marcadas del pedido cancelado solas no dan de alta ningún pedido (las borra el volcador). */
    @Test void lasFilasMarcadasDeUnPedidoCanceladoConLapidaSolasNoCreanUnPedido() throws Exception {
        LecturaSimulador lectura = canceladoConFilasMarcadasEnLaHoja(false, null);

        assertNull(lectura.pasada(AHORA.plusMinutes(2)));
        verify(filasDao, never()).insertar(anyList());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
        assertTrue(ventas.cabeceras.isEmpty(), ventas.cabeceras.toString());
        assertTrue(ventas.lineas.isEmpty(), ventas.lineas.toString());
    }

    /** Una fila de la hoja con un complemento. */
    private void complemento(int n, String cliente, String sku) {
        Object[] v = new Object[19];
        v[0] = "6605"; v[1] = "X"; v[2] = "Transferencia"; v[3] = "14/12/2026"; v[5] = cliente; v[6] = sku; v[7] = 1; v[8] = 7;
        v[11] = "";
        hoja.put(n, v);
    }

    /** Lápida (residuos de I-A): el 6605 del ERP con un móvil (fila 2, marca 31) y un complemento GLS24 (fila 3, marca 33) ya
     *  insertados en la hoja sin confirmar; una persona lo cancela (lápida, sus Venta_fila a BORRAR) y el lector pasa antes que el
     *  volcador. Un script escribe su propio 6605 (otro cliente) con un móvil del MISMO SKU (fila 4) y un complemento GLS72 (fila 5).
     *  {@code scriptYaDentro}: el 6605 del script ya está en Pedido_fila (ID 100, posición 1) y en Venta_linea. */
    private LecturaSimulador canceladoConMovilYComplementoMarcados(boolean scriptYaDentro) throws Exception {
        String otro = "Cliente Dos SL";
        filas.put(1, filaDe(1, "6605", CLIENTE, SKU, 1));
        ventas.erpNumero = "6605";
        ventas.erpCliente = CLIENTE;
        ventas.erpFilas.put(31, new VentaFila(31, 9, "6605", 1, SKU, 1, 1, VentaFila.EstadoFila.CREAR, null, null, AHORA, 0, null));
        ventas.erpFilas.put(33, new VentaFila(33, 9, "6605", null, "GLS24", 1, 2, VentaFila.EstadoFila.CREAR, null, null, AHORA, 0, null));
        ventas.porEscribir.add("6605");
        ventas.porCrear.add(1);
        ventas.renombrarFilas = (antes, despues) -> filas.replaceAll((id, f) -> antes.equals(f.pedido())
                ? filaDe(id, despues, f.plataforma(), f.sku(), f.posicion()) : f);
        fila(2, "");
        complemento(3, CLIENTE, "GLS24");
        Object[] v = new Object[19];
        v[0] = "6605"; v[1] = "X"; v[2] = "Transferencia"; v[3] = "14/12/2026"; v[5] = otro; v[6] = SKU; v[7] = 1; v[8] = 300;
        v[11] = "";
        hoja.put(4, v);
        complemento(5, otro, "GLS72");
        int[] siguiente = {scriptYaDentro ? 101 : 100};
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenAnswer(i -> tabla());
        when(filasDao.deSimulador(any())).thenAnswer(i -> {
            Collection<String> pedidos = i.getArgument(0);
            return filas.values().stream().filter(f -> pedidos.contains(f.pedido())).collect(java.util.stream.Collectors.toList());
        });
        when(filasDao.porIds(any())).thenAnswer(i -> {
            Collection<Integer> ids = i.getArgument(0);
            return filas.values().stream().filter(f -> ids.contains(f.id())).collect(java.util.stream.Collectors.toList());
        });
        doAnswer(i -> {
            for (FilaPedido f : i.<List<FilaPedido>>getArgument(0)) {
                int id = siguiente[0]++;
                filas.put(id, filaDe(id, f.pedido(), f.plataforma(), f.sku(), f.posicion()));
            }
            return null;
        }).when(filasDao).insertar(anyList());
        com.reparaciones.servidor.ventas.HojaEscritura escritura = mock(com.reparaciones.servidor.ventas.HojaEscritura.class);
        com.reparaciones.servidor.ventas.HojaEstructura estructura = mock(com.reparaciones.servidor.ventas.HojaEstructura.class);
        when(escritura.idPestana(any(), any())).thenReturn(7);
        when(estructura.marcas(any(), anyInt())).thenReturn(new com.reparaciones.servidor.ventas.Marcas(Map.of(31, 2, 33, 3), Map.of()));
        AjustesVentas ajustes = new AjustesVentas(true, "Reventa Dos SL", "Marketplace B2B SL", "hoja-de-prueba", "Registro actividad");
        SincroVentas sincro = new SincroVentas(ajustes, ventas, sheets, new com.reparaciones.servidor.ventas.CerrojoSimulador(),
                escritura, estructura, filasDao);
        AltaPedidos alta = new AltaPedidos(ventas, filasDao, mock(NsysDAO.class), sincro, ajustes, mock(PlatformTransactionManager.class));
        assertEquals(0, alta.cancelar("6605", 3));
        assertNotEquals("6605", ventas.erpNumero);
        assertEquals(VentaFila.EstadoFila.BORRAR, ventas.erpFilas.get(33).estado());
        if (scriptYaDentro) {
            // después de cancelar: la lápida solo renombra las Pedido_fila del pedido del ERP
            filas.put(100, filaDe(100, "6605", otro, SKU, 1));
            ventas.lineas.put(100, new EstadoLinea(100, 4, "6605", SKU, 1, "", false, null, null, null, null, 0, null, null, null));
        }
        return new LecturaSimulador(sheets, filasDao, true, "hoja-de-prueba", "Registro actividad", "", 14, 5000, sincro);
    }

    private List<String> complementosDelScript() {
        return ventas.complementos.getOrDefault(4, List.of()).stream().map(VentasDAO.Complemento::sku).toList();
    }

    /** Lápida (a): el 6605 del script ya existe (paso 3). Las filas marcadas del pedido cancelado no se emparejan con las suyas ni
     *  entran como posiciones sobrantes, y su complemento no pasa al del script: el script se queda con lo suyo. */
    @Test void lasFilasMarcadasDeUnPedidoConLapidaNoTocanElPedidoDelScriptQueYaExiste() throws Exception {
        LecturaSimulador lectura = canceladoConMovilYComplementoMarcados(true);

        for (int i = 1; i <= 2; i++) {
            assertNull(lectura.pasada(AHORA.plusMinutes(2L * i)));
            List<FilaPedido> del6605 = filas.values().stream().filter(f -> "6605".equals(f.pedido())).toList();
            assertEquals(List.of(100), del6605.stream().map(FilaPedido::id).toList(), "lectura " + i + ": solo su posición: " + del6605);
            assertTrue(filas.get(100).viva());
            verify(filasDao, never()).insertar(anyList());
            verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
            // el orden por SKU es la posición en la hoja tal como está (la fila 2 sigue ahí hasta que el volcador la borre), la misma
            // que cuenta el volcador para encontrar la fila por huella
            assertEquals(2, ventas.lineas.get(100).ordenSku(), "lectura " + i + ": la segunda de su SKU en la hoja");
            assertNull(ventas.lineas.get(100).conflictoEn());
            assertEquals("Cliente Dos SL", ventas.cabeceras.get("6605"));
            assertEquals(List.of("GLS72"), complementosDelScript(), "lectura " + i + ": solo su complemento");
        }
    }

    /** Lápida (b): el 6605 del script es nuevo (paso 2): entra solo su móvil, con su cliente en la cabecera y solo su complemento. */
    @Test void elComplementoMarcadoDeUnPedidoConLapidaNoPasaAlPedidoNuevoDelScript() throws Exception {
        LecturaSimulador lectura = canceladoConMovilYComplementoMarcados(false);

        assertNull(lectura.pasada(AHORA.plusMinutes(2)));
        List<FilaPedido> nuevas = filas.values().stream().filter(f -> f.id() >= 100).toList();
        assertEquals(1, nuevas.size(), "solo la línea del script: " + nuevas);
        assertEquals("6605", nuevas.get(0).pedido());
        assertEquals(1, nuevas.get(0).posicion());
        assertEquals(List.of("GLS72"), complementosDelScript());
        assertEquals("Cliente Dos SL", ventas.cabeceras.get("6605"));
        assertEquals(2, ventas.lineas.get(nuevas.get(0).id()).ordenSku(), "la posición en la hoja tal como está, como el volcador");
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
    }
}
