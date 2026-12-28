package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/** Cómo anota cada técnico (spec §4.5 punto 5b; programa externo indicadores.anotacion). 6 meses, solo trabajos R. Desde la
 *  carga por puntos, los del Taller con {@link #MIN_TELEFONOS} teléfonos R o más, y la media es la del taller. */
public final class Anotacion {

    private Anotacion() {}

    public static final double MIN_LAVADOS_ESPERADOS = 5;
    /** Teléfonos R en los 6 meses para tener fila (spec 2026-12-17-carga-por-puntos D12): quien casi solo hace glass no sale
     *  con porcentajes de tres teléfonos. */
    public static final int MIN_TELEFONOS = 20;

    @Schema(name = "FilaAnotacion")
    public record Fila(String ambitoId, String nombre, boolean media, int telefonos, @Schema(nullable = true) Double lineasPorTelefono,
                       @Schema(nullable = true) Double pctTareaComentada, @Schema(nullable = true) Double pctLavado, @Schema(nullable = true) Double lavadoFrenteEsperado, @Schema(nullable = true) Double abrirCerrarPor100,
                       @Schema(nullable = true) Double pctOtroSinComentario) {}

    /** Un teléfono-día con batería o chasis: su modelo y si se le lavó la cámara. */
    private record Td(int tec, String modelo, boolean lav) {}

    private static boolean lavado(Evento e) { return e.tarea() == Tarea.OTRO && "lavado/limpieza".equals(e.detalle()); }

    /** Su clave en la memoria de la foto. */
    static final String CLAVE = "anotacion";

    public static List<Fila> calcular(Foto f) {
        return f.memo(CLAVE, () -> calcularSinMemo(f));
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
            boolean conBateriaOChasis = false, lav = false;
            String modelo = null;
            for (Evento e : l) {
                conBateriaOChasis |= e.tarea() == Tarea.BATERIA || e.tarea() == Tarea.CHASIS;
                lav |= lavado(e);
                if (modelo == null) modelo = e.modelo();
            }
            if (conBateriaOChasis) tds.add(new Td(l.get(0).idTec(), modelo == null ? "" : modelo, lav));
        });
        Map<String, Double> tasaModelo = tds.stream().filter(t -> f.papel(t.tec()) != Papel.APOYO)
                .collect(Collectors.groupingBy(Td::modelo, Collectors.averagingDouble(t -> t.lav() ? 1 : 0)));
        // teléfonos R de cada técnico en los 6 meses (los teléfono-día de porTd)
        Map<Integer, Integer> telefonos = new HashMap<>();
        for (List<Evento> l : porTd.values()) telefonos.merge(l.get(0).idTec(), 1, Integer::sum);
        List<Fila> out = new ArrayList<>();
        for (TecnicoEst t : f.tecnicos().values().stream().sorted(Comparator.comparing(TecnicoEst::nombre)).toList()) {
            if (!t.papel().cuentaEnEquipo() || telefonos.getOrDefault(t.idTec(), 0) < MIN_TELEFONOS) continue;
            Fila fi = fila("tec:" + t.idTec(), t.nombre(), false, Set.of(t.idTec()), x, tds, tasaModelo);
            if (fi != null) out.add(fi);
        }
        Fila media = fila(Indicadores.ID_EQUIPO, "Media del taller", true, Indicadores.equipo(f).tecnicos(), x, tds, tasaModelo);
        if (media != null) out.add(media);
        return out;
    }

    private record TelDia(int tec, LocalDate dia, String imei) {}

    private static Fila fila(String id, String nombre, boolean media, Set<Integer> tecs, List<Evento> x,
                             List<Td> tds, Map<String, Double> tasaModelo) {
        int lineas = 0, otros = 0, sinCom = 0, abrirCerrar = 0;
        Map<String, boolean[]> porRep = new HashMap<>();        // por reparación: {con tarea comentada, con lavado}
        Set<TelDia> reparaciones = new HashSet<>();             // teléfono-día con batería o chasis
        for (Evento e : x) {
            if (!tecs.contains(e.idTec())) continue;
            lineas++;
            boolean comentada = e.tarea().categoria().equals("Tareas con comentario");
            boolean[] r = porRep.computeIfAbsent(e.repTec(), k -> new boolean[2]);
            r[0] |= comentada;
            r[1] |= lavado(e);
            if (comentada) {
                otros++;
                if (e.tarea() == Tarea.SIN_COMENTARIO || (e.tarea() == Tarea.OTRO && "pieza desconocida".equals(e.detalle()))) sinCom++;
            }
            if (e.tarea() == Tarea.BATERIA || e.tarea() == Tarea.CHASIS) reparaciones.add(new TelDia(e.idTec(), e.dia(), e.imei()));
            if (e.tarea() == Tarea.ABRIR || e.tarea() == Tarea.CERRAR || e.tarea() == Tarea.ABRIR_CERRAR) abrirCerrar++;
        }
        if (lineas == 0) return null;
        int ntd = porRep.size(), conComentada = 0, conLavado = 0;
        for (boolean[] r : porRep.values()) {
            if (r[0]) conComentada++;
            if (r[1]) conLavado++;
        }
        double lav = 0, esperado = 0;
        for (Td t : tds) {
            if (!tecs.contains(t.tec())) continue;
            lav += t.lav() ? 1 : 0;
            esperado += tasaModelo.getOrDefault(t.modelo(), 0.0);
        }
        int nRep = reparaciones.size();
        return new Fila(id, nombre, media, ntd, lineas / (double) ntd, conComentada * 100.0 / ntd, conLavado * 100.0 / ntd,
                esperado >= MIN_LAVADOS_ESPERADOS ? lav / esperado : null,
                nRep > 0 ? abrirCerrar * 100.0 / nRep : null,
                otros == 0 ? null : sinCom * 100.0 / otros);
    }
}
