package com.reparaciones.servidor.estadisticas;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * De las filas del ERP a eventos (spec §5.2). Sigue al programa externo (calidad/cargar.py: _tarea_pieza,
 * _categoria_otro, anotacion_rotura, leer_taller y limpiar_eventos) con una diferencia que no cambia nada: en el ERP
 * cada pieza es una fila con su propia observación, así que la regla del «+» entre varias piezas «otro» no hace falta.
 */
public final class Tareas {

    private Tareas() {}

    /** Con esto empieza el detalle de un «otro» cuyo texto no se reconoce; detrás va ese texto libre, recortado. */
    public static final String OTRO_SIN_RECONOCER = "otro: ";
    /** Detalle de un código de pieza que no se reconoce. */
    public static final String PIEZA_DESCONOCIDA = "pieza desconocida";

    public record Resultado(List<Evento> eventos, List<FilaTrabajo> imeiNoValido, int duplicadosQuitados,
                            int pulirRepetidos, List<FilaTrabajo> sinPiezas) {}

    private static final Pattern GLASS = Pattern.compile("^g(i|ix)");
    private static final Pattern CON_MODELO = Pattern.compile("i\\d|ix");
    private static final Pattern MODELO = Pattern.compile("^[a-z]+?(i\\d+(?:pro|plus|mini|e)?(?:max)?|ix(?:s|r)?(?:max)?)");
    private static final Pattern ROTA_GLASS = Pattern.compile("rota\\s+en\\s+(el\\s+)?(glass|cristal)");
    private static final Pattern ROTA_PROPIA = Pattern.compile("\\b(he|hemos)\\s+roto\\b|\\brot[oa]\\s+por\\s+mi\\b");
    private static final Pattern ROTA_PANT = Pattern.compile("pantalla\\s+rota\\b|\\brot[oa]\\s+(la\\s+)?pantalla");
    private static final Set<Tarea> UNA_VEZ = EnumSet.of(Tarea.BATERIA, Tarea.CHASIS, Tarea.PANTALLA, Tarea.GLASS, Tarea.MARCO);

    /** 14 o 15 cifras (0-9) y nada más. */
    static boolean esImei(String s) {
        if (s.length() < 14 || s.length() > 15) return false;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return false;
        return true;
    }

