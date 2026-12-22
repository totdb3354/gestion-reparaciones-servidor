package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.nsys.ImportadorNsys;
import com.reparaciones.servidor.nsys.NsysDAO;
import com.reparaciones.servidor.nsys.ProductoMaestro;
import com.reparaciones.servidor.pedidos.Canal;
import com.reparaciones.servidor.pedidos.FilaPedido;
import com.reparaciones.servidor.pedidos.FilasDAO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class AltaPedidosTest {

    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 21, 10, 30);
    private static final LocalDate HOY = AHORA.toLocalDate();
    private static final String CLIENTE = "Cliente Uno SL";
    private static final String MOVIL = "i15Pro256NegroA";
    private static final String MOVIL_2 = "i14128AzulB";
    private static final String PEDIDO = "7001";
    private static final int ID_VENTA = 9;

    private final VentasDAO dao = mock(VentasDAO.class);
    private final FilasDAO filasDao = mock(FilasDAO.class);
    private final NsysDAO nsysDao = mock(NsysDAO.class);
    private final SincroVentas sincro = mock(SincroVentas.class);
    private final PlatformTransactionManager tm = mock(PlatformTransactionManager.class);
    private final AjustesVentas ajustes = new AjustesVentas(true, " Excluido SA ", "", "hoja", "Registro actividad");
    private final AltaPedidos alta = new AltaPedidos(dao, filasDao, nsysDao, sincro, ajustes, tm,
            Clock.fixed(AHORA.atZone(ImportadorNsys.MADRID).toInstant(), ImportadorNsys.MADRID));

    /** Las Pedido_fila «de la base»: las que ya hay y las que inserta la prueba (con ids desde 500). */
    private final List<FilaPedido> pedidoFila = new ArrayList<>();
    private int siguienteId = 500;

    @BeforeEach void base() {
        when(sincro.ultimoMayorOrderId()).thenReturn(OptionalInt.of(6605));
        when(dao.mayorOrderIdNumerico()).thenReturn(OptionalInt.of(6603));
        when(dao.mayorPedidoSimuladorNumerico()).thenReturn(OptionalInt.empty());
        when(dao.idVentaDe(anyString())).thenReturn(Optional.empty());
        when(dao.crearPedidoErp(anyString(), anyString(), any(), any(), any())).thenReturn(40);
        when(nsysDao.productosPorSkuDeCanal(any())).thenReturn(List.of(producto(MOVIL), producto(MOVIL_2)));
        doAnswer(inv -> {
            for (FilaPedido f : (List<FilaPedido>) inv.getArgument(0)) pedidoFila.add(conId(f, siguienteId++));
            return null;
        }).when(filasDao).insertar(anyList());
        when(filasDao.deSimulador(anyCollection())).thenAnswer(inv -> new ArrayList<>(pedidoFila));
    }

    private static ProductoMaestro producto(String sku) {
        return new ProductoMaestro("clave-" + sku, "15", "15", "256GB", "Negro", "A", sku, null, null, false);
    }

    private static FilaPedido conId(FilaPedido f, int id) {
        return new FilaPedido(id, f.fecha(), f.plataforma(), f.sku(), f.imei(), f.pedido(), f.fechaCompra(), f.origen(), f.canal(),
                f.posicion(), f.cerradaEn());
    }

    private static FilaPedido filaSimulador(int id, String pedido, String sku, int posicion, LocalDateTime cerradaEn) {
        return new FilaPedido(id, HOY, CLIENTE, sku, null, pedido, HOY, "SIMULADOR", Canal.SIMULADOR, posicion, cerradaEn);
    }

    /** La Pedido_fila {@code id} del pedido con un IMEI picado (sintetico). */
    private void conImeiPicado(int id, String imei) {
        for (int i = 0; i < pedidoFila.size(); i++) {
            FilaPedido f = pedidoFila.get(i);
            if (f.id() == id) pedidoFila.set(i, new FilaPedido(id, f.fecha(), f.plataforma(), f.sku(), imei, f.pedido(), f.fechaCompra(),
                    f.origen(), f.canal(), f.posicion(), f.cerradaEn()));
        }
    }

    private static LineaPedidoVenta nueva(String sku, Integer cantidad) {
        return new LineaPedidoVenta(null, sku, cantidad);
    }

    private static void esError(int status, String mensaje, Executable e) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class, e);
        assertEquals(status, ex.getStatusCode().value());
        assertEquals(mensaje, ex.getReason());
    }

    private List<FilaPedido> insertadas() {
        ArgumentCaptor<List<FilaPedido>> c = ArgumentCaptor.forClass(List.class);
        verify(filasDao, atLeastOnce()).insertar(c.capture());
        List<FilaPedido> r = new ArrayList<>();
        c.getAllValues().forEach(r::addAll);
        return r;
    }

    // ---------------------------------------------------------------- crear

    @Test void crearUnMovilPorDosYUnaGlsHaceDosPedidoFilaYTresVentaFila() {
        AltaPedidos.Creado creado = alta.crear("  " + CLIENTE + " ", List.of(nueva(" " + MOVIL + " ", 2), nueva("GLS24", 1)), 3);

        assertEquals("6606", creado.orderId());
        // m-5: también su ID_VENTA (la vista de una repetición se lee por él: el número puede cambiar al renumerar)
        assertEquals(40, creado.idVenta());
        verify(dao).crearPedidoErp("6606", CLIENTE, HOY, 3, AHORA);
        List<FilaPedido> filas = insertadas();
        assertEquals(2, filas.size());
        for (int i = 0; i < 2; i++) {
            FilaPedido f = filas.get(i);
            assertEquals(i + 1, f.posicion());
            assertEquals("6606", f.pedido());
            assertEquals(MOVIL, f.sku());
            assertEquals(CLIENTE, f.plataforma());
            assertEquals("SIMULADOR", f.origen());
            assertEquals(Canal.SIMULADOR, f.canal());
            assertEquals(HOY, f.fecha());
            assertEquals(HOY, f.fechaCompra());
            assertNull(f.imei());
            assertNull(f.cerradaEn());
        }
        verify(filasDao).deSimulador(List.of("6606"));
        verify(dao).crearFila(40, 500, MOVIL, 1, 1, 3, AHORA);
        verify(dao).crearFila(40, 501, MOVIL, 1, 2, 3, AHORA);
        verify(dao).crearFila(40, null, "GLS24", 1, 3, 3, AHORA);
        verify(dao).guardarLinea(40, new VentasDAO.LineaLeida(500, MOVIL, 1, null, null), null, false);
        verify(dao).guardarLinea(40, new VentasDAO.LineaLeida(501, MOVIL, 2, null, null), null, false);
        verify(dao, times(3)).crearFila(anyInt(), any(), anyString(), anyInt(), anyInt(), any(), any());
        verify(tm).commit(any());
    }

    /** Revision: cada intento en una transaccion nueva (aunque quien llame tenga la suya), para que el reintento valga. */
    @Test void crearVaEnUnaTransaccionNuevaReadCommitted() {
        alta.crear(CLIENTE, List.of(nueva("GLS24", 1)), 3);
        ArgumentCaptor<TransactionDefinition> def = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(tm).getTransaction(def.capture());
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, def.getValue().getPropagationBehavior());
        assertEquals(TransactionDefinition.ISOLATION_READ_COMMITTED, def.getValue().getIsolationLevel());
    }

    @Test void crearUnComplementoPorTresEsUnaFilaConCantidadTres() {
        assertEquals("6606", alta.crear(CLIENTE, List.of(nueva("GLS24", 3)), 3).orderId());

        verify(dao).crearFila(40, null, "GLS24", 3, 1, 3, AHORA);
        verify(filasDao, never()).insertar(anyList());
        verify(dao, never()).guardarLinea(anyInt(), any(), any(), anyBoolean());
    }

    @Test void losMovilesVanPrimeroEnElOrdenDelFormularioYLosComplementosAlFinal() {
        alta.crear(CLIENTE, List.of(nueva("GLS24", 1), nueva(MOVIL_2, 1), nueva("12M10", 2), nueva(MOVIL, 1), nueva(MOVIL_2, 1)), 3);

        InOrder orden = inOrder(dao);
        orden.verify(dao).crearFila(40, 500, MOVIL_2, 1, 1, 3, AHORA);
        orden.verify(dao).crearFila(40, 501, MOVIL, 1, 2, 3, AHORA);
        orden.verify(dao).crearFila(40, 502, MOVIL_2, 1, 3, 3, AHORA);
        orden.verify(dao).crearFila(40, null, "GLS24", 1, 4, 3, AHORA);
        orden.verify(dao).crearFila(40, null, "12M10", 2, 5, 3, AHORA);
        // el orden por SKU, como la huella de la entrega 1: cada SKU cuenta desde 1
        verify(dao).guardarLinea(40, new VentasDAO.LineaLeida(500, MOVIL_2, 1, null, null), null, false);
        verify(dao).guardarLinea(40, new VentasDAO.LineaLeida(501, MOVIL, 1, null, null), null, false);
        verify(dao).guardarLinea(40, new VentasDAO.LineaLeida(502, MOVIL_2, 2, null, null), null, false);
        assertEquals(List.of(1, 2, 3), insertadas().stream().map(FilaPedido::posicion).toList());
    }

    @Test void elOrderIdEsElMayorDeLaHojaODeLaBaseMasUno() {
        assertEquals("6606", alta.crear(CLIENTE, List.of(nueva("GLS24", 1)), 3).orderId());

        when(sincro.ultimoMayorOrderId()).thenReturn(OptionalInt.of(6600));
        assertEquals("6604", alta.crear(CLIENTE, List.of(nueva("GLS24", 1)), 3).orderId());
    }

    @Test void elOrderIdTieneEnCuentaElMayorPedidoDelSimuladorEnPedidoFila() {
        when(dao.mayorPedidoSimuladorNumerico()).thenReturn(OptionalInt.of(6610));
        assertEquals("6611", alta.crear(CLIENTE, List.of(nueva("GLS24", 1)), 3).orderId());
    }

    @Test void elOrderIdSaltaLosNumerosYaTomados() {
        when(dao.idVentaDe("6606")).thenReturn(Optional.of(77));
        when(dao.pedidoSimuladorDeOtro("6607", 0)).thenReturn(true);
        assertEquals("6608", alta.crear(CLIENTE, List.of(nueva("GLS24", 1)), 3).orderId());
        verify(dao).crearPedidoErp("6608", CLIENTE, HOY, 3, AHORA);
    }

    @Test void sinLecturaDelSimuladorEs409YNoEscribeNada() {
        when(sincro.ultimoMayorOrderId()).thenReturn(OptionalInt.empty());
        esError(409, AltaPedidos.MSG_SIN_LECTURA, () -> alta.crear(CLIENTE, List.of(nueva("GLS24", 1)), 3));
        verify(dao, never()).crearPedidoErp(any(), any(), any(), any(), any());
    }

    @Test void unChoqueDeNumeroDeshaceElIntentoYPruebaConElSiguiente() {
        when(dao.crearPedidoErp(eq("6606"), anyString(), any(), any(), any())).thenThrow(new DuplicateKeyException("uk_venta_pedido_order"));
        when(dao.crearPedidoErp(eq("6607"), anyString(), any(), any(), any())).thenReturn(41);

        assertEquals("6607", alta.crear(CLIENTE, List.of(nueva(MOVIL, 1)), 3).orderId());
        verify(tm).rollback(any());
        verify(tm).commit(any());
        verify(dao).crearFila(41, 500, MOVIL, 1, 1, 3, AHORA);
    }

    @Test void unChoqueAlInsertarLasPedidoFilaTambienReintenta() {
        doThrow(new DuplicateKeyException("uq_fila_pedido")).doAnswer(inv -> {
            for (FilaPedido f : (List<FilaPedido>) inv.getArgument(0)) pedidoFila.add(conId(f, siguienteId++));
            return null;
        }).when(filasDao).insertar(anyList());

        assertEquals("6607", alta.crear(CLIENTE, List.of(nueva(MOVIL, 1)), 3).orderId());
        verify(dao).crearPedidoErp("6606", CLIENTE, HOY, 3, AHORA);
        verify(dao).crearPedidoErp("6607", CLIENTE, HOY, 3, AHORA);
        verify(tm).rollback(any());
        verify(dao).crearFila(40, 500, MOVIL, 1, 1, 3, AHORA);
    }

    @Test void tresChoquesSeguidosEs409() {
        when(dao.crearPedidoErp(anyString(), anyString(), any(), any(), any())).thenThrow(new DuplicateKeyException("uk"));
        esError(409, AltaPedidos.MSG_NUMERO_OCUPADO, () -> alta.crear(CLIENTE, List.of(nueva("GLS24", 1)), 3));
        verify(dao, times(AltaPedidos.INTENTOS_NUMERO)).crearPedidoErp(anyString(), anyString(), any(), any(), any());
        verify(tm, times(AltaPedidos.INTENTOS_NUMERO)).rollback(any());
        verify(tm, never()).commit(any());
    }

    @Test void unSkuQueElMaestroNoConoceSeRechaza() {
        esError(400, String.format(AltaPedidos.MSG_SKU_MAESTRO, "i13128RojoA"),
                () -> alta.crear(CLIENTE, List.of(nueva("i13128RojoA", 1)), 3));
        verify(dao, never()).crearPedidoErp(any(), any(), any(), any(), any());
    }

    @Test void unSkuQueNoEsMovilNiComplementoSeRechaza() {
        esError(400, String.format(AltaPedidos.MSG_SKU_DESCONOCIDO, "FUNDA1"), () -> alta.crear(CLIENTE, List.of(nueva("FUNDA1", 1)), 3));
        esError(400, AltaPedidos.MSG_SIN_SKU, () -> alta.crear(CLIENTE, List.of(nueva("  ", 1)), 3));
        verifyNoInteractions(tm);
    }

    @Test void unClienteExcluidoSeRechaza() {
        esError(400, AltaPedidos.MSG_CLIENTE_EXCLUIDO, () -> alta.crear("excluido sa", List.of(nueva("GLS24", 1)), 3));
        esError(400, AltaPedidos.MSG_CLIENTE, () -> alta.crear("   ", List.of(nueva("GLS24", 1)), 3));
        esError(400, AltaPedidos.MSG_CLIENTE, () -> alta.crear(null, List.of(nueva("GLS24", 1)), 3));
        verifyNoInteractions(tm);
    }

    @Test void cantidadFueraDeRangoSeRechaza() {
        for (Integer c : Arrays.asList(0, 51, -1, null))
            esError(400, AltaPedidos.MSG_CANTIDAD, () -> alta.crear(CLIENTE, List.of(nueva(MOVIL, c)), 3));
        assertEquals("6606", alta.crear(CLIENTE, List.of(nueva("GLS24", 50)), 3).orderId());
    }

    @Test void sinLineasSeRechaza() {
        esError(400, AltaPedidos.MSG_SIN_LINEAS, () -> alta.crear(CLIENTE, List.of(), 3));
        esError(400, AltaPedidos.MSG_SIN_LINEAS, () -> alta.crear(CLIENTE, null, 3));
        verifyNoInteractions(tm);
    }

    // ---------------------------------------------------------------- un pedido del ERP que ya existe

    /** Pedido 7001 (ID_VENTA 9): móvil EN_HOJA (21 → fila 101), móvil CREAR (22 → 102), GLS24 EN_HOJA (23) y un móvil ya quitado
     *  (24 → 103, BORRADA, Pedido_fila cerrada en la posición 3). */
    private void pedidoDelErp(String origen, LocalDate facturado, boolean cancelado, boolean okHoja101, Boolean okErp102) {
        when(dao.idVentaDe(PEDIDO)).thenReturn(Optional.of(ID_VENTA));
        VentasDAO.PedidoAbierto p = new VentasDAO.PedidoAbierto(ID_VENTA, PEDIDO, CLIENTE, HOY.minusDays(1), origen, null, null, null,
                facturado, null, null, null, cancelado);
        List<VentasDAO.LineaAbierta> lineas = List.of(
                linea(101, MOVIL, 1, okHoja101, null),
                linea(102, MOVIL, 2, false, okErp102),
                linea(103, MOVIL, 3, false, null));
        when(dao.pedido(PEDIDO)).thenReturn(new VentasDAO.Abiertos(List.of(p), Map.of(ID_VENTA, lineas), Map.of()));
        when(dao.filasDeVenta(ID_VENTA)).thenReturn(List.of(
                vfila(21, 101, MOVIL, 1, 1, VentaFila.EstadoFila.EN_HOJA),
                vfila(22, 102, MOVIL, 1, 2, VentaFila.EstadoFila.CREAR),
                vfila(23, null, "GLS24", 1, 3, VentaFila.EstadoFila.EN_HOJA),
                vfila(24, 103, MOVIL, 1, 4, VentaFila.EstadoFila.BORRADA)));
        pedidoFila.add(filaSimulador(101, PEDIDO, MOVIL, 1, null));
        pedidoFila.add(filaSimulador(102, PEDIDO, MOVIL, 2, null));
        pedidoFila.add(filaSimulador(103, PEDIDO, MOVIL, 3, AHORA.minusDays(1)));
        pedidoFila.add(filaSimulador(300, "7002", MOVIL, 9, null)); // otro pedido vivo: no cuenta para las posiciones
    }

    private void pedidoDelErp() {
        pedidoDelErp("ERP", null, false, false, null);
    }

    private static VentasDAO.LineaAbierta linea(int idFila, String sku, int ordenSku, boolean okHoja, Boolean okErp) {
        return new VentasDAO.LineaAbierta(new EstadoLinea(idFila, ID_VENTA, PEDIDO, sku, ordenSku, null, okHoja, null, okErp, null, null,
                0, null, null, null), null, null, null);
    }

    private static VentaFila vfila(int idVFila, Integer idFila, String sku, int cantidad, int orden, VentaFila.EstadoFila estado) {
        return new VentaFila(idVFila, ID_VENTA, PEDIDO, idFila, sku, cantidad, orden, estado, null, null, null, 0, null);
    }

    private static List<LineaPedidoVenta> lasQueHay() {
        return List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(22, MOVIL, 1), new LineaPedidoVenta(23, "GLS24", 1));
    }

    // ---------------------------------------------------------------- editar

    @Test void editarQuitaLaQueNoVieneAñadeLaNuevaYCambiaElComplemento() {
        pedidoDelErp();

        alta.editar(PEDIDO, List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(23, " GLS72 ", 2), nueva(MOVIL_2, 1)), 3);

        verify(dao).bloquearPedido(ID_VENTA);
        // la 22 (CREAR) queda para borrar (el volcador la da por borrada y entonces cierra su Pedido_fila)
        verify(dao).quererBorrar(22, AHORA);
        verify(dao, never()).borrarFila(anyInt());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
        // el complemento cambia
        verify(dao).quererCambiar(23, "GLS72", 2, AHORA);
        // el móvil nuevo: detrás de la mayor POSICION del pedido (aunque sea de una fila cerrada) y de la mayor ORDEN
        List<FilaPedido> filas = insertadas();
        assertEquals(1, filas.size());
        assertEquals(4, filas.get(0).posicion());
        assertEquals(PEDIDO, filas.get(0).pedido());
        assertEquals(CLIENTE, filas.get(0).plataforma());
        assertEquals(MOVIL_2, filas.get(0).sku());
        verify(dao).crearFila(ID_VENTA, 500, MOVIL_2, 1, 5, 3, AHORA);
        verify(dao).guardarLinea(ID_VENTA, new VentasDAO.LineaLeida(500, MOVIL_2, 1, null, null), null, false);
        // la 21 sigue igual
        verify(dao, never()).quererCambiar(eq(21), any(), anyInt(), any());
        verify(filasDao, never()).cerrarSimulador(eq(101), any(), any());
        verify(dao, never()).cancelar(anyInt(), any());
    }

    @Test void editarAñadeDetrasYNuncaRepiteElOrdenPorSku() {
        pedidoDelErp();

        alta.editar(PEDIDO, List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(22, MOVIL, 1),
                new LineaPedidoVenta(23, "GLS24", 1), nueva(MOVIL, 2), nueva("GLS72", 1)), 3);

        assertEquals(List.of(4, 5), insertadas().stream().map(FilaPedido::posicion).toList());
        verify(dao).crearFila(ID_VENTA, 500, MOVIL, 1, 5, 3, AHORA);
        verify(dao).crearFila(ID_VENTA, 501, MOVIL, 1, 6, 3, AHORA);
        verify(dao).crearFila(ID_VENTA, null, "GLS72", 1, 7, 3, AHORA);
        // el orden por SKU es el que contara la hoja: las dos que siguen (101 y 102; la 103 esta quitada) y despues las nuevas
        verify(dao).guardarLinea(ID_VENTA, new VentasDAO.LineaLeida(500, MOVIL, 3, null, null), null, false);
        verify(dao).guardarLinea(ID_VENTA, new VentasDAO.LineaLeida(501, MOVIL, 4, null, null), null, false);
        verify(dao, never()).borrarFila(anyInt());
        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(dao, never()).quererCambiar(anyInt(), any(), anyInt(), any());
    }

    /** Revision: 101 (orden 1) sigue, 102 (orden 2) se quita en la misma edicion, el movil nuevo es el segundo de su SKU en la
     *  hoja → orden 2 (las huellas de la lectura no cuentan las quitadas). */
    @Test void elOrdenPorSkuDeUnMovilNuevoNoCuentaLasQuitadas() {
        pedidoDelErp();
        alta.editar(PEDIDO, List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(23, "GLS24", 1), nueva(MOVIL, 1)), 3);
        verify(dao).quererBorrar(22, AHORA);
        verify(dao).guardarLinea(ID_VENTA, new VentasDAO.LineaLeida(500, MOVIL, 2, null, null), null, false);
    }

    @Test void unComplementoConOtrasMayusculasNoSeCambia() {
        pedidoDelErp();
        alta.editar(PEDIDO, List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(22, MOVIL, 1),
                new LineaPedidoVenta(23, " gls24 ", 1)), 3);
        verify(dao, never()).quererCambiar(anyInt(), any(), anyInt(), any());
    }

    @Test void editarConUnMovilNuevoQueElMaestroNoConoceEs400SinEscribir() {
        pedidoDelErp();
        esError(400, String.format(AltaPedidos.MSG_SKU_MAESTRO, "i13128RojoA"), () -> alta.editar(PEDIDO,
                List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(23, "GLS72", 1), nueva("i13128RojoA", 1)), 3));
        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(dao, never()).quererCambiar(anyInt(), any(), anyInt(), any());
        verify(dao, never()).crearFila(anyInt(), any(), any(), anyInt(), anyInt(), any(), any());
        verify(filasDao, never()).insertar(anyList());
    }

    /** Revision: se bloquea el ID_VENTA del numero pedido; si entre medias el numero paso a otro pedido (renumerado), 409. */
    @Test void siElNumeroCambiaDePedidoEntreMediasEs409() {
        pedidoDelErp();
        when(dao.idVentaDe(PEDIDO)).thenReturn(Optional.of(ID_VENTA + 1));
        esError(409, AltaPedidos.MSG_PEDIDO_CAMBIADO, () -> alta.editar(PEDIDO, lasQueHay(), 3));
        esError(409, AltaPedidos.MSG_PEDIDO_CAMBIADO, () -> alta.quitar(PEDIDO, 22, 3));
        esError(409, AltaPedidos.MSG_PEDIDO_CAMBIADO, () -> alta.cancelar(PEDIDO, 3));
        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(dao, never()).filasDeVenta(anyInt());
    }

    @Test void editarSinCambiosNoEscribeNada() {
        pedidoDelErp();
        alta.editar(PEDIDO, lasQueHay(), 3);
        verify(filasDao, never()).insertar(anyList());
        verify(dao, never()).crearFila(anyInt(), any(), any(), anyInt(), anyInt(), any(), any());
        verify(dao, never()).borrarFila(anyInt());
        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(dao, never()).quererCambiar(anyInt(), any(), anyInt(), any());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
    }

    @Test void editarUnPedidoQueNoEsDelErpEs409() {
        pedidoDelErp("HOJA", null, false, false, null);
        esError(409, AltaPedidos.MSG_NO_ERP, () -> alta.editar(PEDIDO, lasQueHay(), 3));
        esError(409, AltaPedidos.MSG_NO_ERP, () -> alta.quitar(PEDIDO, 22, 3));
        esError(409, AltaPedidos.MSG_NO_ERP, () -> alta.cancelar(PEDIDO, 3));
        verify(dao, never()).borrarFila(anyInt());
    }

    @Test void editarUnPedidoFacturadoEs409() {
        pedidoDelErp("ERP", HOY, false, false, null);
        esError(409, VentasSimuladorController.MSG_FACTURADO, () -> alta.editar(PEDIDO, lasQueHay(), 3));
        esError(409, VentasSimuladorController.MSG_FACTURADO, () -> alta.quitar(PEDIDO, 22, 3));
        esError(409, VentasSimuladorController.MSG_FACTURADO, () -> alta.cancelar(PEDIDO, 3));
        verify(dao, never()).borrarFila(anyInt());
    }

    @Test void editarUnPedidoCanceladoEs409YUnoQueNoExisteEs404() {
        pedidoDelErp("ERP", null, true, false, null);
        esError(409, AltaPedidos.MSG_CANCELADO, () -> alta.editar(PEDIDO, lasQueHay(), 3));
        esError(409, AltaPedidos.MSG_CANCELADO, () -> alta.cancelar(PEDIDO, 3));
        esError(404, AltaPedidos.MSG_NO_EXISTE, () -> alta.editar("7999", lasQueHay(), 3));
        esError(404, AltaPedidos.MSG_NO_EXISTE, () -> alta.quitar("7999", 22, 3));
    }

    @Test void editarSinLineasOConUnaQueYaNoEstaSeRechaza() {
        pedidoDelErp();
        esError(400, AltaPedidos.MSG_SIN_LINEAS, () -> alta.editar(PEDIDO, List.of(), 3));
        esError(409, AltaPedidos.MSG_LINEA_NO_ESTA, () -> alta.editar(PEDIDO, List.of(new LineaPedidoVenta(24, MOVIL, 1)), 3));
        esError(409, AltaPedidos.MSG_LINEA_NO_ESTA, () -> alta.editar(PEDIDO, List.of(new LineaPedidoVenta(99, "GLS24", 1)), 3));
        esError(400, AltaPedidos.MSG_LINEA_REPETIDA, () -> alta.editar(PEDIDO,
                List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(21, MOVIL, 1)), 3));
        verify(dao, never()).borrarFila(anyInt());
        verify(dao, never()).quererBorrar(anyInt(), any());
    }

    /** Minor-4 (2.ª ronda): una línea ya quitada (BORRAR, p. ej. un complemento atascado que la vista enseña con porBorrar) que la
     *  web devuelve en editar se ignora: ni 409 ni se vuelve a pedir ni se cambia. Una BORRADA o de otro pedido sigue siendo 409. */
    @Test void editarIgnoraLasLineasQueYaEstanPorBorrar() {
        pedidoDelErp();
        when(dao.filasDeVenta(ID_VENTA)).thenReturn(List.of(
                vfila(21, 101, MOVIL, 1, 1, VentaFila.EstadoFila.EN_HOJA),
                vfila(22, 102, MOVIL, 1, 2, VentaFila.EstadoFila.BORRAR),
                new VentaFila(23, ID_VENTA, PEDIDO, null, "GLS24", 1, 3, VentaFila.EstadoFila.BORRAR, "GLS24", 1, AHORA.minusHours(1),
                        0, AHORA.minusMinutes(5), "H", "3", null)));

        alta.editar(PEDIDO, List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(22, MOVIL, 1),
                new LineaPedidoVenta(23, "GLS72", 2)), 3);

        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(dao, never()).quererCambiar(anyInt(), any(), anyInt(), any());
        verify(filasDao, never()).insertar(anyList());
    }

    @Test void cambiarElSkuDeUnMovilEs400() {
        pedidoDelErp();
        esError(400, AltaPedidos.MSG_MOVIL_FIJO, () -> alta.editar(PEDIDO,
                List.of(new LineaPedidoVenta(21, MOVIL_2, 1), new LineaPedidoVenta(22, MOVIL, 1), new LineaPedidoVenta(23, "GLS24", 1)), 3));
        esError(400, AltaPedidos.MSG_MOVIL_FIJO, () -> alta.editar(PEDIDO,
                List.of(new LineaPedidoVenta(21, MOVIL, 2), new LineaPedidoVenta(22, MOVIL, 1), new LineaPedidoVenta(23, "GLS24", 1)), 3));
        esError(400, AltaPedidos.MSG_COMPLEMENTO_A_MOVIL, () -> alta.editar(PEDIDO,
                List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(22, MOVIL, 1), new LineaPedidoVenta(23, MOVIL, 1)), 3));
        verify(dao, never()).quererCambiar(anyInt(), any(), anyInt(), any());
        verify(dao, never()).borrarFila(anyInt());
    }

    @Test void editarQuitandoUnaLineaConOkEs409SinEscribirNada() {
        pedidoDelErp("ERP", null, false, true, null);
        esError(409, AltaPedidos.MSG_CON_OK, () -> alta.editar(PEDIDO,
                List.of(new LineaPedidoVenta(23, "GLS72", 1), nueva(MOVIL, 1)), 3));
        verify(dao, never()).borrarFila(anyInt());
        verify(dao, never()).quererCambiar(anyInt(), any(), anyInt(), any());
        verify(filasDao, never()).insertar(anyList());
    }

    // ---------------------------------------------------------------- quitar

    @Test void quitarUnaLineaConOkEs409() {
        pedidoDelErp("ERP", null, false, true, true);
        esError(409, AltaPedidos.MSG_CON_OK, () -> alta.quitar(PEDIDO, 21, 3)); // OK en la hoja
        esError(409, AltaPedidos.MSG_CON_OK, () -> alta.quitar(PEDIDO, 22, 3)); // OK pedido en el ERP
        verify(dao, never()).borrarFila(anyInt());
        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
    }

    /** Arreglo del aviso 1: tambien una por crear queda en BORRAR (el volcador la quita aunque la este escribiendo en ese momento) y
     *  la Pedido_fila del movil sigue viva hasta que el volcador la da por borrada. */
    @Test void quitarUnaPorCrearLaDejaEnBorrarSinCerrarSuPedidoFila() {
        pedidoDelErp();
        alta.quitar(PEDIDO, 22, 3);
        verify(dao).bloquearPedido(ID_VENTA);
        verify(dao).quererBorrar(22, AHORA);
        verify(dao, never()).borrarFila(anyInt());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(filasDao, never()).insertar(anyList());
    }

    @Test void quitarUnaEnHojaLaDejaEnBorrarSinCerrarSuPedidoFila() {
        pedidoDelErp();
        alta.quitar(PEDIDO, 21, 3);
        verify(dao).quererBorrar(21, AHORA);
        verify(dao, never()).borrarFila(anyInt());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(filasDao, never()).insertar(anyList());
    }

    @Test void quitarUnComplementoNoTocaPedidoFila() {
        pedidoDelErp();
        alta.quitar(PEDIDO, 23, 3);
        verify(dao).quererBorrar(23, AHORA);
        verifyNoInteractions(filasDao);
    }

    @Test void quitarUnaYaQuitadaNoHaceNadaYUnaDeOtroPedidoEs404() {
        pedidoDelErp();
        alta.quitar(PEDIDO, 24, 3);
        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(dao, never()).borrarFila(anyInt());
        esError(404, AltaPedidos.MSG_LINEA_NO_ESTA, () -> alta.quitar(PEDIDO, 99, 3));
    }

    /** I-3: una línea ya quitada cuyo borrado en la hoja quedó en conflicto o en error final se puede volver a quitar (con los mismos
     *  controles): se vuelve a pedir desde cero. Una ya quitada que sigue su curso no hace nada. */
    @Test void quitarOtraVezUnaPorBorrarEnConflictoOErrorFinalLaVuelveAPedir() {
        pedidoDelErp();
        when(dao.filasDeVenta(ID_VENTA)).thenReturn(List.of(
                new VentaFila(21, ID_VENTA, PEDIDO, 101, MOVIL, 1, 1, VentaFila.EstadoFila.BORRAR, MOVIL, 1, AHORA.minusHours(1), 0,
                        AHORA.minusMinutes(5), "G", "i15Pro256NegroA", null),
                new VentaFila(23, ID_VENTA, PEDIDO, null, "GLS24", 1, 3, VentaFila.EstadoFila.BORRAR, "GLS24", 1, AHORA.minusHours(1),
                        VentasDAO.MAX_INTENTOS, null, null, null, "Escrito pero no se confirma"),
                new VentaFila(25, ID_VENTA, PEDIDO, null, "GLS72", 1, 5, VentaFila.EstadoFila.BORRAR, "GLS72", 1, AHORA.minusHours(1),
                        1, null, null, null, "Escrito pero no se confirma")));

        alta.quitar(PEDIDO, 21, 3);
        alta.quitar(PEDIDO, 23, 3);
        alta.quitar(PEDIDO, 25, 3);

        verify(dao).quererBorrar(21, AHORA);
        verify(dao).quererBorrar(23, AHORA);
        verify(dao, never()).quererBorrar(eq(25), any());
    }

    /** Minor-6 (2.ª ronda): volver a quitar una línea atascada porque no se encuentra su marca (error final) la pide como «quitar sin
     *  marca»: el volcador la da por borrada si su marca sigue sin aparecer. Las demás atascadas se vuelven a pedir como siempre. */
    @Test void quitarOtraVezUnaAtascadaSinMarcaLaPideSinMarca() {
        pedidoDelErp();
        when(dao.filasDeVenta(ID_VENTA)).thenReturn(List.of(
                new VentaFila(21, ID_VENTA, PEDIDO, 101, MOVIL, 1, 1, VentaFila.EstadoFila.BORRAR, MOVIL, 1, AHORA.minusHours(1),
                        VentasDAO.MAX_INTENTOS, null, null, null, Volcador.MSG_MARCA_PERDIDA),
                new VentaFila(23, ID_VENTA, PEDIDO, null, "GLS24", 1, 3, VentaFila.EstadoFila.BORRAR, "GLS24", 1, AHORA.minusHours(1),
                        VentasDAO.MAX_INTENTOS, null, null, null, "Escrito pero no se confirma")));
        alta.quitar(PEDIDO, 21, 3);
        alta.quitar(PEDIDO, 23, 3);
        verify(dao).quererBorrarSinMarca(21, AHORA);
        verify(dao, never()).quererBorrar(eq(21), any());
        verify(dao).quererBorrar(23, AHORA);
        verify(dao, never()).quererBorrarSinMarca(eq(23), any());
    }

    /** I-3: al volver a quitar un móvil en conflicto se exigen los mismos controles (con el OK no se quita). */
    @Test void quitarOtraVezUnMovilEnConflictoConElOkEs409() {
        pedidoDelErp("ERP", null, false, true, null);
        when(dao.filasDeVenta(ID_VENTA)).thenReturn(List.of(
                new VentaFila(21, ID_VENTA, PEDIDO, 101, MOVIL, 1, 1, VentaFila.EstadoFila.BORRAR, MOVIL, 1, AHORA.minusHours(1), 0,
                        AHORA.minusMinutes(5), "M", "ok", null)));
        esError(409, AltaPedidos.MSG_CON_OK, () -> alta.quitar(PEDIDO, 21, 3));
        verify(dao, never()).quererBorrar(anyInt(), any());
    }

    // ---------------------------------------------------------------- cancelar

    @Test void cancelarQuitaLasSinOkYSiNoQuedaNingunaCancelaElPedido() {
        pedidoDelErp();
        assertEquals(0, alta.cancelar(PEDIDO, 3));
        verify(dao).quererBorrar(21, AHORA);
        verify(dao).quererBorrar(22, AHORA);
        verify(dao).quererBorrar(23, AHORA);
        verify(dao, never()).quererBorrar(eq(24), any());
        verify(dao, never()).borrarFila(anyInt());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(dao).cancelar(ID_VENTA, AHORA);
    }

    @Test void cancelarConUnaConOkNoCancelaElPedido() {
        pedidoDelErp("ERP", null, false, true, null);
        assertEquals(1, alta.cancelar(PEDIDO, 3));
        verify(dao, never()).quererBorrar(eq(21), any());
        verify(dao).quererBorrar(22, AHORA);
        verify(dao).quererBorrar(23, AHORA);
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
        verify(dao, never()).cancelar(anyInt(), any());
    }

    // ---------------------------------------------------------------- Important-2 (2.ª ronda): soltar el número de uno nunca escrito

    /** El pedido 7001 aún sin ninguna fila en la hoja (todas por crear, ninguna con SKU_HOJA). */
    private void pedidoSinEscribir(VentaFila... filas) {
        pedidoDelErp();
        when(dao.filasDeVenta(ID_VENTA)).thenReturn(List.of(filas));
    }

    /** Cancelado antes de escribirlo, su número queda libre en la misma transacción: si un script escribe el mismo número, la lectura
     *  lo da de alta como un pedido suyo (con su cliente) en vez de fundirlo con la cabecera cancelada del ERP. */
    @Test void cancelarUnPedidoNuncaEscritoSueltaSuNumero() {
        pedidoSinEscribir(vfila(22, 102, MOVIL, 1, 2, VentaFila.EstadoFila.CREAR), vfila(26, null, "GLS24", 1, 3, VentaFila.EstadoFila.CREAR));
        assertEquals(0, alta.cancelar(PEDIDO, 3));
        var orden = inOrder(dao);
        orden.verify(dao).quererBorrar(22, AHORA);
        orden.verify(dao).quererBorrar(26, AHORA);
        orden.verify(dao).cancelar(ID_VENTA, AHORA);
        orden.verify(dao).liberarNumero(ID_VENTA, PEDIDO);
    }

    @Test void cancelarUnPedidoYaEscritoNoSueltaSuNumero() {
        pedidoDelErp();
        assertEquals(0, alta.cancelar(PEDIDO, 3));
        verify(dao).cancelar(ID_VENTA, AHORA);
        verify(dao, never()).liberarNumero(anyInt(), any());
        // una por crear con el SKU de la hoja apuntado (se escribió y luego se quitó): también cuenta como escrito
        pedidoSinEscribir(new VentaFila(22, ID_VENTA, PEDIDO, 102, MOVIL, 1, 2, VentaFila.EstadoFila.CREAR, MOVIL, 1, null, 0, null));
        alta.cancelar(PEDIDO, 3);
        verify(dao, never()).liberarNumero(anyInt(), any());
    }

    /** Quitar la última línea de uno nunca escrito lo deja sin nada en la hoja ni en el ERP: se cancela y suelta su número (si no, el
     *  número seguiría siendo suyo sin retener ya al del script). Devuelve su ID_VENTA para leer la vista con el número nuevo. */
    @Test void quitarLaUltimaLineaDeUnPedidoNuncaEscritoLoCancelaYSueltaSuNumero() {
        pedidoSinEscribir(vfila(22, 102, MOVIL, 1, 2, VentaFila.EstadoFila.CREAR), vfila(24, 103, MOVIL, 1, 4, VentaFila.EstadoFila.BORRADA));
        assertEquals(ID_VENTA, alta.quitar(PEDIDO, 22, 3));
        verify(dao).quererBorrar(22, AHORA);
        verify(dao).cancelar(ID_VENTA, AHORA);
        verify(dao).liberarNumero(ID_VENTA, PEDIDO);
    }

    @Test void quitarUnaDeVariasOEnUnoYaEscritoNoCancelaNiSueltaElNumero() {
        pedidoSinEscribir(vfila(22, 102, MOVIL, 1, 2, VentaFila.EstadoFila.CREAR), vfila(26, null, "GLS24", 1, 3, VentaFila.EstadoFila.CREAR));
        assertEquals(ID_VENTA, alta.quitar(PEDIDO, 22, 3));
        pedidoDelErp();
        alta.quitar(PEDIDO, 21, 3);
        alta.quitar(PEDIDO, 22, 3);
        alta.quitar(PEDIDO, 23, 3);
        verify(dao, never()).cancelar(anyInt(), any());
        verify(dao, never()).liberarNumero(anyInt(), any());
    }

    /** Editar dejando sin ninguna línea viva uno nunca escrito (solo vuelven las ya quitadas) hace lo mismo que quitar la última. */
    @Test void editarQueDejaSinLineasUnPedidoNuncaEscritoLoCancelaYSueltaSuNumero() {
        pedidoSinEscribir(vfila(22, 102, MOVIL, 1, 2, VentaFila.EstadoFila.CREAR), vfila(25, null, "GLS24", 1, 3, VentaFila.EstadoFila.BORRAR));
        assertEquals(ID_VENTA, alta.editar(PEDIDO, List.of(new LineaPedidoVenta(25, "GLS24", 1)), 3));
        verify(dao).quererBorrar(22, AHORA);
        verify(dao).cancelar(ID_VENTA, AHORA);
        verify(dao).liberarNumero(ID_VENTA, PEDIDO);
    }

    // ---------------------------------------------------------------- IMEI picado (se trata como el OK)

    @Test void quitarUnMovilConImeiPicadoEs409SinEscribirNada() {
        pedidoDelErp();
        conImeiPicado(102, "359000000000001");
        esError(409, AltaPedidos.MSG_CON_IMEI, () -> alta.quitar(PEDIDO, 22, 3));
        assertEquals("Quita antes el IMEI de la línea", AltaPedidos.MSG_CON_IMEI);
        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(dao, never()).borrarFila(anyInt());
        verify(filasDao, never()).cerrarSimulador(anyInt(), any(), any());
    }

    @Test void quitarUnMovilConImeiEnLaLineaDelErpOLaHojaEs409() {
        pedidoDelErp();
        when(dao.pedido(PEDIDO)).thenReturn(new VentasDAO.Abiertos(
                List.of(new VentasDAO.PedidoAbierto(ID_VENTA, PEDIDO, CLIENTE, HOY.minusDays(1), "ERP", null, null, null, null, null, null,
                        null, false)),
                Map.of(ID_VENTA, List.of(
                        new VentasDAO.LineaAbierta(new EstadoLinea(101, ID_VENTA, PEDIDO, MOVIL, 1, "359000000000002", false, null, null, null,
                                null, 0, null, null, null), null, null, null),
                        new VentasDAO.LineaAbierta(new EstadoLinea(102, ID_VENTA, PEDIDO, MOVIL, 2, null, false, "359000000000003", null, null,
                                null, 0, null, null, null), null, null, null))),
                Map.of()));
        esError(409, AltaPedidos.MSG_CON_IMEI, () -> alta.quitar(PEDIDO, 21, 3));
        esError(409, AltaPedidos.MSG_CON_IMEI, () -> alta.quitar(PEDIDO, 22, 3));
        verify(dao, never()).quererBorrar(anyInt(), any());
    }

    @Test void unaNotaEnLaLNoEsUnImeiYLaLineaSeQuita() {
        // La L lleva IMEI o una nota («Llega 29»): solo 15 cifras cuentan como IMEI (SincroSimulador.esImei)
        pedidoDelErp();
        when(dao.pedido(PEDIDO)).thenReturn(new VentasDAO.Abiertos(
                List.of(new VentasDAO.PedidoAbierto(ID_VENTA, PEDIDO, CLIENTE, HOY.minusDays(1), "ERP", null, null, null, null, null, null,
                        null, false)),
                Map.of(ID_VENTA, List.of(
                        new VentasDAO.LineaAbierta(new EstadoLinea(101, ID_VENTA, PEDIDO, MOVIL, 1, "Llega 29", false, null, null, null,
                                null, 0, null, null, null), null, null, null),
                        new VentasDAO.LineaAbierta(new EstadoLinea(102, ID_VENTA, PEDIDO, MOVIL, 2, null, false, "rev", null, null,
                                null, 0, null, null, null), null, null, null))),
                Map.of()));
        alta.quitar(PEDIDO, 21, 3);
        alta.quitar(PEDIDO, 22, 3);
        verify(dao, times(2)).quererBorrar(anyInt(), any());
    }

    @Test void editarQuitandoUnMovilConImeiPicadoEs409SinEscribirNada() {
        pedidoDelErp();
        conImeiPicado(102, "359000000000001");
        esError(409, AltaPedidos.MSG_CON_IMEI, () -> alta.editar(PEDIDO,
                List.of(new LineaPedidoVenta(21, MOVIL, 1), new LineaPedidoVenta(23, "GLS72", 1), nueva(MOVIL_2, 1)), 3));
        verify(dao, never()).quererBorrar(anyInt(), any());
        verify(dao, never()).quererCambiar(anyInt(), any(), anyInt(), any());
        verify(dao, never()).crearFila(anyInt(), any(), any(), anyInt(), anyInt(), any(), any());
        verify(filasDao, never()).insertar(anyList());
    }

    @Test void cancelarDejaLaLineaConImeiPicadoYNoCancelaElPedido() {
        pedidoDelErp();
        conImeiPicado(101, "359000000000001");
        assertEquals(1, alta.cancelar(PEDIDO, 3));
        verify(dao, never()).quererBorrar(eq(21), any());
        verify(dao).quererBorrar(22, AHORA);
        verify(dao).quererBorrar(23, AHORA);
        verify(dao, never()).cancelar(anyInt(), any());
    }
}
