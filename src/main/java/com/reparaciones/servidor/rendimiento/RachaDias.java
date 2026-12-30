package com.reparaciones.servidor.rendimiento;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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
        List<Tramo> tramos = new ArrayList<>();
        LocalDate desde = null, hasta = null;
        int n = 0;
        for (Map.Entry<LocalDate, Dia> e : dias.entrySet()) {
            Dia d = e.getValue();
            if (d.resultado() == ResultadoDia.SUMA) {
                if (n == 0) desde = e.getKey();
                hasta = e.getKey();
                n++;
            } else if (d.resultado() == ResultadoDia.CORTA && n > 0) {
                tramos.add(new Tramo(desde, hasta, n, e.getKey(), d.pct()));
                n = 0;
            }
        }
        Tramo actual = n > 0 ? new Tramo(desde, hasta, n, null, null) : null;
        if (actual != null) tramos.add(actual);
        Collections.reverse(tramos);
        Tramo mejor = null;
        for (Tramo t : tramos) if (mejor == null || t.dias() > mejor.dias()) mejor = t;   // va de reciente a antigua: gana la reciente
        return new Resumen(List.copyOf(tramos), actual, mejor);
    }
}