    /** Minúsculas, sin tildes y sin espacios a los lados (programa externo, _norm). */
    public static String norm(String s) {
        if (s == null) return "";
        String x = Normalizer.normalize(s.strip().toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return x.replaceAll("\\p{M}", "");
    }

    /** «abri», «abrir», «abrirr»… al principio de una palabra (spec 2026-12-22-calibracion-dias-mezclados §5.4). */
    private static final Pattern ABRIR = Pattern.compile("\\babrir*\\b");
    /** «cerar», «cerrar», «cerrrar»… al principio de una palabra («cerrado» y «encerar» no). */
    private static final Pattern CERRAR = Pattern.compile("\\bcer+ar");
    /** «puerto sim», «puerto esim»: no es el puerto de carga. */
    private static final Pattern PUERTO_SIM = Pattern.compile("puerto\\s*e?sim|puerto\\b.{0,15}?\\be?sim\\b");

    static boolean diceAbrir(String c) { return c.contains("abrir") || ABRIR.matcher(c).find(); }

    static boolean diceCerrar(String c) { return c.contains("cerrar") || CERRAR.matcher(c).find(); }

    /** La tarea real de un «otro», por su texto ya normalizado (programa externo, _categoria_otro, con los cambios del spec
     *  2026-12-22-calibracion-dias-mezclados §5: puerto de carga y cámara son su tarea, vibrador es un «otro» y las faltas de
     *  abrir y cerrar se reconocen). */
    public static String categoriaOtro(String c) {
        c = c.replace("maq.laser", "maq. laser").replace("maq laser", "maq. laser");
        if (c.isEmpty()) return "sin comentario";
        boolean abrir = diceAbrir(c), cerrar = diceCerrar(c);
        if (abrir && cerrar) return "abrir+cerrar";
        if (abrir) return "abrir";
        if (cerrar) return "cerrar";
        if (c.contains("laser")) return "maq. laser";
        if (c.contains("lav") || c.contains("limp")) return "lavado/limpieza";
        if ((c.contains("camara") || c.contains("cam frontal")) && !c.contains("lente")) return "camara";
        boolean puertoSim = PUERTO_SIM.matcher(c).find();
        String[][] reglas = {{"alt", "altavoz"}, {"boton", "botonera"}, {"puerto", "puerto de carga"},
                {"carga", "puerto de carga"}, {"tapa", "tapa trasera"}, {"calib", "calibrar bateria"},
                {"lente", "lente camara"}, {"flex", "flex"}, {"sensor", "sensor"}, {"prox", "sensor"},
                {"mic", "microfono"}, {"pulir", "pulir"}};
        for (String[] r : reglas) {
            if (r[0].equals("puerto") && puertoSim) continue;
            if (c.contains(r[0])) return r[1];
        }
        if (c.contains("vibr") || c.contains("taptic")) return "vibrador";
        return OTRO_SIN_RECONOCER + c.substring(0, Math.min(20, c.length()));
    }

    /** ¿El texto dice que la PANTALLA se ha roto? (programa externo, anotacion_rotura). */
    static boolean anotaPantallaRota(String textoNorm) {
        if (!textoNorm.contains("pantalla") && !textoNorm.contains("lcd")) return false;
        return ROTA_GLASS.matcher(textoNorm).find() || ROTA_PROPIA.matcher(textoNorm).find()
                || ROTA_PANT.matcher(textoNorm).find();
    }

    /** Tarea y detalle de una categoría ya leída (programa externo, _categoria_otro): las tareas con nombre, o OTRO con la
     *  categoría como detalle (lavado/limpieza, altavoz…). Lo usan los «otro» y las piezas escritas a mano. */
    private static Object[] deCategoria(String cat) {
        return switch (cat) {
            case "sin comentario" -> new Object[]{Tarea.SIN_COMENTARIO, null};
            case "abrir" -> new Object[]{Tarea.ABRIR, null};
            case "cerrar" -> new Object[]{Tarea.CERRAR, null};
            case "abrir+cerrar" -> new Object[]{Tarea.ABRIR_CERRAR, null};
            case "maq. laser" -> new Object[]{Tarea.LASER, null};
            case "pulir" -> new Object[]{Tarea.PULIR, null};
            case "puerto de carga" -> new Object[]{Tarea.PUERTO_CARGA, null};
            case "camara" -> new Object[]{Tarea.CAMARA, null};
            default -> new Object[]{Tarea.OTRO, cat};
        };
    }

    /** Tarea y detalle de un «otro» de reparación, o null si solo anota una pantalla rota. */
    private static Object[] deOtro(String texto) {
        String cat = categoriaOtro(texto);
        boolean sinTarea = cat.startsWith(OTRO_SIN_RECONOCER) || cat.equals("sin comentario");
        if (anotaPantallaRota(texto) && sinTarea) return null;
        return deCategoria(cat);
    }

    /** Pieza con código (no «otro») → tarea y detalle (programa externo, _tarea_pieza). */
    private static Object[] dePieza(String p) {
        if (p.startsWith("bat")) return new Object[]{Tarea.BATERIA, null};
        if (p.startsWith("cha")) return new Object[]{Tarea.CHASIS, null};
        if (p.startsWith("lcd")) return new Object[]{Tarea.PANTALLA, null};
        if (p.startsWith("cam") || p.startsWith("flexcam")) return new Object[]{Tarea.CAMARA, null};
        if (p.startsWith("face")) return new Object[]{Tarea.FACE_ID, null};
        if (p.startsWith("carg")) return new Object[]{Tarea.PUERTO_CARGA, null};
        if (p.startsWith("dg")) return new Object[]{Tarea.DIGITALIZADOR, null};
        if (p.startsWith("tapa")) return new Object[]{Tarea.TAPA, null};
        // tarea escrita a mano en vez de un código: es la tarea que dice, o un comentario
        if (p.contains(" ") || !CON_MODELO.matcher(p).find()) {
            String cat = categoriaOtro(norm(p));
            if (cat.startsWith(OTRO_SIN_RECONOCER)) return new Object[]{Tarea.OTRO, PIEZA_DESCONOCIDA};
            return deCategoria(cat);
        }
        return new Object[]{Tarea.OTRO, PIEZA_DESCONOCIDA};
    }

    /** Lo que sale del código de una pieza: la tarea si no es «otro» ni de glass, y el modelo. */
    private record Pieza(Object[] tarea, String modelo) {}

    // hashCode a mano: el de los record va por MethodHandle y es lento hasta que la JVM lo compila (se llama por cada evento)
    private record Repetida(String imei, LocalDate dia, int idTec, Tarea tarea, String pieza) {
        @Override public int hashCode() { return 31 * (31 * (31 * (31 * imei.hashCode() + dia.hashCode()) + idTec) + tarea.hashCode()) + pieza.hashCode(); }
    }

    private record TelDia(String imei, LocalDate dia) {
        @Override public int hashCode() { return 31 * imei.hashCode() + dia.hashCode(); }
    }

    private static String modelo(String pieza) {
        Matcher m = MODELO.matcher(pieza);
        return m.find() ? m.group(1) : null;
    }

    public static Resultado eventos(List<FilaTrabajo> filas) {
        List<Evento> crudos = new ArrayList<>();
        List<FilaTrabajo> malos = new ArrayList<>();
        List<FilaTrabajo> sinPiezas = new ArrayList<>();
        Set<String> pulidosVistos = new HashSet<>();
        // Los códigos de pieza y las observaciones se repiten en miles de filas: se leen una vez.
        Map<String, Pieza> piezas = new HashMap<>();
        Map<String, String> textos = new HashMap<>();
        for (FilaTrabajo f : filas) {
            String imei = f.imei() == null ? "" : f.imei().strip();
            char clase = f.clase();
            if (clase == 'P') {
                if (!pulidosVistos.add(f.idRep())) continue;        // un P con varias filas es un solo pulido
                if (!esImei(imei)) { malos.add(f); continue; }
                crudos.add(new Evento(f.idTec(), imei, f.cierre(), Tarea.PULIDO, null, "pulido", 'P', null, null, null, false, 0));
                continue;
            }
            if (f.tipo() == null) { sinPiezas.add(f); continue; }
            String p = f.tipo().strip().toLowerCase(Locale.ROOT);
            if (p.length() <= 2) continue;
            String texto = f.observaciones() == null ? "" : textos.computeIfAbsent(f.observaciones(), Tareas::norm);
            Pieza pieza = piezas.computeIfAbsent(p, x -> new Pieza(dePieza(x), modelo(x)));
            Object[] td;
            if (clase == 'G') {
                if (p.startsWith("mc")) td = new Object[]{Tarea.MARCO, null};
                else if (GLASS.matcher(p).find()) td = new Object[]{Tarea.GLASS, null};
                else if (p.startsWith("otro")) {
                    String cat = categoriaOtro(texto);
                    td = switch (cat) {
                        case "maq. laser" -> new Object[]{Tarea.LASER, null};
                        case "abrir" -> new Object[]{Tarea.ABRIR, null};
                        case "cerrar" -> new Object[]{Tarea.CERRAR, null};
                        case "abrir+cerrar" -> new Object[]{Tarea.ABRIR_CERRAR, null};
                        default -> new Object[]{Tarea.OTRO_REFURBISH, null};
                    };
                } else td = pieza.tarea();
            } else {
                td = p.startsWith("otro") ? deOtro(texto) : pieza.tarea();
                if (td == null) continue;                       // solo anota una pantalla rota (antes del IMEI, como el programa externo)
            }
            if (!esImei(imei)) { malos.add(f); continue; }
            crudos.add(new Evento(f.idTec(), imei, f.cierre(), (Tarea) td[0], (String) td[1], p, clase, pieza.modelo(),
                    null, null, false, 0));
        }
        return limpiar(crudos, malos, sinPiezas);
    }

    /** Duplicados y «pulir» (programa externo, limpiar_eventos). */
    private static Resultado limpiar(List<Evento> crudos, List<FilaTrabajo> malos, List<FilaTrabajo> sinPiezas) {
        List<Evento> out = new ArrayList<>();
        Set<Repetida> vistos = new HashSet<>();
        int dup = 0;
        for (Evento e : crudos) {
            if (UNA_VEZ.contains(e.tarea())) {
                if (!vistos.add(new Repetida(e.imei(), e.dia(), e.idTec(), e.tarea(), e.pieza()))) { dup++; continue; }
            }
            out.add(e);
        }
        Set<TelDia> pulidos = new HashSet<>();
        for (Evento e : out) if (e.tarea() == Tarea.PULIDO) pulidos.add(new TelDia(e.imei(), e.dia()));
        List<Evento> fin = new ArrayList<>();
        int pulirRep = 0;
        for (Evento e : out) {
            if (e.tarea() == Tarea.PULIR) {
                if (pulidos.contains(new TelDia(e.imei(), e.dia()))) { pulirRep++; continue; }
                fin.add(e.conTarea(Tarea.PULIDO));
            } else fin.add(e);
        }
        return new Resultado(List.copyOf(fin), List.copyOf(malos), dup, pulirRep, List.copyOf(sinPiezas));
    }

    /** Para pruebas y para el DAO: el día de un cierre. */
    static LocalDate dia(FilaTrabajo f) { return f.cierre().toLocalDate(); }
}
