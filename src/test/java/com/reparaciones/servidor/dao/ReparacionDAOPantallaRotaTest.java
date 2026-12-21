package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.model.PantallaRota;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Marca «Pantalla rota» de una asignación de glass (spec 2026-12-21-captura-taller). */
class ReparacionDAOPantallaRotaTest {

    private static ReparacionDAO dao(JdbcTemplate jdbc) {
        return new ReparacionDAO(jdbc, mock(BorradorDAO.class), mock(MovimientoDAO.class));
    }

    @Test void marcarCargaEnGlassAlTecnicoYAlAbrirAQuienEntrego() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(any(String.class), any(), any(), any())).thenReturn(1);
        assertEquals(1, dao(jdbc).marcarPantallaRota("AG20261221_1", PantallaRota.ABRIR));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq("ABRIR"), eq("ABRIR"), eq("AG20261221_1"));
        String q = sql.getValue();
        assertTrue(q.contains("PANTALLA_ROTA = ?"), q);
        assertTrue(q.contains("PANTALLA_ROTA_TEC = CASE ? WHEN 'GLASS' THEN ID_TEC WHEN 'ABRIR' THEN ENTREGADO_POR ELSE NULL END"), q);
        assertTrue(q.contains("UPDATED_AT = UPDATED_AT"), "no mueve la marca de tiempo de la asignación");
        assertTrue(q.endsWith("WHERE ID_REP = ? AND ID_REP LIKE 'AG%'"), q);
    }

    @Test void quitarLaMarcaPoneLasDosColumnasANulo() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        dao(jdbc).marcarPantallaRota("AG20261221_1", null);
        verify(jdbc).update(any(String.class), eq((Object) null), eq((Object) null), eq("AG20261221_1"));
    }

    @SuppressWarnings("unchecked")
    @Test void leerLaMarcaSoloDeUnaAsignacionDeGlass() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(any(String.class), any(RowMapper.class), eq("AG20261221_1"))).thenReturn(List.of());
        assertTrue(dao(jdbc).getPantallaRota("AG20261221_1").isEmpty());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq("AG20261221_1"));
        assertEquals("SELECT PANTALLA_ROTA, PANTALLA_ROTA_TEC FROM Reparacion WHERE ID_REP = ? AND ID_REP LIKE 'AG%'", sql.getValue());
    }

    @SuppressWarnings("unchecked")
    @Test void laAsignacionDeUnaGEsLaPrimeraQueCierraDespuesYSiNoLaAbierta() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.query(any(String.class), any(RowMapper.class), eq("G20261221_4"))).thenReturn(List.of("AG20261221_1"));
        assertEquals("AG20261221_1", dao(jdbc).getAsignacionGlassDe("G20261221_4").orElseThrow());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq("G20261221_4"));
        String q = sql.getValue();
        assertTrue(q.contains("ag.IMEI = g.IMEI AND ag.ID_TEC = g.ID_TEC AND ag.ID_REP LIKE 'AG%'"), q);
        assertTrue(q.contains("g.ID_REP = ? AND g.ID_REP LIKE 'G%'"), q);
        assertTrue(q.contains("(ag.FECHA_FIN IS NULL OR ag.FECHA_FIN >= g.FECHA_FIN)"), q);
        assertTrue(q.contains("ag.FECHA_ASIG <= g.FECHA_FIN"), "una AG empieza antes de que su G se termine: " + q);
        assertTrue(q.endsWith("ORDER BY ag.FECHA_FIN IS NULL, ag.FECHA_FIN ASC, ag.ID_REP ASC LIMIT 1"), q);
    }
}
