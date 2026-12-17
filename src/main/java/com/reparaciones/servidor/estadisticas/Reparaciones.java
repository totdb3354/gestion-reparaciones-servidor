package com.reparaciones.servidor.estadisticas;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/**
 * Una reparación es todo lo que un técnico hace al mismo IMEI con un hueco de {@code unionDias} días como mucho
 * entre un día y el siguiente (spec §5.3; programa externo modelo.reparaciones). La reparación del teléfono es lo
 * mismo sin mirar el técnico: es la que cuenta como «teléfono» en el taller y en los grupos.
 */
public final class Reparaciones {

    private Reparaciones() {}

    public static List<Evento> asignar(List<Evento> eventos, int unionDias) {
        // Las dos agrupaciones no dependen una de otra: la del teléfono se manda a otro hilo. Cuando acaba la del técnico,
        // run() la hace aquí mismo si ningún hilo la ha empezado (FutureTask solo deja correrla una vez; también si la
        // cola estaba llena y se descartó); si otro la está haciendo, get() espera a que acabe.
        FutureTask<String[]> deTelefono = new FutureTask<>(() -> marcar(eventos, false, unionDias));
        HilosEstadisticas.mandar(deTelefono);
        String[] porTec = marcar(eventos, true, unionDias);
        deTelefono.run();
        String[] porTel = resultado(deTelefono);
        List<Evento> out = new ArrayList<>(eventos.size());
        for (int i = 0; i < eventos.size(); i++) out.add(eventos.get(i).conReparacion(porTec[i], porTel[i]));
        return out;
    }

    private static String[] resultado(FutureTask<String[]> t) {
        try {
            return t.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException r) throw r;
            if (e.getCause() instanceof Error r) throw r;
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrumpido mientras se agrupaban las reparaciones por teléfono", e);
        }
    }

    /**
     * La reparación de cada evento: ordena por grupo (técnico e IMEI, o solo IMEI) y hora, y empieza una reparación con
     * cada grupo y cada vez que pasan más de {@code union} días desde el día anterior. La ordenación es estable: a igual
     * grupo y hora, el orden de llegada. La clave es «grupo|primer día».
     */
    private static String[] marcar(List<Evento> ev, boolean porTecnico, int union) {
        int n = ev.size();
        Integer[] orden = new Integer[n];
        for (int i = 0; i < n; i++) orden[i] = i;
        Arrays.sort(orden, (a, b) -> {
            Evento x = ev.get(a), y = ev.get(b);
            int c = porTecnico ? Integer.compare(x.idTec(), y.idTec()) : 0;
            if (c == 0) c = x.imei().compareTo(y.imei());
            return c != 0 ? c : x.cierre().compareTo(y.cierre());
        });
        String[] out = new String[n];
        Map<LocalDate, String> fechas = new HashMap<>();        // cada día se escribe una vez (hay pocos distintos)
        Evento ant = null;
        String rep = null;
        for (int i : orden) {
            Evento e = ev.get(i);
            boolean mismoGrupo = ant != null && e.imei().equals(ant.imei()) && (!porTecnico || e.idTec() == ant.idTec());
            if (!mismoGrupo || ChronoUnit.DAYS.between(ant.dia(), e.dia()) > union) {
                StringBuilder sb = new StringBuilder(36);
                if (porTecnico) sb.append(e.idTec()).append('|');
                rep = sb.append(e.imei()).append('|').append(fechas.computeIfAbsent(e.dia(), LocalDate::toString)).toString();
            }
            out[i] = rep;
            ant = e;
        }
        return out;
    }
}
