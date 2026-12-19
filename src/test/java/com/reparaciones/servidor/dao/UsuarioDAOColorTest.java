package com.reparaciones.servidor.dao;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Color de la cuenta (spec 2026-12-18-color-cuenta): Usuario.COLOR, NULL = azul. */
class UsuarioDAOColorTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final UsuarioDAO dao = new UsuarioDAO(jdbc, mock(PasswordEncoder.class));

    @Test void leeElColorGuardado() {
        when(jdbc.queryForList("SELECT COLOR FROM Usuario WHERE ID_USU = ?", String.class, 8)).thenReturn(List.of("verde"));
        assertEquals("verde", dao.getColor(8));
    }

    @Test void sinColorOSinUsuarioDevuelveNull() {
        when(jdbc.queryForList("SELECT COLOR FROM Usuario WHERE ID_USU = ?", String.class, 8))
                .thenReturn(Arrays.asList((String) null));
        assertNull(dao.getColor(8));
        when(jdbc.queryForList("SELECT COLOR FROM Usuario WHERE ID_USU = ?", String.class, 9)).thenReturn(List.of());
        assertNull(dao.getColor(9));
    }

    @Test void guardaElColorDeEseUsuario() {
        when(jdbc.update("UPDATE Usuario SET COLOR = ? WHERE ID_USU = ?", "granate", 8)).thenReturn(1);
        assertEquals(1, dao.guardarColor(8, "granate"));
        verify(jdbc).update("UPDATE Usuario SET COLOR = ? WHERE ID_USU = ?", "granate", 8);
    }

    @Test void guardarNullVuelveAlAzul() {
        dao.guardarColor(8, null);
        verify(jdbc).update("UPDATE Usuario SET COLOR = ? WHERE ID_USU = ?", null, 8);
    }
}
