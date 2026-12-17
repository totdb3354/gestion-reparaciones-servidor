package com.reparaciones.servidor.util;

import org.junit.jupiter.api.Test;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Conversión de la hora de la BD (UTC) a la de Madrid. */
class JornadaTest {

    @Test void aMadridConvierteElTimestampUtcDeLaBd() {
        // viernes 28/08 20:30Z = 22:30 Madrid (verano): mismo día
        ZonedDateTime z = Jornada.aMadrid(Timestamp.from(Instant.parse("2026-08-28T20:30:00Z")));
        assertEquals(LocalDate.of(2026, 8, 28), z.toLocalDate());
        assertEquals(LocalTime.of(22, 30), z.toLocalTime());
        // 28/08 22:30Z = sábado 29/08 00:30 Madrid: la fecha del cierre es la de Madrid
        ZonedDateTime s = Jornada.aMadrid(Timestamp.from(Instant.parse("2026-08-28T22:30:00Z")));
        assertEquals(LocalDate.of(2026, 8, 29), s.toLocalDate());
    }

    @Test void enInviernoSeConvierteEnHoraLocal() {
        // lunes 12/01 17:00Z = 18:00 Madrid (invierno, UTC+1)
        assertEquals(LocalTime.of(18, 0), Jornada.aMadrid(Timestamp.from(Instant.parse("2026-01-12T17:00:00Z"))).toLocalTime());
    }
}
