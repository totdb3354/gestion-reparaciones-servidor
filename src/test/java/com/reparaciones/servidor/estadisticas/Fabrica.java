package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.util.Periodos;

import java.time.*;
import java.util.*;

/** Datos inventados para las pruebas de estadísticas (sin nombres reales). */
final class Fabrica {

    private Fabrica() {}

    static final Valores V = Valores.v7();
    private static long imeis = 0, reps = 0;

    static synchronized String imeiNuevo() { return String.format("35%013d", ++imeis); }

    static synchronized FilaTrabajo fila(char clase, int tec, String imei, LocalDateTime cuando, String tipo, String obs) {
        return new FilaTrabajo(clase + String.valueOf(++reps), tec, imei, cuando, tipo, obs);
    }

    static FilaTrabajo r(int tec, String imei, LocalDateTime cuando, String tipo) { return fila('R', tec, imei, cuando, tipo, null); }

    /** {@code porDia} baterías de teléfonos distintos cada día de lunes a viernes entre dos fechas, desde las 9:00 cada 20 min. */
    static List<FilaTrabajo> baterias(int tec, LocalDate desde, LocalDate hasta, int porDia) {
        List<FilaTrabajo> out = new ArrayList<>();
        for (LocalDate d = desde; !d.isAfter(hasta); d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() > 5) continue;
            for (int k = 0; k < porDia; k++) out.add(r(tec, imeiNuevo(), d.atTime(9, 0).plusMinutes(20L * k), "bati13"));
        }
        return out;
    }

    static Foto foto(LocalDateTime ahora, List<TecnicoEst> tecnicos, List<FilaTrabajo> filas) {
        return Foto.construir(ahora, filas, tecnicos, Map.of(), Map.of(), V);
    }

    static Foto foto(LocalDateTime ahora, List<TecnicoEst> tecnicos, List<FilaTrabajo> filas,
                     Map<LocalDate, String> festivos, Map<Integer, Periodos> periodos) {
        return Foto.construir(ahora, filas, tecnicos, festivos, periodos, V);
    }
}
