package com.reparaciones.servidor.util;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

/**
 * Constantes del horario del taller y conversión de la hora de la BD (UTC) a Madrid. Ya no decide nada de
 * Estadísticas: eso lo hace {@link Horario} con el horario de cada técnico (1.10.0 y 1.15.0). Solo importan entrada y
 * salida: la media hora de comida de L–J no tiene hora fija y no se descuenta.
 */
public final class Jornada {

    private Jornada() {}

    /** La BD y el contenedor van en UTC; la comparación se hace siempre en hora de Madrid. */
    public static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

    /** Entrada de todos los días laborables (dato del usuario, 2026-09-08). */
    public static final LocalTime ENTRADA = LocalTime.of(8, 30);

    /**
     * Salida por día de semana (dato del usuario, 2026-09-08). Sábado y domingo ausentes = sin
     * jornada. Con la entrada de las 8:30 forman el horario del taller, {@link Horario#TALLER}, del que
     * salen las horas de la carga (9 / 9 / 8 / 8 / 6, con media hora de comida si el día pasa de 6 h).
     */
    public static final Map<DayOfWeek, LocalTime> SALIDA = Map.of(
            DayOfWeek.MONDAY,    LocalTime.of(18, 0),
            DayOfWeek.TUESDAY,   LocalTime.of(18, 0),
            DayOfWeek.WEDNESDAY, LocalTime.of(17, 0),
            DayOfWeek.THURSDAY,  LocalTime.of(17, 0),
            DayOfWeek.FRIDAY,    LocalTime.of(14, 30));

    /** Cierre en hora de Madrid a partir del Timestamp UTC de la BD (la JVM del contenedor va en UTC). */
    public static ZonedDateTime aMadrid(Timestamp utc) {
        return utc.toInstant().atZone(MADRID);
    }
}
