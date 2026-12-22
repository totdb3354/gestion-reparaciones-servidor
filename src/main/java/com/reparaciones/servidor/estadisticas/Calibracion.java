package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/** Calibración de los puntos (spec §5.7; programa externo indicadores.calibracion_puntos). Un punto = 15 min. */
public final class Calibracion {

    private Calibracion() {}

    public static final int SEMANAS = 13, MIN_CASOS = 8, MIN_MEDIANA = 8, MAX_HUECO = 90, MINUTOS_PUNTO = 15;
    public static final double MAX_TANDA_PCT = 40, CRISTALES_POR_DIA = 12;

    @Schema(name = "FilaCalibracion")
    public record Fila(String tarea, double puntos, @Schema(nullable = true) Double estandarMin, @Schema(nullable = true) Double medidoMin, @Schema(nullable = true) Double desviacionPct, @Schema(nullable = true) String base,
                       boolean porUnidades) {}

    private static final Map<Tarea, String> NOMBRES = Map.of(Tarea.BATERIA, "Batería", Tarea.CHASIS, "Chasis",
            Tarea.PANTALLA, "Pantalla", Tarea.CAMARA, "Cámara", Tarea.FACE_ID, "Face ID", Tarea.PUERTO_CARGA, "Puerto de carga",
            Tarea.DIGITALIZADOR, "Digitalizador", Tarea.TAPA, "Tapa trasera");
    private static final Set<Tarea> NO_CUENTAN = EnumSet.of(Tarea.ABRIR, Tarea.CERRAR, Tarea.ABRIR_CERRAR,
            Tarea.SIN_COMENTARIO, Tarea.PULIDO, Tarea.GLASS, Tarea.MARCO, Tarea.LASER, Tarea.OTRO_REFURBISH);

    /** Nombre de la combinación de un teléfono: las principales en orden alfabético, «+otro» si hay otras tareas. */
    static String combo(Set<Tarea> s) {
        List<String> pr = s.stream().filter(Tarea::principal).map(NOMBRES::get).sorted().toList();
        boolean otros = s.stream().anyMatch(t -> !t.principal() && !NO_CUENTAN.contains(t));
        if (!pr.isEmpty()) return String.join("+", pr) + (otros ? "+otro" : "");
        if (otros) return "otro";
        return s.contains(Tarea.PULIDO) ? "Pulido" : "solo abrir";
    }

    /** Su clave en la memoria de la foto. */
    static final String CLAVE = "calibracion";

    public static List<Fila> calcular(Foto f) {
        return f.memo(CLAVE, () -> calcularSinMemo(f));
    }

