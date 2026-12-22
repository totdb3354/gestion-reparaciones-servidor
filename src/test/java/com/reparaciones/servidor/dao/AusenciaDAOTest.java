package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** «Ese día sí vino» (spec 2026-12-17-carga-por-puntos §17): solo cuenta lo que el técnico registró desde el formulario, con
 *  el mismo criterio que quita sola la marca (AusenciaAlRegistrar). */
class AusenciaDAOTest {

    /** Una fila cerrada tal como la devuelve SQL_TRABAJADOS. */
    record Fila(String idRep, LocalDate dia, LocalTime hora, boolean esAbrir, boolean conAsignacion) {}

    static Timestamp utc(LocalDate dia, LocalTime hora) {
        return Timestamp.from(dia.atTime(hora).atZone(Jornada.MADRID).toInstant());
    }

    private static ResultSet rs(Fila f) throws SQLException {
        ResultSet rs = mock(ResultSet.class);
        Timestamp ts = utc(f.dia(), f.hora());
        when(rs.getString("ID_REP")).thenReturn(f.idRep());
        when(rs.getString(1)).thenReturn(f.idRep());
        when(rs.getTimestamp("FECHA_FIN")).thenReturn(ts);
        when(rs.getTimestamp(1)).thenReturn(ts);
        when(rs.getBoolean("ES_ABRIR")).thenReturn(f.esAbrir());
        when(rs.getBoolean("CON_ASIGNACION")).thenReturn(f.conAsignacion());
        return rs;
    }

    /** Un DAO cuya base devuelve esas filas al leer los días trabajados. */
    private static AusenciaDAO dao(List<Fila> filas) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        doAnswer(inv -> {
            RowCallbackHandler h = inv.getArgument(1);
            for (Fila f : filas) h.processRow(rs(f));
            return null;
        }).when(jdbc).query(anyString(), any(RowCallbackHandler.class), any(), any(), any());
        return new AusenciaDAO(jdbc);
    }

    static final LocalDate L14 = LocalDate.of(2026, 12, 14), M15 = LocalDate.of(2026, 12, 15), X16 = LocalDate.of(2026, 12, 16),
            J17 = LocalDate.of(2026, 12, 17), V18 = LocalDate.of(2026, 12, 18);

    @Test void elAbrirAutomaticoDeGlassNoEsQueVino() {
        // La R… del «Abrir» va a nombre del dueño de la normal, que tiene su asignación abierta: aun así no cuenta.
        var t = dao(List.of(new Fila("R20261214_3", L14, LocalTime.of(9, 0), true, true))).trabajados(21, L14, L14);
        assertEquals(Map.of(), t);
    }

    @Test void laCorreccionDeLogisticaSinAsignacionNoEsQueVino() {
        var t = dao(List.of(new Fila("R20261215_7", M15, LocalTime.of(12, 30), false, false))).trabajados(21, M15, M15);
        assertEquals(Map.of(), t);
    }

    @Test void loGuardadoEnSuAsignacionSiYLaHoraEsLaDeSuPrimeraLinea() {
        var t = dao(List.of(
                new Fila("R20261216_1", X16, LocalTime.of(8, 50), true, true),     // el «Abrir», antes: no cuenta
                new Fila("R20261216_2", X16, LocalTime.of(11, 5), false, true),
                new Fila("G20261216_4", X16, LocalTime.of(10, 20), false, true))).trabajados(21, X16, X16);
        assertEquals(Map.of(X16, LocalTime.of(10, 20)), t);
    }

    @Test void terminarSuAsignacionYCompletarPulidosSi() {
        var t = dao(List.of(
                new Fila("A20261217_2", J17, LocalTime.of(16, 0), false, false),   // cerrar su asignación sin filas nuevas
                new Fila("AP20261218_1", V18, LocalTime.of(9, 10), false, false),  // la AP no cuenta aparte…
                new Fila("P20261218_1", V18, LocalTime.of(9, 10), false, false)))  // …su P sí
                .trabajados(21, J17, V18);
        assertEquals(Map.of(J17, LocalTime.of(16, 0), V18, LocalTime.of(9, 10)), t);
    }

    @Test void elCriterioFilaAFila() {
        assertTrue(AusenciaDAO.delFormulario("R1", false, true));
        assertTrue(AusenciaDAO.delFormulario("G1", false, true));
        assertFalse(AusenciaDAO.delFormulario("R1", true, true), "«Abrir» automático");
        assertFalse(AusenciaDAO.delFormulario("R1", false, false), "corrección sin asignación");
        assertFalse(AusenciaDAO.delFormulario("G1", false, false), "corrección de glass sin asignación");
        assertTrue(AusenciaDAO.delFormulario("A1", false, false));
        assertTrue(AusenciaDAO.delFormulario("AG1", false, false));
        assertTrue(AusenciaDAO.delFormulario("P1", false, false));
        assertFalse(AusenciaDAO.delFormulario("AP1", false, false));
    }

    @Test void laConsultaMiraLaAsignacionPropiaYElAbrirDeLasAG() {
        String sql = AusenciaDAO.SQL_TRABAJADOS;
        assertTrue(sql.contains("g.ID_REP_ABRIR"), sql);
        assertTrue(sql.contains("a.IMEI = r.IMEI AND a.ID_TEC = r.ID_TEC"), sql);
        assertTrue(sql.contains("a.ID_REP NOT LIKE 'AP%'"), sql);
        assertTrue(sql.contains("(a.FECHA_FIN IS NULL OR a.FECHA_FIN >= r.FECHA_FIN)"), sql);
    }
}
