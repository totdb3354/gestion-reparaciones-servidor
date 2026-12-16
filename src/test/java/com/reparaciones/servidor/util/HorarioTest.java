package com.reparaciones.servidor.util;

import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

/** Horario por técnico (1.11.0): la regla de la comida y el horario del taller como única fuente. */
class HorarioTest {

    private static Horario.Franja f(String entrada, String salida) {
        return new Horario.Franja(LocalTime.parse(entrada), LocalTime.parse(salida));
    }

    @Test void laComidaSoloSeRestaSiElDiaPasaDeSeisHoras() {
        assertEquals(9.0, Horario.horas(f("08:30", "18:00")), 1e-9);
        assertEquals(8.0, Horario.horas(f("08:30", "17:00")), 1e-9);
        assertEquals(6.0, Horario.horas(f("08:30", "14:30")), 1e-9);   // 6 h justas: no resta
        assertEquals(6.5, Horario.horas(f("08:00", "15:00")), 1e-9);
        assertEquals(4.5, Horario.horas(f("08:30", "13:00")), 1e-9);
    }

    @Test void elTallerDaLasHorasDeSiempre() {
        assertEquals(9.0, Horario.TALLER.horasDe(DayOfWeek.MONDAY), 1e-9);
        assertEquals(9.0, Horario.TALLER.horasDe(DayOfWeek.TUESDAY), 1e-9);
        assertEquals(8.0, Horario.TALLER.horasDe(DayOfWeek.WEDNESDAY), 1e-9);
        assertEquals(8.0, Horario.TALLER.horasDe(DayOfWeek.THURSDAY), 1e-9);
        assertEquals(6.0, Horario.TALLER.horasDe(DayOfWeek.FRIDAY), 1e-9);
        assertEquals(0.0, Horario.TALLER.horasDe(DayOfWeek.SATURDAY), 1e-9);
        assertEquals(0.0, Horario.TALLER.horasDe(DayOfWeek.SUNDAY), 1e-9);
        assertEquals(40.0, Horario.TALLER.horasSemana(), 1e-9);
        assertEquals(40.0, Horario.HORAS_SEMANA_TALLER, 1e-9);
        assertFalse(Horario.TALLER.propio());
        assertNull(Horario.TALLER.franjaDe(DayOfWeek.SATURDAY));
    }

    @Test void elTallerSaleDeJornada() {
        assertEquals(Jornada.SALIDA.size(), Horario.TALLER.dias().size());
        Jornada.SALIDA.forEach((dia, salida) ->
                assertEquals(new Horario.Franja(Jornada.ENTRADA, salida), Horario.TALLER.franjaDe(dia)));
    }

    @Test void unaFranjaQueNoAvanzaNoExiste() {
        assertThrows(IllegalArgumentException.class, () -> f("14:30", "08:30"));
        assertThrows(IllegalArgumentException.class, () -> f("08:30", "08:30"));
    }
}
