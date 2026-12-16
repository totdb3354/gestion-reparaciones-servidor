package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Date;
import java.sql.Time;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** HorarioDAO (1.11.0): agrupar las filas del JOIN en periodos, y guardar sustituyendo el de ese «desde». */
class HorarioDAOTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final HorarioDAO dao = new HorarioDAO(jdbc);
    private static final LocalDate SEP = LocalDate.of(2026, 9, 1);
    private static final LocalDate NOV = LocalDate.of(2026, 11, 1);
    private static final LocalTime E = LocalTime.of(8, 30), S = LocalTime.of(14, 30);

    @Test void agruparJuntaLosDiasDeCadaPeriodoYElTallerVaSinDias() {
        var filas = List.of(
                new HorarioDAO.Fila(10, 4, SEP, false, 1, E, S),
                new HorarioDAO.Fila(10, 4, SEP, false, 2, E, S),
                new HorarioDAO.Fila(11, 4, NOV, true, null, null, null),
                new HorarioDAO.Fila(12, 7, SEP, false, 3, E, LocalTime.of(13, 0)));
        Map<Integer, Periodos> m = HorarioDAO.agrupar(filas);
        assertEquals(2, m.size());
        Periodos p4 = m.get(4);
        assertEquals(2, p4.lista().size());
        assertTrue(p4.en(SEP).propio());
        assertEquals(12.0, p4.en(SEP).horasSemana(), 1e-9);
        assertSame(Horario.TALLER, p4.en(NOV));
        assertEquals(4.5, m.get(7).en(SEP).horasDe(DayOfWeek.WEDNESDAY), 1e-9);
    }

    @Test void guardarBorraElDeEseDiaInsertaElPeriodoYSusDias() {
        when(jdbc.queryForObject(contains("SELECT ID_PERIODO"), eq(Integer.class), eq(4), eq(Date.valueOf(SEP)))).thenReturn(33);
        dao.guardar(4, SEP, Map.of(DayOfWeek.MONDAY, new Horario.Franja(E, S)));
        InOrder orden = inOrder(jdbc);
        orden.verify(jdbc).update(contains("DELETE FROM Horario_Periodo"), eq(4), eq(Date.valueOf(SEP)));
        orden.verify(jdbc).update(contains("INSERT INTO Horario_Periodo"), eq(4), eq(Date.valueOf(SEP)), eq(false));
        orden.verify(jdbc).update(contains("INSERT INTO Horario_Dia"), eq(33), eq(1), eq(Time.valueOf(E)), eq(Time.valueOf(S)));
    }

    @Test void guardarComoElTallerNoMeteDias() {
        dao.guardar(4, NOV, null);
        verify(jdbc).update(contains("DELETE FROM Horario_Periodo"), eq(4), eq(Date.valueOf(NOV)));
        verify(jdbc).update(contains("INSERT INTO Horario_Periodo"), eq(4), eq(Date.valueOf(NOV)), eq(true));
        verifyNoMoreInteractions(jdbc);   // ni busca el ID ni mete días
    }

    @Test void borrarDiceSiHabiaAlgo() {
        when(jdbc.update(contains("DELETE FROM Horario_Periodo"), eq(4), eq(Date.valueOf(SEP)))).thenReturn(1);
        assertTrue(dao.borrar(4, SEP));
        assertFalse(dao.borrar(4, NOV));
    }
}
