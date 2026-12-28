package com.reparaciones.servidor.estadisticas;

import java.util.*;

/**
 * Puntos de cada evento (spec §5.4; programa externo modelo.puntos_y_jornadas y modelo.combinar_tareas), por
 * reparación del técnico:
 * 1. valor de la tarea (abrir, cerrar y «otro refurbish» empiezan en 0);
 * 2. abrir y cerrar se pagan si la reparación no tiene otro trabajo con puntos (el láser no cuenta) ni pantalla, con un
 *    máximo de abrir + cerrar;
 * 3. combinación: la tapa trasera con un chasis en la misma reparación vale 0 (desde el 22/12: cambiar el chasis ya
 *    incluye la tapa); la principal de más valor entera y las demás × comb_segunda (la batería con chasis, comb_bateria_chasis);
 *    los «otro» hasta comb_tope_otro; el total hasta comb_tope_telefono.
 */
public final class Puntos {

    private Puntos() {}

    private static final Set<Tarea> ABRIR_CERRAR = EnumSet.of(Tarea.ABRIR, Tarea.CERRAR, Tarea.ABRIR_CERRAR);

    public static List<Evento> calcular(List<Evento> eventos, Valores v) {
        int n = eventos.size();
        double[] p = new double[n];
        Map<String, List<Integer>> porRep = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            Evento e = eventos.get(i);
            p[i] = e.tarea().valorBase(v);
            porRep.computeIfAbsent(e.repTec(), k -> new ArrayList<>()).add(i);
        }
        double abrir = v.de("abrir"), cerrar = v.de("cerrar");
        double topeOtro = v.de("comb_tope_otro"), topeTelefono = v.de("comb_tope_telefono");
        for (List<Integer> idx : porRep.values()) {
            pagarAbrirCerrar(eventos, idx, p, abrir, cerrar);
            combinar(eventos, idx, p, v, topeOtro, topeTelefono);
        }
        List<Evento> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) out.add(eventos.get(i).conPuntos(p[i]));
        return out;
    }

    private static void pagarAbrirCerrar(List<Evento> ev, List<Integer> idx, double[] p, double abrir, double cerrar) {
        for (int i : idx) {
            Tarea t = ev.get(i).tarea();
            boolean otroTrabajo = !ABRIR_CERRAR.contains(t) && t != Tarea.LASER && p[i] > 0;
            if (otroTrabajo || t == Tarea.PANTALLA) return;
        }
        double suma = 0;
        for (int i : idx) {
            switch (ev.get(i).tarea()) {
                case ABRIR -> p[i] = abrir;
                case CERRAR -> p[i] = cerrar;
                case ABRIR_CERRAR -> p[i] = abrir + cerrar;
                default -> { continue; }
            }
            suma += p[i];
        }
        double tope = abrir + cerrar;
        if (suma > tope) for (int i : idx) if (ABRIR_CERRAR.contains(ev.get(i).tarea())) p[i] = p[i] * tope / suma;
    }

    private static void combinar(List<Evento> ev, List<Integer> idx, double[] p, Valores v, double topeOtro, double tope) {
        boolean conChasis = false;
        for (int i : idx) if (ev.get(i).tarea() == Tarea.CHASIS && p[i] > 0) conChasis = true;
        if (conChasis) for (int i : idx) if (ev.get(i).tarea() == Tarea.TAPA) p[i] = 0;  // la tapa va con el chasis
        List<Integer> principales = new ArrayList<>(idx.size());
        for (int i : idx) if (ev.get(i).tarea().principal() && p[i] > 0) principales.add(i);
        if (principales.size() > 1) {
            principales.sort((a, b) -> Double.compare(p[b], p[a]));  // estable: a igual valor, el orden de llegada
            Tarea top = ev.get(principales.get(0)).tarea();
            for (int k = 1; k < principales.size(); k++) {
                int i = principales.get(k);
                Tarea t = ev.get(i).tarea();
                p[i] = (top == Tarea.CHASIS && t == Tarea.BATERIA)
                        ? v.de("comb_bateria_chasis") : p[i] * v.de("comb_segunda");
            }
        }
        double otros = 0;
        for (int i : idx) if (ev.get(i).tarea() == Tarea.OTRO && p[i] > 0) otros += p[i];
        if (otros > topeOtro) for (int i : idx) if (ev.get(i).tarea() == Tarea.OTRO && p[i] > 0) p[i] = p[i] * topeOtro / otros;
        double total = 0;
        for (int i : idx) total += p[i];
        if (total > tope) for (int i : idx) p[i] = p[i] * tope / total;
    }
}
