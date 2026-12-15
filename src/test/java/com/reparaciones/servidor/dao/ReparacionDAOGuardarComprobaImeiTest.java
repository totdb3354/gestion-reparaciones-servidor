package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.model.FilaReparacion;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 1.7.0: guardar sobre una asignación comprueba también su IMEI (el ID se reutiliza tras un cambio de tipo o un borrado). */
class ReparacionDAOGuardarComprobaImeiTest {

    private static final String IMEI = "355400000000111";
    private static final String ASIG = "A20260916_1";
    private static final int TEC = 4;
    private static final String SQL_ABIERTA =
            "SELECT COUNT(*) FROM Reparacion WHERE ID_REP = ? AND ID_TEC = ? AND IMEI = ? AND FECHA_FIN IS NULL FOR UPDATE";
    private static final String MSG = "La asignación ya fue eliminada, completada o reasignada a otro técnico";

    private static ReparacionDAO dao(JdbcTemplate jdbc) {
        return new ReparacionDAO(jdbc, mock(BorradorDAO.class), mock(MovimientoDAO.class));
    }

    /** La asignación existe con ese ID y técnico, pero es de otro móvil: solo la consulta con IMEI da 0. */
    private static JdbcTemplate jdbcDeOtroMovil() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class, RETURNS_DEFAULTS);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        when(jdbc.queryForObject(eq(SQL_ABIERTA), eq(Integer.class), any(Object[].class))).thenReturn(0);
        return jdbc;
    }

    private static FilaReparacion uso() {
        FilaReparacion f = new FilaReparacion();
        f.idCom = 101;
        f.cantidad = 1;
        return f;
    }

    @Test void insertarCompletaConAsignacionDeOtroMovilDa409SinEscribir() {
        JdbcTemplate jdbc = jdbcDeOtroMovil();
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> dao(jdbc).insertarCompleta(List.of(uso()), IMEI, TEC, null, ASIG, null));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals(MSG, ex.getReason());
        verify(jdbc).queryForObject(SQL_ABIERTA, Integer.class, ASIG, TEC, IMEI);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test void guardarFilaIndividualConAsignacionDeOtroMovilDa409SinEscribir() {
        JdbcTemplate jdbc = jdbcDeOtroMovil();
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> dao(jdbc).guardarFilaIndividual(List.of(uso()), IMEI, TEC, null, ASIG));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        assertEquals(MSG, ex.getReason());
        verify(jdbc).queryForObject(SQL_ABIERTA, Integer.class, ASIG, TEC, IMEI);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }
}
