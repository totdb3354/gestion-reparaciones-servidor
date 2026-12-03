package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.ReservaMovil;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** La reserva de cada movil para «Ver reservados» del stock (1.1.0). Datos inventados. */
class ReservasParaStockTest {

    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 2, 9, 14);

    @Test void unaWebDiceElClienteYElPedido() {
        assertEquals(new ReservaMovil("10482", "Cliente Uno", "PARTICULARES", T),
                ReservasParaStock.reserva("PARTICULARES", "10482", " Cliente Uno ", null, T));
    }

    @Test void unaWebSinClienteLoDejaNulo() {
        assertNull(ReservasParaStock.reserva("DISTRIBUIDORES", "10490", "  ", null, T).cliente());
    }

    @Test void amazonNoTieneClienteYSinAsociarTampocoPedido() {
        assertEquals(new ReservaMovil(null, null, "AMAZON", T), ReservasParaStock.reserva("AMAZON", "402-1111111-2222222", "AMZ", null, T));
        assertEquals(new ReservaMovil("402-1111111-2222222", null, "AMAZON_STOCKROOM", T),
                ReservasParaStock.reserva("AMAZON_STOCKROOM", "402-1111111-2222222", "FNSK", T.minusDays(1), T));
    }

    @Test void elDaoDaUnaReservaPorImeiYGanaLaMasAntigua() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doAnswer(inv -> {
            RowCallbackHandler h = inv.getArgument(1);
            h.processRow(fila("350000000000001", "PARTICULARES", "10482", "Cliente Uno", T.minusHours(2)));
            h.processRow(fila("350000000000001", "PARTICULARES", "10499", "Cliente Dos", T));
            h.processRow(fila("350000000000002", "AMAZON", "402-1111111-2222222", "AMZ", T));
            return null;
        }).when(jdbc).query(eq(FilasDAO.SQL_RESERVAS_PARA_STOCK), any(RowCallbackHandler.class));

        Map<String, ReservaMovil> r = new FilasDAO(jdbc).reservasParaStock();

        assertEquals(2, r.size());
        assertEquals("10482", r.get("350000000000001").pedido());
        assertEquals("AMAZON", r.get("350000000000002").canal());
        assertTrue(FilasDAO.SQL_RESERVAS_PARA_STOCK.contains("WHERE IMEI_RESERVADO IS NOT NULL AND (IMEI IS NULL OR IMEI = '') ORDER BY RESERVADA_EN, ID_FILA"));
    }

    private static ResultSet fila(String imei, String canal, String pedido, String plataforma, LocalDateTime desde) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("IMEI_RESERVADO")).thenReturn(imei);
        when(rs.getString("CANAL")).thenReturn(canal);
        when(rs.getString("PEDIDO")).thenReturn(pedido);
        when(rs.getString("PLATAFORMA")).thenReturn(plataforma);
        when(rs.getTimestamp("ASOCIADA_EN")).thenReturn(null);
        when(rs.getTimestamp("RESERVADA_EN")).thenReturn(Timestamp.valueOf(desde));
        return rs;
    }
}
