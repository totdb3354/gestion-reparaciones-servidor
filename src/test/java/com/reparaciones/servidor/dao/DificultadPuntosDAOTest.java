package com.reparaciones.servidor.dao;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Valor del ERP y valor a mano (spec 2026-12-17-carga-por-puntos §10). */
class DificultadPuntosDAOTest {

    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final DificultadPuntosDAO dao = new DificultadPuntosDAO(jdbc);

    @Test void laCalibracionGuardaLaMedidaSinTocarLosPuntos() {
        dao.guardarMedida("chasis", 3.26, 7.2, 66.6, 896);
        verify(jdbc).update(argThat((String q) -> q.contains("MEDIDO = ?, MARGEN = ?, MINUTOS = ?, CASOS = ?, CALCULADO_AT = NOW()")
                && !q.contains("PUNTOS")), eq(3.26), eq(7.2), eq(66.6), eq(896), eq("chasis"));
    }

    @Test void laMedidaDePocosCasosGuardaNulos() {
        dao.guardarMedida("pantalla", null, null, null, 12);
        verify(jdbc).update(contains("MEDIDO = ?"), isNull(), isNull(), isNull(), eq(12), eq("pantalla"));
    }

    @Test void elValorDelErpNoPisaLoPuestoAManoNiTocaLaMedida() {
        dao.guardarErp("chasis", 3.3);
        verify(jdbc).update(argThat((String q) -> q.contains("PUNTOS_ERP = ?") && q.contains("PUNTOS = IF(A_MANO, PUNTOS, ?)")
                && !q.contains("CALCULADO_AT") && !q.contains("MINUTOS")), eq(3.3), eq(3.3), eq("chasis"));
    }

    @SuppressWarnings("unchecked")
    @Test void laFilaTraeElMedidoYElMargen() throws Exception {
        dao.getFilas();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<RowMapper<DificultadPuntosDAO.FilaPuntos>> mapper = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbc).query(sql.capture(), mapper.capture());
        assertTrue(sql.getValue().contains("MEDIDO, MARGEN"), sql.getValue());
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("CLAVE")).thenReturn("chasis");
        when(rs.getObject("MEDIDO")).thenReturn(new java.math.BigDecimal("3.260"));
        when(rs.getDouble("MEDIDO")).thenReturn(3.26);
        when(rs.getObject("MARGEN")).thenReturn(new java.math.BigDecimal("7.2"));
        when(rs.getDouble("MARGEN")).thenReturn(7.2);
        var f = mapper.getValue().mapRow(rs, 0);
        assertEquals(3.26, f.medido());
        assertEquals(7.2, f.margen());
    }

    @Test void aManoQuedaFijo() {
        dao.fijarAMano("otro", 0.75);
        verify(jdbc).update(contains("A_MANO = TRUE"), eq(0.75), eq("otro"));
    }

    @Test void aManoNoTocaCalculadoAt() {
        dao.fijarAMano("otro", 0.75);
        verify(jdbc).update(argThat((String q) -> !q.contains("CALCULADO_AT")), eq(0.75), eq("otro"));
    }

    @Test void quitarAManoVuelveAlDelErp() {
        dao.quitarAMano("otro");
        verify(jdbc).update(contains("PUNTOS = COALESCE(PUNTOS_ERP, PUNTOS)"), eq("otro"));
    }

    @Test void laIgualacionGuardaElValorDelErpSinPisarLoPuestoAManoNiTocarMinutos() {
        dao.guardarIgualado("glass", 0.679);
        verify(jdbc).update(argThat((String q) -> q.contains("PUNTOS = IF(A_MANO, PUNTOS, ?)") && q.contains("CALCULADO_AT = NOW()")
                && !q.contains("MINUTOS") && !q.contains("CASOS")), eq(0.679), eq(0.679), eq("glass"));
    }

    @SuppressWarnings("unchecked")
    @Test void calculadoAtSaleEnHoraDeMadrid() throws Exception {
        dao.getFilas();
        ArgumentCaptor<RowMapper<DificultadPuntosDAO.FilaPuntos>> mapper = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbc).query(anyString(), mapper.capture());
        ResultSet rs = mock(ResultSet.class);
        when(rs.getString("CLAVE")).thenReturn("bateria");
        when(rs.getTimestamp("CALCULADO_AT")).thenReturn(Timestamp.from(Instant.parse("2026-11-30T23:30:00Z")));
        // en la base, 23:30 UTC del 30/11; en Madrid ya es el día 1 (00:30)
        assertEquals(LocalDateTime.of(2026, 12, 1, 0, 30), mapper.getValue().mapRow(rs, 0).calculadoAt());
    }
}
