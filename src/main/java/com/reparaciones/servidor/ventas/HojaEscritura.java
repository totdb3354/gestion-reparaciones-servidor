package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.auth.oauth2.GoogleCredentials;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Escribe celdas de «Registro actividad» con la API de Sheets (alcance de edicion), con la misma cuenta de servicio que la
 *  lectura ({@code nsys.drive.credenciales}). Solo la L, la M y la R, nunca la cabecera. Los mensajes de error no llevan el id de
 *  la hoja. */
@Component
public class HojaEscritura {

    static final String API = "https://sheets.googleapis.com/v4/spreadsheets/";
    static final String ALCANCE_ESCRITURA = "https://www.googleapis.com/auth/spreadsheets";
    static final Duration ESPERA = Duration.ofMinutes(2);
    /** Las unicas columnas que el ERP escribe en la hoja. */
    private static final Map<String, Integer> COLUMNAS = Map.of("L", PlanVolcado.INDICE_L, "M", PlanVolcado.INDICE_M,
            "R", PlanVolcado.INDICE_R);

    interface ProveedorToken {
        String token() throws IOException;
    }

    private final HttpClient http;
    private final ProveedorToken tokens;
    private final Duration espera;
    private final ObjectMapper json = new ObjectMapper();

    @Autowired
    public HojaEscritura(@Value("${nsys.drive.credenciales:}") String credenciales) {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build(),
                cuentaDeServicio(credenciales), ESPERA);
    }

    HojaEscritura(HttpClient http, ProveedorToken tokens, Duration espera) {
        this.http = http;
        this.tokens = tokens;
        this.espera = espera;
    }

    static ProveedorToken cuentaDeServicio(String ruta) {
        return new ProveedorToken() {
            private GoogleCredentials credenciales;

            @Override public synchronized String token() throws IOException {
                if (credenciales == null) {
                    if (ruta == null || ruta.isBlank()) throw new IOException("Falta el ajuste nsys.drive.credenciales");
                    try (InputStream in = Files.newInputStream(Path.of(ruta))) {
                        credenciales = GoogleCredentials.fromStream(in).createScoped(List.of(ALCANCE_ESCRITURA));
                    }
                }
                credenciales.refreshIfExpired();
                return credenciales.getAccessToken().getTokenValue();
            }
        };
    }

    /** Escribe las celdas en una sola peticion spreadsheets.batchUpdate (updateCells por celda: valor y, si lo lleva, fondo; la R
     *  va como fecha de verdad con su formato).
     *  Lanza IOException con el codigo HTTP (403 = sin permiso de editor). Los mensajes no llevan el id de la hoja. */
    public void escribir(String hoja, int idPestana, List<PlanVolcado.Celda> celdas) throws IOException, InterruptedException {
        if (celdas.isEmpty()) return;
        String cuerpo = json.writeValueAsString(cuerpo(idPestana, celdas));
        pedir(HttpRequest.newBuilder(URI.create(API + codificar(hoja) + ":batchUpdate"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(cuerpo, StandardCharsets.UTF_8)));
    }

    /** sheetId (numerico) de la pestaña, para los GridRange. */
    public int idPestana(String hoja, String pestana) throws IOException, InterruptedException {
        JsonNode meta = pedir(HttpRequest.newBuilder(URI.create(API + codificar(hoja) + "?fields="
                + URLEncoder.encode("sheets.properties(sheetId,title)", StandardCharsets.UTF_8))).GET());
        for (JsonNode s : meta.path("sheets")) {
            JsonNode prop = s.path("properties");
            if (pestana.equals(prop.path("title").asText()) && prop.path("sheetId").canConvertToInt()) return prop.path("sheetId").asInt();
        }
        throw new IOException("No existe la pestaña «" + pestana + "»");
    }

    private ObjectNode cuerpo(int idPestana, List<PlanVolcado.Celda> celdas) {
        ObjectNode raiz = json.createObjectNode();
        ArrayNode peticiones = raiz.putArray("requests");
        for (PlanVolcado.Celda c : celdas) {
            Integer col = c.columna() == null ? null : COLUMNAS.get(c.columna());
            if (col == null) throw new IllegalArgumentException("El ERP solo escribe en la L, la M y la R");
            if (c.fila() < 2) throw new IllegalArgumentException("El ERP no escribe en la cabecera");
            ObjectNode u = peticiones.addObject().putObject("updateCells");
            ObjectNode rango = u.putObject("range");
            rango.put("sheetId", idPestana);
            rango.put("startRowIndex", c.fila() - 1);
            rango.put("endRowIndex", c.fila());
            rango.put("startColumnIndex", col);
            rango.put("endColumnIndex", col + 1);
            ObjectNode v = u.putArray("rows").addObject().putArray("values").addObject();
            ObjectNode valor = v.putObject("userEnteredValue");
            String texto = c.valor() == null ? "" : c.valor();
            Double fecha = "R".equals(c.columna()) && !texto.isEmpty() ? serialSheets(texto) : null;
            if (texto.isEmpty()) {
                // vacio: userEnteredValue {} borra la celda
            } else if ("L".equals(c.columna()) && esImeiNumerico(texto)) {
                valor.put("numberValue", new BigInteger(texto)); // como lo teclea logistica; 15 cifras son exactas en un double
            } else if (fecha != null) {
                valor.put("numberValue", fecha); // fecha de verdad, como la R que pone el onEdit al dar el OK a mano
            } else {
                valor.put("stringValue", texto);
            }
            StringBuilder campos = new StringBuilder("userEnteredValue");
            if (fecha != null) {
                ObjectNode formato = v.putObject("userEnteredFormat").putObject("numberFormat");
                formato.put("type", "DATE_TIME");
                formato.put("pattern", FORMATO_R_HOJA);
                campos.append(",userEnteredFormat.numberFormat");
            }
            if (c.fondo() != null) {
                ObjectNode color = (v.has("userEnteredFormat") ? (ObjectNode) v.get("userEnteredFormat") : v.putObject("userEnteredFormat"))
                        .putObject("backgroundColor");
                int rgb = Integer.parseInt(c.fondo().substring(1), 16);
                color.put("red", ((rgb >> 16) & 0xFF) / 255.0);
                color.put("green", ((rgb >> 8) & 0xFF) / 255.0);
                color.put("blue", (rgb & 0xFF) / 255.0);
                campos.append(",userEnteredFormat.backgroundColor");
            }
            u.put("fields", campos.toString());
        }
        return raiz;
    }

    /** Formato de la R en la hoja: el mismo que tiene la R que pone el onEdit al dar el OK a mano. */
    static final String FORMATO_R_HOJA = "d/m/yyyy h:mm:ss";
    private static final DateTimeFormatter FORMATO_R_TEXTO = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    /** Dia 0 de las fechas de Sheets. */
    private static final LocalDateTime EPOCA_SHEETS = LocalDateTime.of(1899, 12, 30, 0, 0);

    /** «dd/MM/yyyy HH:mm:ss» (hora de Madrid, la del volcador) como numero de serie de Sheets (dias desde el 30/12/1899, la hora
     *  como fraccion del dia); null si no es una fecha con ese formato. */
    static Double serialSheets(String texto) {
        try {
            LocalDateTime t = LocalDateTime.parse(texto, FORMATO_R_TEXTO);
            return Duration.between(EPOCA_SHEETS, t).getSeconds() / 86400.0;
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** 15 cifras que no empiezan por 0 (como numero, un 0 delante se perderia). */
    static boolean esImeiNumerico(String s) {
        return s.length() == 15 && s.charAt(0) != '0' && s.chars().allMatch(ch -> ch >= '0' && ch <= '9');
    }

    private static String codificar(String hoja) {
        return URLEncoder.encode(hoja, StandardCharsets.UTF_8);
    }

    private JsonNode pedir(HttpRequest.Builder b) throws IOException, InterruptedException {
        HttpRequest peticion = b.timeout(espera).header("Authorization", "Bearer " + tokens.token()).build();
        CompletableFuture<HttpResponse<String>> futura = http.sendAsync(peticion, HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> respuesta;
        try {
            respuesta = futura.get(espera.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            futura.cancel(true);
            throw new IOException("Google Sheets no respondió a tiempo");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) throw new IOException("Fallo al escribir en Google Sheets (" + io.getClass().getSimpleName() + ")");
            throw new IOException("Fallo al escribir en Google Sheets");
        }
        if (respuesta.statusCode() != 200) throw new IOException("Google Sheets respondió " + respuesta.statusCode());
        String cuerpo = respuesta.body();
        return cuerpo == null || cuerpo.isBlank() ? json.createObjectNode() : json.readTree(cuerpo);
    }
}
