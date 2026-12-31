package com.reparaciones.servidor.service;

import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.*;

/** De qué día se lee cada cosa de la carga: la de hoy y la de un día cerrado (spec 2026-12-29-progreso-tecnicos §3.1). */
class CargaAsignacionesServiceTest {

    static final LocalDate LUNES = LocalDate.of(2026, 12, 28);

    final ReparacionDAO dao = mock(ReparacionDAO.class);
    final HorarioDAO horarioDao = mock(HorarioDAO.class);
    final AusenciaDAO ausenciaDao = mock(AusenciaDAO.class);
    final CargaAsignacionesService s = new CargaAsignacionesService(dao, horarioDao, ausenciaDao);

    private static Timestamp utc(String instante) {
        return Timestamp.from(Instant.parse(instante));
    }

    @Test void conElDiaDadoTodoSaleDeEseDia() {
        CargaAsignacionesService.Estado e = s.cargar(LUNES);
        verify(dao).getAsignacionesCompletadasHoy(utc("2026-12-27T23:00:00Z"));
        verify(horarioDao).vigentes(LUNES);
        verify(ausenciaDao).ausentesEl(LUNES);
        verify(ausenciaDao).salidasEl(LUNES);
        assertEquals(utc("2026-12-27T23:00:00Z").toLocalDateTime(), e.inicioHoy());
    }

    @Test void sinDiaEsElDeHoyEnMadrid() {
        LocalDate antes = LocalDate.now(Jornada.MADRID);
        s.cargar();
        LocalDate despues = LocalDate.now(Jornada.MADRID);
        verify(horarioDao).vigentes(argThat(d -> !d.isBefore(antes) && !d.isAfter(despues)));
    }

    @Test void elDiaCerradoLlevaLoAbiertoAMedianocheYLasHorasDeEseDia() {
        ReparacionResumen abierta = new ReparacionResumen();
        when(dao.getAsignacionesAbiertasAl(utc("2026-12-28T23:00:00Z"))).thenReturn(List.of(abierta));
        when(horarioDao.vigentes(LUNES)).thenReturn(Map.of(2, new Horario(
                Map.of(DayOfWeek.MONDAY, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30))), true)));
        when(ausenciaDao.ausentesEl(LUNES)).thenReturn(Set.of(3));
        when(ausenciaDao.salidasEl(LUNES)).thenReturn(Map.of(2, new Salidas.Marca(LocalTime.of(18, 0), "Responsable")));

        CargaAsignacionesService.Estado e = s.cargarCerrado(LUNES);

        assertEquals(List.of(abierta), e.abiertas());
        assertEquals(List.of(), e.cerradasHoy());
        assertEquals(Set.of(3), e.ausentes());
        assertEquals(utc("2026-12-27T23:00:00Z").toLocalDateTime(), e.inicioHoy());
        assertEquals(9.0, e.horasHoy(2, DayOfWeek.MONDAY), 1e-9);    // de 8:30 a 18:00, con la salida marcada
        assertEquals(9.0, e.horasHoy(1, DayOfWeek.MONDAY), 1e-9);    // el del taller
        verify(dao, never()).getAsignaciones(any());                 // nada de lo que está abierto ahora
    }

    @Test void laMedianocheEsLaDeMadridTambienEnLosCambiosDeHora() {
        for (var caso : Map.of(
                LocalDate.of(2026, 10, 24), "2026-10-24T22:00:00Z",    // aún en verano
                LocalDate.of(2026, 10, 25), "2026-10-25T23:00:00Z",    // el día de 25 horas
                LocalDate.of(2027, 3, 27), "2027-03-27T23:00:00Z",     // aún en invierno
                LocalDate.of(2027, 3, 28), "2027-03-28T22:00:00Z"      // el día de 23 horas
        ).entrySet()) {
            s.cargarCerrado(caso.getKey());
            verify(dao).getAsignacionesAbiertasAl(utc(caso.getValue()));
        }
    }

    /** En vivo, sin salidas el panel sigue con el horario de cada uno; una foto no se guarda con datos a medias. */
    @Test void enVivoDegradaPeroElDiaCerradoLanza() {
        when(ausenciaDao.salidasEl(any())).thenThrow(new IllegalStateException("sin salidas"));
        assertEquals(Map.of(), s.cargar(LUNES).salidas());
        assertThrows(IllegalStateException.class, () -> s.cargarCerrado(LUNES));

        doReturn(Map.of()).when(ausenciaDao).salidasEl(any());
        when(ausenciaDao.ausentesEl(any())).thenThrow(new IllegalStateException("sin ausencias"));
        assertEquals(Set.of(), s.cargar(LUNES).ausentes());
        assertThrows(IllegalStateException.class, () -> s.cargarCerrado(LUNES));

        doReturn(Set.of()).when(ausenciaDao).ausentesEl(any());
        when(horarioDao.vigentes(any())).thenThrow(new IllegalStateException("sin horarios"));
        assertEquals(Map.of(), s.cargar(LUNES).horarios());
        assertThrows(IllegalStateException.class, () -> s.cargarCerrado(LUNES));
    }
}
