package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.pedidos.Canal;
import com.reparaciones.servidor.pedidos.FilaPedido;
import com.reparaciones.servidor.pedidos.FilaVista;
import com.reparaciones.servidor.pedidos.FilasDAO;
import com.reparaciones.servidor.pedidos.ImeiDuplicadoException;
import com.reparaciones.servidor.pedidos.LecturaFilas;
import com.reparaciones.servidor.pedidos.LecturaGuardada;
import com.reparaciones.servidor.pedidos.Reservas;
import com.reparaciones.servidor.pedidos.VistaFilas;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VentasSimuladorControllerTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 15, 10, 0);
    private static final LocalDate HOY = AHORA.toLocalDate();
    private static final String IMEI = "350000000000001";
    private static final String PEDIDO = "6605";

    private final VentasDAO dao = mock(VentasDAO.class);
    private final FilasDAO filasDao = mock(FilasDAO.class);
    private final VistaFilas vista = mock(VistaFilas.class);
    private final Volcador volcador = mock(Volcador.class);
    private final AltaPedidos alta = mock(AltaPedidos.class);
    private final Clock clock = Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID);
    private final UsuarioPrincipal logistica = new UsuarioPrincipal(1, "logistica", "", "SUPERTECNICO", 3);

    private VentasSimuladorController controller(boolean escribir) {
        return new VentasSimuladorController(new AjustesVentas(escribir, "", "Marketplace B2B SL", "hoja", "Registro actividad"),
                dao, filasDao, vista, volcador, new RegistroIdempotencia(), alta, clock);
    }

    private final VentasSimuladorController controller = controller(true);

    private static int estado(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run).getStatusCode().value();
    }

    private static String motivo(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run).getReason();
    }

    private static FilaPedido fila(int id, String imei, LocalDateTime cerradaEn, String marca, String marcaNota) {
        return new FilaPedido(id, LocalDate.of(2026, 12, 14), "Cliente Uno SL", "i13128AzulA", imei, PEDIDO, null, "SIMULADOR",
                Canal.AMAZON, 1, cerradaEn, null, null, null, null, null, null, null, null, marca, marcaNota, null, null, null, null);
    }

    /** Viva, sin IMEI ni marca, con {@code reservado} reservado y, si no es nula, la etiqueta impresa en {@code impresaEn}. */
    private static FilaPedido filaReservada(int id, String reservado, LocalDateTime impresaEn) {
        return new FilaPedido(id, LocalDate.of(2026, 12, 14), "Cliente Uno SL", "i13128AzulA", null, PEDIDO, null, "SIMULADOR",
                Canal.AMAZON, 1, null, null, null, null, null, null, impresaEn, null, null, null, null, null, null, null, null,
                null, null, null, null, null, reservado, AHORA.minusHours(1), null);
    }

    private static FilaVista vistaDe(int id, String imei) {
        return new FilaVista(id, LocalDate.of(2026, 12, 14), "Cliente Uno SL", "i13128AzulA", imei, PEDIDO, null, "PENDIENTE", true,
                null, null, null, null, false, null, null, null, null, "AMAZON");
    }

    private static EstadoLinea linea(int id, String lHoja, boolean okHoja, String lErp, Boolean okErp) {
        return new EstadoLinea(id, 4, PEDIDO, "i13128AzulA", 1, lHoja, okHoja, lErp, okErp, null, null, 0, null, null, null);
    }

    private static EstadoLinea enConflicto(int id, String col, String hoja, String lErp, Boolean okErp) {
        return new EstadoLinea(id, 4, PEDIDO, "i13128AzulA", 1, null, false, lErp, okErp, null, AHORA.minusMinutes(1), 0,
                AHORA.minusMinutes(2), hoja, col);
    }

    private static VentasDAO.PedidoAbierto cabecera(String orderId, LocalDate facturadoEn) {
        return new VentasDAO.PedidoAbierto(4, orderId, "Cliente Uno SL", HOY, "HOJA", null, "X", "Transferencia", facturadoEn, null, null, null, false);
    }

    /** El pedido 6605 con sus lineas, para que las escrituras puedan devolverlo releido. */
    private void pedidoConLineas(LocalDate facturadoEn, EstadoLinea... lineas) {
        List<VentasDAO.LineaAbierta> l = new ArrayList<>();
        for (EstadoLinea e : lineas) l.add(new VentasDAO.LineaAbierta(e, null, null, null));
        when(dao.pedido(PEDIDO)).thenReturn(new VentasDAO.Abiertos(List.of(cabecera(PEDIDO, facturadoEn)), Map.of(4, l), Map.of()));
        Map<Integer, EstadoLinea> porId = new java.util.HashMap<>();
        for (EstadoLinea e : lineas) porId.put(e.idFila(), e);
        when(dao.estados(any())).thenAnswer(inv -> {
            Map<Integer, EstadoLinea> r = new java.util.LinkedHashMap<>();
            for (Integer id : inv.<Collection<Integer>>getArgument(0)) if (porId.containsKey(id)) r.put(id, porId.get(id));
            return r;
        });
        when(vista.vistasDe(anyList())).thenAnswer(inv -> inv.<List<FilaPedido>>getArgument(0).stream()
                .map(f -> vistaDe(f.id(), f.imei())).toList());
    }

    private void filas(FilaPedido... f) {
        for (FilaPedido x : f) when(filasDao.porId(x.id())).thenReturn(Optional.of(x));
        doAnswer(inv -> {
            List<FilaPedido> r = new ArrayList<>();
            for (Integer id : inv.<Collection<Integer>>getArgument(0))
                for (FilaPedido x : f) if (x.id() == id) r.add(x);
            return r;
        }).when(filasDao).porIds(any());
    }

    // ---------------------------------------------------------------- fase 2 apagada

    @Test void conLaFase2ApagadaTodaEscrituraEs409SinTocarNada() {
        VentasSimuladorController apagado = controller(false);
        String msg = "La fase 2 del Simulador está apagada";
        assertEquals(msg, motivo(() -> apagado.nota(7, new PeticionNota("Llega 29"), logistica, null)));
        assertEquals(msg, motivo(() -> apagado.ok(7, new PeticionOk(true), logistica, null)));
        assertEquals(msg, motivo(() -> apagado.espera(PEDIDO, new PeticionEspera(true), logistica, null)));
        assertEquals(msg, motivo(() -> apagado.notaPedido(PEDIDO, new PeticionNota("x"), logistica, null)));
        assertEquals(msg, motivo(() -> apagado.conflicto(7, new PeticionConflicto("HOJA"), logistica, null)));
        assertEquals(409, estado(() -> apagado.ok(7, new PeticionOk(true), logistica, null)));
        verifyNoInteractions(dao, filasDao);
    }

    @Test void conLaFase2ApagadaLaListaSigueYDiceQueNoEscribe() {
        when(dao.abiertos(14, false, HOY)).thenReturn(new VentasDAO.Abiertos(List.of(), Map.of(), Map.of()));
        when(volcador.estado()).thenReturn(new Volcador.Estado(null, null, null, 0));
        when(filasDao.ultimaLectura(any())).thenReturn(Optional.empty());
        ListaPedidosVenta l = controller(false).pedidos(false);
        assertFalse(l.estado().escribir());
        assertEquals(List.of(), l.pedidos());
    }

    // ---------------------------------------------------------------- nota de linea

    @Test void unaNotaDe15CifrasEs400() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(null, linea(7, null, false, null, null));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> controller.nota(7, new PeticionNota(" " + IMEI + " "), logistica, null));
        assertEquals(400, e.getStatusCode().value());
        assertEquals("Para un IMEI usa la celda del IMEI", e.getReason());
        verify(dao, never()).quererL(anyInt(), any(), any());
    }

    @Test void unaNotaDeMasDe60Es400() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(null, linea(7, null, false, null, null));
        assertEquals(400, estado(() -> controller.nota(7, new PeticionNota("x".repeat(61)), logistica, null)));
        verify(dao, never()).quererL(anyInt(), any(), any());
    }

    @Test void laNotaSeRecortaYVaciaLaQuita() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(null, linea(7, null, false, null, null));
        PedidoVentaVista p = controller.nota(7, new PeticionNota("  Llega 29 "), logistica, null);
        verify(dao).quererL(7, "Llega 29", AHORA);
        assertEquals(PEDIDO, p.orderId());
        controller.nota(7, new PeticionNota("   "), logistica, null);
        verify(dao).quererL(7, "", AHORA);
        controller.nota(7, new PeticionNota(null), logistica, null);
        verify(dao, times(2)).quererL(7, "", AHORA);
    }

    @Test void unaNotaEnUnaFilaConImeiEs409() {
        filas(fila(7, IMEI, null, null, null));
        pedidoConLineas(null, linea(7, IMEI, false, null, null));
        assertEquals("Quita el IMEI antes de poner una nota", motivo(() -> controller.nota(7, new PeticionNota("Llega 29"), logistica, null)));
        verify(dao, never()).quererL(anyInt(), any(), any());
    }

    @Test void unaNotaEnUnaFilaQueNoExisteEs404YEnUnaQueNoEsDelSimulador409() {
        when(filasDao.porId(99)).thenReturn(Optional.empty());
        assertEquals(404, estado(() -> controller.nota(99, new PeticionNota("x"), logistica, null)));
        FilaPedido shippy = new FilaPedido(8, HOY, "AMZ", "i13128AzulA", null, "402-1", null, "SHIPPYPRO", Canal.AMAZON, 1, null);
        when(filasDao.porId(8)).thenReturn(Optional.of(shippy));
        assertEquals(409, estado(() -> controller.nota(8, new PeticionNota("x"), logistica, null)));
        // Del Simulador pero sin linea de venta (el ERP no sigue ese pedido).
        filas(fila(7, null, null, null, null));
        when(dao.estados(any())).thenReturn(Map.of());
        assertEquals(409, estado(() -> controller.nota(7, new PeticionNota("x"), logistica, null)));
        verify(dao, never()).quererL(anyInt(), any(), any());
    }

    // ---------------------------------------------------------------- OK

    @Test void elOkSinImeiEs409ConElTexto() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(null, linea(7, null, false, null, null));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> controller.ok(7, new PeticionOk(true), logistica, null));
        assertEquals(409, e.getStatusCode().value());
        assertEquals("Para dar el OK hace falta el IMEI", e.getReason());
        verify(dao, never()).quererOk(anyInt(), anyBoolean(), any(), any());
    }

    @Test void elOkSinCuerpoEs400() {
        assertEquals(400, estado(() -> controller.ok(7, new PeticionOk(null), logistica, null)));
    }

    @Test void elOkEnUnPedidoFacturadoEs409() {
        filas(fila(7, IMEI, null, null, null));
        pedidoConLineas(HOY, linea(7, IMEI, false, null, null));
        when(dao.facturadoDeFila(7)).thenReturn(true);
        assertEquals("Este pedido ya está facturado", motivo(() -> controller.ok(7, new PeticionOk(true), logistica, null)));
        verify(dao, never()).quererOk(anyInt(), anyBoolean(), any(), any());
        // Solo la cabecera: no se carga el pedido entero para saberlo.
        verify(dao, never()).pedido(any());
    }

    @Test void unaNotaEnUnPedidoFacturadoEs409() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(HOY, linea(7, null, false, null, null));
        when(dao.facturadoDeFila(7)).thenReturn(true);
        assertEquals("Este pedido ya está facturado", motivo(() -> controller.nota(7, new PeticionNota("Llega 29"), logistica, null)));
        verify(dao, never()).quererL(anyInt(), any(), any());
    }

    @Test void elOkConImeiSeQuiereYQuitarloNoPideImei() {
        filas(fila(7, IMEI, null, null, null), fila(8, null, null, null, null));
        pedidoConLineas(null, linea(7, IMEI, false, null, null), linea(8, null, true, null, null));
        controller.ok(7, new PeticionOk(true), logistica, null);
        verify(dao).quererOk(7, true, 1, AHORA);
        controller.ok(8, new PeticionOk(false), logistica, null);
        verify(dao).quererOk(8, false, 1, AHORA);
    }

    // ---------------------------------------------------------------- espera

    @Test void laEsperaPoneEsperaStockSoloEnLasVivasSinImeiNiMarca() {
        filas(fila(7, null, null, null, null), fila(8, IMEI, null, null, null), fila(9, null, AHORA.minusDays(1), null, null),
                fila(10, null, null, "EN_REVISION", "mirar"));
        when(dao.filasDe(PEDIDO)).thenReturn(List.of(7, 8, 9, 10));
        when(dao.existePedido(PEDIDO)).thenReturn(true);
        when(filasDao.ponerMarca(anyInt(), any(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);
        pedidoConLineas(null, linea(7, null, false, null, null));

        controller.espera(PEDIDO, new PeticionEspera(true), logistica, null);
        verify(dao).espera(PEDIDO, true, 1, AHORA);
        verify(filasDao).ponerMarca(eq(7), eq("ESPERA_STOCK"), eq("En espera (pedido)"), eq(""), eq(1), eq(AHORA));
        verify(filasDao, times(1)).ponerMarca(anyInt(), any(), any(), any(), any(), any());
    }

    @Test void laEsperaSueltaYaLaReservaComoLaPasadaSalvoConLaEtiquetaImpresa() {
        // M-5: sin esperar a la pasada de reservas (~10 min). MARCADA, como la pasada; con etiqueta impresa no (CON_ETIQUETA, la pasada).
        filas(filaReservada(7, "350000000000017", null), filaReservada(8, "350000000000018", AHORA.minusMinutes(5)),
                fila(9, null, null, null, null));
        when(dao.filasDe(PEDIDO)).thenReturn(List.of(7, 8, 9));
        when(dao.existePedido(PEDIDO)).thenReturn(true);
        when(filasDao.ponerMarca(anyInt(), any(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);
        pedidoConLineas(null, linea(7, null, false, null, null));

        controller.espera(PEDIDO, new PeticionEspera(true), logistica, null);
        verify(filasDao).soltarReserva(7, "350000000000017", Reservas.MARCADA, AHORA);
        verify(filasDao, times(1)).soltarReserva(anyInt(), any(), any(), any());
    }

    @Test void siLaMarcaNoSePoneNoSeSueltaLaReserva() {
        filas(filaReservada(7, "350000000000017", null));
        when(dao.filasDe(PEDIDO)).thenReturn(List.of(7));
        when(dao.existePedido(PEDIDO)).thenReturn(true);
        when(filasDao.ponerMarca(anyInt(), any(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.CAMBIADA);
        pedidoConLineas(null, linea(7, null, false, null, null));

        controller.espera(PEDIDO, new PeticionEspera(true), logistica, null);
        verify(filasDao, never()).soltarReserva(anyInt(), any(), any(), any());
    }

    @Test void quitarLaEsperaQuitaSoloLasEsperaStockDelPedido() {
        filas(fila(7, null, null, "ESPERA_STOCK", "En espera (pedido)"), fila(8, null, null, "ESPERA_STOCK", "Llega el lunes"),
                fila(9, null, null, "EN_REVISION", "En espera (pedido)"));
        when(dao.filasDe(PEDIDO)).thenReturn(List.of(7, 8, 9));
        when(dao.existePedido(PEDIDO)).thenReturn(true);
        when(filasDao.ponerMarca(anyInt(), any(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);
        pedidoConLineas(null, linea(7, null, false, null, null));

        controller.espera(PEDIDO, new PeticionEspera(false), logistica, null);
        verify(dao).espera(PEDIDO, false, 1, AHORA);
        verify(filasDao).ponerMarca(eq(7), isNull(), isNull(), eq("ESPERA_STOCK"), eq(1), eq(AHORA));
        verify(filasDao, times(1)).ponerMarca(anyInt(), any(), any(), any(), any(), any());
    }

    @Test void laEsperaDeUnPedidoQueNoExisteEs404YSinCuerpo400() {
        when(dao.existePedido("1")).thenReturn(false);
        assertEquals(404, estado(() -> controller.espera("1", new PeticionEspera(true), logistica, null)));
        assertEquals(400, estado(() -> controller.espera(PEDIDO, new PeticionEspera(null), logistica, null)));
        verify(dao, never()).espera(any(), anyBoolean(), any(), any());
    }

    // ---------------------------------------------------------------- nota del pedido

    @Test void laNotaDelPedidoSeRecortaVaciaEsNulaYMasDe200Es400() {
        when(dao.existePedido(PEDIDO)).thenReturn(true);
        pedidoConLineas(null);
        filas();
        controller.notaPedido(PEDIDO, new PeticionNota("  Llamar antes "), logistica, null);
        verify(dao).notaPedido(PEDIDO, "Llamar antes");
        controller.notaPedido(PEDIDO, new PeticionNota(" "), logistica, null);
        verify(dao).notaPedido(PEDIDO, null);
        assertEquals(400, estado(() -> controller.notaPedido(PEDIDO, new PeticionNota("x".repeat(201)), logistica, null)));
    }

    // ---------------------------------------------------------------- conflictos

    @Test void quedarseConLaHojaConUnImeiLoPoneEnLaFilaYResuelve() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(null, enConflicto(7, "L", IMEI, "Llega 29", null));
        when(filasDao.ponerImei(7, IMEI, null, 1, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        controller.conflicto(7, new PeticionConflicto("HOJA"), logistica, null);
        verify(filasDao).ponerImei(7, IMEI, null, 1, AHORA);
        verify(filasDao).soltarReservasPorPuesto(7, IMEI, 1, AHORA);
        verify(dao).resolver(7, true, AHORA);
    }

    @Test void quedarseConLaHojaConElMismoImeiDeLaFilaNoLoVuelveAPoner() {
        filas(fila(7, IMEI, null, null, null));
        pedidoConLineas(null, enConflicto(7, "L", IMEI, "Llega 29", null));
        controller.conflicto(7, new PeticionConflicto("HOJA"), logistica, null);
        verify(filasDao, never()).ponerImei(anyInt(), any(), any(), any(), any());
        verify(filasDao, never()).soltarReservasPorPuesto(anyInt(), any(), any(), any());
        verify(dao).resolver(7, true, AHORA);
    }

    @Test void siSoltarLasReservasFallaElConflictoSeResuelveIgual() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(null, enConflicto(7, "L", IMEI, null, null));
        when(filasDao.ponerImei(7, IMEI, null, 1, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        when(filasDao.soltarReservasPorPuesto(7, IMEI, 1, AHORA)).thenThrow(new IllegalStateException("x"));
        controller.conflicto(7, new PeticionConflicto("HOJA"), logistica, null);
        verify(dao).resolver(7, true, AHORA);
    }

    @Test void quedarseConLaHojaConUnImeiDuplicadoEs409YNoResuelve() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(null, enConflicto(7, "L", IMEI, null, null));
        ImeiDuplicadoException dup = new ImeiDuplicadoException("402-1", HOY, Canal.AMAZON, false);
        when(filasDao.ponerImei(7, IMEI, null, 1, AHORA)).thenThrow(dup);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> controller.conflicto(7, new PeticionConflicto("HOJA"), logistica, null));
        assertEquals(409, e.getStatusCode().value());
        assertEquals(dup.mensaje(), e.getReason());
        verify(dao, never()).resolver(anyInt(), anyBoolean(), any());
    }

    @Test void quedarseConElErpOConUnaNotaDeLaHojaSoloResuelve() {
        filas(fila(7, null, null, null, null), fila(8, null, null, null, null));
        pedidoConLineas(null, enConflicto(7, "L", IMEI, "Llega 29", null), enConflicto(8, "L", "Llega 30", null, null));
        controller.conflicto(7, new PeticionConflicto("ERP"), logistica, null);
        verify(dao).resolver(7, false, AHORA);
        controller.conflicto(8, new PeticionConflicto("HOJA"), logistica, null);
        verify(dao).resolver(8, true, AHORA);
        verify(filasDao, never()).ponerImei(anyInt(), any(), any(), any(), any());
    }

    /** I3: quedarse con la hoja cuando su L esta vacia (o es una nota) suelta el IMEI de la fila viva: vuelve al stock y la linea
     *  queda abierta para picar otra vez (como quitar el IMEI en Pedidos). */
    @Test void quedarseConLaHojaVaciaSueltaElImeiDeLaFilaViva() {
        filas(fila(7, IMEI, null, null, null));
        pedidoConLineas(null, enConflicto(7, "L", "", IMEI, null));
        when(filasDao.ponerImei(7, null, null, 1, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        controller.conflicto(7, new PeticionConflicto("HOJA"), logistica, null);
        verify(filasDao).ponerImei(7, null, null, 1, AHORA);
        verify(filasDao, never()).soltarReservasPorPuesto(anyInt(), any(), any(), any());
        verify(dao).resolver(7, true, AHORA);
    }

    /** I3: si la fila ya estaba cerrada con el IMEI, se reabre sin el (si solo se le quitara, la siguiente lectura no la
     *  emparejaria y daria de alta la linea otra vez). */
    @Test void quedarseConUnaNotaDeLaHojaReabreLaFilaCerradaSinImei() {
        filas(fila(7, IMEI, AHORA.minusHours(1), null, null));
        pedidoConLineas(null, enConflicto(7, "L", "Llega 30", IMEI, null));
        controller.conflicto(7, new PeticionConflicto("HOJA"), logistica, null);
        verify(filasDao).corregirSimulador(7, null, AHORA);
        verify(filasDao, never()).ponerImei(anyInt(), any(), any(), any(), any());
        verify(dao).resolver(7, true, AHORA);
    }

    /** I5: una linea en error final (agoto los intentos) vuelve a la cola con «Volver a escribir lo del ERP». */
    @Test void volverAEscribirUnaLineaEnErrorFinalLaReintenta() {
        filas(fila(7, IMEI, null, null, null));
        EstadoLinea enError = new EstadoLinea(7, 4, PEDIDO, "i13128AzulA", 1, "", false, IMEI, null, null, AHORA.minusHours(2),
                VentasDAO.MAX_INTENTOS, null, null, null);
        pedidoConLineas(null, enError);
        controller.conflicto(7, new PeticionConflicto("ERP"), logistica, null);
        verify(dao).reintentar(7, AHORA);
        verify(dao, never()).resolver(anyInt(), anyBoolean(), any());
        assertEquals(409, estado(() -> controller.conflicto(7, new PeticionConflicto("HOJA"), logistica, null)));
    }

    @Test void laVistaDiceSiLaLineaEstaEnErrorFinal() {
        EstadoLinea enError = new EstadoLinea(7, 4, PEDIDO, "i13128AzulA", 1, "", false, IMEI, null, null, AHORA.minusHours(2),
                VentasDAO.MAX_INTENTOS, null, null, null);
        EstadoLinea reintentando = new EstadoLinea(8, 4, PEDIDO, "i13128AzulA", 2, "", false, IMEI, null, null, AHORA.minusHours(2),
                VentasDAO.MAX_INTENTOS - 1, null, null, null);
        assertTrue(VentasSimuladorController.linea(vistaDe(7, IMEI), new VentasDAO.LineaAbierta(enError, "x", null, null)).errorVolcado());
        assertFalse(VentasSimuladorController.linea(vistaDe(8, IMEI), new VentasDAO.LineaAbierta(reintentando, "x", null, null)).errorVolcado());
    }

    @Test void unConflictoQueNoHayEs409YUnaEleccionRara400() {
        filas(fila(7, null, null, null, null));
        pedidoConLineas(null, linea(7, null, false, null, null));
        assertEquals(409, estado(() -> controller.conflicto(7, new PeticionConflicto("HOJA"), logistica, null)));
        assertEquals(400, estado(() -> controller.conflicto(7, new PeticionConflicto("AMBOS"), logistica, null)));
        assertEquals(400, estado(() -> controller.conflicto(7, new PeticionConflicto(null), logistica, null)));
        verify(dao, never()).resolver(anyInt(), anyBoolean(), any());
    }

    // ---------------------------------------------------------------- lista

    @Test void laListaJuntaPedidosLineasYFilasYOrdenaPorNumeroDePedido() {
        VentasDAO.PedidoAbierto p1 = new VentasDAO.PedidoAbierto(4, "999", "Cliente Uno SL", HOY, "HOJA", null, "X", "Transferencia",
                null, AHORA, "Llamar", null, false);
        VentasDAO.PedidoAbierto p2 = new VentasDAO.PedidoAbierto(5, "1000", "Cliente Uno SL", HOY, "ERP", "MP-1", null, null, null, null, null, null, false);
        EstadoLinea conImei = new EstadoLinea(7, 4, "999", "i13128AzulA", 1, IMEI, true, null, null, null, null, 0, null, null, null);
        EstadoLinea conNota = new EstadoLinea(8, 4, "999", "i13128AzulA", 2, null, false, "Llega 29", true, AHORA, AHORA, 2, null, null, null);
        EstadoLinea notaHoja = new EstadoLinea(9, 5, "1000", "i13128AzulA", 1, "Llega 30", false, null, null, null, null, 0,
                AHORA, "OK", "M");
        when(dao.abiertos(14, true, HOY)).thenReturn(new VentasDAO.Abiertos(List.of(p1, p2),
                Map.of(4, List.of(new VentasDAO.LineaAbierta(conImei, null, "Tarifa", new BigDecimal("500")),
                                new VentasDAO.LineaAbierta(conNota, "fallo", null, null)),
                        5, List.of(new VentasDAO.LineaAbierta(notaHoja, null, null, null))),
                Map.of(4, List.of(new VentasDAO.Complemento(3, "GLS24", 1, new BigDecimal("5"))))));
        filas(fila(7, IMEI, null, null, null), fila(8, null, null, null, null), fila(9, null, null, null, null));
        when(vista.vistasDe(anyList())).thenAnswer(inv -> inv.<List<FilaPedido>>getArgument(0).stream()
                .map(f -> vistaDe(f.id(), f.imei())).toList());
        when(volcador.estado()).thenReturn(new Volcador.Estado(AHORA, AHORA.minusMinutes(1), null, 2));
        when(dao.pendientesViejas(AHORA.minusMinutes(15))).thenReturn(1);
        LocalDateTime leida = AHORA.minusMinutes(3);
        when(filasDao.ultimaLectura(Set.of(LecturaFilas.OK))).thenReturn(Optional.of(new LecturaGuardada(1, AHORA.minusMinutes(4), leida,
                LecturaFilas.OK, 10, null, null)));

        ListaPedidosVenta l = controller.pedidos(true);

        assertTrue(l.estado().escribir());
        assertEquals(leida, l.estado().ultimaLectura());
        assertEquals(AHORA.minusMinutes(1), l.estado().ultimaPasadaBuena());
        assertEquals(2, l.estado().pendientes());
        assertEquals(1, l.estado().pendientesViejas());
        assertEquals(List.of("1000", "999"), l.pedidos().stream().map(PedidoVentaVista::orderId).toList());
        PedidoVentaVista a = l.pedidos().get(1);
        assertTrue(a.enEspera());
        assertFalse(a.facturado());
        assertEquals("Llamar", a.nota());
        assertEquals(1, a.complementos().size());
        assertEquals("GLS24", a.complementos().get(0).sku());
        LineaVentaVista l7 = a.lineas().get(0), l8 = a.lineas().get(1);
        assertEquals(7, l7.fila().idFila());
        assertNull(l7.nota(), "un IMEI no es nota");
        assertTrue(l7.ok(), "sin OK del ERP manda el de la hoja");
        assertEquals("Tarifa", l7.avisoPrecio());
        assertEquals(new BigDecimal("500"), l7.precio());
        assertEquals("Llega 29", l8.nota());
        assertTrue(l8.ok());
        assertTrue(l8.pendiente());
        assertEquals(2, l8.intentos());
        assertEquals("fallo", l8.ultimoError());
        assertNull(l8.conflictoColumna());
        LineaVentaVista l9 = l.pedidos().get(0).lineas().get(0);
        assertEquals("Llega 30", l9.nota(), "sin L del ERP, la nota de la hoja");
        assertEquals("M", l9.conflictoColumna());
        assertEquals("OK", l9.conflictoHoja());
        assertEquals("", l9.conflictoErp());
    }

    // ---------------------------------------------------------------- entrega 2: crear, editar, quitar, cancelar, catalogo

    private static VentaFila vfila(int idVFila, Integer idFila, String sku, int cantidad, VentaFila.EstadoFila estado, String skuHoja,
                                   Integer cantidadHoja) {
        return new VentaFila(idVFila, 4, PEDIDO, idFila, sku, cantidad, idVFila, estado, skuHoja, cantidadHoja, null, 0, null);
    }

    private static VentasDAO.PedidoAbierto cabeceraErp(LocalDate facturadoEn, boolean cancelado) {
        return new VentasDAO.PedidoAbierto(4, PEDIDO, "Cliente Uno SL", HOY, "ERP", null, null, null, facturadoEn, null, null, "6604", cancelado);
    }

    /** Un pedido del ERP con una linea por cada Pedido_fila 7, 8 y 9 y las filas de la hoja y complementos dados. */
    private void pedidoErp(VentasDAO.PedidoAbierto cab, List<VentaFila> vfilas, List<VentasDAO.Complemento> leidos, EstadoLinea... lineas) {
        List<VentasDAO.LineaAbierta> l = new ArrayList<>();
        for (EstadoLinea e : lineas) l.add(new VentasDAO.LineaAbierta(e, null, null, null));
        when(dao.pedido(PEDIDO)).thenReturn(new VentasDAO.Abiertos(List.of(cab), Map.of(4, l), Map.of(4, leidos)));
        when(dao.pedidoPorId(4)).thenReturn(new VentasDAO.Abiertos(List.of(cab), Map.of(4, l), Map.of(4, leidos)));
        when(dao.filasDeVenta(4)).thenReturn(vfilas);
        when(vista.vistasDe(anyList())).thenAnswer(inv -> inv.<List<FilaPedido>>getArgument(0).stream()
                .map(f -> vistaDe(f.id(), f.imei())).toList());
        filas(fila(7, null, null, null, null), fila(8, null, null, null, null), fila(9, null, null, null, null), fila(10, null, null, null, null));
    }

    private static final List<LineaPedidoVenta> LINEAS = List.of(new LineaPedidoVenta(null, "i13128AzulA", 2), new LineaPedidoVenta(null, "GLS24", 1));

    @Test void crearLlamaAlServicioConLoRecibidoYDevuelveElPedidoNuevo() {
        when(alta.crear("Cliente Uno SL", LINEAS, 1)).thenReturn(new AltaPedidos.Creado(4, PEDIDO));
        pedidoErp(cabeceraErp(null, false), List.of(vfila(1, 7, "i13128AzulA", 1, VentaFila.EstadoFila.CREAR, null, null)), List.of(), linea(7, null, false, null, null));
        PedidoVentaVista v = controller.crear(new PeticionPedidoVenta("Cliente Uno SL", LINEAS), logistica, null);
        assertEquals(PEDIDO, v.orderId());
        verify(alta).crear("Cliente Uno SL", LINEAS, 1);
    }

    @Test void crearConLaMismaClaveNoCreaDosPedidos() {
        when(alta.crear(any(), any(), any())).thenReturn(new AltaPedidos.Creado(4, PEDIDO));
        pedidoErp(cabeceraErp(null, false), List.of(vfila(1, 7, "i13128AzulA", 1, VentaFila.EstadoFila.CREAR, null, null)), List.of(), linea(7, null, false, null, null));
        PeticionPedidoVenta req = new PeticionPedidoVenta("Cliente Uno SL", LINEAS);
        PedidoVentaVista a = controller.crear(req, logistica, "clave-1");
        PedidoVentaVista b = controller.crear(req, logistica, "clave-1");
        assertEquals(a, b);
        verify(alta, times(1)).crear(any(), any(), any());
        assertEquals(422, estado(() -> controller.crear(new PeticionPedidoVenta("Otro", LINEAS), logistica, "clave-1")));
    }

    @Test void editarLlamaAlServicioConLoRecibidoSinElCliente() {
        when(alta.editar(any(), any(), any())).thenReturn(4);
        pedidoErp(cabeceraErp(null, false), List.of(), List.of(), linea(7, null, false, null, null));
        controller.editar(PEDIDO, new PeticionPedidoVenta("ignorado", LINEAS), logistica, null);
        verify(alta).editar(PEDIDO, LINEAS, 1);
    }

    @Test void editarConLaMismaClaveEditaUnaVez() {
        when(alta.editar(any(), any(), any())).thenReturn(4);
        pedidoErp(cabeceraErp(null, false), List.of(), List.of(), linea(7, null, false, null, null));
        PeticionPedidoVenta req = new PeticionPedidoVenta(null, LINEAS);
        controller.editar(PEDIDO, req, logistica, "k");
        controller.editar(PEDIDO, req, logistica, "k");
        verify(alta, times(1)).editar(PEDIDO, LINEAS, 1);
    }

    @Test void quitarLlamaAlServicioYUnaRepeticionNoLoRepite() {
        when(alta.quitar(PEDIDO, 12, 1)).thenReturn(4);
        pedidoErp(cabeceraErp(null, false), List.of(), List.of(), linea(7, null, false, null, null));
        controller.quitar(PEDIDO, 12, logistica, "k");
        controller.quitar(PEDIDO, 12, logistica, "k");
        verify(alta, times(1)).quitar(PEDIDO, 12, 1);
    }

    /** Important-2 (2.ª ronda): quitar la última línea de un pedido nunca escrito lo cancela y suelta su número: la vista se lee por
     *  su ID_VENTA (por el número de antes ya no está) y sale con la lápida, sin poder editarse. Igual al editar. */
    @Test void quitarOEditarDevuelveElPedidoLeidoPorSuIdAunqueYaNoTengaEseNumero() {
        String lapida = VentasDAO.lapida(PEDIDO, 4);
        VentasDAO.PedidoAbierto cancelado = new VentasDAO.PedidoAbierto(4, lapida, "Cliente Uno SL", HOY, "ERP", null, null, null, null,
                null, null, PEDIDO, true);
        when(dao.pedido(PEDIDO)).thenReturn(new VentasDAO.Abiertos(List.of(), Map.of(), Map.of()));
        when(dao.pedidoPorId(4)).thenReturn(new VentasDAO.Abiertos(List.of(cancelado), Map.of(), Map.of()));
        when(alta.quitar(PEDIDO, 12, 1)).thenReturn(4);
        when(alta.editar(any(), any(), any())).thenReturn(4);
        PedidoVentaVista q = controller.quitar(PEDIDO, 12, logistica, null);
        assertEquals(lapida, q.orderId());
        assertEquals(PEDIDO, q.numeroCambiadoDe());
        assertFalse(q.editable());
        assertEquals(lapida, controller.editar(PEDIDO, new PeticionPedidoVenta(null, LINEAS), logistica, null).orderId());
    }

    @Test void cancelarSinLineasQueQuedenDa204() {
        when(alta.cancelar(PEDIDO, 1)).thenReturn(0);
        ResponseEntity<PedidoVentaVista> r = controller.cancelar(PEDIDO, logistica, null);
        assertEquals(204, r.getStatusCode().value());
        assertNull(r.getBody());
    }

    @Test void cancelarConLineasConOkOImeiDa200ConElPedido() {
        when(alta.cancelar(PEDIDO, 1)).thenReturn(1);
        pedidoErp(cabeceraErp(null, false), List.of(vfila(1, 7, "i13128AzulA", 1, VentaFila.EstadoFila.EN_HOJA, "i13128AzulA", 1)), List.of(),
                linea(7, null, false, null, null));
        ResponseEntity<PedidoVentaVista> r = controller.cancelar(PEDIDO, logistica, null);
        assertEquals(200, r.getStatusCode().value());
        assertEquals(PEDIDO, r.getBody().orderId());
    }

    @Test void cancelarConLaMismaClaveCancelaUnaVez() {
        when(alta.cancelar(PEDIDO, 1)).thenReturn(0);
        controller.cancelar(PEDIDO, logistica, "k");
        controller.cancelar(PEDIDO, logistica, "k");
        verify(alta, times(1)).cancelar(PEDIDO, 1);
    }

    @Test void conLaFase2ApagadaLasEscriturasNuevasSon409SinTocarElServicio() {
        VentasSimuladorController apagado = controller(false);
        PeticionPedidoVenta req = new PeticionPedidoVenta("Cliente Uno SL", LINEAS);
        assertEquals(409, estado(() -> apagado.crear(req, logistica, null)));
        assertEquals(409, estado(() -> apagado.editar(PEDIDO, req, logistica, null)));
        assertEquals(409, estado(() -> apagado.quitar(PEDIDO, 1, logistica, null)));
        assertEquals(409, estado(() -> apagado.cancelar(PEDIDO, logistica, null)));
        assertEquals(409, estado(() -> apagado.catalogo()));
        verifyNoInteractions(alta, dao);
    }

    @Test void laVistaDeUnPedidoDelErpEsEditableYLlevaIdVFila() {
        pedidoErp(cabeceraErp(null, false), List.of(
                        vfila(11, 7, "i13128AzulA", 1, VentaFila.EstadoFila.EN_HOJA, "i13128AzulA", 1),
                        vfila(12, 8, "i13128AzulA", 1, VentaFila.EstadoFila.CREAR, null, null),
                        vfila(13, 9, "i13128AzulA", 1, VentaFila.EstadoFila.BORRAR, "i13128AzulA", 1),
                        vfila(14, 10, "i13128AzulA", 1, VentaFila.EstadoFila.BORRADA, "i13128AzulA", 1)), List.of(),
                linea(7, null, false, null, null), linea(8, null, false, null, null), linea(9, null, false, null, null),
                linea(10, null, false, null, null));
        PedidoVentaVista v = controller.pedidoVista(PEDIDO);
        assertTrue(v.editable());
        assertEquals("6604", v.numeroCambiadoDe());
        assertEquals(3, v.lineas().size(), "la BORRADA no sale");
        LineaVentaVista a = v.lineas().get(0), b = v.lineas().get(1), c = v.lineas().get(2);
        assertEquals(11, a.idVFila());
        assertFalse(a.porCrear());
        assertFalse(a.porBorrar());
        assertEquals(12, b.idVFila());
        assertTrue(b.porCrear());
        assertEquals(13, c.idVFila());
        assertTrue(c.porBorrar());
    }

    @Test void unPedidoQueNoEsDelErpOEstaFacturadoNoEsEditableYSusLineasNoTienenIdVFila() {
        pedidoConLineas(null, linea(7, null, false, null, null));
        filas(fila(7, null, null, null, null));
        PedidoVentaVista hoja = controller.pedidoVista(PEDIDO);
        assertFalse(hoja.editable());
        assertNull(hoja.lineas().get(0).idVFila());
        verify(dao, never()).filasDeVenta(anyInt());

        pedidoErp(cabeceraErp(HOY, false), List.of(vfila(11, 7, "i13128AzulA", 1, VentaFila.EstadoFila.EN_HOJA, null, null)), List.of(),
                linea(7, null, false, null, null));
        assertFalse(controller.pedidoVista(PEDIDO).editable(), "facturado");
        pedidoErp(cabeceraErp(null, true), List.of(), List.of(), linea(7, null, false, null, null));
        assertFalse(controller.pedidoVista(PEDIDO).editable(), "cancelado");
    }

    @Test void unComplementoPorCrearSaleEnLaVista() {
        pedidoErp(cabeceraErp(null, false), List.of(vfila(11, 7, "i13128AzulA", 1, VentaFila.EstadoFila.CREAR, null, null),
                        vfila(12, null, "GLS24", 2, VentaFila.EstadoFila.CREAR, null, null)), List.of(), linea(7, null, false, null, null));
        List<ComplementoVista> c = controller.pedidoVista(PEDIDO).complementos();
        assertEquals(1, c.size());
        assertEquals("GLS24", c.get(0).sku());
        assertEquals(2, c.get(0).cantidad());
        assertEquals(12, c.get(0).idVFila());
        assertTrue(c.get(0).porCrear());
    }

    @Test void unComplementoYaEnLaHojaQueLaLecturaTraeNoSaleDosVecesYLlevaSuIdVFila() {
        VentasDAO.Complemento leido = new VentasDAO.Complemento(30, "GLS24", 2, new BigDecimal("5"));
        VentasDAO.Complemento ajeno = new VentasDAO.Complemento(31, "Envio", 1, null);
        pedidoErp(cabeceraErp(null, false), List.of(vfila(12, null, "GLS24", 2, VentaFila.EstadoFila.EN_HOJA, "gls24", 2),
                        vfila(13, null, "12M10", 1, VentaFila.EstadoFila.EN_HOJA, "12M10", 1),
                        vfila(14, null, "GLS72", 1, VentaFila.EstadoFila.BORRAR, "GLS72", 1)), List.of(leido, ajeno), linea(7, null, false, null, null));
        List<ComplementoVista> c = controller.pedidoVista(PEDIDO).complementos();
        assertEquals(3, c.size(), "GLS24, el 12M10 aun sin leer y el ajeno; el GLS72 por borrar no sale");
        ComplementoVista gls = c.stream().filter(x -> x.sku().equals("GLS24")).findFirst().orElseThrow();
        assertEquals(12, gls.idVFila());
        assertFalse(gls.porCrear());
        assertEquals(new BigDecimal("5"), gls.precio());
        assertEquals(13, c.stream().filter(x -> x.sku().equals("12M10")).findFirst().orElseThrow().idVFila());
        assertNull(c.stream().filter(x -> x.sku().equals("Envio")).findFirst().orElseThrow().idVFila());
    }

    @Test void elCatalogoTraeMovilesComplementosYClientesSinExcluidos() {
        when(dao.skusRecientes(HOY.minusDays(180))).thenReturn(List.of("i13128AzulA", "i14128NegroA"));
        when(dao.clientes(List.of("Cliente Excluido SL"))).thenReturn(List.of("Cliente Uno SL", "Cliente Dos SL"));
        VentasSimuladorController conExcluidos = new VentasSimuladorController(
                new AjustesVentas(true, "Cliente Excluido SL", "Marketplace B2B SL", "hoja", "Registro actividad"),
                dao, filasDao, vista, volcador, new RegistroIdempotencia(), alta, clock);
        CatalogoVentas c = conExcluidos.catalogo();
        assertEquals(List.of("i13128AzulA", "i14128NegroA"), c.moviles());
        assertEquals(List.of("GLS24", "GLS72", "12M10", "BoxIphoneSmall"), c.complementos());
        assertEquals(List.of("Cliente Uno SL", "Cliente Dos SL"), c.clientes());
    }

    @Test void siLaVistaFallaTrasCrearElReintentoConLaMismaClaveNoCreaOtroPedido() {
        when(alta.crear(any(), any(), any())).thenReturn(new AltaPedidos.Creado(4, PEDIDO));
        pedidoErp(cabeceraErp(null, false), List.of(vfila(1, 7, "i13128AzulA", 1, VentaFila.EstadoFila.CREAR, null, null)), List.of(), linea(7, null, false, null, null));
        VentasDAO.Abiertos ok = dao.pedido(PEDIDO);
        when(dao.pedidoPorId(4)).thenThrow(new IllegalStateException("fallo de la base")).thenReturn(ok);
        PeticionPedidoVenta req = new PeticionPedidoVenta("Cliente Uno SL", LINEAS);
        assertThrows(IllegalStateException.class, () -> controller.crear(req, logistica, "k"));
        PedidoVentaVista v = controller.crear(req, logistica, "k");
        assertEquals(PEDIDO, v.orderId());
        verify(alta, times(1)).crear(any(), any(), any());
    }

    @Test void siLaVistaFallaTrasEditarElReintentoConLaMismaClaveNoEditaDeNuevo() {
        when(alta.editar(any(), any(), any())).thenReturn(4);
        pedidoErp(cabeceraErp(null, false), List.of(), List.of(), linea(7, null, false, null, null));
        VentasDAO.Abiertos ok = dao.pedidoPorId(4);
        when(dao.pedidoPorId(4)).thenThrow(new IllegalStateException("fallo de la base")).thenReturn(ok);
        PeticionPedidoVenta req = new PeticionPedidoVenta(null, LINEAS);
        assertThrows(IllegalStateException.class, () -> controller.editar(PEDIDO, req, logistica, "k"));
        assertEquals(PEDIDO, controller.editar(PEDIDO, req, logistica, "k").orderId());
        verify(alta, times(1)).editar(PEDIDO, LINEAS, 1);
    }

    @Test void siLaVistaFallaTrasQuitarOCancelarElReintentoNoRepiteLaEscritura() {
        when(alta.cancelar(PEDIDO, 1)).thenReturn(1);
        when(alta.quitar(PEDIDO, 12, 1)).thenReturn(4);
        pedidoErp(cabeceraErp(null, false), List.of(), List.of(), linea(7, null, false, null, null));
        VentasDAO.Abiertos ok = dao.pedido(PEDIDO);
        when(dao.pedidoPorId(4)).thenThrow(new IllegalStateException("x")).thenReturn(ok);
        assertThrows(IllegalStateException.class, () -> controller.quitar(PEDIDO, 12, logistica, "q"));
        controller.quitar(PEDIDO, 12, logistica, "q");
        verify(alta, times(1)).quitar(PEDIDO, 12, 1);
        when(dao.pedido(PEDIDO)).thenThrow(new IllegalStateException("x")).thenReturn(ok);
        assertThrows(IllegalStateException.class, () -> controller.cancelar(PEDIDO, logistica, "c"));
        assertEquals(200, controller.cancelar(PEDIDO, logistica, "c").getStatusCode().value());
        verify(alta, times(1)).cancelar(PEDIDO, 1);
    }

    @Test void unComplementoBorradaNoConsumeLaParejaLeida() {
        VentasDAO.Complemento leido = new VentasDAO.Complemento(30, "GLS24", 1, new BigDecimal("5"));
        pedidoErp(cabeceraErp(null, false), List.of(vfila(12, null, "GLS24", 1, VentaFila.EstadoFila.BORRADA, "GLS24", 1)), List.of(leido),
                linea(7, null, false, null, null));
        List<ComplementoVista> c = controller.pedidoVista(PEDIDO).complementos();
        assertEquals(1, c.size(), "el de la hoja puesto a mano sigue saliendo");
        assertNull(c.get(0).idVFila());
        assertEquals("GLS24", c.get(0).sku());
    }

    // ---- I-3: el conflicto o el error de la fila del ERP, en la vista ----

    private static VentaFila conAviso(int idVFila, Integer idFila, String sku, VentaFila.EstadoFila estado, boolean pendiente, int intentos,
                                      String col, String hoja, String error) {
        return new VentaFila(idVFila, 4, PEDIDO, idFila, sku, 1, idVFila, estado, sku, 1, pendiente ? HOY.atStartOfDay() : null,
                intentos, col == null ? null : HOY.atStartOfDay(), col, hoja, error);
    }

    @Test void unaLineaConSuFilaDelErpEnConflictoLlevaElAviso() {
        pedidoErp(cabeceraErp(null, false), List.of(conAviso(11, 7, "i13128AzulA", VentaFila.EstadoFila.EN_HOJA, true, 0, "G", "i14128NegroA",
                null)), List.of(), linea(7, null, false, null, null));
        String aviso = controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja();
        assertNotNull(aviso);
        assertTrue(aviso.contains("columna G"), aviso);
        assertFalse(aviso.contains("i14128NegroA"), "sin lo que hay en la hoja");
    }

    @Test void unaPosibleFilaEquivocadaDiceLaFila() {
        pedidoErp(cabeceraErp(null, false), List.of(conAviso(11, 7, "i13128AzulA", VentaFila.EstadoFila.BORRAR, true, 0, "*", "41", null)),
                List.of(), linea(7, null, false, null, null));
        String aviso = controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja();
        assertTrue(aviso.contains("fila equivocada") && aviso.contains("41"), aviso);
    }

    /** Minor-2 (2.ª ronda): con la fila escrita y la de su marca, el aviso dice las dos. */
    @Test void unaPosibleFilaEquivocadaDiceLaFilaEscritaYLaDeSuMarca() {
        pedidoErp(cabeceraErp(null, false), List.of(conAviso(11, 7, "i13128AzulA", VentaFila.EstadoFila.BORRAR, true, 0, "*", "41/43",
                null)), List.of(), linea(7, null, false, null, null));
        String aviso = controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja();
        assertTrue(aviso.contains("fila equivocada") && aviso.contains("se escribió en la fila 41")
                && aviso.contains("la fila del ERP está en la 43"), aviso);
    }

    /** Minor-1 (2.ª ronda): el conflicto en la L o la M de una línea quitada dice qué hacer para salir de él. */
    @Test void unConflictoEnLaLOLaMDeUnaLineaQuitadaDiceQueHacer() {
        pedidoErp(cabeceraErp(null, false), List.of(conAviso(11, 7, "i13128AzulA", VentaFila.EstadoFila.BORRAR, true, 0, "L", "", null)),
                List.of(), linea(7, null, false, null, null));
        String l = controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja();
        assertTrue(l.contains("columna L") && l.contains("quita antes el IMEI") && l.contains("vuelve a quitar la línea"), l);

        pedidoErp(cabeceraErp(null, false), List.of(conAviso(11, 7, "i13128AzulA", VentaFila.EstadoFila.BORRAR, true, 0, "M", "", null)),
                List.of(), linea(7, null, false, null, null));
        String m = controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja();
        assertTrue(m.contains("columna M") && m.contains("quita antes el OK") && m.contains("vuelve a quitar la línea"), m);
    }

    @Test void unaLineaConErrorFinalOReintentandoLlevaElUltimoError() {
        pedidoErp(cabeceraErp(null, false), List.of(conAviso(11, 7, "i13128AzulA", VentaFila.EstadoFila.CREAR, true, VentasDAO.MAX_INTENTOS,
                null, null, "No se encuentra el pedido de esta fila en el ERP")), List.of(), linea(7, null, false, null, null));
        String fin = controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja();
        assertTrue(fin.startsWith("No se pudo escribir en el Simulador") && fin.contains("No se encuentra el pedido"), fin);

        pedidoErp(cabeceraErp(null, false), List.of(conAviso(11, 7, "i13128AzulA", VentaFila.EstadoFila.CREAR, true, 2,
                null, null, "Escrito pero no se confirma")), List.of(), linea(7, null, false, null, null));
        String reintento = controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja();
        assertTrue(reintento.startsWith("Se reintenta") && reintento.contains("Escrito pero no se confirma"), reintento);
    }

    @Test void sinConflictoNiErrorNoHayAviso() {
        pedidoErp(cabeceraErp(null, false), List.of(conAviso(11, 7, "i13128AzulA", VentaFila.EstadoFila.EN_HOJA, false, 0, null, null,
                "Escrito pero no se confirma")), List.of(), linea(7, null, false, null, null));
        // ya escrita (sin pendiente): el error viejo no se enseña
        assertNull(controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja());
        pedidoConLineas(null, linea(7, null, false, null, null));
        filas(fila(7, null, null, null, null));
        assertNull(controller.pedidoVista(PEDIDO).lineas().get(0).avisoHoja(), "pedido que no es del ERP");
    }

    /** Un complemento por borrar no sale, salvo que esté en conflicto o en error final: así se ve y se puede volver a quitar. */
    @Test void unComplementoPorBorrarEnConflictoSaleConSuAviso() {
        pedidoErp(cabeceraErp(null, false), List.of(conAviso(12, null, "GLS24", VentaFila.EstadoFila.BORRAR, true, 0, "H", "3", null),
                conAviso(13, null, "GLS72", VentaFila.EstadoFila.BORRAR, true, 1, null, null, "Escrito pero no se confirma"),
                conAviso(14, null, "12M10", VentaFila.EstadoFila.EN_HOJA, true, 0, "G", "12M20", null)), List.of(),
                linea(7, null, false, null, null));
        List<ComplementoVista> c = controller.pedidoVista(PEDIDO).complementos();
        assertEquals(List.of("GLS24", "12M10"), c.stream().map(ComplementoVista::sku).toList());
        assertTrue(c.get(0).avisoHoja().contains("columna H"), c.get(0).avisoHoja());
        assertTrue(c.get(1).avisoHoja().contains("columna G"), c.get(1).avisoHoja());
    }

    /** Minor-4 (2.ª ronda): un complemento por borrar que sale en la vista (atascado) lo dice con porBorrar; los demás no. */
    /** Minor-6 (2.ª ronda): una línea quitada que se atasca porque no se encuentra su marca dice cómo salir: volver a quitarla. */
    @Test void unaQuitadaSinMarcaEnErrorFinalDiceQueSePuedeVolverAQuitar() {
        VentaFila vf = new VentaFila(12, 4, PEDIDO, 7, "i13128AzulA", 1, 1, VentaFila.EstadoFila.BORRAR, "i13128AzulA", 1, AHORA,
                VentasDAO.MAX_INTENTOS, null, null, null, Volcador.MSG_MARCA_PERDIDA);
        String aviso = VentasSimuladorController.avisoHoja(vf);
        assertTrue(aviso.startsWith("No se pudo escribir en el Simulador: " + Volcador.MSG_MARCA_PERDIDA), aviso);
        assertTrue(aviso.contains("vuelve a quitar la línea"), aviso);
        VentaFila reintento = new VentaFila(12, 4, PEDIDO, 7, "i13128AzulA", 1, 1, VentaFila.EstadoFila.BORRAR, "i13128AzulA", 1, AHORA,
                1, null, null, null, Volcador.MSG_MARCA_PERDIDA);
        assertFalse(VentasSimuladorController.avisoHoja(reintento).contains("vuelve a quitar"));
    }

    @Test void unComplementoPorBorrarSaleConPorBorrar() {
        pedidoErp(cabeceraErp(null, false), List.of(conAviso(12, null, "GLS24", VentaFila.EstadoFila.BORRAR, true, 0, "H", "3", null),
                conAviso(14, null, "12M10", VentaFila.EstadoFila.EN_HOJA, false, 0, null, null, null),
                conAviso(15, null, "GLS72", VentaFila.EstadoFila.CREAR, true, 0, null, null, null)), List.of(),
                linea(7, null, false, null, null));
        List<ComplementoVista> c = controller.pedidoVista(PEDIDO).complementos();
        assertEquals(List.of("GLS24", "12M10", "GLS72"), c.stream().map(ComplementoVista::sku).toList());
        assertTrue(c.get(0).porBorrar());
        assertFalse(c.get(1).porBorrar());
        assertFalse(c.get(2).porBorrar());
        assertTrue(c.get(2).porCrear());
    }

    /** m-5: la repetición de crear con la misma clave tras renumerar el pedido devuelve el pedido creado con su número nuevo (se
     *  lee por su ID_VENTA, no por el número que tenía al crearlo). */
    @Test void crearRepetidoTrasRenumerarDevuelveElPedidoConSuNumeroNuevo() {
        when(alta.crear(any(), any(), any())).thenReturn(new AltaPedidos.Creado(4, PEDIDO));
        pedidoErp(cabeceraErp(null, false), List.of(vfila(1, 7, "i13128AzulA", 1, VentaFila.EstadoFila.CREAR, null, null)), List.of(),
                linea(7, null, false, null, null));
        PeticionPedidoVenta req = new PeticionPedidoVenta("Cliente Uno SL", LINEAS);
        assertEquals(PEDIDO, controller.crear(req, logistica, "k").orderId());
        // el volcador lo renumera a 6699; el número viejo ya no es suyo
        VentasDAO.PedidoAbierto renumerado = new VentasDAO.PedidoAbierto(4, "6699", "Cliente Uno SL", HOY, "ERP", null, null, null, null,
                null, null, PEDIDO, false);
        when(dao.pedidoPorId(4)).thenReturn(new VentasDAO.Abiertos(List.of(renumerado), Map.of(), Map.of()));
        when(dao.pedido(PEDIDO)).thenReturn(new VentasDAO.Abiertos(List.of(), Map.of(), Map.of()));

        assertEquals("6699", controller.crear(req, logistica, "k").orderId());
        verify(alta, times(1)).crear(any(), any(), any());
    }
}
