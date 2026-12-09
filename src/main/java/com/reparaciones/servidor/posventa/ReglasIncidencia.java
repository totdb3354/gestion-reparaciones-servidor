package com.reparaciones.servidor.posventa;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Reglas de las incidencias, las mismas que la app externa (spec 2026-12-09 §6). Puras: la hora llega de fuera. */
public final class ReglasIncidencia {

    private ReglasIncidencia() {}

    public static final ZoneId ZONA = ZoneId.of("Europe/Madrid");
    public static final List<String> ESTADOS = List.of("abierta", "llegada", "reparacion", "pieza", "cliente", "devolver", "enviada", "cerrada");
    public static final Set<String> FINALES = Set.of("enviada", "cerrada");

    public static final Map<String, String> TEXTO_ESTADO = mapa(
            "abierta", "Abierta", "llegada", "Ha llegado", "reparacion", "En reparación", "pieza", "Esperando pieza",
            "cliente", "Esperando al cliente", "devolver", "Lista para devolver", "enviada", "Enviada de vuelta", "cerrada", "Cerrada");
    public static final Map<String, String> TEXTO_SOLUCION = mapa(
            "reparado", "Reparado", "reemplazado", "Reemplazado", "sin_fallo", "Sin fallo", "abono", "Abono / reembolso",
            "rechazada", "Rechazada (plazo / manipulado)", "devuelto", "Devuelto sin reparar", "no_nuestro", "No es nuestro",
            "stock", "Metido a stock");

    private record Umbral(int dias, String texto) {}

    private static final Map<String, Umbral> UMBRAL = Map.of(
            "abierta", new Umbral(7, "esperando el móvil"), "llegada", new Umbral(2, "sin revisar"),
            "reparacion", new Umbral(3, "en reparación"), "pieza", new Umbral(10, "esperando una pieza"),
            "cliente", new Umbral(5, "esperando al cliente"), "devolver", new Umbral(2, "sin enviarse"));

    /** Días naturales completos de {@code desde} a {@code hasta} (como {@code timedelta.days}); nunca negativos. */
    public static long dias(LocalDateTime desde, LocalDateTime hasta) {
        return Math.max(0, Duration.between(desde, hasta).toDays());
    }

    public static Optional<String> aviso(String estado, String comoLlega, LocalDateTime estadoDesde, boolean atascada,
                                         boolean archivo, LocalDateTime ahora) {
        if (atascada || archivo || estado == null || FINALES.contains(estado) || estadoDesde == null) return Optional.empty();
        long n = dias(estadoDesde, ahora);
        if ("abierta".equals(estado) && "recogida_pendiente".equals(comoLlega))
            return n > 1 ? Optional.of("Lleva " + n + " días sin pedir la recogida") : Optional.empty();
        Umbral u = UMBRAL.get(estado);
        return u != null && n > u.dias() ? Optional.of("Lleva " + n + " días " + u.texto()) : Optional.empty();
    }

    public static String quienToca(String estado, String comoLlega, boolean atascada) {
        if (estado != null && FINALES.contains(estado)) return null;
        if (atascada) return "TOCA";
        if ("abierta".equals(estado)) return "recogida_pendiente".equals(comoLlega) ? "TOCA" : "ESPERA";
        if ("cliente".equals(estado)) return "CLIENTE";
        if ("pieza".equals(estado)) return "PIEZA";
        return "TOCA";
    }

    /** Doce meses desde la compra hasta el día en que se creó; null si falta alguna de las dos fechas. */
    public static Boolean fueraDeGarantia(LocalDate compra, LocalDateTime creada) {
        if (compra == null || creada == null) return null;
        return creada.toLocalDate().isAfter(compra.plusYears(1));
    }

    public static boolean sinVenta(String pedido) {
        return pedido == null || pedido.isBlank() || "PROF".equalsIgnoreCase(pedido.trim());
    }

    private static Map<String, String> mapa(String... kv) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return java.util.Collections.unmodifiableMap(m);
    }
}
