package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.administracion.Salidas;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Salida_dia en AusenciaDAO (spec 2026-12-28-salida-del-dia §3). */
class SalidasDAOTest {

    private static ResultSet fila(int idTec, LocalDate fecha, String salida, String nombre) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("ID_TEC")).thenReturn(idTec);
        when(rs.getDate("FECHA")).thenReturn(Date.valueOf(fecha));
        when(rs.getTime("SALIDA")).thenReturn(Time.valueOf(LocalTime.parse(salida)));
        when(rs.getString("NOMBRE")).thenReturn(nombre);
        return rs;
    }

    @Test void salidasElDevuelveLaDeCadaTecnicoConQuienLaMarco() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LocalDate hoy = LocalDate.of(2026, 12, 28);
        ResultSet a = fila(21, hoy, "18:00", "Responsable"), b = fila(22, hoy, "12:30", null);
        doAnswer(inv -> {
            RowCallbackHandler h = inv.getArgument(1);
            h.processRow(a);
            h.processRow(b);
            return null;
        }).when(jdbc).query(contains("FROM Salida_dia"), any(RowCallbackHandler.class), eq(Date.valueOf(hoy)));

        Map<Integer, Salidas.Marca> m = new AusenciaDAO(jdbc).salidasEl(hoy);
        assertEquals(new Salidas.Marca(LocalTime.of(18, 0), "Responsable"), m.get(21));
        assertEquals(new Salidas.Marca(LocalTime.of(12, 30), null), m.get(22));
    }

    @Test void salidasDeVanPorFecha() throws Exception {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LocalDate d1 = LocalDate.of(2026, 12, 29), d2 = LocalDate.of(2026, 12, 28);
        ResultSet a = fila(21, d1, "18:00", "R"), b = fila(21, d2, "17:00", "R");
        doAnswer(inv -> {
            RowCallbackHandler h = inv.getArgument(1);
            h.processRow(a);
            h.processRow(b);
            return null;
        }).when(jdbc).query(contains("s.ID_TEC = ?"), any(RowCallbackHandler.class),
                eq(21), eq(Date.valueOf(d2)), eq(Date.valueOf(d1)));

        Map<LocalDate, Salidas.Marca> m = new AusenciaDAO(jdbc).salidasDe(21, d2, d1);
        assertEquals(List.of(d2, d1), List.copyOf(m.keySet()));
        assertEquals(new Salidas.Marca(LocalTime.of(17, 0), "R"), m.get(d2));
        assertEquals(new Salidas.Marca(LocalTime.of(18, 0), "R"), m.get(d1));
    }

    @Test void cambiarSalidasSustituyeYBorra() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LocalDate d1 = LocalDate.of(2026, 12, 28), d2 = LocalDate.of(2026, 12, 29);
        new AusenciaDAO(jdbc).cambiarSalidas(21, List.of(d1), LocalTime.of(18, 0), List.of(d2), 7);
        verify(jdbc).update(contains("ON DUPLICATE KEY UPDATE"), eq(21), eq(Date.valueOf(d1)), eq(Time.valueOf(LocalTime.of(18, 0))), eq(7));
        verify(jdbc).update(contains("DELETE FROM Salida_dia"), eq(21), eq(Date.valueOf(d2)));
    }

    /** Dos guardados a la vez del mismo técnico cogen las filas en el mismo orden: no se bloquean entre ellos. */
    @Test void cambiarSalidasEscribePorFechaMezclandoPonerYQuitar() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        LocalDate d = LocalDate.of(2026, 12, 28);
        new AusenciaDAO(jdbc).cambiarSalidas(21, List.of(d.plusDays(3), d), LocalTime.of(18, 0), List.of(d.plusDays(2), d.plusDays(1)), 7);
        InOrder orden = inOrder(jdbc);
        Time alas18 = Time.valueOf(LocalTime.of(18, 0));
        orden.verify(jdbc).update(startsWith("INSERT INTO Salida_dia"), eq(21), eq(Date.valueOf(d)), eq(alas18), eq(7));
        orden.verify(jdbc).update(startsWith("DELETE FROM Salida_dia"), eq(21), eq(Date.valueOf(d.plusDays(1))));
        orden.verify(jdbc).update(startsWith("DELETE FROM Salida_dia"), eq(21), eq(Date.valueOf(d.plusDays(2))));
        orden.verify(jdbc).update(startsWith("INSERT INTO Salida_dia"), eq(21), eq(Date.valueOf(d.plusDays(3))), eq(alas18), eq(7));
        verifyNoMoreInteractions(jdbc);
    }
}
