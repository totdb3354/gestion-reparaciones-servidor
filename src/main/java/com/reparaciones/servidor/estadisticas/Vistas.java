package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.function.Function;
import java.util.stream.IntStream;

/** Lo que devuelve cada pestaña (spec §6.1). */
public final class Vistas {

    private Vistas() {}

    /**
     * Propiedades de las vistas cuyo tipo es otro esquema ({@code $ref}) y que de verdad pueden ir a null.
     * {@code @Schema(nullable = true)} sobre ellas no sirve: swagger-core lo aplica al componente referenciado
     * (KpiEstadisticas, EstPeriodo, EstObjetivo pasaban a ser nulos en todas partes). Por eso
     * {@code EstadisticasOpenApiConfig} las envuelve en {@code allOf + nullable} a partir de esta lista.
     * Esquema -> propiedades. Mantenerla en sincronía con los {@code null} que producen las vistas:
     * FilaTec.referencia y .objetivo (apoyo y filas sin objetivo), anterior/tallerAnterior (sin periodo anterior).
     */
    public static final Map<String, List<String>> REFERENCIAS_NULABLES = Map.of(
            "EstFilaTecnico", List.of("referencia", "objetivo"),
            "EstEquipo", List.of("anterior", "tallerAnterior"),
            "EstProductividad", List.of("anterior", "tallerAnterior"),
            "EstFilaObjetivo", List.of("objetivo"));

    static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    static final DateTimeFormatter DMYHM = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final String[] MES3 = {"ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic"};

    @Schema(name = "EstFestivo")
    public record FestivoVista(LocalDate fecha, String nombre) {}
    @Schema(name = "EstPeriodo")
    public record PeriodoVista(String id, String tipo, String etiqueta, LocalDate desde, LocalDate hasta, boolean enCurso,
                               boolean incompleto, List<FestivoVista> festivos, int laborables, double minJornadas) {}
    @Schema(name = "EstObjetivo")
    public record ObjetivoVista(double nivel, double resto, double objetivo, boolean mantener) {}
    @Schema(name = "EstFilaTecnico")
    public record FilaTec(int idTec, String nombre, String papel, Kpi kpi, Kpi referencia, ObjetivoVista objetivo, @Schema(nullable = true) String color,
                          @Schema(nullable = true) Boolean cumple, @Schema(nullable = true) List<Double> tendencia) {}
    @Schema(name = "EstGrupo")
    public record GrupoVista(String id, String nombre, List<FilaTec> tecnicos, Kpi total, Kpi referencia, @Schema(nullable = true) List<Double> tendencia) {}
    @Schema(name = "EstSerie")
    public record Serie(String nombre, @ArraySchema(schema = @Schema(nullable = true)) List<Double> valores) {}
    @Schema(name = "EstEvolucion")
    public record Evolucion(String agrupacion, List<String> etiquetas, List<Serie> series) {}
    @Schema(name = "EstPeriodos")
    public record Periodos(List<PeriodoVista> dias, List<PeriodoVista> otros, String calculadoA) {}
    @Schema(name = "EstDia")
    public record Dia(PeriodoVista dia, boolean hoy, @Schema(nullable = true) String hasta, String calculadoA, int diasReferencia, Kpi taller, Kpi referencia,
                      List<GrupoVista> grupos, List<FilaTec> apoyo, List<String> sinTrabajo, List<FestivoVista> festivosDespues,
                      List<Controles.Control> revisar) {}
    @Schema(name = "EstEquipo")
    public record Equipo(PeriodoVista periodo, PeriodoVista anterior, String calculadoA, Kpi taller, Kpi tallerAnterior, Kpi taller6m,
                         List<Referencias.Frase> destacable, List<GrupoVista> grupos, List<FilaTec> apoyo, Evolucion evolucion,
                         List<Controles.Control> revisar) {}
    @Schema(name = "EstHorasExtra")
    public record FilaHorasExtra(int idTec, String nombre, boolean apoyo, Kpi kpi) {}
    @Schema(name = "EstProductividad")
    public record Productividad(PeriodoVista periodo, PeriodoVista anterior, String calculadoA, Kpi taller, Kpi tallerAnterior,
                                Kpi taller6m, List<GrupoVista> grupos, List<Composicion.Barra> composicion,
                                List<FilaHorasExtra> horasExtra, RitmoDelDia.Resultado ritmo, Evolucion evolucionRitmo,
                                List<Controles.Control> revisar) {}
    @Schema(name = "EstFilaObjetivo")
    public record FilaObjetivo(int idTec, String nombre, String grupo, String papel, ObjetivoVista objetivo) {}
    @Schema(name = "EstMetodo")
    public record Metodo(String calculadoA, LocalDate datosDesde, @Schema(nullable = true) String ultimoCierre, List<Controles.Control> controles,
                         List<FilaObjetivo> objetivos, List<Calibracion.Fila> calibracion, List<Anotacion.Fila> anotacion,
                         List<FestivoVista> proximosFestivos) {}

