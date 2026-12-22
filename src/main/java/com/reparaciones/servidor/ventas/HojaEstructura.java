package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Operaciones de estructura en «Registro actividad» (insertar, borrar, cambiar y renumerar filas) y las marcas ocultas
 *  ({@code erp-vfila=<ID_VFILA>}, developer metadata de fila) que dicen qué fila es cada línea del ERP. Misma cuenta de servicio que
 *  {@link HojaEscritura}. Los mensajes de error no llevan el id de la hoja. */
@Component
public class HojaEstructura {

    static final String CLAVE_MARCA = "erp-vfila";
    /** Columna (0-based) de cada dato de una fila nueva. Fijado en la Task 0. */
    static final Map<String, Integer> COLUMNAS_FILA_NUEVA = Map.of("A", 0, "B", 1, "C", 2, "D", 3, "F", 5, "G", 6, "H", 7);
    static final String FORMATO_FECHA = "d/m/yyyy";
    private static final LocalDate EPOCA_SHEETS = LocalDate.of(1899, 12, 30);
    /** A partir de aquí la búsqueda de marcas sale en INFO (por debajo, en DEBUG). */
    static final long MS_MARCAS_LENTA = 1000;
    private static final Logger log = LoggerFactory.getLogger(HojaEstructura.class);

    private final ClienteSheetsEscritura cliente;
    private final ObjectMapper json = new ObjectMapper();

    @Autowired
    public HojaEstructura(@Value("${nsys.drive.credenciales:}") String credenciales) {
        this.cliente = ClienteSheetsEscritura.deProduccion(credenciales);
    }

    HojaEstructura(HttpClient http, ClienteSheetsEscritura.ProveedorToken tokens, Duration espera) {
        this.cliente = new ClienteSheetsEscritura(http, tokens, espera);
    }

    /** ID_VFILA → fila (1-based) de las marcas del ERP en la pestaña {@code idPestana}. Una sola petición; descarta las de otras
     *  pestañas y los valores que no son un número. La API omite los enteros a cero: un {@code sheetId} o {@code startIndex}
     *  ausente es 0. Un ID_VFILA con dos marcas en esta pestaña (p. ej. una fila copiada a mano arrastra la marca) es ambiguo:
     *  va en {@link Marcas#ambiguas()} con todas sus filas (nunca como «no está»), para que el ERP no toque ninguna. */
    public Marcas marcas(String hoja, int idPestana) throws IOException, InterruptedException {
        long t0 = System.nanoTime();
        Marcas m = buscarMarcas(hoja, idPestana);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        // Medida del guion de preprod: lo normal va en DEBUG; una búsqueda lenta o con marcas repetidas, en INFO
        if (ms >= MS_MARCAS_LENTA || !m.ambiguas().isEmpty())
            log.info("Ventas: búsqueda de marcas en {} ms ({} filas marcadas, {} marcas repetidas)", ms, m.filas().size(), m.ambiguas().size());
        else log.debug("Ventas: búsqueda de marcas en {} ms ({} filas marcadas)", ms, m.filas().size());
        return m;
    }

    private Marcas buscarMarcas(String hoja, int idPestana) throws IOException, InterruptedException {
        ObjectNode cuerpo = json.createObjectNode();
        cuerpo.putArray("dataFilters").addObject().putObject("developerMetadataLookup").put("metadataKey", CLAVE_MARCA);
        JsonNode r = cliente.pedir(HttpRequest.newBuilder(URI.create(ClienteSheetsEscritura.API + ClienteSheetsEscritura.codificar(hoja)
                        + "/developerMetadata:search"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(cuerpo), StandardCharsets.UTF_8)));
        Map<Integer, List<Integer>> porId = new LinkedHashMap<>();
        for (JsonNode m : r.path("matchedDeveloperMetadata")) {
            JsonNode dm = m.path("developerMetadata");
            JsonNode rango = dm.path("location").path("dimensionRange");
            JsonNode hojaId = rango.path("sheetId");
            if (!hojaId.isMissingNode() && !hojaId.canConvertToInt()) continue;
            if (hojaId.asInt(0) != idPestana) continue;
            JsonNode inicio = rango.path("startIndex");
            if (!inicio.isMissingNode() && !inicio.canConvertToInt()) continue;
            try {
                int id = Integer.parseInt(dm.path("metadataValue").asText().trim());
                porId.computeIfAbsent(id, k -> new ArrayList<>()).add(inicio.asInt(0) + 1);
            } catch (NumberFormatException e) {
                // valor que no es un ID_VFILA: se ignora
            }
        }
        Map<Integer, Integer> filas = new LinkedHashMap<>();
        Map<Integer, List<Integer>> ambiguas = new LinkedHashMap<>();
        for (Map.Entry<Integer, List<Integer>> e : porId.entrySet()) {
            if (e.getValue().size() == 1) filas.put(e.getKey(), e.getValue().get(0));
            else ambiguas.put(e.getKey(), e.getValue().stream().sorted().toList());
        }
        return new Marcas(filas, ambiguas);
    }

