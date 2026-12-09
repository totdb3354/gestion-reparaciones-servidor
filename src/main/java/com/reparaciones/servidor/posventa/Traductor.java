package com.reparaciones.servidor.posventa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Traduce la copia de la app externa a filas planas del espejo, y recoge lo que no ha sabido traducir. */
public final class Traductor {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final class NoTraducidoAcum {
        final String tipo, valor, ejemplo;
        int cuantas;
        NoTraducidoAcum(String tipo, String valor, String ejemplo) { this.tipo = tipo; this.valor = valor; this.ejemplo = ejemplo; }
    }

    private final Emparejador emp;
    private final Set<String> motivosConocidos;

    // Estado de una pasada de traducir()
    private Map<String, NoTraducidoAcum> pendientes;
    private List<Espejo.Motivo> motivos;
    private List<Espejo.Tecnico> tecnicos;
    private List<Espejo.Nota> notas;
    private List<Espejo.Foto> fotos;
    private Set<String> anadidos;

    public Traductor(Emparejador emp, Set<String> motivosConocidos) {
        this.emp = emp;
        this.motivosConocidos = motivosConocidos;
    }

    public Espejo.Completo traducir(LectorCopia.Copia copia) {
        pendientes = new LinkedHashMap<>();
        motivos = new ArrayList<>();
        tecnicos = new ArrayList<>();
        notas = new ArrayList<>();
        fotos = new ArrayList<>();
        anadidos = new HashSet<>(copia.motivosAnadidos());

        List<Espejo.Incidencia> incs = new ArrayList<>();
        Map<Integer, String> numeroPorId = new LinkedHashMap<>();
        Map<String, Integer> porEstado = new LinkedHashMap<>();
        int atascadas = 0, archivo = 0;
        for (LectorCopia.FilaInc f : copia.incidencias()) {
            Espejo.Incidencia i = incidencia(f);
            incs.add(i);
            numeroPorId.put(f.id(), f.numero());
            if (i.archivo()) archivo++;
            else {
                porEstado.merge(i.estado(), 1, Integer::sum);
                if (i.atascada()) atascadas++;
            }
        }
        porEstado.put("atascadas", atascadas);
        porEstado.put("archivo", archivo);

        List<Espejo.Historial> historial = new ArrayList<>();
        for (LectorCopia.FilaHist h : copia.historial()) {
            if (h.incId() != 0 && !numeroPorId.containsKey(h.incId())) {
                apuntar("historial", String.valueOf(h.incId()), String.valueOf(h.incId()));
                continue;
            }
            String ejemplo = h.incId() == 0 ? null : numeroPorId.get(h.incId());
            String quien = h.quien() == null || h.quien().isBlank() ? null : h.quien().trim();
            Integer idUsu = persona(quien, ejemplo);
            String campo = h.campo() == null || h.campo().isBlank() ? "(sin campo)" : h.campo();
            historial.add(new Espejo.Historial(h.incId() == 0 ? null : h.incId(), fechaHora(h.t(), ejemplo), quien,
                    idUsu, campo, valorHist(h.antes()), valorHist(h.despues())));
        }

        List<Espejo.NoTraducido> fuera = pendientes.values().stream()
                .map(a -> new Espejo.NoTraducido(a.tipo, a.valor, a.cuantas, a.ejemplo))
                .sorted(Comparator.comparing(Espejo.NoTraducido::tipo).thenComparing(Comparator.comparingInt(Espejo.NoTraducido::cuantas).reversed()))
                .toList();
        return new Espejo.Completo(incs, motivos, tecnicos, notas, historial, fotos, new ArrayList<>(copia.motivosAnadidos()), fuera,
                porEstado, copia.modoPrueba());
    }

