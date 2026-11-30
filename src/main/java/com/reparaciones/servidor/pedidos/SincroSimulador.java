package com.reparaciones.servidor.pedidos;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plan puro (sin Spring ni base de datos) de la sincronizacion con la pestana «Registro actividad» del Simulador.
 *  Compara las lineas leidas del Sheet con las filas que el ERP ya tiene y dice que insertar, cerrar, marcar y corregir.
 *  Manda el Simulador: la columna L siempre gana. La identidad de una linea es pedido + SKU + su orden entre las lineas
 *  del mismo pedido y SKU en el Sheet (nunca el numero de fila del Sheet). */
public final class SincroSimulador {

    public static final String ORIGEN = "SIMULADOR";
    public static final String PREFIJO_NOTA = "Simulador: ";

    private SincroSimulador() {}

    /** Una linea del Registro actividad, ya leida (fila real del Sheet solo para los mensajes). */
    public record Linea(int fila, String orderId, LocalDate fecha, String cliente, String sku, String imeiOTexto) {}
    /** imei null = la linea ya no esta o cambio. */
    public record Cierre(int idFila, String imei) {}
    /** Marca CANCELADO o EN_REVISION; marca y nota null = quitar la marca. */
    public record Nota(int idFila, String marca, String nota) {}
    /** Fila cerrada: imei nuevo de la L, o null = reabrir sin IMEI. */
    public record Correccion(int idFila, String imei) {}
    public record Plan(List<FilaPedido> insertar, List<Cierre> cerrar, List<Nota> notas, List<Correccion> corregir) {}

    public static boolean esMovil(String sku) {
        return sku != null && sku.strip().matches("(?i)^i(\\d|air).*");
    }

    /** 15 cifras exactas. */
    public static boolean esImei(String texto) {
        return texto != null && texto.strip().matches("\\d{15}");
    }

