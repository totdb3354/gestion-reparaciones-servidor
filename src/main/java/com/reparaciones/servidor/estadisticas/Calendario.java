package com.reparaciones.servidor.estadisticas;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.TemporalAdjusters;
import java.util.*;

/**
 * Los periodos de las pestañas (spec §4.1; programa externo indicadores.periodos con semanas «iso»): los 10 últimos
 * días con trabajo y hoy, los últimos 7 días, 26 semanas de lunes a domingo, bloques de 2 semanas, los meses desde que
 * empieza el ERP y los 6 meses (26 semanas). Nada antes de INICIO.
 */
public final class Calendario {

    public static final LocalDate INICIO = LocalDate.of(2026, 6, 11);
    public static final int SEMANAS = 26;
    public static final int DIAS_RECIENTES = 10;

    public enum Tipo { DIA, ULT7, SEMANA, BLOQUE, MES, ULT6M }

    public record Periodo(String id, Tipo tipo, String etiqueta, LocalDate desde, LocalDate hasta, boolean enCurso,
                          boolean incompleto) {
        public boolean contiene(LocalDate d) { return !d.isBefore(desde) && !d.isAfter(hasta); }
    }

    private static final String[] DIAS = {"lunes", "martes", "miércoles", "jueves", "viernes", "sábado", "domingo"};
    private static final String[] MESES = {"enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto",
            "septiembre", "octubre", "noviembre", "diciembre"};

    private final LocalDate hoy;
    private final Map<Tipo, List<Periodo>> porTipo = new EnumMap<>(Tipo.class);

    public Calendario(LocalDate hoy, Collection<LocalDate> diasConTrabajo) {
        this.hoy = hoy;
        porTipo.put(Tipo.DIA, dias(diasConTrabajo));
        porTipo.put(Tipo.ULT7, List.of(new Periodo("ult7", Tipo.ULT7,
                "Últimos 7 días (" + corta(hoy.minusDays(6)) + " a " + corta(hoy) + ")", hoy.minusDays(6), hoy, true, false)));
        porTipo.put(Tipo.SEMANA, semanas());
        porTipo.put(Tipo.BLOQUE, bloques());
        porTipo.put(Tipo.MES, meses());
        LocalDate desde6 = lunes(hoy).minusDays(7L * SEMANAS - 7);
        porTipo.put(Tipo.ULT6M, List.of(new Periodo("ult6m", Tipo.ULT6M, "Últimos 6 meses (26 semanas)", desde6, hoy,
                true, desde6.isBefore(INICIO))));
    }

    public static double minJornadas(Tipo t) {
        return switch (t) {
            case DIA -> 0.5;
            case ULT7, SEMANA -> 2;
            case BLOQUE -> 4;
            case MES -> 8;
            case ULT6M -> 20;
        };
    }

    public static String fechaLarga(LocalDate d) {
        return DIAS[d.getDayOfWeek().getValue() - 1] + " " + d.getDayOfMonth() + " de " + MESES[d.getMonthValue() - 1];
    }

    private static String corta(LocalDate d) { return d.getDayOfMonth() + "-" + MESES[d.getMonthValue() - 1].substring(0, 3); }

    private static String mayus(String s) { return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private static LocalDate lunes(LocalDate d) { return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)); }

    private List<Periodo> dias(Collection<LocalDate> conTrabajo) {
        List<Periodo> out = new ArrayList<>();
        out.add(new Periodo("dia:" + hoy, Tipo.DIA, "Hoy, " + fechaLarga(hoy), hoy, hoy, true, false));
        conTrabajo.stream().filter(d -> d.isBefore(hoy) && !d.isBefore(INICIO)).distinct()
                .sorted(Comparator.reverseOrder()).limit(DIAS_RECIENTES)
                .forEach(d -> out.add(new Periodo("dia:" + d, Tipo.DIA, mayus(fechaLarga(d)), d, d, false, false)));
        return out;
    }

    private List<Periodo> semanas() {
        List<Periodo> out = new ArrayList<>();
        LocalDate l = lunes(hoy);
        for (int k = 0; k < SEMANAS; k++, l = l.minusWeeks(1)) {
            LocalDate fin = l.plusDays(6);
            if (fin.isBefore(INICIO)) break;
            boolean enCurso = !fin.isBefore(hoy);
            out.add(new Periodo("semana:" + l, Tipo.SEMANA, "Semana del " + corta(l) + " al " + corta(fin)
                    + (enCurso ? " (en curso)" : ""), l, enCurso ? hoy : fin, enCurso, l.isBefore(INICIO)));
        }
        return out;
    }

    private List<Periodo> bloques() {
        List<Periodo> out = new ArrayList<>();
        LocalDate l = lunes(hoy).minusWeeks(1);
        for (int k = 0; k < SEMANAS / 2; k++, l = l.minusWeeks(2)) {
            LocalDate fin = l.plusDays(13);
            if (fin.isBefore(INICIO)) break;
            boolean enCurso = !fin.isBefore(hoy);
            out.add(new Periodo("bloque:" + l, Tipo.BLOQUE, "Bloque del " + corta(l) + " al " + corta(fin)
                    + (enCurso ? " (en curso)" : ""), l, enCurso ? hoy : fin, enCurso, l.isBefore(INICIO)));
        }
        return out;
    }

    private List<Periodo> meses() {
        List<Periodo> out = new ArrayList<>();
        for (YearMonth m = YearMonth.from(hoy); !m.isBefore(YearMonth.from(INICIO)); m = m.minusMonths(1)) {
            LocalDate desde = m.atDay(1), fin = m.atEndOfMonth();
            boolean enCurso = !fin.isBefore(hoy), incompleto = desde.isBefore(INICIO);
            String et = mayus(MESES[m.getMonthValue() - 1]) + " de " + m.getYear()
                    + (enCurso ? " (en curso)" : incompleto ? " (incompleto: el ERP empieza el 11/06/2026)" : "");
            out.add(new Periodo("mes:" + m, Tipo.MES, et, desde, enCurso ? hoy : fin, enCurso, incompleto));
        }
        return out;
    }

    public List<Periodo> de(Tipo t) { return porTipo.get(t); }

    public Periodo seisMeses() { return porTipo.get(Tipo.ULT6M).get(0); }

    public Optional<Periodo> buscar(String id) {
        return porTipo.values().stream().flatMap(List::stream).filter(p -> p.id().equals(id)).findFirst();
    }

    public Optional<Periodo> anterior(Periodo p) {
        if (p.tipo() == Tipo.ULT7) {
            LocalDate h = p.desde().minusDays(1);
            return Optional.of(new Periodo("ult7a", Tipo.ULT7, "Los 7 días anteriores", h.minusDays(6), h, false, false));
        }
        if (p.tipo() == Tipo.DIA || p.tipo() == Tipo.ULT6M) return Optional.empty();
        List<Periodo> l = porTipo.get(p.tipo());
        int i = l.indexOf(p);
        return i >= 0 && i + 1 < l.size() ? Optional.of(l.get(i + 1)) : Optional.empty();
    }

    /** Los n periodos más recientes de un tipo, del más antiguo al más reciente. */
    public List<Periodo> ultimas(Tipo t, int n) {
        List<Periodo> l = new ArrayList<>(porTipo.get(t).subList(0, Math.min(n, porTipo.get(t).size())));
        Collections.reverse(l);
        return l;
    }
}
