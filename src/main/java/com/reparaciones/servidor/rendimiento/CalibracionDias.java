package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.DiaDeLinea;
import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.estadisticas.Valores;

import java.time.LocalDate;
import java.util.*;

/**
 * Calibración de la tabla de puntos por «días mezclados» (spec 2026-12-22-calibracion-dias-mezclados §3-§4). Cada día de un
 * técnico del Taller es una ecuación: minutos del día = (Σ unidades_k × m_k) ÷ s_t, con m_k los minutos de cada tarea y s_t la
 * velocidad del técnico. Se resuelven todos los días a la vez y los puntos de una fila son m_k ÷ m_bateria × valor de la
 * batería: la batería es la referencia. Puro.
 */
public final class CalibracionDias {

    private CalibracionDias() {}

    public static final int MIN_DIAS = 200, MIN_CASOS = 40, REMUESTREOS = 200, MAX_VUELTAS = 200;
    public static final double RECORTE = 0.05, MAX_MARGEN = 20, MIN_CAMBIO = 0.05, TOLERANCIA = 1e-4;

    /** Variables del ajuste (§3.3), en este orden. */
    public static final List<String> VARIABLES = List.of("bateria", "chasis", "pantalla", "camara", "tapa", "puerto_carga",
            "face_id", "digitalizador", "otro", "pulido", "glass_marco", "laser", "abrir", "cerrar", "otro_refurbish");
    /** Filas que la calibración puede cambiar (decisión 5). La batería es la referencia y no cambia; glass, marco y láser los
     *  lleva la igualación; abrir, cerrar y revisión, a mano. */
    public static final List<String> CALIBRABLES = List.of("chasis", "pantalla", "tapa", "camara", "puerto_carga", "face_id",
            "digitalizador", "otro", "pulido");
    static final int BATERIA = 0;

    private static final Map<Tarea, int[]> INDICES = new EnumMap<>(Tarea.class);
    static {
        for (Tarea t : Tarea.values()) {
            String[] v = variables(t);
            int[] i = new int[v.length];
            for (int j = 0; j < v.length; j++) i[j] = VARIABLES.indexOf(v[j]);
            INDICES.put(t, i);
        }
    }

    /** Un día de un técnico: sus minutos de horario y las unidades de cada variable (en el orden de VARIABLES). */
    public record Dia(int idTec, LocalDate dia, double minutos, int[] unidades) {}

    /** Variables de una tarea (§3.3): ABRIR_CERRAR cuenta 1 en abrir y 1 en cerrar. */
    static String[] variables(Tarea t) {
        return switch (t) {
            case BATERIA -> new String[]{"bateria"};
            case CHASIS -> new String[]{"chasis"};
            case PANTALLA -> new String[]{"pantalla"};
            case CAMARA -> new String[]{"camara"};
            case TAPA -> new String[]{"tapa"};
            case PUERTO_CARGA -> new String[]{"puerto_carga"};
            case FACE_ID -> new String[]{"face_id"};
            case DIGITALIZADOR -> new String[]{"digitalizador"};
            case OTRO, SIN_COMENTARIO -> new String[]{"otro"};
            case PULIDO, PULIR -> new String[]{"pulido"};
            case GLASS, MARCO -> new String[]{"glass_marco"};
            case LASER -> new String[]{"laser"};
            case ABRIR -> new String[]{"abrir"};
            case CERRAR -> new String[]{"cerrar"};
            case ABRIR_CERRAR -> new String[]{"abrir", "cerrar"};
            case OTRO_REFURBISH -> new String[]{"otro_refurbish"};
        };
    }

    private static final Comparator<Dia> ORDEN = Comparator.comparing(Dia::dia).thenComparingInt(Dia::idTec);

    /** Días que valen (§3.2), ordenados por día y técnico: del equipo, en la ventana, en horario (sin lo anotado como extra),
     *  con horas de horario, sin festivos ni días que no viene, y que no sean de glass. Minutos = horas de su horario × 60. */
    public static List<Dia> dias(List<Evento> marcados, Jornadas.Horarios horarios, Set<LocalDate> festivos,
                                 Set<Integer> equipo, DiasAusente ausente, LocalDate desde, LocalDate hasta) {
        Map<String, List<Evento>> porDia = new HashMap<>();
        for (Evento e : marcados)
            if (!e.extra() && equipo.contains(e.idTec()) && !e.dia().isBefore(desde) && !e.dia().isAfter(hasta)
                    && !festivos.contains(e.dia()) && !ausente.en(e.idTec(), e.dia()))
                porDia.computeIfAbsent(e.idTec() + "|" + e.dia(), k -> new ArrayList<>()).add(e);
        List<Dia> out = new ArrayList<>();
        for (List<Evento> dia : porDia.values()) {
            Evento uno = dia.get(0);
            double horas = horarios.de(uno.idTec(), uno.dia()).horasDe(uno.dia().getDayOfWeek());
            if (horas <= 0) continue;
            if (DiaDeLinea.de(dia, horas / Jornadas.HORAS_JORNADA) == DiaDeLinea.Tipo.GLASS) continue;
            int[] u = new int[VARIABLES.size()];
            for (Evento e : dia) for (int k : INDICES.get(e.tarea())) u[k]++;
            out.add(new Dia(uno.idTec(), uno.dia(), horas * 60, u));
        }
        out.sort(ORDEN);
        return out;
    }

    /** Quita el 5 % de días con menos y el 5 % con más puntos v7 por hora de horario (§3.2). Devuelve el resto ordenado por
     *  día y técnico. */
    public static List<Dia> recortar(List<Dia> dias) {
        int n = dias.size(), q = (int) Math.floor(n * RECORTE);
        double[] v7 = valoresV7();
        List<Dia> orden = new ArrayList<>(dias);
        orden.sort(Comparator.comparingDouble((Dia d) -> ritmoV7(d, v7)).thenComparing(ORDEN));
        List<Dia> out = new ArrayList<>(orden.subList(q, n - q));
        out.sort(ORDEN);
        return out;
    }

    /** Valor v7 de cada variable: glass_marco, el del glass; otro_refurbish no tiene valor propio (0). */
    static double[] valoresV7() {
        Map<String, Double> v7 = Valores.v7().mapa();
        double[] out = new double[VARIABLES.size()];
        for (int k = 0; k < out.length; k++) {
            String v = VARIABLES.get(k);
            out[k] = v.equals("glass_marco") ? v7.get("glass") : v7.getOrDefault(v, 0.0);
        }
        return out;
    }

    /** Puntos v7 por hora de horario de un día. */
    static double ritmoV7(Dia d, double[] v7) {
        double p = 0;
        for (int k = 0; k < v7.length; k++) p += d.unidades()[k] * v7[k];
        return p / (d.minutos() / 60);
    }
}
