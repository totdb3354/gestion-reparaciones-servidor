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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Valor del ERP y valor a mano (spec 2026-12-17-carga-por-puntos §10). */
class DificultadPuntosDAOTest {

    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final DificultadPuntosDAO dao = new DificultadPuntosDAO(jdbc);

    @Test void elCalculoDelErpNoPisaLoPuestoAMano() {
        dao.guardarErp("pantalla", 1.47, 22.0, 640);
        verify(jdbc).update(contains("PUNTOS = IF(A_MANO, PUNTOS, ?)"), eq(1.47), eq(22.0), eq(640), eq(1.47), eq("pantalla"));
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