    private Espejo.Incidencia incidencia(LectorCopia.FilaInc f) {
        String num = f.numero();
        JsonNode d;
        try {
            d = JSON.readTree(f.datos());
            if (d == null || !d.isObject()) throw new IllegalArgumentException("no es un objeto");
        } catch (Exception e) {
            apuntar("datos", num, num);
            return new Espejo.Incidencia(f.id(), num, null, null, false, null, null, null, null, null, null, null, null, null,
                    "abierta", null, false, false, null, null, null, null, null, null, false, false, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, 0);
        }
        Set<String> nombresDeEstaInc = new HashSet<>();

        String estado = texto(d, "estado");
        if (estado == null) { estado = "abierta"; apuntar("estado", "(vacío)", num); }
        else if (!ReglasIncidencia.ESTADOS.contains(estado)) apuntar("estado", estado, num);

        String imei = texto(d, "imei"), imeiNuevo = texto(d, "imei_nuevo");
        for (String v : new String[]{imei, imeiNuevo})
            if (v != null && !v.chars().allMatch(c -> c >= '0' && c <= '9')) apuntar("imei", v, num);

        motivosDe(f.id(), "CLIENTE", lista(d, "motivo_cat"), num);
        motivosDe(f.id(), "ENCONTRADO", lista(d, "diagnostico_cat"), num);

        String reparadorNombre = texto(d, "reparador");
        Emparejador.Reparador rep = emp.reparador(reparadorNombre);
        if (rep != null && !rep.emparejado() && nombresDeEstaInc.add("T\u0000" + rep.texto())) apuntar("tecnico", rep.texto(), num);
        int orden = 0;
        for (String nombre : lista(d, "tecnicos")) {
            Emparejador.Reparador t = emp.reparador(nombre);
            tecnicos.add(new Espejo.Tecnico(f.id(), ++orden, t.idTec(), t.idExt(), nombre));
            if (!t.emparejado() && nombresDeEstaInc.add("T\u0000" + nombre)) apuntar("tecnico", nombre, num);
        }

        String llegadaQuien = texto(d, "llegada_quien");
        Integer llegadaIdUsu = persona(llegadaQuien, num);
        for (JsonNode n : iterable(d.get("notas"))) {
            String textoNota = n != null && n.isObject() ? texto(n, "texto") : null;
            if (textoNota == null) { apuntar("dato", "nota sin texto", num); continue; }
            String quien = texto(n, "quien");
            Integer idUsu = persona(quien, num);
            notas.add(new Espejo.Nota(f.id(), fechaHora(texto(n, "t"), num), quien, idUsu, textoNota));
        }
        for (String a : lista(d, "fotos")) fotos.add(new Espejo.Foto(f.id(), a, false));
        for (String a : lista(d, "fotos_pendientes")) fotos.add(new Espejo.Foto(f.id(), a, true));

        boolean llegaCaja = false, llegaComplementos = false;
        for (String e : lista(d, "llega_con")) {
            String m = e.toLowerCase();
            if (m.contains("caja")) llegaCaja = true;
            if (m.contains("complement")) llegaComplementos = true;
        }
        JsonNode v = d.path("vuelta"), w = d.path("web"), x = d.path("excel");
        String excelTecnicos = x.has("tecnicos") && x.get("tecnicos").isArray() ? String.join(", ", lista(x, "tecnicos")) : texto(x, "tecnicos");
        if (excelTecnicos != null && excelTecnicos.isEmpty()) excelTecnicos = null;

        return new Espejo.Incidencia(f.id(), num, texto(d, "caja"), fechaHora(texto(d, "creada"), num), bool(d, "fecha_aprox"),
                texto(d, "aviso"), texto(d, "cliente"), texto(d, "pedido"), fecha(texto(d, "compra"), num), texto(d, "sku"),
                texto(d, "modelo"), imei, imeiNuevo, texto(d, "motivo"), estado, fechaHora(texto(d, "estado_desde"), num),
                bool(d, "atascada"), bool(d, "archivo"), texto(d, "como_llega"), texto(d, "recogida_num"), texto(d, "seguimiento"),
                fechaHora(texto(d, "llegada"), num), llegadaQuien, llegadaIdUsu, llegaCaja,
                llegaComplementos, rep == null ? null : rep.idTec(), rep == null ? null : rep.idExt(),
                rep == null ? null : rep.texto(), texto(d, "solucion"), texto(d, "solucion_motivo"), presupuesto(d.get("presupuesto"), num),
                acepta(d.get("acepta"), num), texto(d, "diagnostico"),
                texto(v, "transportista"), texto(v, "seguimiento"), fecha(texto(v, "fecha"), num), texto(v, "junto"),
                texto(d, "cierre_motivo"), texto(d, "doc_tipo"), texto(d, "doc_num"), texto(d, "telefono"), texto(d, "email"),
                texto(d, "direccion"), entero(w, "caso_id", "web.caso_id", num), texto(w, "envio"), entero(w, "cliente_id", "web.cliente_id", num), texto(w, "email"),
                texto(w, "telefono"), texto(w, "recogida"), texto(w, "seguimiento"), texto(x, "k"), excelTecnicos,
                texto(x, "check_imei"), texto(x, "fecha_recepcion"), d.path("version").asInt(0));
    }

