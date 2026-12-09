package com.reparaciones.servidor.posventa;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** El espejo de incidencias con el JdbcTemplate mockeado, sin base de datos (como HechoDAOTest). */
class EspejoDAOTest {

    private static final LocalDateTime CREADA = LocalDateTime.of(2026, 11, 3, 10, 15);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final EspejoDAO dao = new EspejoDAO(jdbc);

    private static Espejo.Incidencia incidencia(int id) {
        return new Espejo.Incidencia(id, "INC-" + id, null, CREADA, false, null, "Cliente Prueba Uno", null,
                LocalDate.of(2026, 10, 1), null, "iPhone 13", "350000000000001", null, null, "abierta", CREADA, false, false,
                null, null, null, null, null, null, true, false, null, null, null, null, null, new BigDecimal("12.50"), null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, 3);
    }

    private static Espejo.Completo completo(List<Espejo.Incidencia> inc, List<Espejo.Foto> fotos, List<String> anadidos) {
        return new Espejo.Completo(inc, List.of(new Espejo.Motivo(1, "MOTIVO", "bat", 0)),
                List.of(new Espejo.Tecnico(1, 0, 4, null, "Técnico Ana")),
                List.of(new Espejo.Nota(1, CREADA, "Alguien", null, "Nota")),
                List.of(new Espejo.Historial(1, CREADA, "Alguien", null, "estado", "a", "b")),
                fotos, anadidos, List.of(), Map.of("abierta", 1), false);
    }

    @SuppressWarnings("unchecked")
    @Test void reemplazarBorraEnOrdenYLuegoInserta() {
        dao.reemplazar(completo(List.of(incidencia(1)), List.of(new Espejo.Foto(1, "a.jpg", false)), List.of("raro")));
        InOrder o = inOrder(jdbc);
        o.verify(jdbc).update("DELETE FROM Incidencia_motivo");
        o.verify(jdbc).update("DELETE FROM Incidencia_tecnico");
        o.verify(jdbc).update("DELETE FROM Incidencia_nota");
        o.verify(jdbc).update("DELETE FROM Incidencia_historial");
        o.verify(jdbc).update("DELETE FROM Incidencia_foto");
        o.verify(jdbc).update("DELETE FROM Incidencia");
        ArgumentCaptor<List<Object[]>> inc = ArgumentCaptor.forClass(List.class);
        o.verify(jdbc).batchUpdate(eq(EspejoDAO.SQL_INSERT_INCIDENCIA), inc.capture());
        o.verify(jdbc).batchUpdate(eq(EspejoDAO.SQL_INSERT_MOTIVO), anyList());
        o.verify(jdbc).batchUpdate(eq(EspejoDAO.SQL_INSERT_TECNICO), anyList());
        o.verify(jdbc).batchUpdate(eq(EspejoDAO.SQL_INSERT_NOTA), anyList());
        o.verify(jdbc).batchUpdate(eq(EspejoDAO.SQL_INSERT_HISTORIAL), anyList());
        o.verify(jdbc).batchUpdate(eq(EspejoDAO.SQL_INSERT_FOTO), anyList());
        o.verify(jdbc).batchUpdate(eq(EspejoDAO.SQL_INSERT_MOTIVO_ANADIDO), anyList());
        Object[] fila = inc.getValue().get(0);
        assertEquals(56, fila.length);
        assertEquals(1, fila[0]);
        assertEquals(Timestamp.valueOf(CREADA), fila[3]);
        assertNull(fila[2]);
        assertEquals(java.sql.Date.valueOf(LocalDate.of(2026, 10, 1)), fila[8]);
        assertEquals(new BigDecimal("12.50"), fila[31]);
        assertEquals(3, fila[55]);
        assertEquals(56, EspejoDAO.SQL_INSERT_INCIDENCIA.chars().filter(c -> c == '?').count());
    }

    @Test void sinFilasNoHaceBatch() {
        dao.reemplazar(new Espejo.Completo(List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), Map.of(), false));
        verify(jdbc, times(6)).update(anyString());
        verify(jdbc, never()).batchUpdate(anyString(), anyList());
    }

    @Test void reemplazarEsTransaccional() throws Exception {
        assertNotNull(EspejoDAO.class.getMethod("reemplazar", Espejo.Completo.class).getAnnotation(Transactional.class));
    }

    @Test void ultimaFechaCopiaConLosResultadosOrdenados() {
        doReturn(java.sql.Date.valueOf(LocalDate.of(2026, 12, 8))).when(jdbc).queryForObject(anyString(), eq(java.sql.Date.class));
        Optional<LocalDate> f = dao.ultimaFechaCopia(Set.of("RECHAZADO", "OK"));
        assertEquals(Optional.of(LocalDate.of(2026, 12, 8)), f);
        verify(jdbc).queryForObject("SELECT MAX(FECHA_COPIA) FROM Incidencia_importacion WHERE RESULTADO IN ('OK','RECHAZADO')",
                java.sql.Date.class);
        assertTrue(new EspejoDAO(mock(JdbcTemplate.class)).ultimaFechaCopia(Set.of("OK")).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> dao.ultimaFechaCopia(Set.of("x' OR '1")));
    }

    @Test void totalUltimaAplicada() {
        doReturn(List.of(120)).when(jdbc).query(eq(EspejoDAO.SQL_TOTAL_ULTIMA), any(RowMapper.class));
        assertEquals(Optional.of(120), dao.totalUltimaAplicada());
        assertEquals("SELECT TOTAL FROM Incidencia_importacion WHERE RESULTADO = 'OK' ORDER BY ID_IMP DESC LIMIT 1",
                EspejoDAO.SQL_TOTAL_ULTIMA);
    }

    @Test void empezarDevuelveElIdGenerado() {
        doAnswer(i -> {
            KeyHolder kh = i.getArgument(1);
            kh.getKeyList().add(Map.of("GENERATED_KEY", 5L));
            return 1;
        }).when(jdbc).update(any(PreparedStatementCreator.class), any(KeyHolder.class));
        assertEquals(5, dao.empezar("copia.xlsx", "id", LocalDate.of(2026, 12, 8), CREADA, CREADA));
    }

    @Test void terminarActualiza() {
        dao.terminar(5, EspejoDAO.OK, 10, "{}", "[]", false, null, CREADA);
        verify(jdbc).update(EspejoDAO.SQL_TERMINAR, EspejoDAO.OK, 10, "{}", "[]", false, null, Timestamp.valueOf(CREADA), 5);
    }

    @Test void emparejadorCasaPorNombre() {
        doReturn(List.<Object[]>of(new Object[]{4, "Técnico Ana"})).when(jdbc).query(eq(EspejoDAO.SQL_TECNICOS), any(RowMapper.class));
        doReturn(List.<Object[]>of()).when(jdbc).query(eq(EspejoDAO.SQL_EXTERNOS), any(RowMapper.class));
        doReturn(List.<Object[]>of(new Object[]{9, "Usuario Uno", "uuno"})).when(jdbc).query(eq(EspejoDAO.SQL_USUARIOS), any(RowMapper.class));
        Emparejador e = dao.emparejador(Set.of("Sistema"));
        assertEquals(4, e.reparador("Técnico Ana").idTec());
        assertEquals(9, e.usuario("uuno"));
        assertTrue(e.esFirma("Sistema"));
    }

    @Test void motivosConocidos() {
        doReturn(List.of("bat", "lcd")).when(jdbc).queryForList(EspejoDAO.SQL_MOTIVOS, String.class);
        assertEquals(Set.of("bat", "lcd"), dao.motivosConocidos());
    }
}
