package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Papel;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.RowMapper;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Lecturas y escrituras de la carga por puntos (spec 2026-12-17-carga-por-puntos §11.1). */
class RendimientoDAOTest {

    final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    final RendimientoDAO dao = new RendimientoDAO(jdbc);
    static final YearMonth DIC = YearMonth.of(2026, 12);

    @Test void guardarNivelesSustituyeLosDelMes() {
        var n = new Niveles.Nivel(4, Papel.TALLER, 15.4, 50, false, 17.6, 20.2, 16.58, null, null, null, null);
        dao.guardarNiveles(DIC, List.of(n), Map.of(4, new Niveles.Ritmo(770, 50, 3, 1)));
        InOrder orden = inOrder(jdbc);
        orden.verify(jdbc).update(contains("DELETE FROM Objetivo_mes"), eq("2026-12"));
        orden.verify(jdbc).update(contains("INSERT INTO Objetivo_mes"), eq("2026-12"), eq(4), eq("TALLER"), eq(770.0),
                eq(50.0), eq(15.4), eq(false), eq(17.6), eq(20.2), eq(16.58),
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), eq("RACHA"));
    }

    @Test void guardarNivelesEscribeRachaSemanaReferenciaYLaRegla() {
        var racha = new Rachas.Tramo(18.5, LocalDate.of(2026, 10, 5), LocalDate.of(2026, 10, 30), 20);
        var semana = new Rachas.Tramo(21.0, LocalDate.of(2026, 10, 19), LocalDate.of(2026, 10, 23), 5);
        var n = new Niveles.Nivel(4, Papel.TALLER, 16.2, 140, false, 17.0, 19.0, 18.9, racha, semana, 20.5, 7);
        dao.guardarNiveles(YearMonth.of(2026, 12), List.of(n), Map.of(4, new Niveles.Ritmo(2268, 140, 0, 0)));
        verify(jdbc).update(argThat((String q) -> q.contains("INSERT INTO Objetivo_mes") && q.contains("RACHA_DESDE")
                        && q.contains("ID_TEC_MEJOR") && q.contains("REGLA")),
                eq("2026-12"), eq(4), eq("TALLER"), eq(2268.0), eq(140.0), eq(16.2), eq(false), eq(17.0), eq(19.0), eq(18.9),
                eq(18.5), eq(java.sql.Date.valueOf("2026-10-05")), eq(java.sql.Date.valueOf("2026-10-30")), eq(20),
                eq(21.0), eq(java.sql.Date.valueOf("2026-10-19")), eq(5), eq(20.5), eq(7), eq("RACHA"));
    }

    @Test void hayNivelesConRachaMiraLaRegla() {
        when(jdbc.queryForObject(contains("REGLA = ?"), eq(Integer.class), eq("2026-12"), eq("RACHA"))).thenReturn(3);
        assertTrue(dao.hayNivelesConRacha(YearMonth.of(2026, 12)));
    }

    @Test void sinFilasDeLaReglaPorRachaNoHayNivelesConRacha() {
        when(jdbc.queryForObject(contains("REGLA = ?"), eq(Integer.class), eq("2026-12"), eq("RACHA"))).thenReturn(0);
        assertFalse(dao.hayNivelesConRacha(DIC));
        when(jdbc.queryForObject(contains("REGLA = ?"), eq(Integer.class), eq("2026-12"), eq("RACHA"))).thenReturn(null);
        assertFalse(dao.hayNivelesConRacha(DIC));
    }

    @Test void laEstimacionDelErpNoPisaLaPuestaAMano() {
        dao.guardarEstimacionErp(TipoAsignacion.NORMAL, 1.2, 640);
        verify(jdbc).update(contains("PUNTOS = IF(A_MANO OR ? IS NULL, PUNTOS, ?)"), eq(1.2), eq(640), eq(1.2), eq(1.2), eq("NORMAL"));
    }

    @Test void sinParametrosGuardadosVanLosDeFabrica() {
        assertEquals(Niveles.Parametros.porDefecto(), dao.parametros());
        verify(jdbc).query(contains("OBJ_PESO_MEDIA"), any(RowCallbackHandler.class));
    }

    @Test void elRegistroIncluyeLaIgualacionYLosDiasQueNoViene() {
        dao.registro(30);
        verify(jdbc).query(argThat((String q) -> q.contains("'IGUALACION_GLASS'") && q.contains("'AUSENCIA'")
                && q.contains("'CALIBRACION_PUNTOS'") && q.contains("'PUNTOS_FILA'")), any(RowMapper.class), eq(30));
    }

    @Test void elRegistroTraeTambienLosCambiosDeDatosYMetodo() {
        dao.registro(30);
        verify(jdbc).query(argThat((String sql) -> sql.contains("'EDITAR_PUNTOS'")), any(RowMapper.class), eq(30));
    }

    @Test void laIgualacionSeGuardaPorMesConSuFactor() {
        dao.guardarIgualacion(DIC, new IgualacionGlass.Medida(16.4, 15.1, 412, 184));
        verify(jdbc).update(contains("REPLACE INTO Igualacion_glass"), eq("2026-12"), eq(16.4), eq(15.1), eq(412), eq(184),
                eq(16.4 / 15.1));
    }

    @Test void laCalibracionIntentadaSeApuntaPorMesEnParametro() {
        dao.apuntarCalibracion(DIC);
        verify(jdbc).update(contains("INSERT INTO Parametro (CLAVE, VALOR) VALUES ('CALIBRACION_MES', ?) ON DUPLICATE KEY UPDATE"),
                eq(202612));
        when(jdbc.queryForObject(contains("CLAVE = 'CALIBRACION_MES' AND VALOR = ?"), eq(Integer.class), eq(202612))).thenReturn(1);
        assertTrue(dao.calibracionIntentada(DIC));
        assertFalse(dao.calibracionIntentada(YearMonth.of(2027, 1)));
    }

    @Test void lasFilasSonDeRGYPCerradas() {
        assertTrue(RendimientoDAO.SQL_FILAS.contains("r.ID_REP LIKE 'R%' OR r.ID_REP LIKE 'G%' OR r.ID_REP LIKE 'P%'"));
        assertTrue(RendimientoDAO.SQL_FILAS.contains("rc.ES_SOLICITUD = 0"));
        assertTrue(RendimientoDAO.SQL_CERRADAS.contains("ID_REP LIKE 'A%'"));
    }
}
