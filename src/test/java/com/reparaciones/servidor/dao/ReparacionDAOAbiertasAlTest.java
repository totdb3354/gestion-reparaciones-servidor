package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Lo que seguía abierto en un instante, para cerrar el día (spec 2026-12-29-progreso-tecnicos §3.1). */
class ReparacionDAOAbiertasAlTest {

    private static final String ABIERTA_AL = "r.FECHA_ASIG < ? AND (r.FECHA_FIN IS NULL OR r.FECHA_FIN >= ?)";
    /** Medianoche de Madrid entre el 29 y el 30/12. */
    private static final Timestamp MEDIANOCHE =
            Timestamp.from(LocalDate.of(2026, 12, 30).atStartOfDay(Jornada.MADRID).toInstant());

    private static ReparacionDAO dao(JdbcTemplate jdbc) {
        return new ReparacionDAO(jdbc, mock(BorradorDAO.class), mock(MovimientoDAO.class));
    }

    /** Argumentos de cada jdbc.query, en orden y con los varargs expandidos: [sql, mapper, p1, p2…]. */
    private static List<List<Object>> consultas(JdbcTemplate jdbc) {
        return mockingDetails(jdbc).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("query"))
                .map(i -> Arrays.asList(i.getArguments()))
                .toList();
    }

    @Test void traeLosTresTiposTambienLosPulidos() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        dao(jdbc).getAsignacionesAbiertasAl(MEDIANOCHE);
        List<List<Object>> qs = consultas(jdbc);
        assertEquals(3, qs.size());
        assertTrue(((String) qs.get(0).get(0)).contains(
                "WHERE r.ID_REP LIKE 'A%' AND r.ID_REP NOT LIKE 'AP%' AND r.ID_REP NOT LIKE 'AG%' AND " + ABIERTA_AL));
        assertTrue(((String) qs.get(1).get(0)).contains("WHERE r.ID_REP LIKE 'AG%' AND " + ABIERTA_AL));
        assertTrue(((String) qs.get(2).get(0)).contains("WHERE r.ID_REP LIKE 'AP%' AND " + ABIERTA_AL));
    }

    /** Creadas antes del instante y sin cerrar, o cerradas en él o después: el que se cierra a medianoche en punto ya cuenta
     *  como hecho del día siguiente, así que en este seguía pendiente. */
    @Test void elInstanteVaEnLasDosCondiciones() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        dao(jdbc).getAsignacionesAbiertasAl(MEDIANOCHE);
        for (List<Object> q : consultas(jdbc)) {
            assertEquals(2, ((String) q.get(0)).chars().filter(c -> c == '?').count(), q.get(0).toString());
            assertEquals(List.of(MEDIANOCHE, MEDIANOCHE), q.subList(2, q.size()));
        }
    }

    /** Salvo esa condición, son las tres consultas del panel: así el cierre mide lo mismo que se veía. */
    @Test void loDemasEsIgualQueEnElPanel() {
        JdbcTemplate panel = mock(JdbcTemplate.class), cierre = mock(JdbcTemplate.class);
        ReparacionDAO p = dao(panel);
        p.getAsignaciones(null);
        p.getAsignacionesGlass(null);
        p.getAsignacionesPulido(null);
        dao(cierre).getAsignacionesAbiertasAl(MEDIANOCHE);
        List<Object> delPanel = consultas(panel).stream().map(q -> q.get(0)).toList();
        List<String> delCierre = consultas(cierre).stream()
                .map(q -> ((String) q.get(0)).replace(ABIERTA_AL, "r.FECHA_FIN IS NULL")).toList();
        assertEquals(delPanel, delCierre);
    }
}