    private void motivosDe(int idInc, String tipo, List<String> claves, String numero) {
        int orden = 0;
        Set<String> vistas = new HashSet<>();
        for (String c : claves) {
            if (!vistas.add(c)) continue;
            motivos.add(new Espejo.Motivo(idInc, tipo, c, ++orden));
            if (!motivosConocidos.contains(c) && !anadidos.contains(c)) apuntar("motivo", c, numero);
        }
    }

    /** Empareja una persona; si no casa y no es una firma, se apunta (una vez por línea que la usa). */
    private Integer persona(String quien, String ejemplo) {
        if (quien == null || quien.isBlank()) return null;
        Integer id = emp.usuario(quien);
        if (id == null && !emp.esFirma(quien)) apuntar("persona", quien.trim(), ejemplo);
        return id;
    }

    private void apuntar(String tipo, String valor, String ejemplo) {
        pendientes.computeIfAbsent(tipo + "\u0000" + valor, k -> new NoTraducidoAcum(tipo, valor, ejemplo)).cuantas++;
    }

    private static String texto(JsonNode n, String clave) {
        if (n == null) return null;
        JsonNode v = n.get(clave);
        if (v == null || v.isNull()) return null;
        String s = v.isValueNode() ? v.asText() : v.toString();
        s = s.trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean bool(JsonNode n, String clave) { return n.path(clave).asBoolean(false); }

    private static String tal(JsonNode v) { return v.isValueNode() ? v.asText() : v.toString(); }

    private Integer entero(JsonNode n, String clave, String campo, String numero) {
        JsonNode v = n.get(clave);
        if (v == null || v.isNull()) return null;
        try {
            if (v.isContainerNode()) throw new NumberFormatException();
            BigDecimal bd = v.isNumber() ? v.decimalValue() : new BigDecimal(v.asText().trim());
            return bd.stripTrailingZeros().intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            apuntar("dato", campo + ": " + tal(v), numero);
            return null;
        }
    }

    private BigDecimal presupuesto(JsonNode v, String numero) {
        if (v == null || v.isNull()) return null;
        try {
            if (v.isContainerNode()) throw new NumberFormatException();
            return v.isNumber() ? v.decimalValue() : new BigDecimal(v.asText().trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            apuntar("dato", "presupuesto: " + tal(v), numero);
            return null;
        }
    }

    private Boolean acepta(JsonNode v, String numero) {
        if (v == null || v.isNull()) return null;
        if (v.isBoolean()) return v.asBoolean();
        apuntar("dato", "acepta: " + tal(v), numero);
        return null;
    }

    private static Iterable<JsonNode> iterable(JsonNode n) {
        return n != null && n.isArray() ? n : List.of();
    }

    private static List<String> lista(JsonNode n, String clave) {
        List<String> r = new ArrayList<>();
        JsonNode v = n == null ? null : n.get(clave);
        if (v == null || v.isNull()) return r;
        if (v.isArray()) {
            for (JsonNode e : v) { String s = e.asText().trim(); if (!s.isEmpty()) r.add(s); }
        } else {
            String s = v.asText().trim();
            if (!s.isEmpty()) r.add(s);
        }
        return r;
    }

    private LocalDateTime fechaHora(String s, String numero) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDateTime.parse(s.trim(), DateTimeFormatter.ISO_LOCAL_DATE_TIME); }
        catch (Exception e) { apuntar("fecha", s, numero); return null; }
    }

    private LocalDate fecha(String s, String numero) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim(), DateTimeFormatter.ISO_LOCAL_DATE); }
        catch (Exception e) { apuntar("fecha", s, numero); return null; }
    }

    private static String valorHist(String json) {
        if (json == null) return null;
        try {
            JsonNode n = JSON.readTree(json);
            if (n == null || n.isNull()) return null;
            return n.isTextual() ? n.asText() : n.toString();
        } catch (Exception e) {
            return json;
        }
    }
}
