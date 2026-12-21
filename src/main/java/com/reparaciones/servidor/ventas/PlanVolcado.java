package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.reparaciones.servidor.pedidos.LecturaSimulador;
import com.reparaciones.servidor.pedidos.SincroSimulador;
import com.reparaciones.servidor.pedidos.TablaHoja;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Sin Spring ni red: decide que celdas escribir en «Registro actividad» para cada linea pendiente de volcar. La fila se busca por
 *  huella (Order id + SKU sin mayusculas + orden entre las del mismo pedido y SKU, como {@link SincroVentas}), o por la marca oculta
 *  si es una fila del ERP (ver {@link #de(List, TablaHoja, String, Map)}), y, antes de escribir,
 *  la L y la M deben seguir con lo ultimo que vio el ERP (L_HOJA/OK_HOJA) o ya tener lo que quiere el ERP; si no, es conflicto y
 *  no se escribe nada en esa fila. Solo se escriben la L, la M y la R. Un IMEI nunca se escribe si ya esta en otra fila del
 *  mismo pedido o de un pedido sin facturar (o si otra pendiente quiere el mismo): {@link Motivo#IMEI_EN_OTRA_FILA}. */
public final class PlanVolcado {

    private PlanVolcado() {}

    /** Una celda a escribir: fila real de la hoja (1 = cabecera), columna (letra) y valor. {@code fondo}: color «#RRGGBB» o null. */
    public record Celda(int fila, String columna, String valor, String fondo) {}

    public enum Motivo { ESCRIBIR, NO_ENCONTRADA, AMBIGUA, CONFLICTO, NADA,
        /** El IMEI que quiere el ERP ya esta en otra fila de la hoja (del mismo pedido, o de uno sin «Fecha factura» y sin cancelar
         *  en la M), u otra pendiente quiere el mismo: no se escribe, para que un IMEI nunca quede en dos lineas. */
        IMEI_EN_OTRA_FILA }

    public record Paso(EstadoLinea linea, Motivo motivo, List<Celda> celdas, String valorHoja, String columnaConflicto) {}

    public static final String FONDO_OK = "#B6D7A8";
    public static final String FONDO_BLANCO = "#FFFFFF";

    /** Donde tienen que estar las columnas para que las letras que se escriben (L, M) sean las buenas. */
    static final int INDICE_L = 11;
    static final int INDICE_M = 12;
    /** La R (fecha del OK) no tiene cabecera fija: se lee por posicion. */
    static final int INDICE_R = 17;

    /** La cabecera «IMEI» esta en la L y la de la M en la M. Si alguien mete o quita una columna, no se escribe nada. */
    public static boolean columnasEnSuSitio(TablaHoja t) {
        return Integer.valueOf(INDICE_L).equals(t.columnas().get("IMEI"))
                && Integer.valueOf(INDICE_M).equals(t.columnas().get(LecturaSimulador.COLUMNA_M));
    }

    /** La R (fecha del OK) no debe tener cabecera: si alguna cabecera cae en la R, las columnas han cambiado. */
    public static boolean rSinCabecera(TablaHoja t) {
        return !t.columnas().containsValue(INDICE_R);
    }

    private static String clave(String orderId, String sku, int orden) {
        return orderId.strip() + "#" + sku.strip().toUpperCase(Locale.ROOT) + "#" + orden;
    }

    private static boolean conTexto(String s) {
        return s != null && !s.isBlank();
    }

    /** Para cada pendiente, busca su fila en {@code t} por huella y comprueba que la L y la M siguen con lo ultimo visto
     *  (L_HOJA/OK_HOJA). {@code ahoraTexto} = «dd/MM/yyyy HH:mm:ss». */
    public static List<Paso> de(List<EstadoLinea> pendientes, TablaHoja t, String ahoraTexto) {
        return de(pendientes, t, ahoraTexto, Map.of());
    }

    /** Como {@link #de(List, TablaHoja, String)}, pero las lineas de {@code filaDeIdFila} (ID_FILA → fila de la marca del ERP) se
     *  buscan por su marca y no por huella: la fila tiene que estar en la ventana y seguir con el Order id y el SKU de la linea (si
     *  no, {@link Motivo#NO_ENCONTRADA}); dos pendientes con la misma fila de marca son {@link Motivo#AMBIGUA}. Una fila 0 (o
     *  menor) es una fila del ERP sin marca única (perdida o copiada): {@link Motivo#NO_ENCONTRADA}, nunca por huella. */
    public static List<Paso> de(List<EstadoLinea> pendientes, TablaHoja t, String ahoraTexto, Map<Integer, Integer> filaDeIdFila) {
        List<Paso> r = new ArrayList<>();
        if (!columnasEnSuSitio(t)) {
            for (EstadoLinea e : pendientes) r.add(sin(e, Motivo.NO_ENCONTRADA));
            return r;
        }
        List<TablaHoja.Fila> filas = new ArrayList<>(t.filas());
        filas.sort(Comparator.comparingInt(TablaHoja.Fila::numero));
        // huella → filas (por construccion una; mas de una seria un error y no se toca)
        Map<String, List<TablaHoja.Fila>> porHuella = new HashMap<>();
        Map<String, Integer> cuenta = new HashMap<>();
        for (TablaHoja.Fila f : filas) {
            String orderId = TablaHoja.texto(t.celda(f, "Order id"));
            String sku = TablaHoja.texto(t.celda(f, "SKU"));
            if (!conTexto(orderId) || !conTexto(sku)) continue;
            int orden = cuenta.merge(orderId.strip() + "#" + sku.strip().toUpperCase(Locale.ROOT), 1, Integer::sum);
            porHuella.computeIfAbsent(clave(orderId, sku, orden), k -> new ArrayList<>()).add(f);
        }
        Set<String> cortados = cortados(t, filas);
        // dos pendientes con la misma huella: no se sabe cual es la de la fila
        Map<String, Integer> repetidas = new HashMap<>();
        for (EstadoLinea e : pendientes)
            if (conTexto(e.orderId()) && conTexto(e.sku())) repetidas.merge(clave(e.orderId(), e.sku(), e.ordenSku()), 1, Integer::sum);

        // IMEI que quiere mas de una pendiente
        Map<String, Integer> imeisQueridos = new HashMap<>();
        for (EstadoLinea e : pendientes)
            if (SincroSimulador.esImei(e.lErp())) imeisQueridos.merge(e.lErp().strip(), 1, Integer::sum);

        // fila de marca → cuantas pendientes la quieren
        Map<Integer, TablaHoja.Fila> porNumero = new HashMap<>();
        for (TablaHoja.Fila f : filas) porNumero.put(f.numero(), f);
        Map<Integer, Integer> marcadas = new HashMap<>();
        for (EstadoLinea e : pendientes) {
            Integer fila = filaDeIdFila.get(e.idFila());
            if (fila != null && fila > 0) marcadas.merge(fila, 1, Integer::sum);
        }

        for (EstadoLinea e : pendientes) {
            Integer filaMarca = filaDeIdFila.get(e.idFila());
            if (filaMarca != null) {
                r.add(porMarca(e, filaMarca, marcadas.getOrDefault(filaMarca, 0) > 1, porNumero.get(filaMarca), t, filas, ahoraTexto,
                        imeisQueridos));
                continue;
            }
            if (!conTexto(e.orderId()) || !conTexto(e.sku()) || cortados.contains(e.orderId().strip())) {
                r.add(sin(e, Motivo.NO_ENCONTRADA));
                continue;
            }
            String h = clave(e.orderId(), e.sku(), e.ordenSku());
            List<TablaHoja.Fila> candidatas = porHuella.getOrDefault(h, List.of());
            if (repetidas.get(h) > 1 || candidatas.size() > 1) r.add(sin(e, Motivo.AMBIGUA));
            else if (candidatas.isEmpty()) r.add(sin(e, Motivo.NO_ENCONTRADA));
            else {
                Paso p = paso(e, t, candidatas.get(0), ahoraTexto);
                if (p.motivo() == Motivo.ESCRIBIR && escribeImeiRepetido(p, e, t, filas, imeisQueridos)) p = sin(e, Motivo.IMEI_EN_OTRA_FILA);
                r.add(p);
            }
        }
        return r;
    }

    /** Una linea de una fila del ERP, en la fila de su marca: solo si esa fila esta en la ventana y sigue siendo de su pedido y su
     *  SKU (la marca la lleva la fila, pero alguien puede haber reescrito la A o la G a mano). Sin cortados: la fila es exacta. */
    private static Paso porMarca(EstadoLinea e, int fila, boolean compartida, TablaHoja.Fila f, TablaHoja t, List<TablaHoja.Fila> filas,
                                 String ahoraTexto, Map<String, Integer> imeisQueridos) {
        if (fila <= 0) return sin(e, Motivo.NO_ENCONTRADA);
        if (compartida) return sin(e, Motivo.AMBIGUA);
        if (f == null || !conTexto(e.orderId()) || !conTexto(e.sku())) return sin(e, Motivo.NO_ENCONTRADA);
        String orderId = TablaHoja.texto(t.celda(f, "Order id"));
        String sku = TablaHoja.texto(t.celda(f, "SKU"));
        if (orderId == null || !orderId.strip().equals(e.orderId().strip())
                || sku == null || !sku.strip().equalsIgnoreCase(e.sku().strip())) return sin(e, Motivo.NO_ENCONTRADA);
        Paso p = paso(e, t, f, ahoraTexto);
        if (p.motivo() == Motivo.ESCRIBIR && escribeImeiRepetido(p, e, t, filas, imeisQueridos)) p = sin(e, Motivo.IMEI_EN_OTRA_FILA);
        return p;
    }

    /** El paso escribe en la L un IMEI que otra pendiente tambien quiere o que ya esta en otra fila del mismo pedido, o de otro pedido
     *  sin «Fecha factura» y sin «cancel…» en la M (un movil devuelto se puede vender otra vez: la fila facturada no cuenta). */
    private static boolean escribeImeiRepetido(Paso p, EstadoLinea e, TablaHoja t, List<TablaHoja.Fila> filas,
                                               Map<String, Integer> imeisQueridos) {
        Celda l = p.celdas().stream().filter(c -> "L".equals(c.columna())).findFirst().orElse(null);
        if (l == null || !SincroSimulador.esImei(l.valor())) return false;
        String imei = l.valor().strip();
        if (imeisQueridos.getOrDefault(imei, 0) > 1) return true;
        for (TablaHoja.Fila f : filas) {
            if (f.numero() == l.fila() || !imei.equals(ComparadorHoja.norm(TablaHoja.texto(t.celda(f, "IMEI"))))) continue;
            String orderId = TablaHoja.texto(t.celda(f, "Order id"));
            if (orderId != null && orderId.strip().equals(e.orderId().strip())) return true;
            boolean facturada = TablaHoja.texto(t.celda(f, "Fecha factura")) != null;
            boolean cancelada = SincroSimulador.esCancelacionEnM(TablaHoja.texto(t.celda(f, LecturaSimulador.COLUMNA_M)));
            if (!facturada && !cancelada) return true;
        }
        return false;
    }

    /** Si la primera fila leida no es la 2, el pedido de esa fila puede seguir por encima de la ventana: su orden por SKU no es
     *  fiable y no se escribe en el (igual que {@link SincroVentas}). */
    private static Set<String> cortados(TablaHoja t, List<TablaHoja.Fila> filas) {
        Set<String> r = new HashSet<>();
        if (filas.isEmpty() || filas.get(0).numero() <= 2) return r;
        int primera = filas.get(0).numero();
        for (TablaHoja.Fila f : filas) {
            if (f.numero() != primera) continue;
            String o = TablaHoja.texto(t.celda(f, "Order id"));
            if (conTexto(o)) r.add(o.strip());
        }
        return r;
    }

    private static Paso sin(EstadoLinea e, Motivo m) {
        return new Paso(e, m, List.of(), null, null);
    }

    private static Paso paso(EstadoLinea e, TablaHoja t, TablaHoja.Fila f, String ahoraTexto) {
        String lActual = ComparadorHoja.normL(TablaHoja.texto(t.celda(f, "IMEI")));
        String mActual = ComparadorHoja.norm(TablaHoja.texto(t.celda(f, LecturaSimulador.COLUMNA_M)));
        boolean okActual = ComparadorHoja.esOk(mActual);
        boolean cancelM = SincroSimulador.esCancelacionEnM(mActual);
        String lErp = e.lErp();
        Boolean okErp = e.okErp();

        // Antes de escribir: la hoja tiene lo ultimo visto o ya tiene lo que quiere el ERP (una escritura anterior llego aunque no
        // se pudo confirmar); cualquier otra cosa la ha puesto alguien y no se pisa.
        if (!lActual.equals(ComparadorHoja.norm(e.lHoja())) && !(lErp != null && lActual.equals(ComparadorHoja.norm(lErp))))
            return new Paso(e, Motivo.CONFLICTO, List.of(), lActual, "L");
        if (!cancelM && okActual != e.okHoja() && !(okErp != null && okActual == okErp))
            return new Paso(e, Motivo.CONFLICTO, List.of(), mActual, "M");

        List<Celda> celdas = new ArrayList<>();
        if (lErp != null && !ComparadorHoja.norm(lErp).equals(lActual))
            celdas.add(new Celda(f.numero(), "L", ComparadorHoja.norm(lErp), null));
        // un «cancel…» en la M es de la hoja (lo pone el script de B2B): nunca se tapa
        if (okErp != null && okErp != okActual && !cancelM) {
            if (okErp) {
                celdas.add(new Celda(f.numero(), "M", "OK", FONDO_OK));
                if (vacia(f, INDICE_R)) celdas.add(new Celda(f.numero(), "R", ahoraTexto, null));
            } else {
                celdas.add(new Celda(f.numero(), "M", "", FONDO_BLANCO));
            }
        }
        return celdas.isEmpty() ? sin(e, Motivo.NADA) : new Paso(e, Motivo.ESCRIBIR, List.copyOf(celdas), null, null);
    }

    private static boolean vacia(TablaHoja.Fila f, int indice) {
        JsonNode v = indice < f.celdas().size() ? f.celdas().get(indice) : null;
        return TablaHoja.texto(v) == null;
    }
}
