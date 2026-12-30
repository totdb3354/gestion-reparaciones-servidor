package com.reparaciones.servidor.rendimiento;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** El cierre de un día es todo o nada (spec 2026-12-29-progreso-tecnicos §3.1): el DAO real detrás del proxy @Transactional,
 *  con DataSource y Connection simulados para ver el commit y el rollback. Sin @Transactional en cerrarDia, falla. */
@SpringJUnitConfig(RendimientoDAOTransaccionTest.Config.class)
class RendimientoDAOTransaccionTest {

    private static final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private static final LocalDate DIA = LocalDate.of(2026, 12, 29);
    private static final List<FotoDia> FOTOS = List.of(new FotoDia(1, DIA, 104, 12, true, 8.5, 17.25, 16.58));

    @Configuration
    @EnableTransactionManagement
    static class Config {
        @Bean
        DataSource dataSource() {
            return mock(DataSource.class);
        }

        @Bean
        PlatformTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        RendimientoDAO rendimientoDAO() {
            return new RendimientoDAO(jdbc);
        }
    }

    @Autowired RendimientoDAO dao;
    @Autowired DataSource dataSource;

    private Connection connection;

    @BeforeEach
    void resetMocks() throws SQLException {
        reset(dataSource, jdbc);
        connection = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(connection);
    }

    @Test void siFallaElParametroNoSeQuedanLasFotos() throws SQLException {
        when(jdbc.update(startsWith("INSERT INTO Parametro"), eq(20261229)))
                .thenThrow(new DataAccessResourceFailureException("BD caída"));

        assertThrows(DataAccessResourceFailureException.class, () -> dao.cerrarDia(DIA, FOTOS));

        verify(jdbc).update(startsWith("INSERT INTO Progreso_dia"), eq(1), any(), eq(104), eq(12), eq(true), eq(8.5), eq(17.25),
                eq(16.58));
        verify(connection).rollback();
        verify(connection, never()).commit();
    }

    @Test void elDiaEnteroVaEnUnSoloCommit() throws SQLException {
        dao.cerrarDia(DIA, FOTOS);

        verify(connection).commit();
        verify(connection, never()).rollback();
    }
}
