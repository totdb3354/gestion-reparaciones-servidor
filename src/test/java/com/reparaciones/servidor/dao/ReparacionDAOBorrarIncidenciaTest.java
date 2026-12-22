package com.reparaciones.servidor.dao;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Borrar una incidencia (por IMEI o por su reparación) se lleva solo las asignaciones abiertas que vienen de ella: las
 *  normales del mismo teléfono se quedan, con su solicitud y su borrador, y la que el técnico cierra a la vez también. */
class ReparacionDAOBorrarIncidenciaTest {

    private static final String IMEI = "355400000000111";
    private static final String BLOQUEO = "SELECT COUNT(*) FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NULL FOR UPDATE";
    private static final String BORRAR_FILAS = "DELETE FROM Reparacion_componente WHERE ID_REP = ?";
    private static final String BORRAR = "DELETE FROM Reparacion WHERE ID_REP = ?";
    private static final String DESMARCAR = "UPDATE Reparacion_componente SET ES_INCIDENCIA = 0, INCIDENCIA = NULL" +
            " WHERE ID_REP = ? AND ES_INCIDENCIA = 1 AND ES_RESUELTO = 0";

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ReparacionDAO dao = new ReparacionDAO(jdbc, mock(BorradorDAO.class), mock(MovimientoDAO.class));

    @SuppressWarnings("unchecked")
    private void incidenciasActivas(String likeRep, String... ids) {
        when(jdbc.query(contains("rc.ES_INCIDENCIA = 1 AND rc.ES_RESUELTO = 0"), any(RowMapper.class), eq(IMEI), eq(likeRep)))
                .thenReturn(List.of(ids));
    }

    @SuppressWarnings("unchecked")
    private void asignacionDe(String idRep, String idAsig, boolean sigueAbierta) {
        when(jdbc.query(contains("ID_REP_ANTERIOR = ? AND ID_REP LIKE 'A%' AND FECHA_FIN IS NULL"), any(RowMapper.class), eq(idRep)))
                .thenReturn(List.of(idAsig));
        when(jdbc.queryForObject(BLOQUEO, Integer.class, idAsig)).thenReturn(sigueAbierta ? 1 : 0);
    }

    /** Lo escrito, en orden: [sql, parámetros…]. */
    private List<List<Object>> escrito() {
        return mockingDetails(jdbc).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("update"))
                .map(i -> Arrays.asList(i.getArguments())).toList();
    }

    @Test void porImeiSoloBorraLasAsignacionesDeSusIncidencias() {
        incidenciasActivas("R%", "R20260910_1", "R20260911_2");
        asignacionDe("R20260910_1", "A20260916_1", true);
        asignacionDe("R20260911_2", "A20260916_2", true);

        dao.borrarIncidenciaPorImei(IMEI, "R");

        assertEquals(List.of(
                List.of(BORRAR_FILAS, "A20260916_1"), List.of(BORRAR, "A20260916_1"), List.of(DESMARCAR, "R20260910_1"),
                List.of(BORRAR_FILAS, "A20260916_2"), List.of(BORRAR, "A20260916_2"), List.of(DESMARCAR, "R20260911_2")),
                escrito());
    }

    @Test void porImeiSinIncidenciaActivaNoEscribeNada() {
        incidenciasActivas("R%");
        dao.borrarIncidenciaPorImei(IMEI, "R");
        assertEquals(List.of(), escrito());
    }

    @Test void porImeiEnGlassMiraLasIncidenciasDeGlass() {
        incidenciasActivas("G%", "G20260910_1");
        asignacionDe("G20260910_1", "AG20260916_1", true);
        dao.borrarIncidenciaPorImei(IMEI, "G");
        assertEquals(List.of(List.of(BORRAR_FILAS, "AG20260916_1"), List.of(BORRAR, "AG20260916_1"),
                List.of(DESMARCAR, "G20260910_1")), escrito());
    }

    @Test void laQueElTecnicoCierraMientrasTantoNoSeBorra() {
        incidenciasActivas("R%", "R20260910_1");
        asignacionDe("R20260910_1", "A20260916_1", false);
        dao.borrarIncidenciaPorImei(IMEI, "R");
        assertEquals(List.of(List.of(DESMARCAR, "R20260910_1")), escrito());
    }

    @Test void porReparacionBloqueaYBorraSoloLaSuya() {
        asignacionDe("R20260910_1", "A20260916_1", true);
        new ReparacionComponenteDAO(jdbc).borrarIncidencia("R20260910_1");
        verify(jdbc).queryForObject(BLOQUEO, Integer.class, "A20260916_1");
        assertEquals(List.of(List.of(BORRAR_FILAS, "A20260916_1"), List.of(BORRAR, "A20260916_1"),
                List.of(DESMARCAR, "R20260910_1")), escrito());
    }

    @Test void porReparacionNoBorraLaQueElTecnicoAcabaDeCerrar() {
        asignacionDe("R20260910_1", "A20260916_1", false);
        new ReparacionComponenteDAO(jdbc).borrarIncidencia("R20260910_1");
        assertEquals(List.of(List.of(DESMARCAR, "R20260910_1")), escrito());
    }

    /** La papelera de Pendientes y de Asignaciones pasa por aquí: una incidencia ya resuelta conserva marca y comentario. */
    @Test void porReparacionNoDesmarcaUnaIncidenciaYaResuelta() {
        new ReparacionComponenteDAO(jdbc).borrarIncidencia("R20260910_1");
        assertEquals(1, escrito().size());
        String sql = String.valueOf(escrito().get(0).get(0));
        assertTrue(sql.endsWith("WHERE ID_REP = ? AND ES_INCIDENCIA = 1 AND ES_RESUELTO = 0"), sql);
    }

    @Test void lasDosVanEnTransaccionSinFotoFija() throws Exception {
        for (Transactional t : Arrays.asList(
                ReparacionDAO.class.getMethod("borrarIncidenciaPorImei", String.class, String.class).getAnnotation(Transactional.class),
                ReparacionComponenteDAO.class.getMethod("borrarIncidencia", String.class).getAnnotation(Transactional.class))) {
            assertNotNull(t);
            assertEquals(Isolation.READ_COMMITTED, t.isolation());
        }
    }
}
