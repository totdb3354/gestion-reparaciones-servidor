package com.reparaciones.servidor.dao;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Borrador del modal (1.7.0): si la asignación desaparece entre la comprobación y el INSERT, 409 y no 500. */
class BorradorDAOTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final BorradorDAO dao = new BorradorDAO(jdbc);

    @Test void guardarContraUnaAsignacionQueYaNoExisteEs409() {
        when(jdbc.update(contains("INSERT INTO Reparacion_borrador"), eq("A20261214_7"), eq("{}")))
                .thenThrow(new DataIntegrityViolationException("fk_borrador_reparacion"));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> dao.guardar("A20261214_7", "{}"));
        assertEquals(409, ex.getStatusCode().value());
        assertEquals("La asignación ya fue eliminada, completada o reasignada a otro técnico", ex.getReason());
    }

    @Test void guardarHaceElUpsert() {
        dao.guardar("A20261214_7", "{\"modelo\":\"13\"}");
        verify(jdbc).update(contains("ON DUPLICATE KEY UPDATE"), eq("A20261214_7"), eq("{\"modelo\":\"13\"}"));
    }
}
