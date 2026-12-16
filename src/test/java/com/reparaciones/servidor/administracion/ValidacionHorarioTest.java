package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ValidacionHorarioTest {

    private static String rechazo(Runnable r) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, r::run);
        assertEquals(422, e.getStatusCode().value());
        return e.getReason();
    }

    @Test void diasValidos() {
        Map<DayOfWeek, Horario.Franja> m = ValidacionHorario.dias(List.of(new DiaHorario(1, "08:30", "14:30"), new DiaHorario(5, "08:30", "14:30")));
        assertEquals(2, m.size());
        assertEquals(LocalTime.of(14, 30), m.get(DayOfWeek.FRIDAY).salida());
    }

    @Test void diasDeUnPropioSinDiasNoFallaYSaleVacio() {
        assertEquals(List.of(), ValidacionHorario.diasDe(new Horario(Map.of(), true)));
    }

    @Test void diasDeSaleDeLunesADomingo() {
        Horario h = new Horario(Map.of(DayOfWeek.FRIDAY, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30)),
                DayOfWeek.MONDAY, new Horario.Franja(LocalTime.of(9, 0), LocalTime.of(13, 0))), true);
        assertEquals(List.of(new DiaHorario(1, "09:00", "13:00"), new DiaHorario(5, "08:30", "14:30")), ValidacionHorario.diasDe(h));
    }

    @Test void cadaRechazoConSuMensaje() {
        assertEquals(ValidacionHorario.MSG_SIN_DIAS, rechazo(() -> ValidacionHorario.dias(List.of())));
        assertEquals(ValidacionHorario.MSG_SIN_DIAS, rechazo(() -> ValidacionHorario.dias(null)));
        assertEquals(ValidacionHorario.MSG_DIA, rechazo(() -> ValidacionHorario.dias(List.of(new DiaHorario(8, "08:30", "14:30")))));
        assertEquals(ValidacionHorario.MSG_DIA_REPETIDO, rechazo(() -> ValidacionHorario.dias(List.of(
                new DiaHorario(1, "08:30", "14:30"), new DiaHorario(1, "09:00", "14:30")))));
        assertEquals(ValidacionHorario.MSG_HORA, rechazo(() -> ValidacionHorario.dias(List.of(new DiaHorario(1, "8:30", "14:30")))));
        assertEquals(ValidacionHorario.MSG_HORA, rechazo(() -> ValidacionHorario.dias(List.of(new DiaHorario(1, "25:00", "26:00")))));
        assertEquals("La salida tiene que ser posterior a la entrada: Martes.",
                rechazo(() -> ValidacionHorario.dias(List.of(new DiaHorario(2, "14:30", "08:30")))));
        assertEquals(ValidacionHorario.MSG_FECHA, rechazo(() -> ValidacionHorario.fecha("15/12/2026")));
        assertEquals(ValidacionHorario.MSG_HORA, rechazo(() -> ValidacionHorario.dias(List.of(new DiaHorario(1, "24:00", "23:00")))));
        assertEquals(ValidacionHorario.MSG_FECHA, rechazo(() -> ValidacionHorario.fecha("+12345-01-01")));
        assertEquals(ValidacionHorario.MSG_FECHA, rechazo(() -> ValidacionHorario.fecha("1999-12-31")));
        assertEquals(LocalDate.of(2026, 12, 15), ValidacionHorario.fecha("2026-12-15"));
    }

    @Test void textoDelLog() {
        assertEquals("como el taller", ValidacionHorario.texto(Horario.TALLER));
        Map<DayOfWeek, Horario.Franja> m = new java.util.EnumMap<>(DayOfWeek.class);
        for (int d = 1; d <= 5; d++) m.put(DayOfWeek.of(d), new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30)));
        assertEquals("L–V 8:30–14:30", ValidacionHorario.texto(new Horario(m, true)));
        m.put(DayOfWeek.WEDNESDAY, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(13, 0)));
        assertEquals("L–M 8:30–14:30 · X 8:30–13:00 · J–V 8:30–14:30", ValidacionHorario.texto(new Horario(m, true)));
    }
}