    /** cancelar / cancelado / cancelada / no, sin distinguir mayusculas ni tildes. */
    public static boolean esCancelacion(String texto) {
        if (texto == null) return false;
        String t = Normalizer.normalize(texto.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
        return Set.of("cancelar", "cancelado", "cancelada", "no").contains(t);
    }

    /** @param existentes todas las filas SIMULADOR (vivas y cerradas) de los pedidos que salen en {@code lineas}
     *                    mas las vivas de cualquier pedido. */
    public static Plan de(List<Linea> lineas, List<FilaPedido> existentes, String cliente, LocalDate hoy, int diasEntrada) {
        List<FilaPedido> insertar = new ArrayList<>();
        List<Cierre> cerrar = new ArrayList<>();
        List<Nota> notas = new ArrayList<>();
        List<Correccion> corregir = new ArrayList<>();

        // 1. Lineas del cliente, de movil y con pedido, agrupadas por pedido y SKU en el orden del Sheet.
        Map<String, Map<String, List<Linea>>> porPedido = new LinkedHashMap<>();
        String cli = cliente == null ? "" : cliente.strip();
        for (Linea l : lineas) {
            if (l.cliente() == null || !l.cliente().strip().equalsIgnoreCase(cli)) continue;
            if (!esMovil(l.sku())) continue;
            if (l.orderId() == null || l.orderId().isBlank()) continue;
            porPedido.computeIfAbsent(l.orderId().strip(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(l.sku().strip(), k -> new ArrayList<>()).add(l);
        }

        Map<String, List<FilaPedido>> erpPorPedido = new LinkedHashMap<>();
        for (FilaPedido f : existentes) {
            if (f.pedido() != null) erpPorPedido.computeIfAbsent(f.pedido().strip(), k -> new ArrayList<>()).add(f);
        }

        for (var entrada : porPedido.entrySet()) {
            String pedido = entrada.getKey();
            Map<String, List<Linea>> porSku = entrada.getValue();
            List<FilaPedido> erp = erpPorPedido.get(pedido);

            if (erp == null || erp.isEmpty()) {
                // 2. Pedido nuevo: entra si alguna linea esta pendiente y es reciente (sin fecha cuenta como de hoy).
                boolean entra = porSku.values().stream().flatMap(List::stream).anyMatch(l -> {
                    LocalDate f = l.fecha() != null ? l.fecha() : hoy;
                    return texto(l).isEmpty() && !f.isBefore(hoy.minusDays(diasEntrada));
                });
                if (!entra) continue;
                // POSICION en el orden del Sheet entre todas las lineas del pedido.
                List<Linea> enOrden = porSku.values().stream().flatMap(List::stream)
                        .sorted(Comparator.comparingInt(Linea::fila)).toList();
                int pos = 1;
                for (Linea l : enOrden) insertar.add(nueva(l, pedido, pos++, hoy));
                continue;
            }

            // 3. Pedido que ya existe: parejas por SKU y orden.
            int maxPos = erp.stream().map(FilaPedido::posicion).filter(p -> p != null).mapToInt(Integer::intValue).max().orElse(0);
            Map<String, List<FilaPedido>> erpPorSku = new LinkedHashMap<>();
            for (FilaPedido f : erp) {
                erpPorSku.computeIfAbsent(f.sku() == null ? "" : f.sku().strip(), k -> new ArrayList<>()).add(f);
            }
            for (List<FilaPedido> g : erpPorSku.values()) {
                g.sort(Comparator.comparing(FilaPedido::posicion, Comparator.nullsLast(Comparator.naturalOrder())));
            }
            for (var s : porSku.entrySet()) {
                List<Linea> sheet = s.getValue();
                List<FilaPedido> filas = erpPorSku.getOrDefault(s.getKey(), List.of());
                int n = Math.min(sheet.size(), filas.size());
                for (int i = 0; i < n; i++) emparejar(sheet.get(i), filas.get(i), cerrar, notas, corregir);
                for (int i = n; i < sheet.size(); i++) insertar.add(nueva(sheet.get(i), pedido, ++maxPos, hoy));
            }
            // Filas vivas del ERP que se quedan sin pareja.
            for (var s : erpPorSku.entrySet()) {
                int enSheet = porSku.getOrDefault(s.getKey(), List.of()).size();
                List<FilaPedido> filas = s.getValue();
                for (int i = enSheet; i < filas.size(); i++) {
                    if (filas.get(i).viva()) cerrar.add(new Cierre(filas.get(i).id(), null));
                }
            }
        }

        // 4. Filas vivas de pedidos que ya no salen en las lineas.
        for (var e : erpPorPedido.entrySet()) {
            if (porPedido.containsKey(e.getKey())) continue;
            for (FilaPedido f : e.getValue()) if (f.viva()) cerrar.add(new Cierre(f.id(), null));
        }
        return new Plan(insertar, cerrar, notas, corregir);
    }

    private static void emparejar(Linea l, FilaPedido f, List<Cierre> cerrar, List<Nota> notas, List<Correccion> corregir) {
        String t = texto(l);
        if (f.viva()) {
            if (esImei(t)) {
                cerrar.add(new Cierre(f.id(), t));
            } else if (t.isEmpty()) {
                // Solo se quitan las marcas puestas por el Simulador.
                if (f.marcaNota() != null && f.marcaNota().startsWith(PREFIJO_NOTA)) notas.add(new Nota(f.id(), null, null));
            } else {
                String marca = esCancelacion(t) ? "CANCELADO" : "EN_REVISION";
                String nota = PREFIJO_NOTA + t;
                if (!(marca.equals(f.marca()) && nota.equals(f.marcaNota()))) notas.add(new Nota(f.id(), marca, nota));
            }
        } else if (f.imei() != null) {
            // Manda el Simulador tambien despues de cerrar.
            if (esImei(t)) {
                if (!t.equals(f.imei())) corregir.add(new Correccion(f.id(), t));
            } else if (t.isEmpty()) {
                corregir.add(new Correccion(f.id(), null));
            }
        }
    }

    private static String texto(Linea l) {
        return l.imeiOTexto() == null ? "" : l.imeiOTexto().strip();
    }

    private static FilaPedido nueva(Linea l, String pedido, int pos, LocalDate hoy) {
        String t = texto(l);
        return new FilaPedido(0, l.fecha() != null ? l.fecha() : hoy, l.cliente(), l.sku().strip(), esImei(t) ? t : null, pedido,
                l.fecha(), ORIGEN, Canal.SIMULADOR, pos, null, null, null, null);
    }
}
