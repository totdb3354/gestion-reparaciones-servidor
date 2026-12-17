package com.reparaciones.servidor.dao;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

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
}
