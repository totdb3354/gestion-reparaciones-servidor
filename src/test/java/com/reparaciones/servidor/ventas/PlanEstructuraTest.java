package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.pedidos.TablaHoja;
import com.reparaciones.servidor.ventas.PlanEstructura.CabeceraAlta;
import com.reparaciones.servidor.ventas.PlanEstructura.Motivo;
import com.reparaciones.servidor.ventas.PlanEstructura.Paso;
import com.reparaciones.servidor.ventas.PlanEstructura.Plan;
import com.reparaciones.servidor.ventas.PlanEstructura.Renumeracion;
import com.reparaciones.servidor.ventas.VentaFila.EstadoFila;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PlanEstructuraTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 21, 10, 0);
    private static final LocalDate HOY = LocalDate.of(2026, 12, 21);
    private static final String MOVIL = "i15Pro256NegroA";
    private static final String MOVIL2 = "i14esim128RojoA100";
    private static final String GLS = "GLS24";

    // A Order id, B Linea facturación, C Forma de pago, D Fecha, F Cliente, G SKU, H Cantidad
    static final Map<String, Integer> COLUMNAS = Map.of("Order id", 0, "Linea facturación", 1, "Forma de pago", 2, "Fecha", 3,
            "Cliente", 5, "SKU", 6, "Cantidad", 7);

    /** Fila de 8 celdas (hasta la H); {@code orderId} y {@code cantidad} pueden ser texto o número. */
    static TablaHoja.Fila filaCompleta(int n, Object orderId, String b, String c, String cliente, String sku, Object cantidad) {
        Object[] v = new Object[8];
        v[0] = orderId;
        v[1] = b;
        v[2] = c;
        v[3] = "14/12/2026";
        v[5] = cliente;
        v[6] = sku;
        v[7] = cantidad;
        List<JsonNode> celdas = new ArrayList<>();
        for (Object o : v) celdas.add(JSON.valueToTree(o == null ? "" : o));
        return new TablaHoja.Fila(n, celdas);
    }

    /** Fila de otro pedido, de otro cliente. */
    static TablaHoja.Fila otra(int n, Object orderId) {
        return filaCompleta(n, orderId, "Fra otro", "Tarjeta", "Marketplace B2B SL", MOVIL2, 1);
    }

    /** Fila del pedido 6606 de «Cliente Uno SL». */
    static TablaHoja.Fila suya(int n, String sku, Object cantidad) {
        return filaCompleta(n, 6606, "Fra 6606", "Transferencia 6606", "Cliente Uno SL", sku, cantidad);
    }

    static TablaHoja.Fila vacia(int n) {
        List<JsonNode> celdas = new ArrayList<>();
        for (int i = 0; i < 8; i++) celdas.add(JSON.valueToTree(""));
        return new TablaHoja.Fila(n, celdas);
    }

    static TablaHoja tabla(TablaHoja.Fila... filas) {
        return new TablaHoja(COLUMNAS, List.of(filas));
    }

    static VentaFila vf(int id, int idVenta, String orderId, String sku, int cantidad, int orden, EstadoFila estado,
                        String skuHoja, Integer cantidadHoja, boolean pendiente) {
        return new VentaFila(id, idVenta, orderId, GLS.equals(sku) ? null : 900 + id, sku, cantidad, orden, estado, skuHoja,
                cantidadHoja, pendiente ? T : null, 0, null);
    }

    static VentaFila crear(int id, int idVenta, String orderId, String sku, int cantidad, int orden) {
        return vf(id, idVenta, orderId, sku, cantidad, orden, EstadoFila.CREAR, null, null, true);
    }

    static VentaFila enHoja(int id, String sku, int cantidad, int orden) {
        return vf(id, 7, "6606", sku, cantidad, orden, EstadoFila.EN_HOJA, sku, cantidad, false);
    }

    static Map<Integer, CabeceraAlta> cab(int idVenta, String orderId) {
        return Map.of(idVenta, new CabeceraAlta(orderId, "Cliente Uno SL", HOY));
    }

    private static Paso uno(Plan p) {
        assertEquals(1, p.pasos().size());
        return p.pasos().get(0);
    }

    private static Plan plan(List<VentaFila> pendientes, List<VentaFila> delPedido, Map<Integer, Integer> marcas, TablaHoja t) {
        return PlanEstructura.de(pendientes, delPedido, marcas, t, cab(7, "6606"));
    }

    // ── 1 ──
    @Test void crearConMarcaYaEsta() {
        VentaFila f = crear(10, 7, "6606", MOVIL, 1, 1);
        Plan p = plan(List.of(f), List.of(f), Map.of(10, 100), tabla(suya(100, MOVIL, 1)));
        Paso paso = uno(p);
        assertEquals(Motivo.YA_ESTA, paso.motivo());
        assertNull(paso.op());
        assertTrue(p.ops().isEmpty());
    }

    // ── 2 ──
    @Test void pedidoNuevoVaEnUnSoloInsertarDebajoDeLaUltimaFilaConDatosConByCDelCliente() {
        TablaHoja t = tabla(filaCompleta(100, 6600, "Fra vieja", "Pagaré", "Cliente Uno SL", MOVIL, 1), otra(101, 6601),
                filaCompleta(102, 6602, "Fra nueva", "Transferencia", "  cliente UNO sl ", MOVIL2, 1), otra(103, 6603), vacia(104));
        VentaFila b = crear(12, 7, "6606", GLS, 2, 2);
        VentaFila a = crear(11, 7, "6606", MOVIL, 1, 1);
        Plan p = plan(List.of(b, a), List.of(a, b), Map.of(), t);

        assertTrue(p.renumerar().isEmpty());
        assertEquals(2, p.pasos().size());
        assertTrue(p.pasos().stream().allMatch(s -> s.motivo() == Motivo.INSERTAR));
        assertEquals(1, p.ops().size());
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(104, ins.fila());
        assertEquals(List.of(new OpHoja.FilaNueva(11, "6606", "Fra nueva", "Transferencia", HOY, "Cliente Uno SL", MOVIL, 1),
                new OpHoja.FilaNueva(12, "6606", "Fra nueva", "Transferencia", HOY, "Cliente Uno SL", GLS, 2)), ins.filas());
    }

    @Test void pedidoNuevoDeUnClienteSinFilasVaConByCVacias() {
        VentaFila a = crear(11, 7, "6606", MOVIL, 1, 1);
        Plan p = plan(List.of(a), List.of(a), Map.of(), tabla(otra(100, 6600)));
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(101, ins.fila());
        assertEquals("", ins.filas().get(0).lineaFact());
        assertEquals("", ins.filas().get(0).formaPago());
    }

    @Test void conLaVentanaVaciaSeInsertaEnSuPrimeraFila() {
        VentaFila a = crear(11, 7, "6606", MOVIL, 1, 1);
        assertEquals(50, plan(List.of(a), List.of(a), Map.of(), tabla(vacia(50), vacia(51))).ops().get(0).fila());
        assertEquals(2, plan(List.of(a), List.of(a), Map.of(), tabla()).ops().get(0).fila());
    }

    // ── 3 ──
    @Test void pedidoNuevoConSuOrderIdYaEnLaHojaSeRenumeraAlSiguienteLibre() {
        TablaHoja t = tabla(otra(100, 6606), otra(101, "6610"), otra(102, "ABC-99"));
        VentaFila a = crear(11, 7, "6606", MOVIL, 1, 1);
        Plan p = plan(List.of(a), List.of(a), Map.of(), t);
        assertEquals(List.of(new Renumeracion(7, "6606", "6611")), p.renumerar());
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(103, ins.fila());
        assertEquals("6611", ins.filas().get(0).orderId());
    }

    @Test void laRenumeracionSaltaLosNumerosDeOtrosPedidosDelMismoPlan() {
        // 6606 y 6607 escritos a mano en la hoja; los pedidos 7 (6606) y 8 (6607) del ERP chocan los dos; 6608 es del pedido 9.
        TablaHoja t = tabla(otra(100, 6606), otra(101, 6607));
        VentaFila a = crear(11, 7, "6606", MOVIL, 1, 1);
        VentaFila b = crear(21, 8, "6607", MOVIL, 1, 1);
        VentaFila c = crear(31, 9, "6608", MOVIL, 1, 1);
        Map<Integer, CabeceraAlta> cabs = new HashMap<>(cab(7, "6606"));
        cabs.put(8, new CabeceraAlta("6607", "Cliente Uno SL", HOY));
        cabs.put(9, new CabeceraAlta("6608", "Cliente Uno SL", HOY));
        Plan p = PlanEstructura.de(List.of(a, b, c), List.of(a, b, c), Map.of(), t, cabs);
        assertEquals(List.of(new Renumeracion(7, "6606", "6609"), new Renumeracion(8, "6607", "6610")), p.renumerar());
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(List.of("6609", "6610", "6608"), ins.filas().stream().map(OpHoja.FilaNueva::orderId).toList());
    }

    @Test void dosPedidosNuevosVanEnUnSoloInsertarPorPedidoYOrden() {
        VentaFila a2 = crear(12, 7, "6606", GLS, 1, 2);
        VentaFila a1 = crear(11, 7, "6606", MOVIL, 1, 1);
        VentaFila b1 = crear(21, 8, "6607", MOVIL2, 1, 1);
        Map<Integer, CabeceraAlta> cabs = new HashMap<>(cab(7, "6606"));
        cabs.put(8, new CabeceraAlta("6607", "Marketplace B2B SL", HOY));
        Plan p = PlanEstructura.de(List.of(b1, a2, a1), List.of(a1, a2, b1), Map.of(), tabla(otra(100, 6600)), cabs);
        assertEquals(1, p.ops().size());
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(101, ins.fila());
        assertEquals(List.of(11, 12, 21), ins.filas().stream().map(OpHoja.FilaNueva::idVFila).toList());
        assertEquals("Marketplace B2B SL", ins.filas().get(2).cliente());
        assertEquals("Fra otro", ins.filas().get(2).lineaFact());
    }

    // ── 4 ──
    @Test void lineaAnadidaVaAntesDelPrimerComplementoDelPedido() {
        TablaHoja t = tabla(otra(99, 6600), suya(100, MOVIL, 1), suya(101, MOVIL2, 1), suya(102, GLS, 1), suya(103, "12M10", 1),
                otra(104, 6607));
        List<VentaFila> marcadas = List.of(enHoja(1, MOVIL, 1, 1), enHoja(2, MOVIL2, 1, 2), enHoja(3, GLS, 1, 3),
                enHoja(4, "12M10", 1, 4));
        VentaFila n2 = crear(6, 7, "6606", MOVIL2, 1, 6);
        VentaFila n1 = crear(5, 7, "6606", MOVIL, 1, 5);
        List<VentaFila> todas = new ArrayList<>(marcadas);
        todas.add(n1);
        todas.add(n2);
        Plan p = plan(List.of(n2, n1), todas, Map.of(1, 100, 2, 101, 3, 102, 4, 103), t);
        assertEquals(1, p.ops().size());
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(102, ins.fila());
        assertEquals(List.of(5, 6), ins.filas().stream().map(OpHoja.FilaNueva::idVFila).toList());
        assertEquals("6606", ins.filas().get(0).orderId());
        assertEquals("Fra 6606", ins.filas().get(0).lineaFact());
        assertTrue(p.renumerar().isEmpty());
    }

    @Test void lineaAnadidaSinComplementosVaDetrasDeLaUltimaFilaDelPedido() {
        TablaHoja t = tabla(suya(100, MOVIL, 1), suya(101, MOVIL2, 1), otra(102, 6607));
        VentaFila n = crear(5, 7, "6606", GLS, 1, 5);
        Plan p = plan(List.of(n), List.of(enHoja(1, MOVIL, 1, 1), enHoja(2, MOVIL2, 1, 2), n), Map.of(1, 100, 2, 101), t);
        assertEquals(new OpHoja.Insertar(102, List.of(new OpHoja.FilaNueva(5, "6606", "Fra 6606", "Transferencia 6606", HOY,
                "Cliente Uno SL", GLS, 1))), p.ops().get(0));
        assertEquals(Motivo.INSERTAR, uno(p).motivo());
    }

    @Test void lineaAnadidaYPedidoNuevoEnLaMismaFilaVanEnUnSoloInsertar() {
        TablaHoja t = tabla(otra(99, 6600), suya(100, MOVIL, 1));
        VentaFila n = crear(5, 7, "6606", GLS, 1, 5);
        VentaFila nuevo = crear(21, 8, "6607", MOVIL, 1, 1);
        Map<Integer, CabeceraAlta> cabs = new HashMap<>(cab(7, "6606"));
        cabs.put(8, new CabeceraAlta("6607", "Cliente Uno SL", HOY));
        Plan p = PlanEstructura.de(List.of(n, nuevo), List.of(enHoja(1, MOVIL, 1, 1), n, nuevo), Map.of(1, 100), t, cabs);
        assertEquals(1, p.ops().size());
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(101, ins.fila());
        assertEquals(List.of(5, 21), ins.filas().stream().map(OpHoja.FilaNueva::idVFila).toList());
    }

    @Test void enLaMismaFilaLoQueCambiaOBorraVaAntesQueElInsertar() {
        // El GLS de la 102 pasa a 3 y se añade un móvil antes de él: Cambiar(102) debe aplicarse antes que Insertar(102).
        TablaHoja t = tabla(suya(100, MOVIL, 1), suya(101, GLS, 1), suya(102, "12M10", 1), otra(103, 6607));
        VentaFila gls = vf(3, 7, "6606", GLS, 3, 2, EstadoFila.EN_HOJA, GLS, 1, true);
        VentaFila garantia = vf(4, 7, "6606", "12M10", 1, 3, EstadoFila.BORRAR, "12M10", 1, true);
        VentaFila n = crear(5, 7, "6606", MOVIL2, 1, 4);
        Plan p = plan(List.of(n, garantia, gls), List.of(enHoja(1, MOVIL, 1, 1), gls, garantia, n), Map.of(1, 100, 3, 101, 4, 102), t);
        List<OpHoja> ops = p.ops();
        assertEquals(List.of(new OpHoja.Borrar(102), new OpHoja.Cambiar(101, GLS, 3)), ops.subList(0, 2));
        assertEquals(101, ops.get(2).fila());
        assertInstanceOf(OpHoja.Insertar.class, ops.get(2));
    }

    @Test void lineaAnadidaAUnPedidoConFilasFueraDeLaVentanaEspera() {
        VentaFila n = crear(5, 7, "6606", GLS, 1, 5);
        Plan p = plan(List.of(n), List.of(enHoja(1, MOVIL, 1, 1), n), Map.of(1, 40), tabla(otra(100, 6600)));
        assertEquals(Motivo.ESPERAR, uno(p).motivo());
        assertTrue(p.ops().isEmpty());
    }

    // ── 5 ──
    @Test void borrarConMarcaYFilaSuyaBorra() {
        VentaFila f = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.BORRAR, GLS, 1, true);
        Plan p = plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(101, MOVIL, 1), suya(102, " gls24 ", 1)));
        Paso s = uno(p);
        assertEquals(Motivo.BORRAR, s.motivo());
        assertEquals(new OpHoja.Borrar(102), s.op());
        assertEquals(List.of(new OpHoja.Borrar(102)), p.ops());
    }

    // ── 6 ──
    @Test void borrarConElSkuOElPedidoCambiadosAManoEsConflicto() {
        VentaFila f = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.BORRAR, GLS, 1, true);
        Paso g = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, "GLS48", 1))));
        assertEquals(Motivo.CONFLICTO, g.motivo());
        assertNull(g.op());
        assertEquals("G", g.columna());
        assertEquals("GLS48", g.valorHoja());

        Paso a = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(otra(101, 6600), filaCompleta(102, "6699", "", "",
                "Cliente Uno SL", GLS, 1))));
        assertEquals(Motivo.CONFLICTO, a.motivo());
        assertEquals("A", a.columna());
        assertEquals("6699", a.valorHoja());
    }

    /** Important-2 (2.ª ronda): una fila quitada de un pedido cancelado sin escribir, con el número ya soltado (lápida): si el volcador
     *  llegó a escribirla (insertada sin confirmar), su fila marcada aún lleva el número de antes en la A y se borra; una fila sin marca
     *  con ese número y su SKU ya no es suya (la de un script con el número libre): se da por borrada. Otra A sigue siendo conflicto. */
    @Test void borrarUnaFilaDeUnPedidoConElNumeroSoltadoAceptaElNumeroDeAntes() {
        String lapida = VentasDAO.lapida("6606", 7);
        VentaFila f = vf(3, 7, lapida, GLS, 1, 3, EstadoFila.BORRAR, null, null, true);
        Plan p = plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(101, MOVIL, 1), suya(102, GLS, 1)));
        assertEquals(Motivo.BORRAR, uno(p).motivo());
        assertEquals(List.of(new OpHoja.Borrar(102)), p.ops());

        Plan sinMarca = plan(List.of(f), List.of(f), Map.of(), tabla(suya(102, GLS, 1)));
        assertEquals(Motivo.YA_NO_ESTA, uno(sinMarca).motivo());

        Paso a = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(otra(101, 6600), filaCompleta(102, "6699", "", "",
                "Cliente Uno SL", GLS, 1))));
        assertEquals(Motivo.CONFLICTO, a.motivo());
        assertEquals("A", a.columna());
    }

    // ── 7 ──
    @Test void borrarSinMarcaYaNoEsta() {
        VentaFila f = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.BORRAR, GLS, 1, true);
        Plan p = plan(List.of(f), List.of(f), Map.of(), tabla(suya(100, MOVIL, 1)));
        assertEquals(Motivo.YA_NO_ESTA, uno(p).motivo());
        assertTrue(p.ops().isEmpty());
    }

    /** Minor-6 (2.ª ronda): una quitada sin marca con una fila sin marca de su pedido y su SKU espera (NO_ENCONTRADA) hasta el error
     *  final; si una persona la vuelve a quitar (forzar), se da por borrada sin tocar esa fila. Con su marca, se borra como siempre. */
    @Test void borrarSinMarcaForzadoSeDaPorBorradaSinTocarLaFilaSinMarca() {
        VentaFila normal = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.BORRAR, GLS, 1, true);
        VentaFila forzada = new VentaFila(3, 7, "6606", null, GLS, 1, 3, EstadoFila.BORRAR, GLS, 1, T, 0, null, null, null, null, true);
        TablaHoja t = tabla(suya(102, GLS, 1));
        assertEquals(Motivo.NO_ENCONTRADA, uno(plan(List.of(normal), List.of(normal), Map.of(), t)).motivo());
        Plan p = plan(List.of(forzada), List.of(forzada), Map.of(), t);
        assertEquals(Motivo.YA_NO_ESTA, uno(p).motivo());
        assertTrue(p.ops().isEmpty());
        Plan conMarca = plan(List.of(forzada), List.of(forzada), Map.of(3, 102), t);
        assertEquals(List.of(new OpHoja.Borrar(102)), conMarca.ops());
    }

    // ── 8 ──
    @Test void enHojaConCambioPendienteYLaHojaComoLaVioElErpCambia() {
        VentaFila f = vf(3, 7, "6606", GLS, 3, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        Plan p = plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, "gls24", "1")));
        Paso s = uno(p);
        assertEquals(Motivo.CAMBIAR, s.motivo());
        assertEquals(new OpHoja.Cambiar(102, GLS, 3), s.op());
    }

    // ── 9 ──
    @Test void enHojaConCambioPendientePeroGoHCambiadosAManoEsConflicto() {
        VentaFila f = vf(3, 7, "6606", GLS, 3, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        Paso g = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, "GLS48", 1))));
        assertEquals(Motivo.CONFLICTO, g.motivo());
        assertEquals("G", g.columna());
        assertEquals("GLS48", g.valorHoja());
        assertNull(g.op());

        Paso h = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, GLS, 2))));
        assertEquals(Motivo.CONFLICTO, h.motivo());
        assertEquals("H", h.columna());
        assertEquals("2", h.valorHoja());
    }

    // ── 10 ──
    @Test void enHojaSinCambioPendienteYLaHojaDistintaSeAdopta() {
        VentaFila f = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        Paso s = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, " gls48 ", 2))));
        assertEquals(Motivo.ADOPTAR, s.motivo());
        assertNull(s.op());
        assertEquals("gls48", s.skuLeido());
        assertEquals(2, s.cantidadLeida());
    }

    @Test void unMovilConLaGCambiadaAManoNoSeAdoptaEsConflictoEnLaG() {
        // el SKU de un móvil solo cambia quitando y añadiendo (para que la reserva se mueva): adoptarlo descuadraría
        VentaFila f = vf(3, 7, "6606", MOVIL, 1, 3, EstadoFila.EN_HOJA, MOVIL, 1, false);
        Paso s = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, MOVIL2, 1))));
        assertEquals(Motivo.CONFLICTO, s.motivo());
        assertEquals("G", s.columna());
        assertEquals(MOVIL2, s.valorHoja());
        assertNull(s.op());
    }

    @Test void unMovilConLaHCambiadaAManoNoSeAdoptaEsConflictoEnLaH() {
        VentaFila f = vf(3, 7, "6606", MOVIL, 1, 3, EstadoFila.EN_HOJA, MOVIL, 1, false);
        Paso s = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, MOVIL, 2))));
        assertEquals(Motivo.CONFLICTO, s.motivo());
        assertEquals("H", s.columna());
        assertEquals("2", s.valorHoja());
    }

    @Test void enHojaSinCambioYLaHojaIgualYaEsta() {
        VentaFila f = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        Paso s = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, GLS, 1))));
        assertEquals(Motivo.YA_ESTA, s.motivo());
        assertNull(s.op());
    }

    @Test void unaCantidadIlegibleEnLaHojaNoSeAdoptaEsConflicto() {
        VentaFila f = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        Paso s = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, GLS, "dos"))));
        assertEquals(Motivo.CONFLICTO, s.motivo());
        assertEquals("H", s.columna());
        assertEquals("dos", s.valorHoja());
    }

    // ── 11 ──
    @Test void enHojaPendienteSinMarcaNoSeEncuentra() {
        VentaFila f = vf(3, 7, "6606", GLS, 3, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        Plan p = plan(List.of(f), List.of(f), Map.of(), tabla(suya(102, GLS, 1)));
        assertEquals(Motivo.NO_ENCONTRADA, uno(p).motivo());
        assertTrue(p.ops().isEmpty());
    }

    @Test void dosMarcasEnLaMismaFilaNoSeTocan() {
        VentaFila a = vf(3, 7, "6606", GLS, 3, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        VentaFila b = vf(4, 7, "6606", GLS, 1, 4, EstadoFila.BORRAR, GLS, 1, true);
        Plan p = plan(List.of(a, b), List.of(a, b), Map.of(3, 102, 4, 102), tabla(suya(102, GLS, 1)));
        assertTrue(p.pasos().stream().allMatch(s -> s.motivo() == Motivo.NO_ENCONTRADA));
        assertTrue(p.ops().isEmpty());
    }

    // ── 12 ──
    @Test void unaFilaMarcadaFueraDeLaVentanaEspera() {
        VentaFila f = vf(3, 7, "6606", GLS, 3, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        VentaFila b = vf(4, 7, "6606", GLS, 1, 4, EstadoFila.BORRAR, GLS, 1, true);
        TablaHoja t = tabla(otra(100, 6600), otra(101, 6601));
        Plan p = plan(List.of(f, b), List.of(f, b), Map.of(3, 40, 4, 150), t);
        assertEquals(List.of(Motivo.ESPERAR, Motivo.ESPERAR), p.pasos().stream().map(Paso::motivo).toList());
        assertTrue(p.ops().isEmpty());
    }

    // ── 13 ──
    @Test void malColocadasSoloLasQueNoTienenSuPedidoAlLado() {
        List<VentaFila> pedido = new ArrayList<>();
        Map<Integer, Integer> marcas = new HashMap<>();
        List<TablaHoja.Fila> filas = new ArrayList<>();
        filas.add(otra(99, 6600));
        for (int i = 0; i < 20; i++) {
            pedido.add(enHoja(100 + i, MOVIL, 1, i + 1));
            marcas.put(100 + i, 100 + i);
            filas.add(suya(100 + i, MOVIL, 1));
        }
        VentaFila nueva = crear(500, 7, "6606", GLS, 1, 30);
        pedido.add(nueva);
        // bien: 120, debajo de 100-119
        marcas.put(500, 120);
        List<TablaHoja.Fila> bien = new ArrayList<>(filas);
        bien.add(suya(120, GLS, 1));
        bien.add(otra(121, 6607));
        assertEquals(List.of(), PlanEstructura.malColocadas(List.of(nueva), pedido, marcas,
                new TablaHoja(COLUMNAS, bien)));

        // mal: el pedido está en 100-119 pero la fila nueva quedó en 130, entre otros dos pedidos
        marcas.put(500, 130);
        List<TablaHoja.Fila> mal = new ArrayList<>(filas);
        mal.add(otra(129, 6601));
        mal.add(suya(130, GLS, 1));
        mal.add(otra(131, 6602));
        assertEquals(List.of(500), PlanEstructura.malColocadas(List.of(nueva), pedido, marcas, new TablaHoja(COLUMNAS, mal)));
    }

    @Test void dosInsertadasJuntasLejosDeSuPedidoNoSeDanPorBuenas() {
        VentaFila vieja = enHoja(1, MOVIL, 1, 1);
        VentaFila n1 = crear(5, 7, "6606", GLS, 1, 5);
        VentaFila n2 = crear(6, 7, "6606", "12M10", 1, 6);
        TablaHoja t = tabla(suya(100, MOVIL, 1), otra(101, 6600), suya(102, GLS, 1), suya(103, "12M10", 1), otra(104, 6601));
        assertEquals(List.of(5, 6), PlanEstructura.malColocadas(List.of(n1, n2), List.of(vieja, n1, n2),
                Map.of(1, 100, 5, 102, 6, 103), t));
        // pegadas a la vieja: bien
        TablaHoja t2 = tabla(suya(100, MOVIL, 1), suya(101, GLS, 1), suya(102, "12M10", 1), otra(103, 6600));
        assertEquals(List.of(), PlanEstructura.malColocadas(List.of(n1, n2), List.of(vieja, n1, n2),
                Map.of(1, 100, 5, 101, 6, 102), t2));
    }

    @Test void unPedidoNuevoEnteroNuncaEstaMalColocado() {
        VentaFila a = crear(11, 7, "6606", MOVIL, 1, 1);
        VentaFila b = crear(12, 7, "6606", GLS, 1, 2);
        TablaHoja t = tabla(otra(100, 6600), suya(101, MOVIL, 1), suya(102, GLS, 1));
        assertEquals(List.of(), PlanEstructura.malColocadas(List.of(a, b), List.of(a, b), Map.of(11, 101, 12, 102), t));
        // un pedido de una sola fila, entre otros dos
        TablaHoja t1 = tabla(otra(100, 6600), suya(101, MOVIL, 1), otra(102, 6601));
        assertEquals(List.of(), PlanEstructura.malColocadas(List.of(a), List.of(a), Map.of(11, 101), t1));
    }

    // ── 14 ──
    @Test void choqueConUnaFilaSinMarcaRenumeraAlSiguienteLibre() {
        VentaFila a = enHoja(1, MOVIL, 1, 1);
        VentaFila b = enHoja(2, GLS, 1, 2);
        Map<Integer, Integer> marcas = Map.of(1, 200, 2, 201);
        TablaHoja t = tabla(otra(150, 6606), otra(151, 6605), suya(200, MOVIL, 1), suya(201, GLS, 1));
        assertEquals(List.of(new Renumeracion(7, "6606", "6607")), PlanEstructura.choques(List.of(a, b), marcas, t));

        TablaHoja t2 = tabla(otra(150, 6606), otra(151, "6607"), suya(200, MOVIL, 1), suya(201, GLS, 1));
        assertEquals(List.of(new Renumeracion(7, "6606", "6608")), PlanEstructura.choques(List.of(a, b), marcas, t2));
    }

    @Test void renumerarFilasSoloLasMarcadasQueSiguenConElNumeroAnterior() {
        VentaFila a = enHoja(1, MOVIL, 1, 1);
        VentaFila b = enHoja(2, GLS, 1, 2);
        VentaFila c = enHoja(3, "12M10", 1, 3);
        VentaFila otroPedido = vf(9, 8, "6600", MOVIL, 1, 1, EstadoFila.EN_HOJA, MOVIL, 1, false);
        TablaHoja t = tabla(otra(150, 6606), suya(200, MOVIL, 1), suya(201, GLS, 1),
                filaCompleta(202, "6699", "", "", "Cliente Uno SL", "12M10", 1), otra(203, 6600));
        assertEquals(List.of(new OpHoja.Renumerar(201, "6607"), new OpHoja.Renumerar(200, "6607")),
                PlanEstructura.renumerarFilas(new Renumeracion(7, "6606", "6607"), List.of(a, b, c, otroPedido),
                        Map.of(1, 200, 2, 201, 3, 202, 9, 203), t));
    }

    // ── Arreglos tras la revisión ──

    /** Pedido 6606 con filas ya escritas (EN_HOJA) en 100-101 cuyas marcas se han perdido: no es un pedido nuevo. */
    @Test void unPedidoConFilasEscritasPeroSinMarcasNoEsNuevoNiSeRenumera() {
        TablaHoja t = tabla(otra(99, 6600), suya(100, MOVIL, 1), suya(101, MOVIL2, 1), otra(102, 6610));
        VentaFila n = crear(5, 7, "6606", GLS, 1, 5);
        Plan p = plan(List.of(n), List.of(enHoja(1, MOVIL, 1, 1), enHoja(2, MOVIL2, 1, 2), n), Map.of(), t);
        assertEquals(Motivo.NO_ENCONTRADA, uno(p).motivo());
        assertTrue(p.renumerar().isEmpty());
        assertTrue(p.ops().isEmpty());
    }

    /** Una fila BORRADA ya no está en la hoja: un pedido con solo filas borradas y una por crear es un pedido nuevo. */
    @Test void unPedidoConSoloFilasBorradasYUnaPorCrearEsNuevo() {
        VentaFila borrada = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.BORRADA, GLS, 1, false);
        VentaFila n = crear(5, 7, "6606", MOVIL, 1, 5);
        Plan p = plan(List.of(n), List.of(borrada, n), Map.of(), tabla(otra(100, 6600), otra(101, 6601)));
        assertEquals(Motivo.INSERTAR, uno(p).motivo());
        assertTrue(p.renumerar().isEmpty());
        assertEquals(102, p.ops().get(0).fila());

        // y si su número sigue en filas sin marca, se renumera como cualquier pedido nuevo
        Plan p2 = plan(List.of(n), List.of(borrada, n), Map.of(), tabla(otra(100, 6606), otra(101, 6601)));
        assertEquals(List.of(new Renumeracion(7, "6606", "6607")), p2.renumerar());
        assertEquals("6607", ((OpHoja.Insertar) p2.ops().get(0)).filas().get(0).orderId());

        // malColocadas lo trata como nuevo; choques sí lo juzga (una BORRADA sin marca no es una marca perdida)
        TablaHoja t = tabla(otra(100, 6600), suya(101, MOVIL, 1), otra(102, 6601));
        assertEquals(List.of(), PlanEstructura.malColocadas(List.of(n), List.of(borrada, n), Map.of(5, 101), t));
        TablaHoja t2 = tabla(otra(100, 6606), suya(101, MOVIL, 1));
        assertEquals(List.of(new Renumeracion(7, "6606", "6607")),
                PlanEstructura.choques(List.of(borrada, n), Map.of(5, 101), t2));
    }

    @Test void choquesNoRenumeraUnPedidoConFilasEscritasSinMarca() {
        VentaFila perdida = enHoja(1, MOVIL, 1, 1);
        VentaFila nueva = crear(5, 7, "6606", GLS, 1, 5);
        TablaHoja t = tabla(suya(100, MOVIL, 1), suya(101, GLS, 1), otra(102, 6610));
        assertEquals(List.of(), PlanEstructura.choques(List.of(perdida, nueva), Map.of(5, 101), t));
    }

    @Test void malColocadasCompruebaUnPedidoConFilasEscritasAunqueHayaPerdidoSusMarcas() {
        VentaFila perdida = enHoja(1, MOVIL, 1, 1);
        VentaFila nueva = crear(5, 7, "6606", GLS, 1, 5);
        TablaHoja t = tabla(suya(100, MOVIL, 1), otra(101, 6600), suya(102, GLS, 1), otra(103, 6601));
        assertEquals(List.of(5), PlanEstructura.malColocadas(List.of(nueva), List.of(perdida, nueva), Map.of(5, 102), t));
    }

    @Test void siLaHojaYaTieneElCambioQueQuiereElErpYaEsta() {
        VentaFila cantidad = vf(3, 7, "6606", GLS, 3, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        Paso c = uno(plan(List.of(cantidad), List.of(cantidad), Map.of(3, 102), tabla(suya(102, GLS, 3))));
        assertEquals(Motivo.YA_ESTA, c.motivo());
        assertNull(c.op());

        VentaFila sku = vf(3, 7, "6606", "GLS48", 1, 3, EstadoFila.EN_HOJA, GLS, 1, true);
        Paso s = uno(plan(List.of(sku), List.of(sku), Map.of(3, 102), tabla(suya(102, " gls48", 1))));
        assertEquals(Motivo.YA_ESTA, s.motivo());
        assertNull(s.op());
    }

    @Test void unOrderIdNoNumericoQueChocaNoSeRenumera() {
        VentaFila a = crear(11, 7, "ERP-1", MOVIL, 1, 1);
        Plan p = PlanEstructura.de(List.of(a), List.of(a), Map.of(), tabla(otra(100, "ERP-1")), cab(7, "ERP-1"));
        assertTrue(p.renumerar().isEmpty());
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(101, ins.fila());
        assertEquals("ERP-1", ins.filas().get(0).orderId());

        VentaFila b = vf(1, 7, "ERP-1", MOVIL, 1, 1, EstadoFila.EN_HOJA, MOVIL, 1, false);
        TablaHoja t = tabla(otra(150, "ERP-1"), filaCompleta(200, "ERP-1", "", "", "Cliente Uno SL", MOVIL, 1));
        assertEquals(List.of(), PlanEstructura.choques(List.of(b), Map.of(1, 200), t));
    }

    @Test void borradaConMarcaEsperaYSinMarcaYaNoEsta() {
        VentaFila f = vf(3, 7, "6606", GLS, 1, 3, EstadoFila.BORRADA, GLS, 1, true);
        assertEquals(Motivo.ESPERAR, uno(plan(List.of(f), List.of(f), Map.of(3, 102), tabla(suya(102, GLS, 1)))).motivo());
        assertEquals(Motivo.YA_NO_ESTA, uno(plan(List.of(f), List.of(f), Map.of(), tabla(suya(102, GLS, 1)))).motivo());
    }

    @Test void lineaAnadidaSinByCEnSuPedidoTomaLasDelCliente() {
        TablaHoja t = tabla(filaCompleta(90, 6600, "Fra cliente", "Pago cliente", " cliente uno SL", MOVIL2, 1),
                filaCompleta(100, 6606, "", "", "Cliente Uno SL", MOVIL, 1), otra(101, 6607));
        VentaFila n = crear(5, 7, "6606", GLS, 1, 5);
        Plan p = plan(List.of(n), List.of(enHoja(1, MOVIL, 1, 1), n), Map.of(1, 100), t);
        OpHoja.Insertar ins = (OpHoja.Insertar) p.ops().get(0);
        assertEquals(101, ins.fila());
        assertEquals("Fra cliente", ins.filas().get(0).lineaFact());
        assertEquals("Pago cliente", ins.filas().get(0).formaPago());
    }

    @Test void lineaAnadidaEsperaSiNingunaFilaMarcadaConservaSuOrderId() {
        TablaHoja t = tabla(filaCompleta(100, "6699", "", "", "Cliente Uno SL", MOVIL, 1), otra(101, 6607));
        VentaFila n = crear(5, 7, "6606", GLS, 1, 5);
        Plan p = plan(List.of(n), List.of(enHoja(1, MOVIL, 1, 1), n), Map.of(1, 100), t);
        assertEquals(Motivo.ESPERAR, uno(p).motivo());
        assertTrue(p.ops().isEmpty());
    }

    @Test void sinFilasAjenasConSuNumeroNoHayChoque() {
        VentaFila a = enHoja(1, MOVIL, 1, 1);
        TablaHoja t = tabla(otra(150, 6605), suya(200, MOVIL, 1));
        assertEquals(List.of(), PlanEstructura.choques(List.of(a), Map.of(1, 200), t));
    }

    // ── Marcas duplicadas (fila copiada a mano): ambiguas, nunca «no está» ──

    private static Marcas ambigua(Map<Integer, Integer> filas, int id, Integer... filasDeLaCopia) {
        return new Marcas(filas, Map.of(id, List.of(filasDeLaCopia)));
    }

    @Test void borrarConLaMarcaDuplicadaNoSeEncuentraNuncaYaNoEsta() {
        VentaFila b = vf(1, 7, "6606", MOVIL, 1, 1, EstadoFila.BORRAR, MOVIL, 1, true);
        Plan p = PlanEstructura.de(List.of(b), List.of(b), ambigua(Map.of(), 1, 100, 101),
                tabla(suya(100, MOVIL, 1), suya(101, MOVIL, 1)), cab(7, "6606"));
        assertEquals(Motivo.NO_ENCONTRADA, uno(p).motivo());
        assertTrue(p.ops().isEmpty());
    }

    @Test void enHojaConLaMarcaDuplicadaNoSeEncuentra() {
        VentaFila f = vf(1, 7, "6606", MOVIL, 2, 1, EstadoFila.EN_HOJA, MOVIL, 1, true);
        Plan p = PlanEstructura.de(List.of(f), List.of(f), ambigua(Map.of(), 1, 100, 101),
                tabla(suya(100, MOVIL, 1), suya(101, MOVIL, 1)), cab(7, "6606"));
        assertEquals(Motivo.NO_ENCONTRADA, uno(p).motivo());
        assertTrue(p.ops().isEmpty());
    }

    @Test void borradaConLaMarcaDuplicadaEspera() {
        VentaFila f = vf(1, 7, "6606", MOVIL, 1, 1, EstadoFila.BORRADA, MOVIL, 1, true);
        Plan p = PlanEstructura.de(List.of(f), List.of(f), ambigua(Map.of(), 1, 100, 101),
                tabla(suya(100, MOVIL, 1), suya(101, MOVIL, 1)), cab(7, "6606"));
        assertEquals(Motivo.ESPERAR, uno(p).motivo());
    }

    /** La copia de una fila por crear no la convierte en «sin marca»: ni se vuelve a insertar ni sus copias pasan por filas
     *  ajenas que obliguen a renumerar el pedido. */
    @Test void crearConLaMarcaDuplicadaNoSeEncuentraNiSeInsertaNiSeRenumera() {
        VentaFila c1 = crear(10, 7, "6606", MOVIL, 1, 1);
        VentaFila c2 = crear(11, 7, "6606", GLS, 1, 2);
        Plan p = PlanEstructura.de(List.of(c1, c2), List.of(c1, c2), ambigua(Map.of(), 10, 100, 101),
                tabla(suya(100, MOVIL, 1), suya(101, MOVIL, 1)), cab(7, "6606"));
        assertEquals(List.of(Motivo.NO_ENCONTRADA, Motivo.NO_ENCONTRADA), p.pasos().stream().map(Paso::motivo).toList());
        assertTrue(p.ops().isEmpty());
        assertTrue(p.renumerar().isEmpty());
        assertTrue(p.nuevos().isEmpty());
    }

    @Test void choquesNoRenumeraUnPedidoConUnaMarcaDuplicada() {
        VentaFila a = enHoja(1, MOVIL, 1, 1);
        VentaFila b = enHoja(2, GLS, 1, 2);
        Marcas marcas = new Marcas(Map.of(1, 200), Map.of(2, List.of(201, 202)));
        TablaHoja t = tabla(suya(200, MOVIL, 1), suya(201, GLS, 1), suya(202, GLS, 1));
        assertEquals(List.of(), PlanEstructura.choques(List.of(a, b), marcas, t));
    }

    @Test void malColocadasCompruebaUnPedidoConUnaMarcaDuplicada() {
        VentaFila vieja = vf(1, 7, "6606", MOVIL, 1, 1, EstadoFila.CREAR, null, null, false);
        VentaFila n = crear(5, 7, "6606", GLS, 1, 5);
        TablaHoja t = tabla(suya(100, MOVIL, 1), suya(101, MOVIL, 1), otra(299, 6600), suya(300, GLS, 1), otra(301, 6601));
        Marcas marcas = new Marcas(Map.of(5, 300), Map.of(1, List.of(100, 101)));
        assertEquals(List.of(5), PlanEstructura.malColocadas(List.of(n), List.of(vieja, n), marcas, t));
    }

    @Test void nuevosSoloLosPedidosQueSeCreanEnteros() {
        VentaFila nuevo = crear(11, 7, "6606", MOVIL, 1, 1);
        VentaFila escrita = vf(20, 8, "6608", MOVIL, 1, 1, EstadoFila.EN_HOJA, MOVIL, 1, false);
        VentaFila anadida = crear(21, 8, "6608", MOVIL2, 1, 2);
        TablaHoja t = tabla(filaCompleta(100, 6608, "Fra 6608", "Transferencia", "Cliente Uno SL", MOVIL, 1));
        Map<Integer, CabeceraAlta> cabeceras = Map.of(7, new CabeceraAlta("6606", "Cliente Uno SL", HOY),
                8, new CabeceraAlta("6608", "Cliente Uno SL", HOY));
        Plan p = PlanEstructura.de(List.of(nuevo, anadida), List.of(nuevo, escrita, anadida), Map.of(20, 100), t, cabeceras);
        assertEquals(List.of(Motivo.INSERTAR, Motivo.INSERTAR), p.pasos().stream().map(Paso::motivo).toList());
        assertEquals(java.util.Set.of(7), p.nuevos());
    }

    /** Un pedido con todas sus filas aún por crear es nuevo aunque ya tenga filas marcadas (insertadas en una pasada que no
     *  llegó a confirmarlas): tiene que pasar por la comprobación de choques antes de darlas por buenas. */
    @Test void unPedidoConTodasLasFilasPorCrearEsNuevoAunqueYaTengaMarcas() {
        VentaFila c1 = crear(10, 7, "6606", MOVIL, 1, 1);
        VentaFila c2 = crear(11, 7, "6606", GLS, 1, 2);
        Plan p = PlanEstructura.de(List.of(c1, c2), List.of(c1, c2), Map.of(10, 100), tabla(suya(100, MOVIL, 1)), cab(7, "6606"));
        assertEquals(List.of(Motivo.YA_ESTA, Motivo.INSERTAR), p.pasos().stream().map(Paso::motivo).toList());
        assertEquals(java.util.Set.of(7), p.nuevos());
        // con una fila ya escrita (EN_HOJA) no lo es
        VentaFila escrita = enHoja(12, MOVIL2, 1, 3);
        Plan conEscrita = PlanEstructura.de(List.of(c1, c2), List.of(c1, c2, escrita), Map.of(10, 100, 12, 101),
                tabla(suya(100, MOVIL, 1), suya(101, MOVIL2, 1)), cab(7, "6606"));
        assertTrue(conEscrita.nuevos().isEmpty());
    }

    // ── revision final de la entrega 2 ──

    /** Las columnas de siempre más la L (IMEI) y la M. */
    static TablaHoja tablaLM(TablaHoja.Fila... filas) {
        Map<String, Integer> c = new HashMap<>(COLUMNAS);
        c.put("IMEI", 8);
        c.put(com.reparaciones.servidor.pedidos.LecturaSimulador.COLUMNA_M, 9);
        return new TablaHoja(c, List.of(filas));
    }

    static TablaHoja.Fila suyaLM(int n, String sku, String l, String m) {
        List<JsonNode> celdas = new ArrayList<>(suya(n, sku, 1).celdas());
        celdas.add(JSON.valueToTree(l));
        celdas.add(JSON.valueToTree(m));
        return new TablaHoja.Fila(n, celdas);
    }

    /** I-2: un móvil quitado en el ERP cuya fila tiene ya un IMEI en la L o el OK en la M (picado o enviado después de quitarlo)
     *  no se borra: conflicto en esa columna. Una nota en la L no es un IMEI. */
    @Test void borrarUnMovilConImeiEnLaLOElOkEnLaMEsConflicto() {
        VentaFila f = vf(3, 7, "6606", MOVIL, 1, 3, EstadoFila.BORRAR, MOVIL, 1, true);
        Paso l = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tablaLM(suyaLM(102, MOVIL, "359000000000031", ""))));
        assertEquals(Motivo.CONFLICTO, l.motivo());
        assertNull(l.op());
        assertEquals("L", l.columna());
        assertEquals("359000000000031", l.valorHoja());

        Paso m = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tablaLM(suyaLM(102, MOVIL, "", "ok"))));
        assertEquals(Motivo.CONFLICTO, m.motivo());
        assertEquals("M", m.columna());
        assertEquals("ok", m.valorHoja());

        Paso nota = uno(plan(List.of(f), List.of(f), Map.of(3, 102), tablaLM(suyaLM(102, MOVIL, "Llega 29", ""))));
        assertEquals(Motivo.BORRAR, nota.motivo());
        assertEquals(new OpHoja.Borrar(102), nota.op());
    }

    /** Important-3 (2.ª ronda): un móvil quitado con el IMEI o el OK puesto en el ERP después de quitarlo (lo dice quien llama,
     *  {@code bloqueadas}: ID_VFILA → «L» o «M») no se borra aunque la hoja aún no lo tenga: conflicto en esa columna, sin
     *  operación. Sin bloqueo se borra como siempre. */
    @Test void borrarUnMovilBloqueadoEnElErpEsConflictoSinOperacion() {
        VentaFila f = vf(3, 7, "6606", MOVIL, 1, 3, EstadoFila.BORRAR, MOVIL, 1, true);
        TablaHoja t = tablaLM(suyaLM(102, MOVIL, "", ""));
        Paso l = uno(PlanEstructura.de(List.of(f), List.of(f), Marcas.unicas(Map.of(3, 102)), t, cab(7, "6606"),
                PlanEstructura.NumeroTomado.NINGUNO, Map.of(3, "L")));
        assertEquals(Motivo.CONFLICTO, l.motivo());
        assertNull(l.op());
        assertEquals("L", l.columna());

        Paso m = uno(PlanEstructura.de(List.of(f), List.of(f), Marcas.unicas(Map.of(3, 102)), t, cab(7, "6606"),
                PlanEstructura.NumeroTomado.NINGUNO, Map.of(3, "M")));
        assertEquals(Motivo.CONFLICTO, m.motivo());
        assertEquals("M", m.columna());

        Paso libre = uno(PlanEstructura.de(List.of(f), List.of(f), Marcas.unicas(Map.of(3, 102)), t, cab(7, "6606"),
                PlanEstructura.NumeroTomado.NINGUNO, Map.of()));
        assertEquals(new OpHoja.Borrar(102), libre.op());
    }

    /** T7-1: una fila por borrar sin marca no se da por borrada si en la ventana queda una fila sin marca de su pedido y su SKU
     *  (la marca se pudo perder con la fila aún ahí): no se encuentra. Una fila marcada (de otra línea del ERP) o de otro pedido no
     *  cuenta. */
    @Test void borrarSinMarcaConUnaFilaSinMarcaDeSuPedidoYSkuNoSeEncuentra() {
        VentaFila f = vf(3, 7, "6606", MOVIL, 1, 3, EstadoFila.BORRAR, MOVIL, 1, true);
        assertEquals(Motivo.NO_ENCONTRADA, uno(plan(List.of(f), List.of(f), Map.of(), tabla(suya(100, " " + MOVIL.toLowerCase() + " ", 1))))
                .motivo());
        VentaFila otra = enHoja(4, MOVIL, 1, 4);
        assertEquals(Motivo.YA_NO_ESTA, uno(plan(List.of(f), List.of(f, otra), Map.of(4, 100), tabla(suya(100, MOVIL, 1)))).motivo());
        assertEquals(Motivo.YA_NO_ESTA, uno(plan(List.of(f), List.of(f), Map.of(),
                tabla(filaCompleta(100, 6699, "", "", "Cliente Uno SL", MOVIL, 1)))).motivo());
    }
}