    // ── piezas ───────────────────────────────────────────────────────────────

    private static String hora(Foto f) { return HM.format(f.calculadoA()); }

    private static Indicadores.Seleccion sel(Calendario.Periodo p) { return Indicadores.Seleccion.de(p); }

    private static List<Controles.Control> revisar(Foto f) {
        return Controles.calcular(f).stream().filter(c -> c.estado().equals("REVISAR")).toList();
    }

    public static PeriodoVista vista(Foto f, Calendario.Periodo p) {
        List<FestivoVista> fest = f.festivosLaborables(p.desde(), p.hasta()).stream()
                .map(d -> new FestivoVista(d, f.festivos().get(d))).toList();
        return new PeriodoVista(p.id(), p.tipo().name().toLowerCase(Locale.ROOT), p.etiqueta(), p.desde(), p.hasta(), p.enCurso(),
                p.incompleto(), fest, f.laborables(p.desde(), p.hasta()), Calendario.minJornadas(p.tipo()));
    }

    private static Kpi taller6m(Foto f) {
        return f.memo("k6:taller", () -> Indicadores.kpi(f, Indicadores.taller(), sel(f.calendario().seisMeses())));
    }

    private static List<TecnicoEst> deGrupo(Foto f, String g) {
        return f.tecnicos().values().stream().filter(t -> g.equals(t.papel().grupo()))
                .sorted(Comparator.comparing(TecnicoEst::nombre)).toList();
    }

    private static List<TecnicoEst> conPapel(Foto f, Papel... papeles) {
        Set<Papel> s = EnumSet.copyOf(Arrays.asList(papeles));
        return f.tecnicos().values().stream().filter(t -> s.contains(t.papel()))
                .sorted(Comparator.comparing(TecnicoEst::nombre)).toList();
    }

    private static ObjetivoVista ov(Optional<Referencias.Objetivo> o) {
        return o.map(x -> new ObjetivoVista(x.nivel(), x.resto(), x.objetivo(), x.mantener())).orElse(null);
    }

    private static FilaTec fila(Foto f, TecnicoEst t, Kpi k, Kpi ref, Calendario.Tipo tipo, boolean conTendencia) {
        Optional<Referencias.Objetivo> o = Referencias.objetivo(f, t.idTec());
        Boolean cumple = o.isEmpty() || k.puntosPorJornada() == null || k.jornadas() < Calendario.minJornadas(tipo)
                ? null : k.puntosPorJornada() >= o.get().objetivo();
        return new FilaTec(t.idTec(), t.nombre(), t.papel().name(), k, ref, ov(o), Referencias.color(f, t.idTec(), k, tipo), cumple,
                conTendencia ? Referencias.tendencia(f, Indicadores.tecnico(f, t.idTec())) : null);
    }

    static Calendario.Tipo tipoDe(String agrupacion) {
        return switch (agrupacion) {
            case "semana" -> Calendario.Tipo.SEMANA;
            case "bloque" -> Calendario.Tipo.BLOQUE;
            case "mes" -> Calendario.Tipo.MES;
            default -> throw new IllegalArgumentException("Agrupación desconocida: " + agrupacion);
        };
    }

    private static String etiquetaCorta(Calendario.Periodo p) {
        LocalDate d = p.desde();
        return p.tipo() == Calendario.Tipo.MES ? MES3[d.getMonthValue() - 1] + " " + d.getYear()
                : d.getDayOfMonth() + "-" + MES3[d.getMonthValue() - 1];
    }

