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

    /** Largos de las columnas de texto del espejo (sql/migracion-incidencias-espejo.sql): lo que pasa de largo se recorta y se avisa. */
    static final class Largos {
        private Largos() {}
        static final int NUMERO = 20, CAJA = 30, AVISO = 20, CLIENTE = 200, PEDIDO = 60, SKU = 60, MODELO = 120, IMEI = 40, ESTADO = 20,
                COMO_LLEGA = 30, RECOGIDA_NUM = 60, SEGUIMIENTO_LLEGADA = 80, LLEGADA_QUIEN = 100, REPARADOR_TEXTO = 100,
                SOLUCION = 30, VUELTA_TRANSPORTISTA = 60, VUELTA_SEGUIMIENTO = 80, VUELTA_JUNTO = 20, DOC_TIPO = 20, DOC_NUM = 30,
                TELEFONO = 40, EMAIL = 150, DIRECCION = 300, WEB_ENVIO = 40, WEB_EMAIL = 150, WEB_TELEFONO = 40, WEB_RECOGIDA = 200,
                WEB_SEGUIMIENTO = 80, EXCEL_TECNICOS = 300, EXCEL_CHECK_IMEI = 60, EXCEL_RECEPCION = 40,
                MOTIVO_CLAVE = 40, TECNICO_NOMBRE = 100, NOTA_QUIEN = 100, HIST_QUIEN = 100, HIST_CAMPO = 60, FOTO_ARCHIVO = 300,
                MOTIVO_ANADIDO = 40; // Motivo_incidencia.CLAVE 40 y TEXTO 80: se guarda la misma cadena en las dos
    }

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
    private Set<String> numerosUsados;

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
        numerosUsados = new HashSet<>();

        List<Espejo.Incidencia> incs = new ArrayList<>();
        Map<Integer, String> numeroPorId = new LinkedHashMap<>();
        Map<String, Integer> porEstado = new LinkedHashMap<>();
        int atascadas = 0, archivo = 0;
        for (LectorCopia.FilaInc f : copia.incidencias()) {
            Espejo.Incidencia i = incidencia(f);
            incs.add(i);
            numeroPorId.put(f.id(), i.numero());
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
            historial.add(new Espejo.Historial(h.incId() == 0 ? null : h.incId(), fechaHora(h.t(), ejemplo),
                    corto(quien, Largos.HIST_QUIEN, "historial.quien", ejemplo), idUsu,
                    corto(campo, Largos.HIST_CAMPO, "historial.campo", ejemplo), valorHist(h.antes()), valorHist(h.despues())));
        }

        List<String> anadidosFinal = anadidosRecortados(copia.motivosAnadidos());
        List<Espejo.NoTraducido> fuera = pendientes.values().stream()
                .map(a -> new Espejo.NoTraducido(a.tipo, a.valor, a.cuantas, a.ejemplo))
                .sorted(Comparator.comparing(Espejo.NoTraducido::tipo).thenComparing(Comparator.comparingInt(Espejo.NoTraducido::cuantas).reversed()))
                .toList();
        return new Espejo.Completo(incs, motivos, tecnicos, notas, historial, fotos, anadidosFinal, fuera,
                porEstado, copia.modoPrueba());
    }

    private Espejo.Incidencia incidencia(LectorCopia.FilaInc f) {
        String num = numeroUnico(f.numero());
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
            tecnicos.add(new Espejo.Tecnico(f.id(), ++orden, t.idTec(), t.idExt(), corto(nombre, Largos.TECNICO_NOMBRE, "tecnico.nombre", num)));
            if (!t.emparejado() && nombresDeEstaInc.add("T\u0000" + nombre)) apuntar("tecnico", nombre, num);
        }

        String llegadaQuien = texto(d, "llegada_quien");
        Integer llegadaIdUsu = persona(llegadaQuien, num);
        for (JsonNode n : iterable(d.get("notas"))) {
            String textoNota = n != null && n.isObject() ? texto(n, "texto") : null;
            if (textoNota == null) { apuntar("dato", "nota sin texto", num); continue; }
            String quien = texto(n, "quien");
            Integer idUsu = persona(quien, num);
            notas.add(new Espejo.Nota(f.id(), fechaHora(texto(n, "t"), num), corto(quien, Largos.NOTA_QUIEN, "nota.quien", num), idUsu, textoNota));
        }
        for (String a : lista(d, "fotos")) fotos.add(new Espejo.Foto(f.id(), corto(a, Largos.FOTO_ARCHIVO, "foto.archivo", num), false));
        for (String a : lista(d, "fotos_pendientes")) fotos.add(new Espejo.Foto(f.id(), corto(a, Largos.FOTO_ARCHIVO, "foto.archivo", num), true));

        boolean llegaCaja = false, llegaComplementos = false;
        for (String e : lista(d, "llega_con")) {
            String m = e.toLowerCase();
            if (m.contains("caja")) llegaCaja = true;
            if (m.contains("complement")) llegaComplementos = true;
        }
        JsonNode v = d.path("vuelta"), w = d.path("web"), x = d.path("excel");
        String excelTecnicos = x.has("tecnicos") && x.get("tecnicos").isArray() ? String.join(", ", lista(x, "tecnicos")) : texto(x, "tecnicos");
        if (excelTecnicos != null && excelTecnicos.isEmpty()) excelTecnicos = null;

        return new Espejo.Incidencia(f.id(), num, c(d, "caja", Largos.CAJA, num), fechaHora(texto(d, "creada"), num), bool(d, "fecha_aprox"),
                c(d, "aviso", Largos.AVISO, num), c(d, "cliente", Largos.CLIENTE, num), c(d, "pedido", Largos.PEDIDO, num),
                fecha(texto(d, "compra"), num), c(d, "sku", Largos.SKU, num), c(d, "modelo", Largos.MODELO, num),
                corto(imei, Largos.IMEI, "imei", num), corto(imeiNuevo, Largos.IMEI, "imei_nuevo", num), texto(d, "motivo"),
                corto(estado, Largos.ESTADO, "estado", num), fechaHora(texto(d, "estado_desde"), num),
                bool(d, "atascada"), bool(d, "archivo"), c(d, "como_llega", Largos.COMO_LLEGA, num),
                c(d, "recogida_num", Largos.RECOGIDA_NUM, num), c(d, "seguimiento", Largos.SEGUIMIENTO_LLEGADA, num),
                fechaHora(texto(d, "llegada"), num), corto(llegadaQuien, Largos.LLEGADA_QUIEN, "llegada_quien", num), llegadaIdUsu, llegaCaja,
                llegaComplementos, rep == null ? null : rep.idTec(), rep == null ? null : rep.idExt(),
                rep == null ? null : corto(rep.texto(), Largos.REPARADOR_TEXTO, "reparador", num), c(d, "solucion", Largos.SOLUCION, num),
                texto(d, "solucion_motivo"), presupuesto(d.get("presupuesto"), num),
                acepta(d.get("acepta"), num), texto(d, "diagnostico"),
                c(v, "transportista", Largos.VUELTA_TRANSPORTISTA, "vuelta.transportista", num),
                c(v, "seguimiento", Largos.VUELTA_SEGUIMIENTO, "vuelta.seguimiento", num), fecha(texto(v, "fecha"), num),
                c(v, "junto", Largos.VUELTA_JUNTO, "vuelta.junto", num),
                texto(d, "cierre_motivo"), c(d, "doc_tipo", Largos.DOC_TIPO, num), c(d, "doc_num", Largos.DOC_NUM, num),
                c(d, "telefono", Largos.TELEFONO, num), c(d, "email", Largos.EMAIL, num),
                c(d, "direccion", Largos.DIRECCION, num), entero(w, "caso_id", "web.caso_id", num), c(w, "envio", Largos.WEB_ENVIO, "web.envio", num),
                entero(w, "cliente_id", "web.cliente_id", num), c(w, "email", Largos.WEB_EMAIL, "web.email", num),
                c(w, "telefono", Largos.WEB_TELEFONO, "web.telefono", num), c(w, "recogida", Largos.WEB_RECOGIDA, "web.recogida", num),
                c(w, "seguimiento", Largos.WEB_SEGUIMIENTO, "web.seguimiento", num), texto(x, "k"),
                corto(excelTecnicos, Largos.EXCEL_TECNICOS, "excel.tecnicos", num),
                c(x, "check_imei", Largos.EXCEL_CHECK_IMEI, "excel.check_imei", num),
                c(x, "fecha_recepcion", Largos.EXCEL_RECEPCION, "excel.fecha_recepcion", num), d.path("version").asInt(0));
    }

    private void motivosDe(int idInc, String tipo, List<String> claves, String numero) {
        int orden = 0;
        Set<String> vistas = new HashSet<>();
        for (String c : claves) {
            if (!vistas.add(c)) continue;
            motivos.add(new Espejo.Motivo(idInc, tipo, corto(c, Largos.MOTIVO_CLAVE, "motivo.clave", numero), ++orden));
            if (!motivosConocidos.contains(c) && !anadidos.contains(c)) apuntar("motivo", c, numero);
        }
    }

    /** Texto de una clave del JSON, recortado al largo de su columna (el campo se nombra igual que la clave). */
    private String c(JsonNode n, String clave, int max, String numero) {
        return corto(texto(n, clave), max, clave, numero);
    }

    private String c(JsonNode n, String clave, int max, String campo, String numero) {
        return corto(texto(n, clave), max, campo, numero);
    }

    /** Recorta a {@code max} y lo apunta como «campo: recortado» (agrupado, con una incidencia de ejemplo). */
    private String corto(String s, int max, String campo, String ejemplo) {
        if (s == null || s.length() <= max) return s;
        apuntar("dato", campo + ": recortado", ejemplo);
        return s.substring(0, max);
    }

    /** El NUMERO es la clave única: recortado, si ya lo lleva otra incidencia de la pasada se le pone un sufijo «~2», «~3»... */
    private String numeroUnico(String original) {
        String base = original == null ? "" : original;
        String n = base;
        if (n.length() > Largos.NUMERO) {
            n = n.substring(0, Largos.NUMERO);
            apuntar("dato", "numero: recortado", n);
        }
        if (!numerosUsados.add(n)) {
            int k = 2;
            String candidato;
            do {
                String suf = "~" + k++;
                candidato = n.substring(0, Math.min(n.length(), Largos.NUMERO - suf.length())) + suf;
            } while (!numerosUsados.add(candidato));
            apuntar("dato", "numero: repetido al recortar", candidato);
            n = candidato;
        }
        return n;
    }

    private List<String> anadidosRecortados(List<String> claves) {
        List<String> r = new ArrayList<>();
        for (String c : claves) r.add(corto(c, Largos.MOTIVO_ANADIDO, "motivo.clave", null));
        return r;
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
