package com.reparaciones.servidor.estadisticas;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;

/**
 * Una reparación es todo lo que un técnico hace al mismo IMEI con un hueco de {@code unionDias} días como mucho
 * entre un día y el siguiente (spec §5.3; programa externo modelo.reparaciones). La reparación del teléfono es lo
 * mismo sin mirar el técnico: es la que cuenta como «teléfono» en el taller y en los grupos.
 */
public final class Reparaciones {

    private Reparaciones() {}

    public static List<Evento> asignar(List<Evento> eventos, int unionDias) {
        int n = eventos.size();
        String[] porTec = new String[n];
        String[] porTel = new String[n];
        Integer[] orden = new Integer[n];
        for (int i = 0; i < n; i++) orden[i] = i;
        Arrays.sort(orden, Comparator.comparing((Integer i) -> eventos.get(i).idTec())
                .thenComparing(i -> eventos.get(i).imei()).thenComparing(i -> eventos.get(i).cierre()));
        marcar(eventos, orden, porTec, e -> e.idTec() + "|" + e.imei(), unionDias);
        Arrays.sort(orden, Comparator.comparing((Integer i) -> eventos.get(i).imei())
                .thenComparing(i -> eventos.get(i).cierre()));
        marcar(eventos, orden, porTel, Evento::imei, unionDias);
        List<Evento> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(eventos.get(i).conReparacion(porTec[i], porTel[i]));
        return out;
    }

    private static void marcar(List<Evento> ev, Integer[] orden, String[] out, Function<Evento, String> grupo, int union) {
        String grupoAnt = null;
        LocalDate diaAnt = null;
        LocalDate inicio = null;
        for (int i : orden) {
            Evento e = ev.get(i);
            String g = grupo.apply(e);
            if (!g.equals(grupoAnt) || ChronoUnit.DAYS.between(diaAnt, e.dia()) > union) inicio = e.dia();
            out[i] = g + "|" + inicio;
            grupoAnt = g;
            diaAnt = e.dia();
        }
    }
}
