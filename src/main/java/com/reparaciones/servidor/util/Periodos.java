package com.reparaciones.servidor.util;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Periodos de horario de un técnico (spec 2026-12-15-horario-por-tecnico): cada uno vale desde su fecha hasta el día
 * antes del siguiente. El «hasta» no se guarda, así que no puede haber huecos ni solapes. Sin periodo en una fecha
 * (ninguno, o la fecha es anterior al primero), el horario del taller.
 */
public final class Periodos {

    /** Un periodo: desde qué día y qué horario. «Como el taller» lleva {@link Horario#TALLER}. */
    public record Periodo(LocalDate desde, Horario horario) {}

    private final List<Periodo> ordenados;

    public Periodos(List<Periodo> periodos) {
        this.ordenados = periodos.stream().sorted(Comparator.comparing(Periodo::desde)).toList();
    }

    /** Por «desde», del más viejo al más nuevo. */
    public List<Periodo> lista() {
        return ordenados;
    }

    /** El periodo que vale en esa fecha: el de «desde» más reciente que no la pase. */
    public Optional<Periodo> vigente(LocalDate fecha) {
        Periodo out = null;
        for (Periodo p : ordenados) {
            if (p.desde().isAfter(fecha)) break;
            out = p;
        }
        return Optional.ofNullable(out);
    }

    /** El horario en esa fecha; el del taller si no hay periodo. */
    public Horario en(LocalDate fecha) {
        return vigente(fecha).map(Periodo::horario).orElse(Horario.TALLER);
    }

    /** Último día del periodo (el día antes del siguiente), o {@code null} si es el último. */
    public LocalDate hasta(Periodo p) {
        int i = ordenados.indexOf(p);
        return i >= 0 && i + 1 < ordenados.size() ? ordenados.get(i + 1).desde().minusDays(1) : null;
    }
}
