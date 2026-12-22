package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.util.*;
import java.util.stream.Collectors;

/** Objetivo de cada técnico, color, «Lo más destacable» y tendencia (spec §4.3 y §5.9; programa externo
 *  indicadores.objetivos y la plantilla: colorObj, destacable, tendencia). */
public final class Referencias {

    private Referencias() {}

    static final Locale ES = Locale.forLanguageTag("es-ES");
    public static final double ROJO = 0.85, DESTACA = 0.15;
    public static final double MIN_JORNADAS_DESTACABLE = 3;

    public record Objetivo(double nivel, double resto, double objetivo, boolean mantener) {}

    @Schema(name = "FraseDestacable")
    public record Frase(String tono, @Schema(nullable = true) String nombre, String texto) {}

    /** Los 6 meses de un técnico, guardados en la foto (lo piden el objetivo, la fila y «lo más destacable»). */
    public static Kpi seisMeses(Foto f, int idTec) {
        return f.memo("k6:" + idTec, () -> Indicadores.kpi(f, Indicadores.tecnico(f, idTec),
                Indicadores.Seleccion.de(f.calendario().seisMeses())));
    }

    /** Guardado en la foto, y también los 6 meses de cada técnico, de los que sale el resto del Taller (un solo equipo:
     *  spec 2026-12-17-carga-por-puntos D12). */
    public static Optional<Objetivo> objetivo(Foto f, int idTec) {
        return f.memo(claveObjetivo(idTec), () -> calcularObjetivo(f, idTec));
    }

    /** La clave del objetivo de un técnico en la memoria de la foto. */
    static String claveObjetivo(int idTec) { return "objetivo:" + idTec; }

    private static Optional<Objetivo> calcularObjetivo(Foto f, int idTec) {
        TecnicoEst t = f.tecnicos().get(idTec);
        if (t == null || !t.papel().cuentaEnEquipo()) return Optional.empty();
        Kpi yo = seisMeses(f, idTec);
        if (yo.puntosPorJornada() == null || yo.jornadas() < Calendario.minJornadas(Calendario.Tipo.ULT6M)) return Optional.empty();
        Set<Integer> resto = f.tecnicos().values().stream()
                .filter(x -> x.idTec() != idTec && x.papel().cuentaEnEquipo())
                .map(TecnicoEst::idTec).collect(Collectors.toSet());
        if (resto.isEmpty()) return Optional.empty();
        // Puntos por jornada del resto en 6 meses: lo mismo que Indicadores.puntosPorJornada de su ámbito (los puntos y las
        // horas de jornada son sumas por técnico y día), sumando los 6 meses de cada uno, que ya están en la foto. Con un
        // solo equipo el resto es casi todo el taller: recorrerlo entero por cada técnico se pasaba del tiempo de la foto.
        double pts = 0, horas = 0;
        for (int otro : resto) {
            Kpi k = seisMeses(f, otro);
            pts += k.puntos();
            horas += k.horasOrdinarias();
        }
        double jor = horas / Jornadas.HORAS_JORNADA;
        if (jor <= 0) return Optional.empty();
        double nivel = yo.puntosPorJornada(), media = pts / jor;
        boolean peor = nivel < media;
        return Optional.of(new Objetivo(nivel, media, peor ? (nivel + media) / 2 : nivel, !peor));
    }

    public static String color(Foto f, int idTec, Kpi k, Calendario.Tipo tipo) {
        if (tipo == Calendario.Tipo.DIA || k.puntosPorJornada() == null || k.jornadas() < Calendario.minJornadas(tipo)) return null;
        Optional<Objetivo> o = objetivo(f, idTec);
        if (o.isEmpty()) return null;
        if (k.puntosPorJornada() >= o.get().objetivo()) return "bueno";
        if (k.puntosPorJornada() <= ROJO * o.get().nivel()) return "malo";
        return null;
    }

    public static List<Double> tendencia(Foto f, Ambito a) {
        List<Double> out = new ArrayList<>();
        for (Calendario.Periodo p : f.calendario().ultimas(Calendario.Tipo.SEMANA, 8)) {
            Kpi k = Indicadores.kpi(f, a, Indicadores.Seleccion.de(p));
            out.add(k.jornadas() > 0 ? k.puntosPorJornada() : null);
        }
        return out;
    }

    public static List<Frase> destacable(Foto f, Calendario.Periodo p) {
        if (p.tipo() == Calendario.Tipo.ULT6M) return List.of();
        record Caso(TecnicoEst t, double r, double ppj, double ppj6) {}
        List<Caso> malos = new ArrayList<>(), buenos = new ArrayList<>();
        for (TecnicoEst t : f.tecnicos().values()) {
            if (!t.papel().cuentaEnEquipo()) continue;
            Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, t.idTec()), Indicadores.Seleccion.de(p));
            Kpi k6 = seisMeses(f, t.idTec());
            if (k.jornadas() < MIN_JORNADAS_DESTACABLE || k.puntosPorJornada() == null || k6.puntosPorJornada() == null) continue;
            double r = k.puntosPorJornada() / k6.puntosPorJornada() - 1;
            if (r <= -DESTACA) malos.add(new Caso(t, r, k.puntosPorJornada(), k6.puntosPorJornada()));
            else if (r >= DESTACA) buenos.add(new Caso(t, r, k.puntosPorJornada(), k6.puntosPorJornada()));
        }
        malos.sort(Comparator.comparingDouble(Caso::r));
        buenos.sort(Comparator.comparingDouble(Caso::r).reversed());
        List<Frase> out = new ArrayList<>();
        for (Caso c : malos) out.add(new Frase("mal", c.t().nombre(), String.format(ES,
                "%.1f puntos por jornada, un %d %% por debajo de sus 6 meses (%.1f).", c.ppj(), Math.round(-c.r() * 100), c.ppj6())));
        for (Caso c : buenos) out.add(new Frase("bien", c.t().nombre(), String.format(ES,
                "%.1f puntos por jornada, un %d %% por encima de sus 6 meses (%.1f).", c.ppj(), Math.round(c.r() * 100), c.ppj6())));
        if (out.isEmpty()) return List.of(new Frase("bien", null,
                "Nadie se aleja un 15 % o más de su ritmo de los últimos 6 meses en este periodo."));
        return out.subList(0, Math.min(7, out.size()));
    }
}
