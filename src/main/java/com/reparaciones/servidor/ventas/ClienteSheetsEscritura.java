package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.auth.oauth2.GoogleCredentials;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Parte comun de {@link HojaEscritura} y {@link HojaEstructura}: token de la cuenta de servicio (alcance de edicion), cliente HTTP
 *  y {@link #pedir}. Los mensajes de error no llevan el id de la hoja. */
class ClienteSheetsEscritura {

    static final String API = "https://sheets.googleapis.com/v4/spreadsheets/";
    static final String ALCANCE_ESCRITURA = "https://www.googleapis.com/auth/spreadsheets";
    static final Duration ESPERA = Duration.ofMinutes(2);

    interface ProveedorToken {
        String token() throws IOException;
    }

    private final HttpClient http;
    private final ProveedorToken tokens;
    private final Duration espera;
    private final ObjectMapper json = new ObjectMapper();

    ClienteSheetsEscritura(HttpClient http, ProveedorToken tokens, Duration espera) {
        this.http = http;
        this.tokens = tokens;
        this.espera = espera;
    }

    /** Cliente de produccion: cuenta de servicio de {@code nsys.drive.credenciales}. */
    static ClienteSheetsEscritura deProduccion(String credenciales) {
        return new ClienteSheetsEscritura(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NORMAL).build(),
                cuentaDeServicio(credenciales), ESPERA);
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

    static String codificar(String hoja) {
        return URLEncoder.encode(hoja, StandardCharsets.UTF_8);
    }

    JsonNode pedir(HttpRequest.Builder b) throws IOException, InterruptedException {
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
