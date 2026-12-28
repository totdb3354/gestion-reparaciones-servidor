package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.DiaDeLinea;
import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Valores;

import java.time.LocalDate;
import java.util.*;

/**
 * Igualación de glass, marco y láser con la línea de reparación (spec 2026-12-17-carga-por-puntos §10.3): un día completo vale
 * lo mismo en todas las líneas. R = puntos por jornada de los días de reparación; G = lo mismo en los días de glass; factor = R/G.
 * Puro.
 */
public final class IgualacionGlass {

    private IgualacionGlass() {}

    public static final List<String> CLAVES = List.of("glass", "marco", "laser");
    /** Los umbrales del tipo de día, los de {@link DiaDeLinea} (aquí como alias). */
    public static final double MIN_JORNADAS_DIA = DiaDeLinea.MIN_JORNADAS_DIA;
    public static final double MAX_GLASS_EN_REPARACION = DiaDeLinea.MAX_GLASS_EN_REPARACION;
    public static final double MIN_LINEA_GLASS = DiaDeLinea.MIN_LINEA_GLASS;
    public static final int MIN_DIAS = 30;

    public record Medida(Double r, Double g, int diasR, int diasG) {
        /** R / G; null con menos de MIN_DIAS de alguno de los dos tipos (se queda el último valor). */
        public Double factor() {
            return r == null || g == null || g <= 0 || diasR < MIN_DIAS || diasG < MIN_DIAS ? null : r / g;
        }
    }

    /** ¿El ERP le calcula un valor? Las tres igualadas (§10.3) y las que calibra por días mezclados (spec
     *  2026-12-22-calibracion-dias-mezclados, decisión 5). Batería (la referencia), abrir, cerrar, revisión y las reglas,
     *  solo a mano. */
    public static boolean calculaElErp(String clave) {
        return CLAVES.contains(clave) || CalibracionDias.CALIBRABLES.contains(clave);
    }

    static boolean esGlass(Evento e) {
        return DiaDeLinea.esGlass(e);
    }

    /** Línea de glass: glass, marco, láser y lo que acompaña a un trabajo G (abrir, cerrar). */
    static boolean deLineaGlass(Evento e) {
        return DiaDeLinea.deLineaGlass(e);
    }

    /** Días de un técnico del equipo en horario laboral, de MIN_JORNADAS_DIA o más, sin los días que no viene. Un día de
     *  reparación tiene el 10 % o menos de sus puntos en glass, marco o láser; uno de glass, el 90 % o más en la línea de
     *  glass. Los mixtos no entran. */
    public static Medida medir(List<Evento> marcados, Jornadas.Horarios horarios, Set<Integer> equipo, DiasAusente ausente,
                               LocalDate desde, LocalDate hasta) {
        Map<String, List<Evento>> porDia = new LinkedHashMap<>();
        for (Evento e : marcados)
            if (!e.extra() && equipo.contains(e.idTec()) && !e.dia().isBefore(desde) && !e.dia().isAfter(hasta)
                    && !ausente.en(e.idTec(), e.dia()))
                porDia.computeIfAbsent(e.idTec() + "|" + e.dia(), k -> new ArrayList<>()).add(e);
        double pR = 0, jR = 0, pG = 0, jG = 0;
        int dR = 0, dG = 0;
        for (List<Evento> dia : porDia.values()) {
            Evento uno = dia.get(0);
            double jornadas = horarios.de(uno.idTec(), uno.dia()).horasDe(uno.dia().getDayOfWeek()) / Jornadas.HORAS_JORNADA;
            DiaDeLinea.Tipo tipo = DiaDeLinea.de(dia, jornadas);
            if (tipo == null || tipo == DiaDeLinea.Tipo.MIXTO) continue;
            double total = 0;
            for (Evento e : dia) total += e.puntos();
            if (tipo == DiaDeLinea.Tipo.REPARACION) { pR += total; jR += jornadas; dR++; }
            else { pG += total; jG += jornadas; dG++; }
        }
        return new Medida(jR > 0 ? pR / jR : null, jG > 0 ? pG / jG : null, dR, dG);
    }

    /** Valores del ERP: los v7 por el factor, con tres decimales. Siempre sobre la v7, para que no se acumule mes a mes. */
    public static Map<String, Double> valores(double factor) {
        Map<String, Double> v7 = Valores.v7().mapa();
        Map<String, Double> out = new LinkedHashMap<>();
        for (String c : CLAVES) out.put(c, Math.round(v7.get(c) * factor * 1000) / 1000.0);
        return out;
    }
}
