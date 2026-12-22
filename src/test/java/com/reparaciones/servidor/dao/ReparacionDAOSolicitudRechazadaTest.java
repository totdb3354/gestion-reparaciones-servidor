package com.reparaciones.servidor.dao;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

/** Una solicitud rechazada no tapa a la gestionada: si no, la pieza que ya llegó sale «en espera» y el trabajo no carga.
 *  Si todas son rechazadas, ESTADO_SOL sigue diciendo RECHAZADA. */
class ReparacionDAOSolicitudRechazadaTest {

    private static final String ORDEN = " AND rc2.ES_SOLICITUD = 1" +
            "  ORDER BY CASE rc2.ESTADO_SOLICITUD WHEN 'PENDIENTE' THEN 0 WHEN 'GESTIONADA' THEN 1 ELSE 2 END, rc2.ID_RC LIMIT 1) AS ";

    @Test void estadoTipoYStockHablanDeLaMismaSolicitudEnReparacionYEnGlass() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        ReparacionDAO dao = new ReparacionDAO(jdbc, mock(BorradorDAO.class), mock(MovimientoDAO.class));
        dao.getAsignaciones(null);
        dao.getAsignacionesGlass(null);
        List<String> consultas = mockingDetails(jdbc).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("query"))
                .map(i -> (String) i.getArgument(0)).toList();
        assertEquals(2, consultas.size());
        for (String sql : consultas)
            for (String columna : List.of("ESTADO_SOL", "TIPO_SOL", "STOCK_SOL"))
                assertTrue(sql.contains(ORDEN + columna + ","), columna + ": " + sql);
    }
}
