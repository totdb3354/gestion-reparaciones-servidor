package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.security.PropiedadAsignacion;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.Invocation;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

/** Completar pulidos en lote: solo asignaciones de pulido, solo las propias y todo o nada. */
class ReparacionDAOCompletarPulidoLoteTest {

    private static final String DUENO = "SELECT ID_TEC FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NULL FOR UPDATE";
    private static final String PROPIO = "AP20260916_1";

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ReparacionDAO dao = new ReparacionDAO(jdbc, mock(BorradorDAO.class), mock(MovimientoDAO.class));

    @SuppressWarnings("unchecked")
    private void abierto(String id, int idTec) {
        when(jdbc.query(eq(DUENO), any(RowMapper.class), eq(id))).thenReturn(List.of(idTec));
        when(jdbc.queryForList(startsWith("SELECT IMEI, ID_TEC, COMENTARIO_ASIGNACION"), eq(id)))
                .thenReturn(List.of(Map.<String, Object>of("IMEI", "355400000000111", "ID_TEC", idTec)));
    }

    private List<Invocation> escrituras() {
        return mockingDetails(jdbc).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("update")).toList();
    }

    private void rechazaSinCerrarNinguno(int estado, String motivo, String... ids) {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> dao.completarPulidoLote(Arrays.asList(ids), 4));
        assertEquals(estado, ex.getStatusCode().value());
        assertEquals(motivo, ex.getReason());
        assertEquals(0, escrituras().size());
    }

    @Test void losPropiosSeCierranTodos() {
        abierto(PROPIO, 4);
        abierto("AP20260916_2", 4);
        dao.completarPulidoLote(List.of(PROPIO, "AP20260916_2"), 4);
        List<Object> cerrados = escrituras().stream()
                .map(Invocation::getArguments)
                .filter(a -> String.valueOf(a[0]).startsWith("UPDATE Reparacion SET FECHA_FIN"))
                .map(a -> a[1]).toList();
        assertEquals(List.<Object>of(PROPIO, "AP20260916_2"), cerrados);
    }

    @Test void unaReparacionOUnaGlassEnElLoteEs422() {
        abierto(PROPIO, 4);
        abierto("A20260916_1", 4);
        abierto("AG20260916_1", 4);
        rechazaSinCerrarNinguno(422, "No es una asignación de pulido: A20260916_1", PROPIO, "A20260916_1");
        rechazaSinCerrarNinguno(422, "No es una asignación de pulido: AG20260916_1", PROPIO, "AG20260916_1");
    }

    @Test void unoDeOtroTecnicoEs403() {
        abierto(PROPIO, 4);
        abierto("AP20260916_2", 9);
        rechazaSinCerrarNinguno(403, PropiedadAsignacion.MSG_NO_ES_TUYA, PROPIO, "AP20260916_2");
    }

    @Test void unoYaCompletadoEs409ComoAntes() {
        abierto(PROPIO, 4);
        rechazaSinCerrarNinguno(409, "Pulido ya completado o no existe", PROPIO, "AP20260916_9");
    }

    @Test void vaEnUnaTransaccion() throws Exception {
        assertNotNull(ReparacionDAO.class.getMethod("completarPulidoLote", List.class, int.class).getAnnotation(Transactional.class));
    }
}