    /** Un solo batchUpdate con las operaciones ordenadas por fila() de mayor a menor. Lanza IOException con el código HTTP. */
    public void aplicar(String hoja, int idPestana, List<OpHoja> ops) throws IOException, InterruptedException {
        if (ops.isEmpty()) return;
        List<OpHoja> ordenadas = new ArrayList<>(ops);
        ordenadas.sort(Comparator.comparingInt(OpHoja::fila).reversed());
        ObjectNode raiz = json.createObjectNode();
        ArrayNode peticiones = raiz.putArray("requests");
        for (OpHoja op : ordenadas) {
            if (op instanceof OpHoja.Insertar i) {
                insertar(peticiones, idPestana, i);
            } else if (op instanceof OpHoja.Borrar b) {
                ObjectNode rango = peticiones.addObject().putObject("deleteDimension").putObject("range");
                rangoFilas(rango, idPestana, b.fila() - 1, b.fila());
            } else if (op instanceof OpHoja.Cambiar c) {
                ObjectNode u = celdas(peticiones, idPestana, c.fila(), 6, 8, "userEnteredValue");
                ArrayNode v = u.putArray("rows").addObject().putArray("values");
                v.addObject().putObject("userEnteredValue").put("stringValue", c.sku());
                v.addObject().putObject("userEnteredValue").put("numberValue", c.cantidad());
            } else if (op instanceof OpHoja.Renumerar r) {
                ObjectNode u = celdas(peticiones, idPestana, r.fila(), 0, 1, "userEnteredValue");
                valorA(u.putArray("rows").addObject().putArray("values").addObject().putObject("userEnteredValue"), r.orderId());
            }
        }
        cliente.pedir(HttpRequest.newBuilder(URI.create(ClienteSheetsEscritura.API + ClienteSheetsEscritura.codificar(hoja) + ":batchUpdate"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(raiz), StandardCharsets.UTF_8)));
    }

    private void insertar(ArrayNode peticiones, int idPestana, OpHoja.Insertar op) {
        if (op.filas().isEmpty()) return;
        ObjectNode ins = peticiones.addObject().putObject("insertDimension");
        rangoFilas(ins.putObject("range"), idPestana, op.fila() - 1, op.fila() - 1 + op.filas().size());
        ins.put("inheritFromBefore", true);
        for (int k = 0; k < op.filas().size(); k++) {
            OpHoja.FilaNueva f = op.filas().get(k);
            int fila = op.fila() + k;
            texto(peticiones, idPestana, fila, "A", f.orderId(), true);
            texto(peticiones, idPestana, fila, "B", f.lineaFact(), false);
            texto(peticiones, idPestana, fila, "C", f.formaPago(), false);
            if (f.fecha() != null) {
                ObjectNode u = celdas(peticiones, idPestana, fila, COLUMNAS_FILA_NUEVA.get("D"), COLUMNAS_FILA_NUEVA.get("D") + 1,
                        "userEnteredValue,userEnteredFormat.numberFormat");
                ObjectNode v = u.putArray("rows").addObject().putArray("values").addObject();
                v.putObject("userEnteredValue").put("numberValue", ChronoUnit.DAYS.between(EPOCA_SHEETS, f.fecha()));
                ObjectNode formato = v.putObject("userEnteredFormat").putObject("numberFormat");
                formato.put("type", "DATE");
                formato.put("pattern", FORMATO_FECHA);
            }
            texto(peticiones, idPestana, fila, "F", f.cliente(), false);
            texto(peticiones, idPestana, fila, "G", f.sku(), false);
            ObjectNode h = celdas(peticiones, idPestana, fila, COLUMNAS_FILA_NUEVA.get("H"), COLUMNAS_FILA_NUEVA.get("H") + 1, "userEnteredValue");
            h.putArray("rows").addObject().putArray("values").addObject().putObject("userEnteredValue").put("numberValue", f.cantidad());

            ObjectNode dm = peticiones.addObject().putObject("createDeveloperMetadata").putObject("developerMetadata");
            dm.put("metadataKey", CLAVE_MARCA);
            dm.put("metadataValue", String.valueOf(f.idVFila()));
            dm.put("visibility", "PROJECT");
            rangoFilas(dm.putObject("location").putObject("dimensionRange"), idPestana, fila - 1, fila);
        }
    }

    /** Texto de una columna de COLUMNAS_FILA_NUEVA; vacío o null no se escribe. {@code numeroSiCifras}: solo cifras → numberValue. */
    private void texto(ArrayNode peticiones, int idPestana, int fila, String columna, String valor, boolean numeroSiCifras) {
        if (valor == null || valor.isEmpty()) return;
        int col = COLUMNAS_FILA_NUEVA.get(columna);
        ObjectNode u = celdas(peticiones, idPestana, fila, col, col + 1, "userEnteredValue");
        ObjectNode v = u.putArray("rows").addObject().putArray("values").addObject().putObject("userEnteredValue");
        if (numeroSiCifras) valorA(v, valor);
        else v.put("stringValue", valor);
    }

    private static void valorA(ObjectNode v, String orderId) {
        // con cero delante («0123») se escribe como texto para no perder el cero
        if (orderId != null && !orderId.isEmpty() && orderId.length() <= 15 && !(orderId.length() > 1 && orderId.charAt(0) == '0') && orderId.chars().allMatch(ch -> ch >= '0' && ch <= '9')) {
            v.put("numberValue", new BigInteger(orderId));
        } else {
            v.put("stringValue", orderId == null ? "" : orderId);
        }
    }

    private static ObjectNode celdas(ArrayNode peticiones, int idPestana, int fila, int colDesde, int colHasta, String campos) {
        ObjectNode u = peticiones.addObject().putObject("updateCells");
        ObjectNode rango = u.putObject("range");
        rango.put("sheetId", idPestana);
        rango.put("startRowIndex", fila - 1);
        rango.put("endRowIndex", fila);
        rango.put("startColumnIndex", colDesde);
        rango.put("endColumnIndex", colHasta);
        u.put("fields", campos);
        return u;
    }

    private static void rangoFilas(ObjectNode rango, int idPestana, int desde, int hasta) {
        rango.put("sheetId", idPestana);
        rango.put("dimension", "ROWS");
        rango.put("startIndex", desde);
        rango.put("endIndex", hasta);
    }
}