    private static Evolucion evolucion(Foto f, String agrupacion, List<Ambito> ambitos, List<Function<Kpi, Double>> medidas,
                                       List<String> nombres) {
        Calendario.Tipo tipo = tipoDe(agrupacion);
        int n = tipo == Calendario.Tipo.BLOQUE ? 6 : tipo == Calendario.Tipo.MES ? 7 : 8;
        List<Calendario.Periodo> ps = f.calendario().ultimas(tipo, n);
        List<Serie> series = new ArrayList<>();
        for (int i = 0; i < ambitos.size(); i++) {
            Ambito a = ambitos.get(i);
            Function<Kpi, Double> m = medidas.get(Math.min(i, medidas.size() - 1));
            List<Double> v = new ArrayList<>();
            for (Calendario.Periodo p : ps) {
                Kpi k = Indicadores.kpi(f, a, sel(p));
                v.add(k.jornadas() > 0 ? m.apply(k) : null);
            }
            series.add(new Serie(nombres == null ? a.nombre() : nombres.get(i), v));
        }
        return new Evolucion(agrupacion, ps.stream().map(Vistas::etiquetaCorta).toList(), series);
    }

    /**
     * Pone a calcular a la vez, en los {@link HilosEstadisticas}, las piezas que no dependen del periodo (controles, ritmo
     * del día, calibración, anotación y el objetivo de cada técnico). Las piden «Método» y «Productividad»: cada pestaña
     * recoge después las suyas como siempre (si una está a medias, {@link Foto#memo} espera; si no ha empezado, la
     * calcula ella) y la siguiente las encuentra hechas.
     * <ul>
     *   <li>No manda las que ya están en la memoria de la foto, hechas o a medias.</li>
     *   <li>Cada tarea, al empezar, se salta si la foto ya no es la que se sirve o si otro hilo ya ha empezado esa pieza.</li>
     *   <li>Un error se queda en la tarea: la pieza no se guarda y quien la pida la vuelve a calcular y lo ve.</li>
     * </ul>
     * Devuelve las tareas mandadas (para las pruebas).
     */
    static List<Future<?>> empezarPiezas(Foto f) {
        Map<String, Runnable> piezas = new LinkedHashMap<>();
        piezas.put(Controles.CLAVE, () -> Controles.calcular(f));
        piezas.put(RitmoDelDia.CLAVE, () -> RitmoDelDia.calcular(f));
        piezas.put(Calibracion.CLAVE, () -> Calibracion.calcular(f));
        piezas.put(Anotacion.CLAVE, () -> Anotacion.calcular(f));
        for (TecnicoEst t : f.tecnicos().values())
            if (t.papel().cuentaEnRitmo()) piezas.put(Referencias.claveObjetivo(t.idTec()), () -> Referencias.objetivo(f, t.idTec()));
        List<Future<?>> mandadas = new ArrayList<>();
        piezas.forEach((clave, calculo) -> {
            if (f.memo().containsKey(clave)) return;
            FutureTask<Void> tarea = new FutureTask<>(() -> {
                if (f.vigente() && !f.memo().containsKey(clave)) calculo.run();
            }, null);
            HilosEstadisticas.mandar(tarea);
            mandadas.add(tarea);
        });
        return mandadas;
    }

    // ── pestañas ─────────────────────────────────────────────────────────────

    public static Periodos periodos(Foto f) {
        Calendario c = f.calendario();
        List<PeriodoVista> otros = new ArrayList<>();
        for (Calendario.Tipo t : List.of(Calendario.Tipo.ULT7, Calendario.Tipo.SEMANA, Calendario.Tipo.BLOQUE,
                Calendario.Tipo.MES, Calendario.Tipo.ULT6M))
            c.de(t).forEach(p -> otros.add(vista(f, p)));
        return new Periodos(c.de(Calendario.Tipo.DIA).stream().map(p -> vista(f, p)).toList(), otros, hora(f));
    }

