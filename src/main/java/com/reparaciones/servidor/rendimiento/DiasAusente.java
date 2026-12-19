package com.reparaciones.servidor.rendimiento;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

/** Días que no viene cada técnico (spec §17), para el cálculo del nivel. Puro. */
@FunctionalInterface
public interface DiasAusente {

    boolean en(int idTec, LocalDate dia);

    DiasAusente NINGUNO = (t, d) -> false;

    static DiasAusente de(Map<Integer, Set<LocalDate>> dias) {
        return (t, d) -> dias.getOrDefault(t, Set.of()).contains(d);
    }
}
