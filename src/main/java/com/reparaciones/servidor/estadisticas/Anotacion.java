package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/** Cómo anota cada técnico (spec §4.5 punto 5b; programa externo indicadores.anotacion). 6 meses, solo trabajos R. */
public final class Anotacion {

    private Anotacion() {}

    public static final double MIN_LAVADOS_ESPERADOS = 5;

    @Schema(name = "FilaAnotacion")
    public record Fila(String ambitoId, String nombre, boolean media, int telefonos, @Schema(nullable = true) Double lineasPorTelefono,
                       @Schema(nullable = true) Double pctTareaComentada, @Schema(nullable = true) Double pctLavado, @Schema(nullable = true) Double lavadoFrenteEsperado, @Schema(nullable = true) Double abrirCerrarPor100,
                       @Schema(nullable = true) Double pctOtroSinComentario) {}

    /** Un teléfono-día con batería o chasis: su modelo y si se le lavó la cámara. */
    private record Td(int tec, String modelo, boolean lav) {}

    private static boolean lavado(Evento e) { return e.tarea() == Tarea.OTRO && "lavado/limpieza".equals(e.detalle()); }

    public static List<Fila> calcular(Foto f) {
        return f.memo("anotacion", () -> calcularSinMemo(f));
    }

    private static List<Fila> calcularSinMemo(Foto f) {
        var p = f.calendario().seisMeses();
        List<Evento> x = new ArrayList<>();
        for (List<Evento> l : f.porDia().subMap(p.desde(), true, p.hasta(), true).values())
            for (Evento e : l) if (e.clase() == 'R') x.add(e);
        // lavado esperado: tasa de lavado de cada modelo en los teléfonos-día con batería o chasis
        Map<String, List<Evento>> porTd = x.stream().collect(Collectors.groupingBy(e -> e.idTec() + "|" + e.dia() + "|" + e.imei()));
        List<Td> tds = new ArrayList<>();
        porTd.values().forEach(l -> {
            if (l.stream().noneMatch(e -> e.tarea() == Tarea.BATERIA || e.tarea() == Tarea.CHASIS)) return;
            String modelo = l.stream().map(Evento::modelo).filter(Objects::nonNull).findFirst().orElse("");
            tds.add(new Td(l.get(0).idTec(), modelo, l.stream().anyMatch(Anotacion::lavado)));
        });
        Map<String, Double> tasaModelo = tds.stream().filter(t -> f.papel(t.tec()) != Papel.APOYO)
                .collect(Collectors.groupingBy(Td::modelo, Collectors.averagingDouble(t -> t.lav() ? 1 : 0)));
        List<Fila> out = new ArrayList<>();
        for (TecnicoEst t : f.tecnicos().values().stream().sorted(Comparator.comparing(TecnicoEst::nombre)).toList()) {
            if (t.papel() != Papel.REPARACION && t.papel() != Papel.POSVENTA) continue;
            Fila fi = fila("tec:" + t.idTec(), t.nombre(), false, Set.of(t.idTec()), x, tds, tasaModelo);
            if (fi != null) out.add(fi);
        }
        Ambito g = Indicadores.grupo(f, "reparacion");
        Fila media = fila(g.id(), "Media del grupo", true, g.tecnicos(), x, tds, tasaModelo);
        if (media != null) out.add(media);
        return out;
    }

    private static Fila fila(String id, String nombre, boolean media, Set<Integer> tecs, List<Evento> x,
                             List<Td> tds, Map<String, Double> tasaModelo) {
        List<Evento> g = x.stream().filter(e -> tecs.contains(e.idTec())).toList();
        if (g.isEmpty()) return null;
        Map<String, List<Evento>> porRep = g.stream().collect(Collectors.groupingBy(Evento::repTec));
        int ntd = porRep.size();
        long conComentada = porRep.values().stream().filter(l -> l.stream().anyMatch(e -> e.tarea().categoria().equals("Tareas con comentario"))).count();
        long conLavado = porRep.values().stream().filter(l -> l.stream().anyMatch(Anotacion::lavado)).count();
        List<Evento> otros = g.stream().filter(e -> e.tarea().categoria().equals("Tareas con comentario")).toList();
        long sinCom = otros.stream().filter(e -> e.tarea() == Tarea.SIN_COMENTARIO
                || (e.tarea() == Tarea.OTRO && "pieza desconocida".equals(e.detalle()))).count();
        long reparaciones = g.stream().filter(e -> e.tarea() == Tarea.BATERIA || e.tarea() == Tarea.CHASIS)
                .map(e -> e.idTec() + "|" + e.dia() + "|" + e.imei()).distinct().count();
        long abrirCerrar = g.stream().filter(e -> e.tarea() == Tarea.ABRIR || e.tarea() == Tarea.CERRAR || e.tarea() == Tarea.ABRIR_CERRAR).count();
        double lav = 0, esperado = 0;
        for (Td t : tds) {
            if (!tecs.contains(t.tec())) continue;
            lav += t.lav() ? 1 : 0;
            esperado += tasaModelo.getOrDefault(t.modelo(), 0.0);
        }
        return new Fila(id, nombre, media, ntd, g.size() / (double) ntd, conComentada * 100.0 / ntd, conLavado * 100.0 / ntd,
                esperado >= MIN_LAVADOS_ESPERADOS ? lav / esperado : null,
                reparaciones > 0 ? abrirCerrar * 100.0 / reparaciones : null,
                otros.isEmpty() ? null : sinCom * 100.0 / otros.size());
    }
}
