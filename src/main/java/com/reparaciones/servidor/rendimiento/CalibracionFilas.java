package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Tarea;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Minutos que lleva cada tarea, medidos con los huecos entre teléfonos (spec 2026-12-17-carga-por-puntos §10.1; programa
 * externo indicadores.calibracion_puntos). Un punto = 15 minutos. Puro.
 * <p>Sin uso desde el 22/12: medida en producción, casi todos apuntan en tandas y el hueco salía mal (otro 1,60, abrir como una
 * batería); la tabla se queda en v7 y se cambia a mano. Se guarda para comparar con el estudio por «días mezclados».
 */
public final class CalibracionFilas {

    private CalibracionFilas() {}

    public static final int SEMANAS = 13, MIN_CASOS_TECNICO = 8, MIN_MEDIANA = 8, MAX_HUECO = 90, TANDA_MIN = 2,
            MIN_TECNICOS = 2, MIN_CASOS = 30, MINUTOS_PUNTO = 15;
    public static final double MAX_TANDA_PCT = 40;

    /** Claves que se miden, con la tarea que tiene que ser la única del teléfono. Glass, marco, láser, las reglas, abrir y
     *  cerrar no: un «abrir» suelto se apunta entre otros trabajos y el hueco mide el ritmo de la línea, no lo que cuesta
     *  abrir (preprod 22/12: abrir 16,5 min, como una batería; el programa externo tampoco los mide sueltos). */
    public static final Map<String, Tarea> MEDIBLES;
    static {
        LinkedHashMap<String, Tarea> m = new LinkedHashMap<>();
        m.put("bateria", Tarea.BATERIA);
        m.put("chasis", Tarea.CHASIS);
        m.put("pantalla", Tarea.PANTALLA);
        m.put("camara", Tarea.CAMARA);
        m.put("tapa", Tarea.TAPA);
        m.put("puerto_carga", Tarea.PUERTO_CARGA);
        m.put("face_id", Tarea.FACE_ID);
        m.put("digitalizador", Tarea.DIGITALIZADOR);
        m.put("otro", Tarea.OTRO);
        m.put("pulido", Tarea.PULIDO);
        MEDIBLES = Collections.unmodifiableMap(m);
    }

    /** No impiden que el teléfono cuente como de una sola tarea. Abrir y cerrar, con otra tarea, puntúan 0 (spec §7 regla 1). */
    private static final Set<Tarea> NO_ESTORBAN = EnumSet.of(Tarea.LASER, Tarea.SIN_COMENTARIO, Tarea.OTRO_REFURBISH,
            Tarea.ABRIR, Tarea.CERRAR, Tarea.ABRIR_CERRAR);

    public record Medida(String clave, double minutos, int casos, int tecnicos) {
        public double puntos() { return Math.round(minutos / MINUTOS_PUNTO * 100) / 100.0; }
    }

    public static Map<String, Medida> medir(List<Evento> marcados, LocalDate hasta, Set<Integer> tecnicos) {
        LocalDate desde = hasta.minusDays(7L * SEMANAS - 1);
        Map<Tarea, String> claveDe = new EnumMap<>(Tarea.class);
        MEDIBLES.forEach((k, t) -> claveDe.put(t, k));

        record Tel(int tec, LocalDate dia, int minuto, List<Tarea> tareas) {}
        Map<String, Tel> tels = new LinkedHashMap<>();
        for (Evento e : marcados) {
            if (e.extra() || e.clase() == 'G' || !tecnicos.contains(e.idTec())) continue;
            if (e.dia().isBefore(desde) || e.dia().isAfter(hasta)) continue;
            int m = e.cierre().getHour() * 60 + e.cierre().getMinute();
            tels.merge(e.idTec() + "|" + e.dia() + "|" + e.imei(), new Tel(e.idTec(), e.dia(), m, List.of(e.tarea())),
                    (a, b) -> {
                        List<Tarea> t = new ArrayList<>(a.tareas());
                        t.addAll(b.tareas());
                        return new Tel(a.tec(), a.dia(), Math.min(a.minuto(), b.minuto()), t);
                    });
        }

        record Hueco(int tec, String clave, int minutos) {}
        List<Hueco> huecos = new ArrayList<>();
        Map<Integer, int[]> tanda = new HashMap<>();
        tels.values().stream().collect(Collectors.groupingBy(t -> t.tec() + "|" + t.dia())).values().forEach(l -> {
            List<Tel> s = new ArrayList<>(l);
            s.sort(Comparator.comparingInt(Tel::minuto));
            for (int i = 1; i < s.size(); i++) {
                Tel t = s.get(i);
                int gap = t.minuto() - s.get(i - 1).minuto();
                int[] c = tanda.computeIfAbsent(t.tec(), k -> new int[2]);
                c[1]++;
                if (gap <= TANDA_MIN) c[0]++;
                List<Tarea> cuentan = t.tareas().stream().filter(x -> !NO_ESTORBAN.contains(x)).toList();
                if (cuentan.size() == 1 && claveDe.containsKey(cuentan.get(0)))
                    huecos.add(new Hueco(t.tec(), claveDe.get(cuentan.get(0)), gap));
            }
        });
        Set<Integer> fiables = tanda.entrySet().stream()
                .filter(e -> e.getValue()[0] * 100.0 / e.getValue()[1] <= MAX_TANDA_PCT)
                .map(Map.Entry::getKey).collect(Collectors.toSet());

        Map<String, List<Double>> medianas = new HashMap<>();
        Map<String, Integer> casos = new HashMap<>();
        huecos.stream().filter(h -> h.minutos() > 0 && h.minutos() <= MAX_HUECO && fiables.contains(h.tec()))
                .collect(Collectors.groupingBy(h -> h.clave() + "|" + h.tec(),
                        Collectors.mapping(h -> (double) h.minutos(), Collectors.toList())))
                .forEach((k, gaps) -> {
                    Double med = Niveles.mediana(gaps);
                    if (gaps.size() < MIN_CASOS_TECNICO || med < MIN_MEDIANA) return;
                    String clave = k.substring(0, k.lastIndexOf('|'));
                    medianas.computeIfAbsent(clave, x -> new ArrayList<>()).add(med);
                    casos.merge(clave, gaps.size(), Integer::sum);
                });

        Map<String, Medida> out = new LinkedHashMap<>();
        for (String clave : MEDIBLES.keySet()) {
            List<Double> meds = medianas.get(clave);
            int n = casos.getOrDefault(clave, 0);
            if (meds == null || meds.size() < MIN_TECNICOS || n < MIN_CASOS) continue;
            out.put(clave, new Medida(clave, Niveles.mediana(meds), n, meds.size()));
        }
        return out;
    }
}