    private static List<Fila> calcularSinMemo(Foto f) {
        LocalDate hoy = f.hoy(), ayer = hoy.minusDays(1), desde = ayer.minusDays(7L * SEMANAS - 1);   // hasta el último día completo, como el programa externo
        Valores v = f.valores();
        Set<Integer> tecs = f.tecnicos().values().stream().filter(t -> t.papel().cuentaEnEquipo())
                .map(TecnicoEst::idTec).collect(Collectors.toSet());
        // teléfono por técnico y día: primer cierre y tareas
        record Tel(int tec, LocalDate dia, int t, Set<Tarea> tareas) {}
        record Clave(int tec, LocalDate dia, String imei) {}
        Map<Clave, Tel> tels = new LinkedHashMap<>();
        for (List<Evento> l : f.porDia().subMap(desde, false, ayer, true).values())
            for (Evento e : l) {
                if (e.extra() || e.clase() != 'R' || !tecs.contains(e.idTec())) continue;
                int m = e.cierre().getHour() * 60 + e.cierre().getMinute();
                if (m == 0) continue;
                tels.merge(new Clave(e.idTec(), e.dia(), e.imei()), new Tel(e.idTec(), e.dia(), m, EnumSet.of(e.tarea())),
                        (a, b) -> { Set<Tarea> s = EnumSet.copyOf(a.tareas()); s.addAll(b.tareas());
                            return new Tel(a.tec(), a.dia(), Math.min(a.t(), b.t()), s); });
            }
        record Hueco(int tec, String combo, int gap) {}
        List<Hueco> huecos = new ArrayList<>();
        Map<Integer, int[]> tanda = new HashMap<>();
        Map<Set<Tarea>, String> combos = new HashMap<>();       // pocas combinaciones distintas: se nombran una vez
        record TecDia(int tec, LocalDate dia) {}
        tels.values().stream().collect(Collectors.groupingBy(x -> new TecDia(x.tec(), x.dia()))).values().forEach(l -> {
            List<Tel> s = new ArrayList<>(l);
            s.sort(Comparator.comparingInt(Tel::t));
            for (int i = 1; i < s.size(); i++) {
                int gap = s.get(i).t() - s.get(i - 1).t();
                int[] c = tanda.computeIfAbsent(s.get(i).tec(), k -> new int[2]);
                c[1]++;
                if (gap <= 2) c[0]++;
                huecos.add(new Hueco(s.get(i).tec(), combos.computeIfAbsent(s.get(i).tareas(), Calibracion::combo), gap));
            }
        });
        Set<Integer> fiables = tanda.entrySet().stream()
                .filter(e -> e.getValue()[0] * 100.0 / e.getValue()[1] <= MAX_TANDA_PCT).map(Map.Entry::getKey).collect(Collectors.toSet());
        Map<String, List<Double>> medianasPorCombo = new HashMap<>();
        huecos.stream().filter(h -> h.gap() > 0 && h.gap() <= MAX_HUECO && fiables.contains(h.tec()))
                .collect(Collectors.groupingBy(h -> h.combo() + "|" + h.tec(), Collectors.mapping(h -> (double) h.gap(), Collectors.toList())))
                .forEach((k, gaps) -> {
                    double med = mediana(gaps);
                    if (gaps.size() >= MIN_CASOS && med >= MIN_MEDIANA)
                        medianasPorCombo.computeIfAbsent(k.substring(0, k.lastIndexOf('|')), x -> new ArrayList<>()).add(med);
                });
        double seg = v.de("comb_segunda");
        LinkedHashMap<String, Double> est = new LinkedHashMap<>();
        est.put("Batería", v.de("bateria"));
        est.put("Chasis", v.de("chasis"));
        est.put("Pantalla", v.de("pantalla"));
        est.put("otro", v.de("otro"));
        est.put("solo abrir", v.de("abrir") + v.de("cerrar"));
        est.put("Pulido", v.de("pulido"));
        est.put("Batería+Pantalla", v.de("pantalla") + v.de("bateria") * seg);
        est.put("Batería+Chasis", v.de("chasis") + v.de("comb_bateria_chasis"));
        est.put("Batería+otro", v.de("bateria") + v.de("otro"));
        est.put("Tapa trasera", v.de("tapa"));
        est.put("Batería+Tapa trasera", Math.max(v.de("bateria"), v.de("tapa")) + Math.min(v.de("bateria"), v.de("tapa")) * seg);
        List<Fila> out = new ArrayList<>();
        est.forEach((c, pts) -> {
            List<Double> meds = medianasPorCombo.get(c);
            double estandar = pts * MINUTOS_PUNTO;
            if (meds != null && meds.size() >= 2) {
                double m = mediana(meds);
                out.add(new Fila(c, pts, estandar, m, (m / estandar - 1) * 100, meds.size() + " técnicos", false));
            } else out.add(new Fila(c, pts, estandar, null, null, "sin datos suficientes", false));
        });
        out.add(cristal(f, desde, ayer));
        return out;
    }

    /** «Cristal (glass + marco)»: cristales por día de 8 h en los días de glass (spec 2026-12-17 §10.3) de todo el taller,
     *  frente a la referencia de 12. Ya no hay personas «de cristal»: un día de glass es lo que medía un día suyo, y los
     *  cristales sueltos de un día de reparación o mixto no cuentan. */
    private static Fila cristal(Foto f, LocalDate desde, LocalDate ayer) {
        double pts = f.valores().de("glass") + f.valores().de("marco");
        record TecDia(int tec, LocalDate dia) {}
        Map<TecDia, List<Evento>> porDia = new LinkedHashMap<>();
        for (List<Evento> l : f.porDia().subMap(desde, false, ayer, true).values())
            for (Evento e : l)
                if (!e.extra() && f.papel(e.idTec()).cuentaEnEquipo())
                    porDia.computeIfAbsent(new TecDia(e.idTec(), e.dia()), k -> new ArrayList<>()).add(e);
        List<Double> por8 = new ArrayList<>();
        porDia.forEach((k, l) -> {
            double h = f.horarios().de(k.tec(), k.dia()).horasDe(k.dia().getDayOfWeek());
            if (DiaDeLinea.de(l, h / Jornadas.HORAS_JORNADA) != DiaDeLinea.Tipo.GLASS) return;
            long cristales = l.stream().filter(e -> e.tarea() == Tarea.GLASS || e.tarea() == Tarea.MARCO).map(Evento::imei).distinct().count();
            if (cristales > 0) por8.add(cristales / h * 8);
        });
        if (por8.isEmpty()) return new Fila("Cristal (glass + marco)", pts, pts * MINUTOS_PUNTO, null, null, "sin datos suficientes", true);
        double m = mediana(por8);
        String base = String.format(Referencias.ES, "%d días de glass · %.1f cristales por día de 8 h (referencia %.0f)", por8.size(), m, CRISTALES_POR_DIA);
        return new Fila("Cristal (glass + marco)", pts, pts * MINUTOS_PUNTO, 8 * 60 / m, (CRISTALES_POR_DIA / m - 1) * 100, base, true);
    }

    static double mediana(List<Double> v) {
        double[] s = v.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        return s.length % 2 == 1 ? s[s.length / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2;
    }
}
