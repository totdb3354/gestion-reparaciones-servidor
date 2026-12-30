package com.reparaciones.servidor.rendimiento;

import java.time.LocalDate;
import java.util.List;
import java.util.SortedMap;

/** Racha de días al 100 % (spec 2026-12-29-progreso-tecnicos §4). No es la de las mejores jornadas seguidas ({@link Rachas}, «Mejor
 *  tramo» en la web). Puro. */
public final class RachaDias {

    private RachaDias() {}

    /** Una racha: su primer y su último día que suman, cuántos suman y el día que la cortó con su porcentaje (null si sigue). */
    public record Tramo(LocalDate desde, LocalDate hasta, int dias, LocalDate corte, Integer pctCorte) {}

    /** tramos: de la más reciente a la más antigua. actual: la que sigue abierta, o null si no hay ningún día que sume desde el
     *  último que corta. mejor: la más larga (la más reciente si empatan), o null sin ninguna. */
    public record Resumen(List<Tramo> tramos, Tramo actual, Tramo mejor) {
        public int diasActual() {
            return actual == null ? 0 : actual.dias();
        }

        public int diasMejor() {
            return mejor == null ? 0 : mejor.dias();
        }
    }

    /** Un día cerrado con su resultado y su porcentaje (null sin foto). */
    public record Dia(ResultadoDia resultado, Integer pct) {}

    public static Resumen de(SortedMap<LocalDate, Dia> dias) {
        throw new UnsupportedOperationException("Task S2");
    }
}
