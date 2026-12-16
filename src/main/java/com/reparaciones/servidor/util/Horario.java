package com.reparaciones.servidor.util;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * Horario de un técnico (spec 2026-12-15-horario-por-tecnico): para cada día que trabaja, su entrada y su salida. Las
 * horas de un día son salida − entrada, menos media hora de comida si pasa de 6 h; con eso el taller da 9/9/8/8/6, las
 * horas sobre las que se midieron los máximos de la carga. {@link #TALLER} es la única fuente del horario del taller.
 *
 * @param dias   días que trabaja (los que faltan, no trabaja)
 * @param propio {@code true} si es un horario propio del técnico; {@code false} en {@link #TALLER}
 */
public record Horario(Map<DayOfWeek, Franja> dias, boolean propio) {

    /** Entrada y salida de un día. La salida tiene que ser posterior a la entrada. */
    public record Franja(LocalTime entrada, LocalTime salida) {
        public Franja {
            Objects.requireNonNull(entrada, "entrada");
            Objects.requireNonNull(salida, "salida");
            if (!salida.isAfter(entrada)) throw new IllegalArgumentException("La salida tiene que ser posterior a la entrada");
        }
    }

    private static final Duration COMIDA = Duration.ofMinutes(30);
    private static final Duration SIN_COMIDA_HASTA = Duration.ofHours(6);

    public Horario {
        dias = Map.copyOf(dias);
    }

    /** El del taller: entrada {@link Jornada#ENTRADA} y la salida de {@link Jornada#SALIDA}. */
    public static final Horario TALLER = taller();

    /** Horas de la semana del taller (40): la referencia del reparto automático de glass. */
    public static final double HORAS_SEMANA_TALLER = TALLER.horasSemana();

    private static Horario taller() {
        Map<DayOfWeek, Franja> m = new EnumMap<>(DayOfWeek.class);
        Jornada.SALIDA.forEach((dia, salida) -> m.put(dia, new Franja(Jornada.ENTRADA, salida)));
        return new Horario(m, false);
    }

    /** Horas de trabajo de una franja: salida − entrada, menos 30 min si pasa de 6 h. */
    public static double horas(Franja f) {
        Duration d = Duration.between(f.entrada(), f.salida());
        if (d.compareTo(SIN_COMIDA_HASTA) > 0) d = d.minus(COMIDA);
        return d.toMinutes() / 60.0;
    }

    /** Horas de ese día; 0 si no trabaja. */
    public double horasDe(DayOfWeek dia) {
        Franja f = dias.get(dia);
        return f == null ? 0 : horas(f);
    }

    /** Franja de ese día, o {@code null} si no trabaja (para las Estadísticas: «en jornada»). */
    public Franja franjaDe(DayOfWeek dia) {
        return dias.get(dia);
    }

    public double horasSemana() {
        return dias.values().stream().mapToDouble(Horario::horas).sum();
    }
}
