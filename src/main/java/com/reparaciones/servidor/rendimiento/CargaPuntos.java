package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha;

import java.time.LocalDate;
import java.util.*;
import java.util.function.Predicate;

/**
 * La carga de hoy en puntos (spec 2026-12-17-carga-por-puntos §5.3 y §6). Verde = puntos de hoy; de arriba = verde + lo que
 * queda de cada asignación abierta (estimación de su tipo menos lo ya hecho en ella, nunca negativo). En la misma pasada, lo
 * hecho hoy por pieza o tarea para la burbuja del panel (spec 2026-12-28-salida-del-dia §8.2): mismos eventos, mismo día,
 * mismos técnicos y mismo alcance que los puntos de hoy. Puro.
 */
public final class CargaPuntos {

    private CargaPuntos() {}

    /** tareas: lo hecho hoy por pieza o tarea en este alcance, agrupado y en orden ({@link HechoPorTarea}). */
    public record Fila(int idTec, double hecho, double pendiente, double cien, double pctHecho, double pctPendiente,
                       List<TareaHecha> tareas) {
        /** Sin recuentos (las pruebas de antes de la 1.20.0). */
        public Fila(int idTec, double hecho, double pendiente, double cien, double pctHecho, double pctPendiente) {
            this(idTec, hecho, pendiente, cien, pctHecho, pctPendiente, List.of());
        }
    }

    /** @param imeiConCliente null = alcance Total; si no, solo cuenta lo de los IMEI con cliente (alcance Pedidos). */
    public static Map<Integer, Fila> calcular(LocalDate hoy, List<Evento> conPuntos, List<Asignacion> abiertas,
                                              Map<TipoAsignacion, Double> estimacion, Map<Integer, Double> cienHoy,
                                              Predicate<String> imeiConCliente) {
        Map<Integer, double[]> acc = new HashMap<>();
        for (Integer id : cienHoy.keySet()) acc.put(id, new double[2]);
        Map<String, List<Evento>> porTecImei = new HashMap<>();
        Map<Integer, List<Evento>> deHoy = new HashMap<>();
        for (Evento e : conPuntos) {
            porTecImei.computeIfAbsent(e.idTec() + "|" + e.imei(), k -> new ArrayList<>()).add(e);
            if (!e.dia().equals(hoy) || !acc.containsKey(e.idTec())) continue;
            if (imeiConCliente != null && !imeiConCliente.test(e.imei())) continue;
            acc.get(e.idTec())[0] += e.puntos();
            deHoy.computeIfAbsent(e.idTec(), k -> new ArrayList<>()).add(e);
        }
        for (Asignacion a : abiertas) {
            if (!acc.containsKey(a.idTec()) || a.enEspera()) continue;
            if (imeiConCliente != null && !a.conCliente()) continue;
            double est = estimacion.getOrDefault(a.tipo(), 0.0);
            double hecho = Estimaciones.hechoEn(a, porTecImei.getOrDefault(a.idTec() + "|" + a.imei(), List.of()));
            acc.get(a.idTec())[1] += Math.max(est - hecho, 0);
        }
        Map<Integer, Fila> out = new LinkedHashMap<>();
        acc.forEach((id, x) -> {
            double cien = cienHoy.get(id);
            double ph = cien > 0 ? x[0] / cien * 100 : 0;
            double pp = cien > 0 ? x[1] / cien * 100 : 0;
            out.put(id, new Fila(id, x[0], x[1], cien, ph, pp, HechoPorTarea.lineas(deHoy.getOrDefault(id, List.of()))));
        });
        return out;
    }
}
