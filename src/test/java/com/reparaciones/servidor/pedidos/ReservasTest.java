package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.EstadoMovil;
import com.reparaciones.servidor.nsys.LoQueVale;
import com.reparaciones.servidor.nsys.MovilNsys;
import com.reparaciones.servidor.nsys.NsysDAO;
import com.reparaciones.servidor.nsys.ProductoMaestro;
import com.reparaciones.servidor.nsys.TallerNsys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** La pasada de reservas (spec reserva de IMEI §5) con el DAO y NSYS simulados. Datos inventados: todo es un iPhone 13 128GB Azul A
 *  de Distribuidores (SKU «i13128AzulA»). */
class ReservasTest {

    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 11, 24, 10, 0);
    private static final LocalDate HOY = AHORA.toLocalDate();
    private static final String SKU = "i13128AzulA";
    private static final String LISTOS = "CAJA LISTOS";
    private static final String REVISAR = "Pendiente revisar si hay error de inventario";
    private static final String MV_REVISAR = "MV Pendiente revisar si hay error de inventario";
    private static final String IMEI_1 = "350000000000001";
    private static final String IMEI_2 = "350000000000002";
    private static final String IMEI_3 = "350000000000003";

    private final FilasDAO dao = mock(FilasDAO.class);
    private final NsysDAO nsys = mock(NsysDAO.class);
    private final TallerNsys taller = mock(TallerNsys.class);
    private final Reservas reservas = new Reservas(dao, nsys, taller);

    @BeforeEach void maestroYTaller() {
        when(nsys.productosPorSkuDeCanal(any())).thenReturn(List.of(new ProductoMaestro("clave-azul-a", "13", "13", "128GB", "Azul",
                "A", SKU, null, "i13128Azul", false)));
        Function<MovilNsys, LoQueVale.Valor> vale = m -> new LoQueVale.Valor(m.color(), m.grade(), m.sku(), null, null, null, false);
        when(taller.valedorDeTodos()).thenReturn(vale);
        when(nsys.trabajosAbiertos()).thenReturn(Map.of());
        when(dao.reservar(anyInt(), anyString(), anyString(), any())).thenReturn(true);
    }

    private static FilaPedido fila(int id, String imei, String marca, LocalDateTime cerradaEn, LocalDateTime envioFecha, String reservado,
                                   LocalDateTime sinStockEn) {
        return new FilaPedido(id, HOY, "Distribuidor", SKU, imei, "W-" + id, HOY, "SHIPPYPRO", Canal.DISTRIBUIDORES, null, cerradaEn,
                envioFecha, null, null, null, null, null, null, null, marca, null, null, null, null, null, null, null, null, null, "ES",
                reservado, reservado == null ? null : AHORA.minusHours(1), sinStockEn);
    }

    private static FilaPedido esperando(int id) {
        return fila(id, null, null, null, null, null, null);
    }

    private static FilaPedido reservada(int id, String reservado) {
        return fila(id, null, null, null, null, reservado, null);
    }

    private static MovilNsys movil(String imei, String location, EstadoMovil estado) {
        return new MovilNsys(imei, "BT-1", "Apple iPhone 13 128GB", "A", "Available", location, "Proveedor", LocalDate.of(2026, 9, 1),
                null, SKU, "13", "13", "128GB", "Azul", "A", false, null, null, estado, null, null);
    }

    private static MovilNsys enStock(String imei) {
        return movil(imei, LISTOS, EstadoMovil.STOCK);
    }

    private void filas(FilaPedido... f) {
        when(dao.conReservaOEsperando()).thenReturn(List.of(f));
    }

    private void stock(MovilNsys... m) {
        when(nsys.enEmpresa()).thenReturn(List.of(m));
    }

    /** Lo que da {@code porImeis} para los reservados. */
    private void reservados(MovilNsys... m) {
        when(nsys.porImeis(any())).thenReturn(List.of(m));
    }

    // ---------------------------------------------------------------- 3. reservar

    @Test void reservaLaFilaQueEsperaConElTelefonoDelRepartoYSuPorque() {
        filas(esperando(1));
        stock(enStock(IMEI_1));
        Reservas.Resumen r = reservas.pasada(AHORA);
        verify(dao).reservar(1, IMEI_1, "Puesto 1 · Caja · Listos · A", AHORA);
        verify(dao, never()).apuntarSinStock(anyInt(), any());
        assertEquals(new Reservas.Resumen(1, 0, 0), r);
    }

    @Test void sinTelefonoApuntaSinStockSoloSiNoEstabaApuntado() {
        filas(esperando(1), fila(2, null, null, null, null, null, AHORA.minusDays(1)));
        stock();
        Reservas.Resumen r = reservas.pasada(AHORA);
        verify(dao).apuntarSinStock(1, AHORA);
        verify(dao, never()).apuntarSinStock(eq(2), any());
        verify(dao, never()).reservar(anyInt(), anyString(), anyString(), any());
        assertEquals(new Reservas.Resumen(0, 0, 2), r);
    }

    @Test void unaReservaQueElDaoNoHaceNoCuenta() {
        filas(esperando(1));
        stock(enStock(IMEI_1));
        when(dao.reservar(anyInt(), anyString(), anyString(), any())).thenReturn(false);
        assertEquals(new Reservas.Resumen(0, 0, 0), reservas.pasada(AHORA));
    }

    @Test void elMaestroSeCargaConLosSkuDeLasFilasQueEsperan() {
        filas(esperando(1));
        stock();
        reservas.pasada(AHORA);
        verify(nsys).productosPorSkuDeCanal(AceptaSku.conVariantes(java.util.Set.of(SKU)));
    }

    @Test void noReservanNiApuntanLasFilasSinCanalOConSkuQueElMaestroNoConoce() {
        FilaPedido sinCanal = new FilaPedido(1, HOY, "?", SKU, null, "W-1", HOY, "SHIPPYPRO", null, null, null);
        FilaPedido desconocido = new FilaPedido(2, HOY, "Distribuidor", "i99Rosa", null, "W-2", HOY, "SHIPPYPRO", Canal.DISTRIBUIDORES,
                null, null);
        filas(sinCanal, desconocido);
        stock(enStock(IMEI_1));
        assertEquals(new Reservas.Resumen(0, 0, 0), reservas.pasada(AHORA));
        verify(dao, never()).reservar(anyInt(), anyString(), anyString(), any());
        verify(dao, never()).apuntarSinStock(anyInt(), any());
    }

    private static FilaPedido delSimulador(int id, String marca) {
        return new FilaPedido(id, HOY, "Simulador", SKU, null, "S-" + id, HOY, SincroSimulador.ORIGEN, Canal.SIMULADOR, 1, null,
                null, null, null, null, null, null, null, null, marca, null, null, null, null, null, null, null, null, null, null,
                null, null, null);
    }

    @Test void unaFilaDelSimuladorSinImeiNiMarcaTambienReserva() {
        filas(esperando(1), delSimulador(2, null));
        stock(enStock(IMEI_1), enStock(IMEI_2));
        Reservas.Resumen r = reservas.pasada(AHORA);
        verify(dao).reservar(eq(1), anyString(), anyString(), eq(AHORA));
        verify(dao).reservar(eq(2), anyString(), anyString(), eq(AHORA));
        assertEquals(new Reservas.Resumen(2, 0, 0), r);
    }

    @Test void unaFilaDelSimuladorConMarcaNoReserva() {
        filas(delSimulador(2, "CANCELADO"));
        stock(enStock(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao, never()).reservar(anyInt(), anyString(), anyString(), any());
    }

    @Test void unaFilaConMarcaNoReserva() {
        filas(fila(1, null, "ESPERA_STOCK", null, null, null, null));
        stock(enStock(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao, never()).reservar(anyInt(), anyString(), anyString(), any());
        verify(dao, never()).apuntarSinStock(anyInt(), any());
    }

    @Test void sinFilasQueEsperanNoSeLeeElStock() {
        filas();
        assertEquals(new Reservas.Resumen(0, 0, 0), reservas.pasada(AHORA));
        verify(nsys, never()).enEmpresa();
        verify(nsys, never()).porImeis(any());
    }

    @Test void unTelefonoReservadoEnOtraFilaNoSeReservaOtraVez() {
        filas(reservada(1, IMEI_1), esperando(2));
        stock(enStock(IMEI_1));
        reservados(enStock(IMEI_1));
        Reservas.Resumen r = reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
        verify(dao, never()).reservar(anyInt(), anyString(), anyString(), any());
        verify(dao).apuntarSinStock(2, AHORA);
        assertEquals(new Reservas.Resumen(0, 0, 1), r);
    }

    @Test void unTelefonoPuestoEnOtraFilaNoSeReserva() {
        // Una fila viva con el IMEI puesto: «ya puesto», con el criterio de VistaFilas (60 dias).
        when(dao.shippyProConImeiDesde(HOY.minusDays(60))).thenReturn(List.of(fila(7, IMEI_1, null, null, null, null, null)));
        filas(esperando(2));
        stock(enStock(IMEI_1), enStock(IMEI_2));
        reservas.pasada(AHORA);
        verify(dao).reservar(eq(2), eq(IMEI_2), anyString(), eq(AHORA));
    }

    @Test void unaFilaCuyaVentaSeDeshizoNoOcupaElTelefono() {
        // 0.9.53: el cliente devolvio el movil de la fila 7 (venta deshecha en NSYS): vuelve a poder reservarse.
        when(dao.shippyProConImeiDesde(HOY.minusDays(60))).thenReturn(List.of(fila(7, IMEI_1, null, null, null, null, null)));
        when(dao.devueltasTrasPonerlas(List.of(7))).thenReturn(java.util.Set.of(7));
        filas(esperando(2));
        stock(enStock(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao).reservar(eq(2), eq(IMEI_1), anyString(), eq(AHORA));
    }

    @Test void unaEnviadaCuyoTelefonoYaEstaVendidoNoLoOcupa() {
        // Como en VistaFilas: la enviada solo ocupa su movil mientras NSYS no lo da por vendido.
        FilaPedido enviada = fila(7, IMEI_1, null, AHORA.minusDays(1), AHORA.minusDays(1), null, null);
        when(dao.shippyProConImeiDesde(any())).thenReturn(List.of(enviada));
        when(nsys.porImeis(any())).thenReturn(List.of(movil(IMEI_1, LISTOS, EstadoMovil.VENDIDO)));
        filas(esperando(2));
        stock(enStock(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao).reservar(eq(2), eq(IMEI_1), anyString(), eq(AHORA));
    }

    @Test void unTelefonoConUnImeiQueNoCabeEnLaReservaNoSeReparte() {
        filas(esperando(1));
        stock(enStock("A".repeat(21)), enStock(IMEI_2));
        reservas.pasada(AHORA);
        verify(dao).reservar(eq(1), eq(IMEI_2), anyString(), eq(AHORA));
    }

    // ---------------------------------------------------------------- 1. resolver las puestas

    @Test void unaFilaConImeiYReservaSeResuelveSinUsuarioYNoSeSuelta() {
        filas(fila(1, IMEI_2, null, null, null, IMEI_1, null));
        Reservas.Resumen r = reservas.pasada(AHORA);
        verify(dao).resolverReservaPuesta(1, null, AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
        assertEquals(new Reservas.Resumen(0, 0, 0), r);
    }

    @Test void unaFilaYaCerradaConImeiYReservaTambienSeResuelve() {
        filas(fila(1, IMEI_1, null, AHORA.minusHours(2), AHORA.minusHours(2), IMEI_1, null));
        reservas.pasada(AHORA);
        verify(dao).resolverReservaPuesta(1, null, AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
    }

    // ---------------------------------------------------------------- 2. soltar

    @Test void cerradaSinEnvioSeSueltaComoYaNoEsta() {
        filas(fila(1, null, null, AHORA.minusHours(1), null, IMEI_1, null));
        reservados(enStock(IMEI_1));
        assertEquals(new Reservas.Resumen(0, 1, 0), reservas.pasada(AHORA));
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.YA_NO_ESTA), eq(AHORA));
    }

    @Test void conOtraMarcaSeSueltaComoMarcada() {
        filas(fila(1, null, "PENDIENTE_COLOR", null, null, IMEI_1, null));
        reservados(enStock(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.MARCADA), eq(AHORA));
    }

    @Test void canceladaYCerradaSigueSiendoCancelada() {
        // Como la 0.9.47: «Cancelar móvil» manda sobre «ya no está».
        filas(fila(1, null, "CANCELADO", AHORA.minusHours(1), null, IMEI_1, null));
        reservados(enStock(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.CANCELADA), eq(AHORA));
    }

    @Test void conOtraMarcaYEtiquetaImpresaSeSueltaComoConEtiqueta() {
        for (String marca : List.of("ESPERA_STOCK", "EN_REVISION")) {
            org.mockito.Mockito.clearInvocations(dao);
            FilaPedido f = fila(1, null, marca, null, null, IMEI_1, null);
            filas(new FilaPedido(f.id(), f.fecha(), f.plataforma(), f.sku(), f.imei(), f.pedido(), f.fechaCompra(), f.origen(), f.canal(),
                    f.posicion(), f.cerradaEn(), f.envioFecha(), f.transportista(), f.seguimiento(), f.reabiertaEn(), f.envioId(),
                    AHORA.minusHours(1), f.faltaEnviarEn(), f.sincronizadaEn(), f.marca(), f.marcaNota(), f.marcaEn(), f.marcaPor(),
                    f.asociadaEn(), f.asociadaOrigen(), f.validadaImei(), f.validadaEn(), f.validadaPor(), f.fechaSalida(), f.pais(),
                    f.imeiReservado(), f.reservadaEn(), f.sinStockEn()));
            reservados(enStock(IMEI_1));
            reservas.pasada(AHORA);
            verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.CON_ETIQUETA), eq(AHORA));
        }
    }

    @Test void enLasCajasDeRevisarSeSueltaComoNoEncontrado() {
        filas(reservada(1, IMEI_1), reservada(2, IMEI_2));
        reservados(movil(IMEI_1, REVISAR, EstadoMovil.NO_CUENTA), movil(IMEI_2, " " + MV_REVISAR + " ", EstadoMovil.NO_CUENTA));
        stock();
        assertEquals(2, reservas.pasada(AHORA).soltadas());
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.NO_ENCONTRADO), eq(AHORA));
        verify(dao).soltarReserva(eq(2), anyString(), eq(Reservas.NO_ENCONTRADO), eq(AHORA));
    }

    @Test void fueraDeLaEmpresaVendidoDeBajaOEnOtraCajaSeSueltaComoNoDisponible() {
        filas(reservada(1, IMEI_1), reservada(2, IMEI_2), reservada(3, IMEI_3), reservada(4, "350000000000004"));
        reservados(movil(IMEI_2, LISTOS, EstadoMovil.VENDIDO), movil(IMEI_3, LISTOS, EstadoMovil.BAJA),
                movil("350000000000004", "CF", EstadoMovil.NO_CUENTA)); // IMEI_1 ya no esta en el espejo
        stock();
        reservas.pasada(AHORA);
        for (int id = 1; id <= 4; id++) verify(dao).soltarReserva(eq(id), anyString(), eq(Reservas.NO_DISPONIBLE), eq(AHORA));
    }

    @Test void enStockConUnGradoQueNoSeVendeSeSueltaComoNoVendible() {
        filas(reservada(1, IMEI_1));
        MovilNsys conRma = new MovilNsys(IMEI_1, "BT-1", "Apple iPhone 13 128GB", "RMA", "Available", LISTOS, "Proveedor", null, null,
                SKU, "13", "13", "128GB", "Azul", "RMA", false, null, null, EstadoMovil.STOCK, null, null);
        reservados(conRma);
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.NO_VENDIBLE), eq(AHORA));
    }

    private static MovilNsys conGrado(String imei, String grado, EstadoMovil estado, String location) {
        return new MovilNsys(imei, "BT-1", "Apple iPhone 13 128GB", grado, "Available", location, "Proveedor", null, null,
                SKU, "13", "13", "128GB", "Azul", grado, false, null, null, estado, null, null);
    }

    @Test void unReservadoQuePasaAIdEnUnPedidoQueNoEsDeIdSeSueltaComoNoVendible() {
        filas(reservada(1, IMEI_1));
        reservados(conGrado(IMEI_1, "ID", EstadoMovil.STOCK, LISTOS));
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.NO_VENDIBLE), eq(AHORA));
    }

    @Test void conAlBotUnReservadoEnPedidosRealizadosQuePasaAIdTambienSeSuelta() {
        when(dao.reservadosAlBot()).thenReturn(true);
        filas(reservada(1, IMEI_1));
        reservados(conGrado(IMEI_1, "ID", EstadoMovil.DE_PEDIDO, "Pedidos realizados"));
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.NO_VENDIBLE), eq(AHORA));
    }

    @Test void enUnPedidoDeIdElIdSigueYSiDejaDeSerIdSeSuelta() {
        when(nsys.productosPorSkuDeCanal(any())).thenReturn(List.of(new ProductoMaestro("clave-azul-id", "13", "13", "128GB", "Azul",
                "ID", SKU, null, "i13128Azul", false)));
        filas(reservada(1, IMEI_1), reservada(2, IMEI_2));
        reservados(conGrado(IMEI_1, "ID", EstadoMovil.STOCK, LISTOS), conGrado(IMEI_2, "A", EstadoMovil.STOCK, LISTOS));
        stock();
        reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(eq(1), any(), any(), any());
        verify(dao).soltarReserva(eq(2), anyString(), eq(Reservas.NO_VENDIBLE), eq(AHORA));
    }

    // ── 30/12: a un pedido de Ms, solo un Ms ──

    private static final String SKU_MS = "i13128AzulMs";

    private void maestroConMs() {
        when(nsys.productosPorSkuDeCanal(any())).thenReturn(List.of(new ProductoMaestro("clave-azul-msc", "13", "13", "128GB", "Azul",
                "MsC", SKU_MS, null, "i13128Azul", false)));
    }

    private static FilaPedido reservadaDeMs(int id, String reservado) {
        return new FilaPedido(id, HOY, "Distribuidor", SKU_MS, null, "W-" + id, HOY, "SHIPPYPRO", Canal.DISTRIBUIDORES, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, "ES",
                reservado, AHORA.minusHours(1), null);
    }

    private static MovilNsys ms(String imei, EstadoMovil estado, String location) {
        return new MovilNsys(imei, "BT-1", "Apple iPhone 13 128GB", "MsC", "Available", location, "Proveedor", null, null,
                SKU_MS, "13", "13", "128GB", "Azul", "MsC", false, null, null, estado, null, null);
    }

    /** Las reservas de antes de la regla: el n/a ya descontado por el bot se suelta y la fila coge el Ms en la misma pasada. */
    @Test void unNaReservadoParaUnPedidoDeMsSeSueltaYLaFilaCogeElMs() {
        maestroConMs();
        when(dao.reservadosAlBot()).thenReturn(true);
        filas(reservadaDeMs(1, IMEI_1));
        reservados(conGrado(IMEI_1, "n/a", EstadoMovil.DE_PEDIDO, "Pedidos realizados"));
        stock(ms(IMEI_2, EstadoMovil.STOCK, LISTOS));
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(1, IMEI_1, Reservas.NO_VENDIBLE, AHORA);
        verify(dao).reservar(1, IMEI_2, "Puesto 1 · Caja · Listos · MsC", AHORA);
    }

    @Test void unMsReservadoParaUnPedidoDeMsSigue() {
        maestroConMs();
        when(dao.reservadosAlBot()).thenReturn(true);
        filas(reservadaDeMs(1, IMEI_1), reservadaDeMs(2, IMEI_2));
        reservados(ms(IMEI_1, EstadoMovil.STOCK, LISTOS), ms(IMEI_2, EstadoMovil.DE_PEDIDO, "Pedidos realizados"));
        stock();
        reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
    }

    @Test void conUnSkuQueElMaestroNoConoceNoSeSueltaPorElId() {
        when(nsys.productosPorSkuDeCanal(any())).thenReturn(List.of());
        filas(reservada(1, IMEI_1));
        reservados(conGrado(IMEI_1, "ID", EstadoMovil.STOCK, LISTOS));
        stock();
        reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(eq(1), any(), any(), any());
    }

    @Test void conAlBotUnReservadoEnPedidosRealizadosConGradoFSeSueltaComoNoVendible() {
        when(dao.reservadosAlBot()).thenReturn(true);
        filas(reservada(1, IMEI_1), reservada(2, IMEI_2));
        MovilNsys conF = new MovilNsys(IMEI_1, "BT-1", "Apple iPhone 13 128GB", "F", "Available", "Pedidos realizados", "Proveedor", null,
                null, SKU, "13", "13", "128GB", "Azul", "F", false, null, null, EstadoMovil.DE_PEDIDO, null, null);
        reservados(conF, movil(IMEI_2, "Pedidos realizados", EstadoMovil.DE_PEDIDO));
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.NO_VENDIBLE), eq(AHORA));
        verify(dao, never()).soltarReserva(eq(2), any(), any(), any());
    }

    @Test void sinAlBotUnReservadoEnPedidosRealizadosConGradoFSigueSiendoEnPedidosRealizados() {
        filas(reservada(1, IMEI_1));
        MovilNsys conF = new MovilNsys(IMEI_1, "BT-1", "Apple iPhone 13 128GB", "F", "Available", "Pedidos realizados", "Proveedor", null,
                null, SKU, "13", "13", "128GB", "Azul", "F", false, null, null, EstadoMovil.DE_PEDIDO, null, null);
        reservados(conF);
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.EN_PEDIDOS_REALIZADOS), eq(AHORA));
    }

    @Test void puestoEnOtraFilaSeSueltaComoPuestoEnOtra() {
        when(dao.shippyProConImeiDesde(HOY.minusDays(60))).thenReturn(List.of(fila(7, IMEI_1, null, null, null, null, null)));
        filas(reservada(1, IMEI_1));
        reservados(enStock(IMEI_1));
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.PUESTO_EN_OTRA), eq(AHORA));
    }

    @Test void conAlBotUnReservadoEnPedidosRealizadosEsSuPropioDescuentoYNoSeSuelta() {
        when(dao.reservadosAlBot()).thenReturn(true);
        filas(reservada(1, IMEI_1), reservada(2, IMEI_2));
        reservados(enStock(IMEI_1), movil(IMEI_2, "Pedidos realizados", EstadoMovil.DE_PEDIDO));
        stock(enStock(IMEI_1));
        assertEquals(new Reservas.Resumen(0, 0, 0), reservas.pasada(AHORA));
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
        verify(dao, never()).reservar(anyInt(), anyString(), anyString(), any());
    }

    @Test void sinAlBotUnReservadoEnPedidosRealizadosSeVendioPorOtroLadoYSeSuelta() {
        // P. ej. vendido en directo (Simulador): el bot lo descontó, pero no por esta reserva.
        filas(reservada(1, IMEI_1), reservada(2, IMEI_2));
        reservados(enStock(IMEI_1), movil(IMEI_2, "Pedidos realizados", EstadoMovil.DE_PEDIDO));
        stock(enStock(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(2, IMEI_2, Reservas.EN_PEDIDOS_REALIZADOS, AHORA);
        verify(dao, never()).soltarReserva(eq(1), any(), any(), any());
    }

    @Test void loQueSalioConElPedidoNoSeVuelveAReservarEnLasPasadasSiguientes() {
        filas(esperando(1));
        stock(enStock(IMEI_1), enStock(IMEI_2));
        when(dao.reservasQueSalieron(AHORA.minusDays(Reservas.DIAS_SALIDOS))).thenReturn(List.of(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao).reservar(eq(1), eq(IMEI_2), anyString(), eq(AHORA));
        verify(dao, never()).reservar(anyInt(), eq(IMEI_1), anyString(), any());
    }

    @Test void deCadaImeiCuentaElLoteMasReciente() {
        // porImeis da el lote mas reciente primero: el viejo (vendido) no suelta la reserva.
        filas(reservada(1, IMEI_1));
        reservados(enStock(IMEI_1), movil(IMEI_1, LISTOS, EstadoMovil.VENDIDO));
        stock();
        reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
    }

    @Test void laFilaSoltadaQueSigueEsperandoReservaOtroTelefonoEnLaMismaPasada() {
        filas(reservada(1, IMEI_1));
        reservados(movil(IMEI_1, REVISAR, EstadoMovil.NO_CUENTA));
        stock(enStock(IMEI_2));
        assertEquals(new Reservas.Resumen(1, 1, 0), reservas.pasada(AHORA));
        InOrder orden = inOrder(dao);
        orden.verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.NO_ENCONTRADO), eq(AHORA));
        orden.verify(dao).reservar(eq(1), eq(IMEI_2), anyString(), eq(AHORA));
    }

    @Test void laCanceladaSoltadaNoVuelveAReservarYSuTelefonoQuedaLibre() {
        filas(fila(1, null, "CANCELADO", null, null, IMEI_1, null), esperando(2));
        reservados(enStock(IMEI_1));
        stock(enStock(IMEI_1));
        assertEquals(new Reservas.Resumen(1, 1, 0), reservas.pasada(AHORA));
        verify(dao).soltarReserva(eq(1), anyString(), eq(Reservas.CANCELADA), eq(AHORA));
        verify(dao).reservar(eq(2), eq(IMEI_1), anyString(), eq(AHORA));
        verify(dao, never()).reservar(eq(1), anyString(), anyString(), any());
    }

    @Test void elOrdenEsResolverSoltarYReservar() {
        filas(fila(1, IMEI_3, null, null, null, IMEI_3, null), reservada(2, IMEI_1), esperando(3));
        reservados(movil(IMEI_1, LISTOS, EstadoMovil.VENDIDO));
        stock(enStock(IMEI_2));
        reservas.pasada(AHORA);
        InOrder orden = inOrder(dao);
        orden.verify(dao).resolverReservaPuesta(1, null, AHORA);
        orden.verify(dao).soltarReserva(eq(2), anyString(), eq(Reservas.NO_DISPONIBLE), eq(AHORA));
        orden.verify(dao).reservar(anyInt(), eq(IMEI_2), anyString(), eq(AHORA));
    }

    @Test void losReservadosSePidenANsysUnaSolaVez() {
        filas(reservada(1, IMEI_1), reservada(2, IMEI_2));
        reservados(enStock(IMEI_1), enStock(IMEI_2));
        stock();
        reservas.pasada(AHORA);
        verify(nsys).porImeis(argThat(c -> new ArrayList<>(c).containsAll(List.of(IMEI_1, IMEI_2)) && c.size() == 2));
    }

    @Test void alSoltarSePasaElImeiReservadoQueSeVio() {
        filas(fila(1, null, "CANCELADO", null, null, IMEI_2, null));
        reservados(enStock(IMEI_2));
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(1, IMEI_2, Reservas.CANCELADA, AHORA);
    }

    @Test void unImeiConfirmadoEnElPaso1NoSeOfreceAOtraFilaEnLaMismaPasada() {
        // La lectura de «ya puestos» no lo trae (p. ej. leida antes): aun asi el IMEI de la fila resuelta queda ocupado.
        filas(fila(1, IMEI_1, null, null, null, IMEI_1, null), esperando(2));
        stock(enStock(IMEI_1));
        reservas.pasada(AHORA);
        verify(dao).resolverReservaPuesta(1, null, AHORA);
        verify(dao, never()).reservar(anyInt(), anyString(), anyString(), any());
        verify(dao).apuntarSinStock(2, AHORA);
    }
    // ---------------------------------------------------------------- Simulador: sin bot y apagado

    private static FilaPedido simuladorReservada(int id, String reservado) {
        return simuladorReservada(id, reservado, null);
    }

    private static FilaPedido simuladorReservada(int id, String reservado, LocalDateTime cerradaEn) {
        return new FilaPedido(id, HOY, "Simulador", SKU, null, "S-" + id, HOY, SincroSimulador.ORIGEN, Canal.SIMULADOR, 1, cerradaEn,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                reservado, reservado == null ? null : AHORA.minusHours(1), null);
    }

    @Test void conAlBotUnaReservaDelSimuladorEnPedidosRealizadosSeSuelta() {
        // las reservas del Simulador nunca van al bot: «de pedido» es que se vendio por otro lado
        when(dao.reservadosAlBot()).thenReturn(true);
        filas(simuladorReservada(1, IMEI_1), reservada(2, IMEI_2));
        reservados(movil(IMEI_1, "Pedidos realizados", EstadoMovil.DE_PEDIDO), movil(IMEI_2, "Pedidos realizados", EstadoMovil.DE_PEDIDO));
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(1, IMEI_1, Reservas.EN_PEDIDOS_REALIZADOS, AHORA);
        verify(dao, never()).soltarReserva(eq(2), any(), any(), any());
    }

    @Test void motivoParaSoltarDeUnaDelSimuladorIgnoraAlBot() {
        MovilNsys dePedido = movil(IMEI_1, "Pedidos realizados", EstadoMovil.DE_PEDIDO);
        Function<MovilNsys, LoQueVale.Valor> vale = m -> new LoQueVale.Valor(m.color(), m.grade(), m.sku(), null, null, null, false);
        assertEquals(Reservas.EN_PEDIDOS_REALIZADOS, Reservas.motivoParaSoltar(simuladorReservada(1, IMEI_1), dePedido, vale, false, true));
        assertNull(Reservas.motivoParaSoltar(reservada(2, IMEI_1), dePedido, vale, false, true));
    }

    @Test void conElSimuladorAlBotUnaReservaDelSimuladorEnPedidosRealizadosSigueValiendo() {
        // 0.9.52: con pedidos.simulador.al-bot el bot descuenta tambien las del Simulador: «de pedido» es su propio descuento
        when(dao.reservadosAlBot()).thenReturn(true);
        when(dao.simuladorAlBot()).thenReturn(true);
        filas(simuladorReservada(1, IMEI_1));
        reservados(movil(IMEI_1, "Pedidos realizados", EstadoMovil.DE_PEDIDO));
        stock();
        reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
    }

    @Test void motivoParaSoltarConElSimuladorAlBotYUnaLineaBorradaEsCancelada() {
        MovilNsys dePedido = movil(IMEI_1, "Pedidos realizados", EstadoMovil.DE_PEDIDO);
        Function<MovilNsys, LoQueVale.Valor> vale = m -> new LoQueVale.Valor(m.color(), m.grade(), m.sku(), null, null, null, false);
        assertNull(Reservas.motivoParaSoltar(simuladorReservada(1, IMEI_1), dePedido, vale, false, true, true));
        assertEquals(Reservas.EN_PEDIDOS_REALIZADOS, Reservas.motivoParaSoltar(simuladorReservada(1, IMEI_1), dePedido, vale, false, false, true),
                "sin al-bot general, nada va al bot");
        FilaPedido borrada = simuladorReservada(2, IMEI_1, AHORA);
        assertEquals(Reservas.CANCELADA, Reservas.motivoParaSoltar(borrada, enStock(IMEI_1), vale, false, true, true),
                "una linea del Simulador cerrada sin IMEI se borro: cancelada (el bot la devuelve)");
        assertEquals(Reservas.YA_NO_ESTA, Reservas.motivoParaSoltar(fila(3, null, null, AHORA, null, IMEI_1, null), enStock(IMEI_1), vale, false, true, true));
    }

    @Test void conElSimuladorApagadoSusReservasSeSueltanYSusFilasNoEsperan() {
        Reservas apagado = new Reservas(dao, nsys, taller, false);
        filas(simuladorReservada(1, IMEI_1), reservada(2, IMEI_2), simuladorReservada(3, null), esperando(4));
        reservados(enStock(IMEI_1), enStock(IMEI_2));
        stock(enStock(IMEI_1), enStock(IMEI_3));
        apagado.pasada(AHORA);
        verify(dao).soltarReserva(1, IMEI_1, Reservas.SIMULADOR_APAGADO, AHORA);
        verify(dao, never()).soltarReserva(eq(2), any(), any(), any());
        verify(dao, never()).reservar(eq(1), anyString(), anyString(), any());
        verify(dao, never()).reservar(eq(3), anyString(), anyString(), any());
        // el que suelta el Simulador queda libre para las demas
        verify(dao).reservar(eq(4), anyString(), anyString(), eq(AHORA));
    }

    @Test void simuladorApagadoNoEsUnaSalida() {
        assertFalse(FilasDAO.SQL_RESERVAS_QUE_SALIERON.contains(Reservas.SIMULADOR_APAGADO));
    }

    @Test void loEnviadoSinImeiYaNoVetaElMovil() {
        // 1.5.3: lo que sale es lo que se pica; una reserva soltada sin picar no dice que el movil saliera.
        assertFalse(FilasDAO.SQL_RESERVAS_QUE_SALIERON.contains(Reservas.ENVIADA_SIN_IMEI));
        assertFalse(FilasDAO.SQL_RESERVAS_QUE_SALIERON.contains(Reservas.SIN_PICAR));
        assertTrue(FilasDAO.SQL_RESERVAS_QUE_SALIERON.contains(Reservas.CON_ETIQUETA));
        assertTrue(FilasDAO.SQL_RESERVAS_QUE_SALIERON.contains(Reservas.EN_PEDIDOS_REALIZADOS));
    }

    // ---------------------------------------------------------------- 1.5.3: una fila enviada sin IMEI espera al picado

    private static final LocalDateTime HACE_UNA_HORA = AHORA.minusHours(1);
    /** Viernes 20/11 09:00: el tope (2 dias laborables) es el martes 24/11 09:00, ya pasado a las 10:00 de AHORA. */
    private static final LocalDateTime VIERNES = LocalDateTime.of(2026, 11, 20, 9, 0);

    private static FilaPedido enviada(int id, LocalDateTime envio, String marca, String reservado) {
        return fila(id, null, marca, envio, envio, reservado, null);
    }

    @Test void enviadaSinImeiDentroDelTopeNoSeSueltaYSuMovilNoSeDaAOtraFila() {
        filas(enviada(1, HACE_UNA_HORA, null, IMEI_1), esperando(2));
        reservados(enStock(IMEI_1));
        stock(enStock(IMEI_1));
        assertEquals(new Reservas.Resumen(0, 0, 1), reservas.pasada(AHORA));
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
        verify(dao, never()).reservar(anyInt(), anyString(), anyString(), any());
    }

    @Test void enviadaSinImeiPasadoElTopeSeSueltaComoSinPicarYElMovilQuedaLibre() {
        filas(enviada(1, VIERNES, null, IMEI_1), esperando(2));
        reservados(enStock(IMEI_1));
        stock(enStock(IMEI_1));
        assertEquals(new Reservas.Resumen(1, 1, 0), reservas.pasada(AHORA));
        verify(dao).soltarReserva(1, IMEI_1, Reservas.SIN_PICAR, AHORA);
        verify(dao).reservar(eq(2), eq(IMEI_1), anyString(), eq(AHORA));
        assertEquals("SIN_PICAR", Reservas.SIN_PICAR);
    }

    @Test void elTopeCuentaLosFestivosDelCalendario() {
        CalendarioLaboral calendario = mock(CalendarioLaboral.class);
        when(calendario.festivos()).thenReturn(Set.of(LocalDate.of(2026, 11, 23))); // lunes festivo: el tope pasa al miercoles 25/11
        Reservas conFestivo = new Reservas(dao, nsys, taller, true, calendario);
        filas(enviada(1, VIERNES, null, IMEI_1));
        reservados(enStock(IMEI_1));
        stock();
        conFestivo.pasada(AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
    }

    @Test void limiteDelPicadoSonDosDiasLaborablesDespuesALaMismaHora() {
        assertEquals(LocalDateTime.of(2026, 11, 26, 15, 25), Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 24, 15, 25), Set.of()));
        assertEquals(LocalDateTime.of(2026, 11, 24, 15, 25), Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 20, 15, 25), Set.of()),
                "del viernes al martes");
        assertEquals(LocalDateTime.of(2026, 11, 25, 0, 0), Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 21, 15, 25), Set.of()),
                "un sabado cuenta desde el lunes a las 00:00: dos dias laborables enteros");
        assertEquals(LocalDateTime.of(2026, 11, 25, 15, 25),
                Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 20, 15, 25), Set.of(LocalDate.of(2026, 11, 23))), "con el lunes festivo");
    }

    @Test void enviadaSinImeiConSuReservadoPicadoEnOtraFilaSeSueltaComoPuestoEnOtra() {
        filas(enviada(1, HACE_UNA_HORA, null, IMEI_1));
        reservados(enStock(IMEI_1));
        when(dao.shippyProConImeiDesde(any())).thenReturn(List.of(fila(2, IMEI_1, null, null, null, null, null)));
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(1, IMEI_1, Reservas.PUESTO_EN_OTRA, AHORA);
    }

    @Test void mientrasEsperaNiUnaMarcaNiUnMovilVendidoSueltanLaReserva() {
        filas(enviada(1, HACE_UNA_HORA, "EN_REVISION", IMEI_1), enviada(2, HACE_UNA_HORA, null, IMEI_2));
        reservados(enStock(IMEI_1), movil(IMEI_2, LISTOS, EstadoMovil.VENDIDO));
        stock();
        reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
    }

    @Test void motivoParaSoltarDeUnaEnviadaSinImei() {
        Function<MovilNsys, LoQueVale.Valor> vale = m -> new LoQueVale.Valor(m.color(), m.grade(), m.sku(), null, null, null, false);
        FilaPedido f = enviada(1, HACE_UNA_HORA, null, IMEI_1);
        assertNull(Reservas.motivoParaSoltar(f, enStock(IMEI_1), vale, false, true, false, null, true));
        assertEquals(Reservas.PUESTO_EN_OTRA, Reservas.motivoParaSoltar(f, enStock(IMEI_1), vale, true, true, false, null, true));
        assertEquals(Reservas.SIN_PICAR, Reservas.motivoParaSoltar(f, enStock(IMEI_1), vale, false, true, false, null, false));
        assertEquals(Reservas.SIN_PICAR, Reservas.motivoParaSoltar(f, enStock(IMEI_1), vale, false, true),
                "las sobrecargas cortas dan el tope por pasado");
        assertEquals(Reservas.YA_NO_ESTA, Reservas.motivoParaSoltar(fila(3, null, null, AHORA, null, IMEI_1, null), enStock(IMEI_1), vale,
                false, true, false, null, true), "cerrada sin envio: como siempre");
    }

    // ---------------------------------------------------------------- 1.5.3, revision: falta por enviar, etiqueta, marcado tardio, fines de semana

    private static FilaPedido enviadaCon(int id, LocalDateTime envio, LocalDateTime cerrada, String marca, LocalDateTime impresa,
                                         LocalDateTime faltaEnviar, String reservado) {
        return new FilaPedido(id, HOY, "Distribuidor", SKU, null, "W-" + id, HOY, "SHIPPYPRO", Canal.DISTRIBUIDORES, null, cerrada,
                envio, null, null, null, null, impresa, faltaEnviar, null, marca, null, null, null, null, null, null, null, null, null, "ES",
                reservado, reservado == null ? null : AHORA.minusHours(1), null);
    }

    @Test void conFaltaPorEnviarNoSalioYNoSeSueltaAunquePaseElTope() {
        // Una persona marco que el movil falta por enviar: sigue siendo una venta en curso, como en SQL_POR_BUSCAR y las devoluciones.
        filas(enviadaCon(1, VIERNES, VIERNES, null, VIERNES, VIERNES.plusHours(1), IMEI_1), esperando(2));
        reservados(enStock(IMEI_1));
        stock(enStock(IMEI_1));
        assertEquals(new Reservas.Resumen(0, 0, 1), reservas.pasada(AHORA));
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
    }

    @Test void conFaltaPorEnviarYSuReservadoPicadoEnOtraFilaSeSueltaComoPuestoEnOtra() {
        Function<MovilNsys, LoQueVale.Valor> vale = m -> new LoQueVale.Valor(m.color(), m.grade(), m.sku(), null, null, null, false);
        FilaPedido f = enviadaCon(1, VIERNES, VIERNES, null, VIERNES, VIERNES.plusHours(1), IMEI_1);
        assertNull(Reservas.motivoParaSoltar(f, enStock(IMEI_1), vale, false, true, false, null, false));
        assertEquals(Reservas.PUESTO_EN_OTRA, Reservas.motivoParaSoltar(f, enStock(IMEI_1), vale, true, true, false, null, false));
    }

    @Test void canceladaConLaEtiquetaImpresaEnUnaFilaEnviadaSeSueltaComoCancelada() {
        filas(enviadaCon(1, HACE_UNA_HORA, HACE_UNA_HORA, "CANCELADO", HACE_UNA_HORA, null, IMEI_1));
        reservados(enStock(IMEI_1));
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(1, IMEI_1, Reservas.CANCELADA, AHORA);
    }

    /** Una fila cerrada con envio, cancelada a {@code marcaEn} e impresa a {@code impresa}, con su IMEI puesto o reservado. */
    private static FilaPedido enviadaCancelada(int id, LocalDateTime marcaEn, LocalDateTime impresa, String imei, String reservado) {
        return new FilaPedido(id, HOY, "Distribuidor", SKU, imei, "W-" + id, HOY, "SHIPPYPRO", Canal.DISTRIBUIDORES, null, HACE_UNA_HORA,
                HACE_UNA_HORA, null, null, null, null, impresa, null, null, "CANCELADO", null, marcaEn, null, null, null, null, null, null,
                null, "ES", reservado, reservado == null ? null : AHORA.minusHours(2), null);
    }

    @Test void canceladaSinImprimirConEnvioSeSueltaAlMomentoComoCanceladaYSuMovilQuedaLibre() {
        filas(enviadaCancelada(1, AHORA.minusMinutes(30), null, null, IMEI_1), esperando(2));
        reservados(enStock(IMEI_1));
        stock(enStock(IMEI_1));
        assertEquals(new Reservas.Resumen(1, 1, 0), reservas.pasada(AHORA));
        verify(dao).soltarReserva(1, IMEI_1, Reservas.CANCELADA, AHORA);
        verify(dao).reservar(eq(2), eq(IMEI_1), anyString(), eq(AHORA));
    }

    @Test void canceladaSeSueltaComoCanceladaSeImprimieraAntesODespuesDeCancelar() {
        LocalDateTime cancelada = AHORA.minusMinutes(30);
        Function<MovilNsys, LoQueVale.Valor> vale = m -> new LoQueVale.Valor(m.color(), m.grade(), m.sku(), null, null, null, false);
        for (LocalDateTime impresa : List.of(cancelada.minusMinutes(1), cancelada, cancelada.plusMinutes(1)))
            assertEquals(Reservas.CANCELADA, Reservas.motivoParaSoltar(enviadaCancelada(1, cancelada, impresa, null, IMEI_1),
                    enStock(IMEI_1), vale, false, true, false, null, true));
    }

    @Test void elTopeCuentaDesdeElCierreSiElEnvioSeMarcoTarde() {
        // ShippyPro dio el envio con fecha del viernes, pero el ERP cerro la fila hace una hora: el tope cuenta desde el cierre.
        filas(enviadaCon(1, VIERNES, HACE_UNA_HORA, null, VIERNES, null, IMEI_1));
        reservados(enStock(IMEI_1));
        stock();
        reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
        assertEquals(HACE_UNA_HORA, Reservas.baseDelPicado(enviadaCon(1, VIERNES, HACE_UNA_HORA, null, null, null, IMEI_1)));
        assertEquals(HACE_UNA_HORA, Reservas.baseDelPicado(enviadaCon(1, HACE_UNA_HORA, VIERNES, null, null, null, IMEI_1)));
    }

    @Test void conEnvioEnFinDeSemanaOFestivoElTopeEmpiezaElSiguienteLaborableALas0() {
        assertEquals(LocalDateTime.of(2026, 11, 25, 0, 0), Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 21, 1, 0), Set.of()),
                "sabado 01:00: desde el lunes 00:00, miercoles 00:00");
        assertEquals(LocalDateTime.of(2026, 11, 24, 23, 0), Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 20, 23, 0), Set.of()),
                "viernes 23:00: martes 23:00");
        assertEquals(LocalDateTime.of(2026, 11, 26, 0, 0),
                Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 23, 10, 0), Set.of(LocalDate.of(2026, 11, 23))),
                "lunes festivo 10:00: desde el martes 00:00, jueves 00:00");
        assertTrue(!Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 21, 1, 0), Set.of())
                .isBefore(Reservas.limiteDelPicado(LocalDateTime.of(2026, 11, 20, 23, 0), Set.of())), "un envio posterior nunca tiene el tope antes");
    }

    @Test void enElBordeExactoDelTopeSeSuelta() {
        LocalDateTime justo = LocalDateTime.of(2026, 11, 20, 10, 0); // tope: martes 24/11 10:00 = AHORA
        filas(enviadaCon(1, justo, justo, null, justo, null, IMEI_1), enviadaCon(2, justo.plusSeconds(1), justo.plusSeconds(1), null, null, null, IMEI_2));
        reservados(enStock(IMEI_1), enStock(IMEI_2));
        stock();
        reservas.pasada(AHORA);
        verify(dao).soltarReserva(1, IMEI_1, Reservas.SIN_PICAR, AHORA);
        verify(dao, never()).soltarReserva(eq(2), any(), any(), any());
    }

    // ---------------------------------------------------------------- 4. mejorar (1.8.0)

    /** Un iPhone 13 128GB en Listos del color y grado que se diga (SKU «i13128» + color + grado). */
    private static MovilNsys deColor(String imei, String color, String grado) {
        return new MovilNsys(imei, "BT-1", "Apple iPhone 13 128GB", grado, "Available", LISTOS, "Proveedor", LocalDate.of(2026, 9, 1),
                null, "i13128" + color + grado, "13", "13", "128GB", color, grado, false, null, null, EstadoMovil.STOCK, null, null);
    }

    /** El puesto con el que se reservo cada fila (lo que da el DAO). */
    private void puestosReservados(Map<Integer, Integer> p) {
        when(dao.puestosReservados(any())).thenReturn(p);
    }

    private void mejorarFunciona() {
        when(dao.mejorarReserva(anyInt(), anyString(), anyString(), anyString(), any())).thenReturn(true);
    }

    @Test void unaReservaDePuesto3CambiaAUnExactoLibre() {
        filas(reservada(1, IMEI_1));
        reservados(deColor(IMEI_1, "Negro", "C"));                 // pedido Azul A: un C de otro color es el puesto 3
        stock(deColor(IMEI_1, "Negro", "C"), enStock(IMEI_2));
        puestosReservados(Map.of(1, 3));
        mejorarFunciona();
        Reservas.Resumen r = reservas.pasada(AHORA);
        verify(dao).puestosReservados(Map.of(1, IMEI_1));
        verify(dao).mejorarReserva(1, IMEI_1, IMEI_2, "Puesto 1 · Caja · Listos · A (antes puesto 3)", AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
        assertEquals(new Reservas.Resumen(0, 0, 0, 1), r);
    }

    @Test void lasFilasSinReservaVanPrimero() {
        filas(reservada(1, IMEI_1), esperando(2));
        reservados(deColor(IMEI_1, "Negro", "C"));
        stock(enStock(IMEI_2));
        puestosReservados(Map.of(1, 3));
        mejorarFunciona();
        reservas.pasada(AHORA);
        verify(dao).reservar(2, IMEI_2, "Puesto 1 · Caja · Listos · A", AHORA);
        verify(dao, never()).mejorarReserva(anyInt(), any(), any(), any(), any());
    }

    @Test void unaReservaDePuesto1NoSeTocaNiSeLeeElStock() {
        filas(reservada(1, IMEI_1));
        reservados(enStock(IMEI_1));
        stock(enStock(IMEI_1), enStock(IMEI_2));
        puestosReservados(Map.of(1, 1));
        reservas.pasada(AHORA);
        verify(dao, never()).mejorarReserva(anyInt(), any(), any(), any(), any());
        verify(nsys, never()).enEmpresa();
    }

    @Test void sinPuestoConocidoNoSeMejora() {
        filas(reservada(1, IMEI_1));
        reservados(deColor(IMEI_1, "Negro", "C"));
        stock(enStock(IMEI_2));
        puestosReservados(Map.of());
        reservas.pasada(AHORA);
        verify(dao, never()).mejorarReserva(anyInt(), any(), any(), any(), any());
        verify(nsys, never()).enEmpresa();
    }

    @Test void unaFilaEnviadaQueEsperaAlPicadoNoSeMejoraNiSePreguntaSuPuesto() {
        filas(fila(1, null, null, AHORA.minusHours(1), AHORA.minusHours(1), IMEI_1, null));
        reservados(deColor(IMEI_1, "Negro", "C"));
        stock(enStock(IMEI_2));
        puestosReservados(Map.of(1, 3));
        reservas.pasada(AHORA);
        verify(dao, never()).soltarReserva(anyInt(), any(), any(), any());
        verify(dao, never()).puestosReservados(any());
        verify(dao, never()).mejorarReserva(anyInt(), any(), any(), any(), any());
    }

    @Test void elReservadoDeOtraFilaNoEsCandidato() {
        filas(reservada(1, IMEI_1), reservada(2, IMEI_2));
        reservados(deColor(IMEI_1, "Negro", "C"), enStock(IMEI_2));
        stock(deColor(IMEI_1, "Negro", "C"), enStock(IMEI_2));
        puestosReservados(Map.of(1, 3, 2, 1));
        mejorarFunciona();
        reservas.pasada(AHORA);
        verify(dao, never()).mejorarReserva(anyInt(), any(), any(), any(), any());
    }

    @Test void dosReservasNoSeLlevanElMismoMovil() {
        filas(reservada(1, IMEI_1), reservada(2, IMEI_3));
        reservados(deColor(IMEI_1, "Negro", "C"), deColor(IMEI_3, "Negro", "C"));
        stock(enStock(IMEI_2));
        puestosReservados(Map.of(1, 3, 2, 3));
        mejorarFunciona();
        assertEquals(1, reservas.pasada(AHORA).mejoradas());
        verify(dao).mejorarReserva(eq(1), eq(IMEI_1), eq(IMEI_2), anyString(), eq(AHORA));
        verify(dao, never()).mejorarReserva(eq(2), any(), any(), any(), any());
    }

    @Test void unaMejoraQueElDaoNoHaceNoCuenta() {
        filas(reservada(1, IMEI_1));
        reservados(deColor(IMEI_1, "Negro", "C"));
        stock(enStock(IMEI_2));
        puestosReservados(Map.of(1, 3));
        // mejorarReserva da false (lo que devuelve el mock por defecto): alguien pico o cerro la fila a la vez.
        assertEquals(new Reservas.Resumen(0, 0, 0, 0), reservas.pasada(AHORA));
    }

    @Test void conElInterruptorApagadoNoSeMejoraNada() {
        Reservas sinMejorar = new Reservas(dao, nsys, taller, true, null, false);
        filas(reservada(1, IMEI_1));
        reservados(deColor(IMEI_1, "Negro", "C"));
        stock(enStock(IMEI_2));
        puestosReservados(Map.of(1, 3));
        mejorarFunciona();
        sinMejorar.pasada(AHORA);
        verify(dao, never()).puestosReservados(any());
        verify(dao, never()).mejorarReserva(anyInt(), any(), any(), any(), any());
    }

    @Test void mejorPuestoNoVetaElMovilComoLoQueSalio() {
        assertFalse(FilasDAO.SQL_RESERVAS_QUE_SALIERON.contains(Reservas.MEJOR_PUESTO));
    }
}
