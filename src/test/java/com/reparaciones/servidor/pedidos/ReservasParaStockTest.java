package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.ReservaMovil;
import org.junit.jupiter.api.Test;
import com.reparaciones.servidor.nsys.AvisoReserva;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** La reserva de cada movil para «Ver reservados» del stock (1.1.0). Datos inventados. */
class ReservasParaStockTest {

    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 2, 9, 14);

    private static ReservaMovil reserva(String canal, String pedido, String plataforma, LocalDateTime asociadaEn) {
        return ReservasParaStock.reserva(canal, pedido, plataforma, asociadaEn, T, null, null, null);
    }

    @Test void unaWebDiceElClienteYElPedido() {
        assertEquals(new ReservaMovil("10482", "Cliente Uno", "PARTICULARES", T, null),
                reserva("PARTICULARES", "10482", " Cliente Uno ", null));
    }

    @Test void unaWebSinClienteLoDejaNulo() {
        assertNull(reserva("DISTRIBUIDORES", "10490", "  ", null).cliente());
    }

    @Test void amazonNoTieneClienteYSinAsociarTampocoPedido() {
        assertEquals(new ReservaMovil(null, null, "AMAZON", T, null), reserva("AMAZON", "402-1111111-2222222", "AMZ", null));
        assertEquals(new ReservaMovil("402-1111111-2222222", null, "AMAZON_STOCKROOM", T, null),
                reserva("AMAZON_STOCKROOM", "402-1111111-2222222", "FNSK", T.minusDays(1)));
    }

    @Test void unOkSinNadaNoTraeAvisoNiUnNivelNulo() {
        assertNull(ReservasParaStock.aviso("OK", null, null));
        assertNull(ReservasParaStock.aviso("OK", null, new DetalleAviso(null, false, false, null, List.of())));
        assertNull(ReservasParaStock.aviso(null, "COLOR", new DetalleAviso(null, false, false, "Rojo", List.of())));
    }

    @Test void unOkConNaTraeAviso() {
        assertEquals(new AvisoReserva("OK", null, null, true, false, null),
                ReservasParaStock.aviso("OK", null, new DetalleAviso(null, true, false, null, List.of())));
    }

    @Test void unMalTraeMotivoYDato() {
        assertEquals(new AvisoReserva("MAL", "COLOR", null, false, false, "Rojo"),
                ReservasParaStock.aviso("MAL", "COLOR", new DetalleAviso(null, false, false, "Rojo", List.of())));
        assertEquals(new AvisoReserva("MAL", "COLOR", null, false, false, null), ReservasParaStock.aviso("MAL", "COLOR", null));
    }

    @Test void laReservaLlevaElAvisoDeSuFila() {
        assertEquals("MAL", ReservasParaStock.reserva("PARTICULARES", "10482", "Cliente Uno", null, T, "MAL", "COLOR", null).aviso().nivel());
    }

    private static FilaPedido fila(int id, String imei, String reservado, String canal, String pedido, String plataforma, LocalDateTime desde) {
        return new FilaPedido(id, T.toLocalDate(), plataforma, "SKU", imei, pedido, null, "SHIPPYPRO", Canal.valueOf(canal), null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                reservado, desde, null);
    }

    private static FilaVista vista(FilaPedido f, String nivel, boolean na) {
        return new FilaVista(f.id(), f.fecha(), f.plataforma(), null, f.imei(), f.pedido(), null, "PENDIENTE", true, null, null, null, null,
                false, nivel, null, null, null, f.canal().name(),
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, na ? new DetalleAviso(null, true, false, null, List.of()) : null);
    }

    @Test void porClaveDaUnaReservaPorImeiConSuAvisoYGanaLaMasAntigua() {
        FilasDAO dao = mock(FilasDAO.class);
        VistaFilas vistas = mock(VistaFilas.class);
        FilaPedido nueva = fila(1, "", "350000000000001", "PARTICULARES", "10499", "Cliente Dos", T);
        FilaPedido vieja = fila(2, null, "350000000000001", "PARTICULARES", "10482", "Cliente Uno", T.minusHours(2));
        FilaPedido amazon = fila(3, "", "350000000000002", "AMAZON", "402-1111111-2222222", "AMZ", T);
        FilaPedido esperando = fila(4, "", null, "PARTICULARES", "10500", "Cliente Tres", null);
        FilaPedido conImei = fila(5, "350000000000009", "350000000000009", "PARTICULARES", "10501", "Cliente Cuatro", T);
        when(dao.conReservaOEsperando()).thenReturn(List.of(nueva, vieja, amazon, esperando, conImei));
        when(vistas.vistasDe(anyList())).thenAnswer(inv -> ((List<FilaPedido>) inv.getArgument(0)).stream()
                .map(f -> vista(f, "OK", f.id() == 2)).toList());

        Map<String, ReservaMovil> r = new ReservasParaStock(dao, vistas).porClave();

        assertEquals(2, r.size());
        assertEquals("10482", r.get("350000000000001").pedido());
        assertTrue(r.get("350000000000001").aviso().na());
        assertEquals("AMAZON", r.get("350000000000002").canal());
        assertNull(r.get("350000000000002").aviso());
    }

    @Test void siElAvisoFallaLasReservasVanSinAviso() {
        FilasDAO dao = mock(FilasDAO.class);
        VistaFilas vistas = mock(VistaFilas.class);
        FilaPedido f = fila(1, "", "350000000000001", "PARTICULARES", "10499", "Cliente Dos", T);
        when(dao.conReservaOEsperando()).thenReturn(List.of(f));
        when(vistas.vistasDe(anyList())).thenThrow(new IllegalStateException("fallo de prueba"));

        Map<String, ReservaMovil> r = new ReservasParaStock(dao, vistas).porClave();

        assertEquals(1, r.size());
        assertEquals("10499", r.get("350000000000001").pedido());
        assertNull(r.get("350000000000001").aviso());
    }
}
