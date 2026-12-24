package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.model.PantallaRota;
import com.reparaciones.servidor.model.ReparacionResumen;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** La marca «Pantalla rota» del IMEI viaja en las listas de asignaciones (spec 2026-12-23-pantalla-rota-etiqueta §3). */
class ReparacionDAOPantallaRotaTest {

    private static ReparacionDAO dao(JdbcTemplate jdbc) {
        return new ReparacionDAO(jdbc, mock(BorradorDAO.class), mock(MovimientoDAO.class));
    }

    private static List<String> consultas(JdbcTemplate jdbc) {
        return mockingDetails(jdbc).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("query"))
                .map(i -> (String) i.getArgument(0))
                .toList();
    }

    private static void llevaLaMarcaAbierta(String q) {
        assertTrue(q.contains("AS PANTALLA_ROTA"), q);
        assertTrue(q.contains("pr.ESTADO = 'ABIERTA'"), q);
    }

    @Test void lasListasDeAsignacionesTraenLaMarcaAbiertaDelImei() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ReparacionDAO d = dao(jdbc);
        d.getAsignaciones(null);
        d.getAsignacionesGlass(null);
        d.getAsignacionById("A20261223_1");
        d.getAsignacionGlassById("AG20261223_1");
        List<String> qs = consultas(jdbc);
        assertTrue(qs.size() >= 4, qs.toString());
        qs.forEach(ReparacionDAOPantallaRotaTest::llevaLaMarcaAbierta);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ReparacionResumen mapear(ResultSet rs) throws SQLException {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        dao(jdbc).getAsignaciones(null);
        ArgumentCaptor<RowMapper> mapper = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbc).query(anyString(), mapper.capture());
        return (ReparacionResumen) mapper.getValue().mapRow(rs, 0);
    }

    private static ResultSet fila() throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        Timestamp t = Timestamp.valueOf("2026-12-23 08:00:00");
        when(rs.getTimestamp("FECHA_ASIG")).thenReturn(t);
        when(rs.getTimestamp("UPDATED_AT")).thenReturn(t);
        return rs;
    }

    @Test void elMapperLeeLaMarcaGlassYAbrir() throws Exception {
        ResultSet rs = fila();
        when(rs.getString("PANTALLA_ROTA")).thenReturn("GLASS");
        assertEquals(PantallaRota.GLASS, mapear(rs).getPantallaRota());
        when(rs.getString("PANTALLA_ROTA")).thenReturn("ABRIR");
        assertEquals(PantallaRota.ABRIR, mapear(rs).getPantallaRota());
    }

    @Test void sinMarcaEsNull() throws Exception {
        ResultSet rs = fila();
        when(rs.getString("PANTALLA_ROTA")).thenReturn(null);
        assertNull(mapear(rs).getPantallaRota());
    }

    @Test void siLaColumnaNoEstaLaFilaSeLeeIgualYLaMarcaEsNull() throws Exception {
        ResultSet rs = fila();   // como los historiales y pulidos, que comparten el mapper y no traen la columna
        when(rs.getString("PANTALLA_ROTA")).thenThrow(new SQLException("Column 'PANTALLA_ROTA' not found"));
        ReparacionResumen rr = mapear(rs);
        assertNotNull(rr);
        assertNull(rr.getPantallaRota());
    }
}