    public static Optional<Dia> dia(Foto f, LocalDate fecha) {
        Optional<Calendario.Periodo> p = f.calendario().buscar("dia:" + fecha);
        if (p.isEmpty()) return Optional.empty();
        boolean esHoy = fecha.equals(f.hoy());
        LocalTime corte = esHoy ? f.calculadoA().toLocalTime() : null;
        var s = new Indicadores.Seleccion(fecha, fecha, null, corte);
        List<LocalDate> mismos = IntStream.rangeClosed(1, 8).mapToObj(fecha::minusWeeks)
                .filter(d -> !f.festivos().containsKey(d) && !d.isBefore(Calendario.INICIO)).toList();
        var sRef = Indicadores.Seleccion.lista(mismos, corte);
        Kpi taller = Indicadores.kpi(f, Indicadores.taller(), s), ref = Indicadores.kpi(f, Indicadores.taller(), sRef);
        List<GrupoVista> grupos = new ArrayList<>();
        List<String> sinTrabajo = new ArrayList<>();
        for (String g : Indicadores.ORDEN_GRUPOS) {
            List<FilaTec> filas = new ArrayList<>();
            for (TecnicoEst t : deGrupo(f, g)) {
                Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, t.idTec()), s);
                if (k.telefonosTotal() == 0 && k.puntos() == 0) {
                    boolean trabaja = f.horarios().de(t.idTec(), fecha).franjaDe(fecha.getDayOfWeek()) != null;
                    if (trabaja && t.activo() && !f.festivos().containsKey(fecha)) sinTrabajo.add(t.nombre());
                    continue;
                }
                filas.add(fila(f, t, k, Indicadores.kpi(f, Indicadores.tecnico(f, t.idTec()), sRef), Calendario.Tipo.DIA, false));
            }
            if (!filas.isEmpty()) grupos.add(new GrupoVista("grupo:" + g, Indicadores.GRUPOS.get(g), filas,
                    Indicadores.kpi(f, Indicadores.grupo(f, g), s), Indicadores.kpi(f, Indicadores.grupo(f, g), sRef), null));
        }
        List<FilaTec> apoyo = new ArrayList<>();
        for (TecnicoEst t : conPapel(f, Papel.APOYO)) {
            Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, t.idTec()), s);
            if (k.telefonosTotal() > 0) apoyo.add(new FilaTec(t.idTec(), t.nombre(), t.papel().name(), k, null, null, null, null, null));
        }
        List<FestivoVista> despues = f.festivosLaborables(fecha.plusDays(1), f.hoy().minusDays(1)).stream()
                .map(d -> new FestivoVista(d, f.festivos().get(d))).toList();
        return Optional.of(new Dia(vista(f, p.get()), esHoy, esHoy ? HM.format(corte) : null, hora(f), ref.diasTrabajados(),
                taller, ref, grupos, apoyo, sinTrabajo, despues, revisar(f)));
    }

    private static Optional<Calendario.Periodo> periodo(Foto f, String id) {
        return f.calendario().buscar(id).filter(p -> p.tipo() != Calendario.Tipo.DIA);
    }

    private static List<GrupoVista> grupos(Foto f, Calendario.Periodo p, boolean conTendencia) {
        var seis = sel(f.calendario().seisMeses());
        List<GrupoVista> out = new ArrayList<>();
        for (String g : Indicadores.ORDEN_GRUPOS) {
            List<FilaTec> filas = new ArrayList<>();
            for (TecnicoEst t : deGrupo(f, g)) {
                Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, t.idTec()), sel(p));
                Kpi k6 = Referencias.seisMeses(f, t.idTec());
                if (k.telefonosTotal() == 0 && k6.telefonosTotal() == 0) continue;
                filas.add(fila(f, t, k, k6, p.tipo(), conTendencia));
            }
            Ambito ag = Indicadores.grupo(f, g);
            out.add(new GrupoVista(ag.id(), ag.nombre(), filas, Indicadores.kpi(f, ag, sel(p)), f.memo("k6:" + ag.id(), () -> Indicadores.kpi(f, ag, seis)),
                    conTendencia ? Referencias.tendencia(f, ag) : null));
        }
        return out;
    }

    private static List<FilaTec> apoyo(Foto f, Calendario.Periodo p) {
        List<FilaTec> out = new ArrayList<>();
        for (TecnicoEst t : conPapel(f, Papel.APOYO)) {
            Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, t.idTec()), sel(p));
            if (k.telefonosTotal() > 0) out.add(new FilaTec(t.idTec(), t.nombre(), t.papel().name(), k, null, null, null, null, null));
        }
        return out;
    }

    public static Optional<Equipo> equipo(Foto f, String periodoId, String agrupacion) {
        Optional<Calendario.Periodo> op = periodo(f, periodoId);
        if (op.isEmpty()) return Optional.empty();
        Calendario.Periodo p = op.get();
        Optional<Calendario.Periodo> ant = f.calendario().anterior(p);
        List<Ambito> tecs = conPapel(f, Papel.REPARACION, Papel.CRISTAL).stream().map(t -> Indicadores.tecnico(f, t.idTec())).toList();
        return Optional.of(new Equipo(vista(f, p), ant.map(a -> vista(f, a)).orElse(null), hora(f),
                Indicadores.kpi(f, Indicadores.taller(), sel(p)),
                ant.map(a -> Indicadores.kpi(f, Indicadores.taller(), sel(a))).orElse(null),
                taller6m(f),
                Referencias.destacable(f, p), grupos(f, p, true), apoyo(f, p),
                evolucion(f, agrupacion, tecs, List.of(Kpi::puntosPorJornada), null), revisar(f)));
    }

    public static Optional<Productividad> productividad(Foto f, String periodoId, String agrupacion) {
        Optional<Calendario.Periodo> op = periodo(f, periodoId);
        if (op.isEmpty()) return Optional.empty();
        Calendario.Periodo p = op.get();
        empezarPiezas(f);
        Optional<Calendario.Periodo> ant = f.calendario().anterior(p);
        List<Composicion.Barra> barras = new ArrayList<>();
        for (String g : Indicadores.ORDEN_GRUPOS) {
            for (TecnicoEst t : deGrupo(f, g)) {
                if (!t.papel().cuentaEnRitmo()) continue;
                Composicion.Barra b = Composicion.de(f, Indicadores.tecnico(f, t.idTec()), sel(p), false);
                if (b.total() > 0) barras.add(b);
            }
            barras.add(Composicion.de(f, Indicadores.grupo(f, g), sel(p), true));
        }
        List<FilaHorasExtra> extra = new ArrayList<>();
        for (TecnicoEst t : f.tecnicos().values()) {
            if (t.papel() == Papel.NO_CUENTA) continue;
            Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, t.idTec()), sel(p));
            if (k.horasExtra() > 0) extra.add(new FilaHorasExtra(t.idTec(), t.nombre(), t.papel() == Papel.APOYO, k));
        }
        extra.sort(Comparator.comparingDouble((FilaHorasExtra x) -> x.kpi().horasExtra()).reversed());
        Ambito taller = Indicadores.taller();
        return Optional.of(new Productividad(vista(f, p), ant.map(a -> vista(f, a)).orElse(null), hora(f),
                Indicadores.kpi(f, taller, sel(p)), ant.map(a -> Indicadores.kpi(f, taller, sel(a))).orElse(null),
                taller6m(f), grupos(f, p, false), barras, extra,
                RitmoDelDia.calcular(f),
                evolucion(f, agrupacion, List.of(taller, taller), List.of(Kpi::puntosPorJornada, Kpi::telPorJornada),
                        List.of("Puntos por jornada", "Teléfonos por jornada")),
                revisar(f)));
    }

    public static Metodo metodo(Foto f) {
        empezarPiezas(f);
        List<FilaObjetivo> obj = new ArrayList<>();
        for (String g : Indicadores.ORDEN_GRUPOS)
            for (TecnicoEst t : deGrupo(f, g)) {
                Optional<Referencias.Objetivo> o = Referencias.objetivo(f, t.idTec());
                if (!t.activo() && o.isEmpty()) continue;       // quien se fue sin datos suficientes no es una fila de «sin datos»
                obj.add(new FilaObjetivo(t.idTec(), t.nombre(), g, t.papel().name(), ov(o)));
            }
        String ultimo = f.porDia().isEmpty() ? null : f.porDia().lastEntry().getValue().stream()
                .map(Evento::cierre).max(Comparator.naturalOrder()).map(DMYHM::format).orElse(null);
        List<FestivoVista> prox = f.festivos().keySet().stream().filter(d -> d.isAfter(f.hoy())).sorted().limit(14)
                .map(d -> new FestivoVista(d, f.festivos().get(d))).toList();
        return new Metodo(hora(f), Calendario.INICIO, ultimo, Controles.calcular(f), obj, Calibracion.calcular(f),
                Anotacion.calcular(f), prox);
    }
}
