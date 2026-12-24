package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.model.MarcaPantalla;
import com.reparaciones.servidor.model.PantallaRota;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** La marca «Pantalla rota» del IMEI (spec 2026-12-23-pantalla-rota-etiqueta). */
class PantallaRotaDAOTest {

    private static final String IMEI = "355400000000111";
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PantallaRotaDAO dao = new PantallaRotaDAO(jdbc);

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<String> sqlDeQuery(Object... args) {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(args[0]));
        return sql;
    }

    // ------------------------------------------------------------------------------------------------------ poner

    @Test void ponerSinAbiertaHaceInsert() {
        when(jdbc.update(startsWith("UPDATE"), any(), any(), any(), any())).thenReturn(0);
        dao.poner(IMEI, PantallaRota.GLASS, 7, 3);
        verify(jdbc).update(eq("INSERT INTO Pantalla_rota (IMEI, TIPO, ID_TEC_CARGADO, ID_USU_PUESTA) VALUES (?, ?, ?, ?)"),
                eq(IMEI), eq("GLASS"), eq(7), eq(3));
    }

    @Test void ponerConAbiertaActualizaTipoCargoUsuarioYHora() {
        when(jdbc.update(startsWith("UPDATE"), any(), any(), any(), any())).thenReturn(1);
        dao.poner(IMEI, PantallaRota.ABRIR, null, 3);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), eq("ABRIR"), eq((Object) null), eq(3), eq(IMEI));
        String q = sql.getValue();
        assertTrue(q.contains("TIPO = ?") && q.contains("ID_TEC_CARGADO = ?") && q.contains("ID_USU_PUESTA = ?")
                && q.contains("PUESTA_AT = NOW()"), q);
        assertTrue(q.endsWith("WHERE IMEI = ? AND ESTADO = 'ABIERTA'"), q);
        verify(jdbc, never()).update(startsWith("INSERT"), any(), any(), any(), any());
    }

    @Test void siElInsertChocaConLaUniqueReintentaElUpdateUnaVez() {
        when(jdbc.update(startsWith("UPDATE"), any(), any(), any(), any())).thenReturn(0).thenReturn(1);
        when(jdbc.update(startsWith("INSERT"), any(), any(), any(), any()))
                .thenThrow(new org.springframework.dao.DuplicateKeyException("uq_pantalla_rota_abierta"));
        dao.poner(IMEI, PantallaRota.ABRIR, 7, 3);
        verify(jdbc, times(2)).update(startsWith("UPDATE"), eq("ABRIR"), eq(7), eq(3), eq(IMEI));
        verify(jdbc, times(1)).update(startsWith("INSERT"), any(), any(), any(), any());
    }

    // ------------------------------------------------------------------------------------------- quitar y cerrar

    @Test void quitarFiltraLasAbiertasYDiceSiCambioAlgo() {
        when(jdbc.update(anyString(), eq(3), eq(IMEI))).thenReturn(1).thenReturn(0);
        assertTrue(dao.quitar(IMEI, 3));
        assertFalse(dao.quitar(IMEI, 3));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).update(sql.capture(), eq(3), eq(IMEI));
        String q = sql.getAllValues().get(0);
        assertTrue(q.contains("ESTADO = 'QUITADA'") && q.contains("ID_USU_QUITADA = ?") && q.contains("QUITADA_AT = NOW()"), q);
        assertTrue(q.endsWith("WHERE IMEI = ? AND ESTADO = 'ABIERTA'"), q);
    }

    @Test void cerrarFiltraLasAbiertasYDiceSiCambioAlgo() {
        when(jdbc.update(anyString(), eq("R20261223_4"), eq(IMEI))).thenReturn(1).thenReturn(0);
        assertTrue(dao.cerrar(IMEI, "R20261223_4"));
        assertFalse(dao.cerrar(IMEI, "R20261223_4"));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).update(sql.capture(), eq("R20261223_4"), eq(IMEI));
        String q = sql.getAllValues().get(0);
        assertTrue(q.contains("ESTADO = 'CERRADA'") && q.contains("ID_REP_CIERRE = ?") && q.contains("CERRADA_AT = NOW()"), q);
        assertTrue(q.endsWith("WHERE IMEI = ? AND ESTADO = 'ABIERTA'"), q);
    }

    // --------------------------------------------------------------------------------------------------- abierta

    @Test @SuppressWarnings("unchecked") void abiertaLeeLaMarcaAbiertaDelImei() throws Exception {
        java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
        when(rs.getInt("ID_PR")).thenReturn(5);
        when(rs.getString("IMEI")).thenReturn(IMEI);
        when(rs.getString("TIPO")).thenReturn("ABRIR");
        when(rs.getInt("ID_TEC_CARGADO")).thenReturn(0);
        when(rs.wasNull()).thenReturn(true);
        when(jdbc.query(anyString(), any(RowMapper.class), eq(IMEI))).thenAnswer(inv ->
                List.of(((RowMapper<MarcaPantalla>) inv.getArgument(1)).mapRow(rs, 0)));
        assertEquals(new MarcaPantalla(5, IMEI, PantallaRota.ABRIR, null), dao.abierta(IMEI).orElseThrow());
        assertTrue(sqlDeQuery(IMEI).getValue().endsWith("WHERE IMEI = ? AND ESTADO = 'ABIERTA'"));
    }

    @Test @SuppressWarnings("unchecked") void sinMarcaAbiertaEstaVacio() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(IMEI))).thenReturn(List.of());
        assertTrue(dao.abierta(IMEI).isEmpty());
    }

    // ------------------------------------------------------------------------------------------ tecnicoCargado

    @SuppressWarnings("unchecked")
    private void filas(Object arg, Integer... valores) {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(arg))).thenReturn(
                valores.length == 0 ? List.of() : java.util.Arrays.asList(valores));
    }

    @Test @SuppressWarnings("unchecked") void conAgEnLaAsignacionGlassEsSuTecnico() {
        filas("AG20261223_1", 7);
        assertEquals(7, dao.tecnicoCargado(IMEI, "AG20261223_1", PantallaRota.GLASS));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq("AG20261223_1"));
        assertEquals("SELECT ID_TEC FROM Reparacion WHERE ID_REP = ? AND ID_REP LIKE 'AG%'", sql.getValue());
    }

    @Test @SuppressWarnings("unchecked") void conAgEnLaAsignacionAbrirEsQuienFirmoLaEntrega() {
        filas("AG20261223_1", 12);
        assertEquals(12, dao.tecnicoCargado(IMEI, "AG20261223_1", PantallaRota.ABRIR));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq("AG20261223_1"));
        assertTrue(sql.getValue().startsWith("SELECT ENTREGADO_POR FROM Reparacion"), sql.getValue());
    }

    @Test @SuppressWarnings("unchecked") void desdeUnaAbuscaLaAgAbiertaMasAntiguaDelImei() {
        filas(IMEI, 7);
        assertEquals(7, dao.tecnicoCargado(IMEI, "A20261223_2", PantallaRota.GLASS));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(IMEI));
        String q = sql.getValue();
        assertTrue(q.contains("IMEI = ? AND ID_REP LIKE 'AG%' AND FECHA_FIN IS NULL"), q);
        assertTrue(q.endsWith("ORDER BY FECHA_ASIG ASC, ID_REP ASC LIMIT 1"), q);
    }

    @Test void sinAgAbiertaNadieEsElCargado() {
        filas(IMEI);
        assertNull(dao.tecnicoCargado(IMEI, "A20261223_2", PantallaRota.GLASS));
    }

    @Test void abrirSinEntregaNadieEsElCargado() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq("AG20261223_1")))
                .thenReturn(Collections.singletonList(null));
        assertNull(dao.tecnicoCargado(IMEI, "AG20261223_1", PantallaRota.ABRIR));
    }

    // ------------------------------------------------------------------------------------------------------ historial

    @Test void historialUneTecnicoYUsuariosPorIdPr() {
        dao.historial(IMEI);
        String q = sqlDeQuery(IMEI).getValue();
        assertTrue(q.contains("LEFT JOIN Tecnico t ON t.ID_TEC = p.ID_TEC_CARGADO"), q);
        assertTrue(q.contains("LEFT JOIN Usuario up ON up.ID_USU = p.ID_USU_PUESTA"), q);
        assertTrue(q.contains("LEFT JOIN Usuario uq ON uq.ID_USU = p.ID_USU_QUITADA"), q);
        assertTrue(q.contains("WHERE p.IMEI = ?") && q.endsWith("ORDER BY p.ID_PR"), q);
    }

    @Test @SuppressWarnings("unchecked") void historialMapeaLaFilaYLosNulos() throws Exception {
        dao.historial(IMEI);
        ArgumentCaptor<RowMapper<com.reparaciones.servidor.model.PantallaRotaHistorial>> m =
                ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbc).query(anyString(), m.capture(), eq(IMEI));
        java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
        when(rs.getInt("ID_PR")).thenReturn(4);
        when(rs.getString("TIPO")).thenReturn("ABRIR");
        when(rs.getString("ESTADO")).thenReturn("CERRADA");
        when(rs.getString("ID_REP_CIERRE")).thenReturn("R1");
        when(rs.getTimestamp("PUESTA_AT")).thenReturn(java.sql.Timestamp.valueOf("2026-12-20 10:00:00"));
        var h = m.getValue().mapRow(rs, 0);
        assertEquals(4, h.idPr());
        assertEquals(PantallaRota.ABRIR, h.tipo());
        assertEquals("R1", h.idRepCierre());
        assertEquals(java.time.LocalDateTime.of(2026, 12, 20, 10, 0), h.puestaAt());
        assertNull(h.tecnicoCargado());
        assertNull(h.cerradaAt());
        assertNull(h.quitadaAt());
    }
}
