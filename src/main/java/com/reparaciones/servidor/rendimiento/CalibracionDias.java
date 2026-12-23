package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.DiaDeLinea;
import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Jornadas;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.estadisticas.Valores;

import java.time.LocalDate;
import java.time.YearMonth;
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

    /** Topes que se guardan: MEDIDO es DECIMAL(5,3) y MARGEN DECIMAL(5,1) (cabría hasta 9999,9); el margen se corta en 999,9. */
    static final double MAX_MEDIDO = 99.99, MAX_MARGEN_GUARDADO = 999.9;

    private static final Map<Tarea, int[]> INDICES = new EnumMap<>(Tarea.class);
    static {
        for (Tarea t : Tarea.values()) {
            String[] v = variables(t);
            int[] i = new int[v.length];
            for (int j = 0; j < v.length; j++) i[j] = VARIABLES.indexOf(v[j]);
            INDICES.put(t, i);
        }
    }

    /** La medida de una fila. Sin minutos, medido ni margen: pocas unidades (o la batería, que solo guarda minutos). */
    public record Medida(String clave, int casos, Double minutos, Double medido, Double margen) {}

    /** dias y tecnicos: los días que entran en el ajuste tras el recorte y los técnicos distintos que los aportan.
     *  motivo = por qué no se calibra (null si se calibra). medidas: la batería y las calibrables, en ese orden. */
    public record Resultado(int diasAntesDelRecorte, int dias, int tecnicos, Double minutosBateria, Map<String, Medida> medidas,
                            String motivo, int vueltas) {
        public boolean calibra() { return motivo == null; }
    }

    /** Qué se hace con una fila (§4), en el orden en que se mira. */
    public enum Accion { POCAS, MARGEN, A_MANO, IGUAL, APLICAR }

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

    /** minutos: m de cada columna; velocidad: s de cada técnico (por su índice); vueltas: las que hicieron falta. */
    public record Ajuste(double[] minutos, double[] velocidad, int vueltas) {}

    /** Ajuste con velocidad (§3.4) de días con peso (1 en el ajuste completo; las veces que sale en un remuestreo). x: unidades
     *  de cada día por columna; y: minutos del día; tec: índice del técnico (0..T-1). Empieza en inicio (null: velocidad 1).
     *  Alterna m por NNLS y s por técnico; normaliza la media de s, ponderada por días, a 1. Para hasta que ningún m cambie
     *  más de TOLERANCIA o MAX_VUELTAS. Cada vuelta trabaja con las sumas por técnico (Σ x·xᵀ, Σ x·y), no con los días. */
    static Ajuste ajustar(double[][] x, double[] y, int[] tec, double[] pesos, Ajuste inicio) {
        int n = y.length, k = n == 0 ? 0 : x[0].length, t = 0;
        for (int a : tec) t = Math.max(t, a + 1);
        double[][][] sxx = new double[t][k][k];
        double[][] sxy = new double[t][k];
        double[] dias = new double[t];
        for (int i = 0; i < n; i++) {
            double w = pesos[i];
            if (w == 0) continue;
            int a = tec[i];
            dias[a] += w;
            double[] xi = x[i];
            for (int p = 0; p < k; p++) {
                if (xi[p] == 0) continue;
                double wx = w * xi[p];
                sxy[a][p] += wx * y[i];
                for (int q = 0; q < k; q++) sxx[a][p][q] += wx * xi[q];
            }
        }
        double[] s = new double[t];
        Arrays.fill(s, 1);
        if (inicio != null) System.arraycopy(inicio.velocidad(), 0, s, 0, Math.min(t, inicio.velocidad().length));
        double[] m = inicio == null ? null : inicio.minutos().clone();
        int vuelta = 0;
        while (vuelta < MAX_VUELTAS) {
            vuelta++;
            double[][] g = new double[k][k];
            double[] b = new double[k];
            for (int a = 0; a < t; a++) {
                if (dias[a] == 0) continue;
                double u = 1 / s[a], u2 = u * u;
                for (int p = 0; p < k; p++) {
                    b[p] += u * sxy[a][p];
                    for (int q = 0; q < k; q++) g[p][q] += u2 * sxx[a][p][q];
                }
            }
            double[] nuevo = Nnls.resolver(g, b);
            for (int a = 0; a < t; a++) {
                if (dias[a] == 0) continue;
                double pp = cuadratica(sxx[a], nuevo), py = punto(sxy[a], nuevo);
                if (pp > 0 && py > 0) s[a] = pp / py;              // y ≈ (x·m)/s → 1/s = Σ y·(x·m) / Σ (x·m)²
            }
            double suma = 0, total = 0;
            for (int a = 0; a < t; a++) { suma += dias[a] * s[a]; total += dias[a]; }
            double media = total > 0 ? suma / total : 1;
            if (media > 0) {
                for (int a = 0; a < t; a++) s[a] /= media;
                for (int p = 0; p < k; p++) nuevo[p] /= media;       // m/s no cambia
            }
            boolean quieto = m != null && cambioRelativo(m, nuevo) <= TOLERANCIA;
            m = nuevo;
            if (quieto) break;
        }
        return new Ajuste(m == null ? new double[k] : m, s, vuelta);
    }

    private static double cuadratica(double[][] a, double[] v) {
        double s = 0;
        for (int p = 0; p < v.length; p++) for (int q = 0; q < v.length; q++) s += v[p] * a[p][q] * v[q];
        return s;
    }

    private static double punto(double[] a, double[] v) {
        double s = 0;
        for (int p = 0; p < v.length; p++) s += a[p] * v[p];
        return s;
    }

    /** El mayor cambio relativo entre dos vueltas. Las diferencias de 1e-9 o menos no cuentan (columnas en 0). */
    static double cambioRelativo(double[] antes, double[] ahora) {
        double max = 0;
        for (int p = 0; p < antes.length; p++) {
            double d = Math.abs(ahora[p] - antes[p]);
            if (d <= 1e-9) continue;
            max = Math.max(max, d / Math.max(Math.abs(antes[p]), 1e-9));
        }
        return max;
    }

    /** Percentil con interpolación lineal; NaN si alguno lo es. */
    static double percentil(double[] valores, double p) {
        double[] a = valores.clone();
        for (double v : a) if (Double.isNaN(v)) return Double.NaN;
        Arrays.sort(a);
        double pos = p * (a.length - 1);
        int lo = (int) Math.floor(pos), hi = (int) Math.ceil(pos);
        return a[lo] + (pos - lo) * (a[hi] - a[lo]);
    }

    static double redondear(double v, int decimales) {
        double f = Math.pow(10, decimales);
        return Math.round(v * f) / f;
    }

    /** La medida del mes (§3): días, recorte, ajuste y margen. */
    public static Resultado medir(List<Evento> marcados, Jornadas.Horarios horarios, Set<LocalDate> festivos,
                                  Set<Integer> equipo, DiasAusente ausente, LocalDate desde, LocalDate hasta, YearMonth mes,
                                  double valorBateria) {
        List<Dia> todos = dias(marcados, horarios, festivos, equipo, ausente, desde, hasta);
        return calcular(recortar(todos), todos.size(), mes, valorBateria);
    }

    /** Ajuste y margen de unos días ya recortados (§3.3-§3.5). Las unidades se cuentan en esos días. */
    static Resultado calcular(List<Dia> dias, int diasAntes, YearMonth mes, double valorBateria) {
        int nv = VARIABLES.size(), n = dias.size();
        int nt = (int) dias.stream().map(Dia::idTec).distinct().count();
        int[] casos = new int[nv];
        for (Dia d : dias) for (int v = 0; v < nv; v++) casos[v] += d.unidades()[v];
        if (n < MIN_DIAS)
            return new Resultado(diasAntes, n, nt, null, Map.of(), "pocos días (" + n + "; hacen falta " + MIN_DIAS + ")", 0);
        if (casos[BATERIA] < MIN_CASOS)
            return new Resultado(diasAntes, n, nt, null, Map.of(),
                    "pocas baterías (" + casos[BATERIA] + "; hacen falta " + MIN_CASOS + ")", 0);

        // Columnas: cada variable con MIN_CASOS o más; las demás con alguna unidad, juntas en una sola («pocas»).
        int[] columna = new int[nv];
        int k = 0;
        for (int v = 0; v < nv; v++) columna[v] = casos[v] >= MIN_CASOS ? k++ : -1;
        boolean hayPocas = false;
        for (int v = 0; v < nv; v++) if (casos[v] > 0 && casos[v] < MIN_CASOS) hayPocas = true;
        if (hayPocas) {
            int pocas = k++;
            for (int v = 0; v < nv; v++) if (casos[v] > 0 && casos[v] < MIN_CASOS) columna[v] = pocas;
        }
        Map<Integer, Integer> indiceTec = new LinkedHashMap<>();
        double[][] x = new double[n][k];
        double[] y = new double[n];
        int[] tec = new int[n];
        for (int i = 0; i < n; i++) {
            Dia d = dias.get(i);
            for (int v = 0; v < nv; v++) if (columna[v] >= 0) x[i][columna[v]] += d.unidades()[v];
            y[i] = d.minutos();
            tec[i] = indiceTec.computeIfAbsent(d.idTec(), id -> indiceTec.size());
        }
        double[] unos = new double[n];
        Arrays.fill(unos, 1);
        Ajuste completo = ajustar(x, y, tec, unos, null);
        int cb = columna[BATERIA];
        double mBat = completo.minutos()[cb];
        if (mBat <= 0)
            return new Resultado(diasAntes, n, nt, null, Map.of(), "la batería no se pudo medir", completo.vueltas());

        // Margen (§3.5): días sorteados con reposición, con la semilla del mes, empezando desde el ajuste completo.
        List<String> medibles = new ArrayList<>();
        for (String c : CALIBRABLES) if (casos[VARIABLES.indexOf(c)] >= MIN_CASOS) medibles.add(c);
        double[][] cocientes = new double[medibles.size()][REMUESTREOS];
        Random azar = new Random(mes.getYear() * 100L + mes.getMonthValue());
        for (int r = 0; r < REMUESTREOS; r++) {
            double[] pesos = new double[n];
            for (int j = 0; j < n; j++) pesos[azar.nextInt(n)]++;
            Ajuste a = ajustar(x, y, tec, pesos, completo);
            double bat = a.minutos()[cb];
            for (int c = 0; c < medibles.size(); c++)
                cocientes[c][r] = bat > 0 ? a.minutos()[columna[VARIABLES.indexOf(medibles.get(c))]] / bat : Double.NaN;
        }

        Map<String, Medida> medidas = new LinkedHashMap<>();
        medidas.put("bateria", new Medida("bateria", casos[BATERIA], redondear(mBat, 1), null, null));
        for (String c : CALIBRABLES) {
            int v = VARIABLES.indexOf(c), i = medibles.indexOf(c);
            if (i < 0) { medidas.put(c, new Medida(c, casos[v], null, null, null)); continue; }
            double m = completo.minutos()[columna[v]], cociente = m / mBat;
            double medio = (percentil(cocientes[i], 0.95) - percentil(cocientes[i], 0.05)) / 2;
            double margen = cociente > 0 ? medio / cociente * 100 : Double.POSITIVE_INFINITY;
            if (Double.isNaN(margen) || margen > MAX_MARGEN_GUARDADO) margen = MAX_MARGEN_GUARDADO;
            double medido = Math.min(MAX_MEDIDO, redondear(cociente * valorBateria, 2));
            medidas.put(c, new Medida(c, casos[v], redondear(m, 1), medido, redondear(margen, 1)));
        }
        return new Resultado(diasAntes, n, nt, redondear(mBat, 1), medidas, null, completo.vueltas());
    }

    /** Qué hacer con una fila (§4), en este orden: pocas unidades, margen de más de ±20 %, puesta a mano (solo se guarda el
     *  valor del ERP), se mueve menos de 0,05 del valor del ERP, o se aplica. valorErp: PUNTOS_ERP (o PUNTOS si no hay). Se
     *  compara en milésimas, para que 0,85 frente a 0,8 sea 0,05 justo. */
    public static Accion decidir(Medida m, boolean aMano, double valorErp) {
        if (m.medido() == null) return Accion.POCAS;
        if (m.margen() == null || m.margen() > MAX_MARGEN) return Accion.MARGEN;
        if (aMano) return Accion.A_MANO;
        long medido = Math.round(m.medido() * 1000), erp = Math.round(valorErp * 1000);
        if (Math.abs(medido - erp) < Math.round(MIN_CAMBIO * 1000)) return Accion.IGUAL;
        return Accion.APLICAR;
    }
}
