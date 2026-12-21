package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HojaEscrituraTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http = mock(HttpClient.class);
    private final HojaEscritura hoja = new HojaEscritura(http, () -> "tok-1", Duration.ofSeconds(5));

    @SuppressWarnings("unchecked")
    private static CompletableFuture<HttpResponse<String>> respuesta(int codigo, String cuerpo) {
        HttpResponse<String> r = mock(HttpResponse.class);
        when(r.statusCode()).thenReturn(codigo);
        when(r.body()).thenReturn(cuerpo);
        return CompletableFuture.completedFuture(r);
    }

    private HttpRequest peticion() {
        ArgumentCaptor<HttpRequest> c = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).sendAsync(c.capture(), any());
        return c.getValue();
    }

    /** El cuerpo de una peticion POST (lo lee del BodyPublisher). */
    private static String cuerpo(HttpRequest p) {
        HttpRequest.BodyPublisher pub = p.bodyPublisher().orElseThrow();
        List<ByteBuffer> trozos = new ArrayList<>();
        pub.subscribe(new Flow.Subscriber<>() {
            @Override public void onSubscribe(Flow.Subscription s) { s.request(Long.MAX_VALUE); }
            @Override public void onNext(ByteBuffer b) { trozos.add(b); }
            @Override public void onError(Throwable t) { throw new AssertionError(t); }
            @Override public void onComplete() {}
        });
        StringBuilder s = new StringBuilder();
        for (ByteBuffer b : trozos) s.append(StandardCharsets.UTF_8.decode(b));
        return s.toString();
    }

    @Test void escribeTodasLasCeldasEnUnaSolaPeticionConValorYFondo() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());

        hoja.escribir("hoja-secreta", 77, List.of(new PlanVolcado.Celda(13, "L", "359000000000009", null),
                new PlanVolcado.Celda(13, "M", "OK", "#B6D7A8"),
                new PlanVolcado.Celda(13, "R", "15/12/2026 10:30:00", null),
                new PlanVolcado.Celda(14, "M", "", "#FFFFFF"),
                new PlanVolcado.Celda(15, "L", "sin IMEI: va en caja aparte", null),
                new PlanVolcado.Celda(16, "L", "012345678901237", null)));

        HttpRequest p = peticion();
        assertEquals("POST", p.method());
        assertTrue(p.uri().toString().endsWith("/spreadsheets/hoja-secreta:batchUpdate"), p.uri().toString());
        assertEquals("Bearer tok-1", p.headers().firstValue("Authorization").orElseThrow());
        String texto = cuerpo(p);
        assertFalse(texto.contains("E+"), "sin notacion cientifica: " + texto);
        JsonNode r = JSON.readTree(texto).path("requests");
        assertEquals(6, r.size());

        // L con un IMEI de 15 cifras: numero exacto, solo el valor
        JsonNode l = r.get(0).path("updateCells");
        assertEquals("{\"sheetId\":77,\"startRowIndex\":12,\"endRowIndex\":13,\"startColumnIndex\":11,\"endColumnIndex\":12}",
                l.path("range").toString());
        assertEquals("userEnteredValue", l.path("fields").asText());
        JsonNode vl = l.path("rows").get(0).path("values").get(0);
        assertTrue(vl.path("userEnteredValue").path("numberValue").isIntegralNumber());
        assertEquals(359000000000009L, vl.path("userEnteredValue").path("numberValue").asLong());
        assertTrue(texto.contains("\"numberValue\":359000000000009"), texto);
        assertTrue(vl.path("userEnteredFormat").isMissingNode());

        // M con OK y fondo
        JsonNode m = r.get(1).path("updateCells");
        assertEquals(12, m.path("range").path("startColumnIndex").asInt());
        assertEquals(13, m.path("range").path("endColumnIndex").asInt());
        assertEquals("userEnteredValue,userEnteredFormat.backgroundColor", m.path("fields").asText());
        JsonNode vm = m.path("rows").get(0).path("values").get(0);
        assertEquals("OK", vm.path("userEnteredValue").path("stringValue").asText());
        JsonNode fondo = vm.path("userEnteredFormat").path("backgroundColor");
        assertEquals(182 / 255.0, fondo.path("red").asDouble(), 1e-9);
        assertEquals(215 / 255.0, fondo.path("green").asDouble(), 1e-9);
        assertEquals(168 / 255.0, fondo.path("blue").asDouble(), 1e-9);
        assertTrue(texto.contains("\"backgroundColor\":{\"red\":0.7137"), texto);

        // R como fecha de verdad (numero de serie de Sheets, como la escribe el onEdit al dar el OK a mano), con su formato
        JsonNode rr = r.get(2).path("updateCells");
        assertEquals(17, rr.path("range").path("startColumnIndex").asInt());
        JsonNode vr = rr.path("rows").get(0).path("values").get(0);
        assertTrue(vr.path("userEnteredValue").path("stringValue").isMissingNode(), texto);
        assertEquals(46371.4375, vr.path("userEnteredValue").path("numberValue").asDouble(), 1e-9);
        assertEquals("DATE_TIME", vr.path("userEnteredFormat").path("numberFormat").path("type").asText());
        assertEquals("d/m/yyyy h:mm:ss", vr.path("userEnteredFormat").path("numberFormat").path("pattern").asText());
        assertEquals("userEnteredValue,userEnteredFormat.numberFormat", rr.path("fields").asText());

        // M vacia en blanco
        JsonNode mv = r.get(3).path("updateCells");
        JsonNode vmv = mv.path("rows").get(0).path("values").get(0);
        assertEquals("{}", vmv.path("userEnteredValue").toString());
        assertEquals(1.0, vmv.path("userEnteredFormat").path("backgroundColor").path("red").asDouble());
        assertEquals("userEnteredValue,userEnteredFormat.backgroundColor", mv.path("fields").asText());

        // una nota en la L va como texto
        assertEquals("sin IMEI: va en caja aparte",
                r.get(4).path("updateCells").path("rows").get(0).path("values").get(0).path("userEnteredValue").path("stringValue").asText());
        // un IMEI que empieza por 0 va como texto: como numero perderia el cero
        assertEquals("012345678901237",
                r.get(5).path("updateCells").path("rows").get(0).path("values").get(0).path("userEnteredValue").path("stringValue").asText());
    }

    @Test void laRSaleConElMismoNumeroDeSerieQueUnaFechaPuestaAMano() {
        // R64215 de la copia, puesta por el onEdit: «16/12/2026 13:08:06» = 46372,547292 en Sheets
        assertEquals(46372.547292, HojaEscritura.serialSheets("16/12/2026 13:08:06"), 1e-6);
        assertEquals(1.0, HojaEscritura.serialSheets("31/12/1899 00:00:00"), 1e-9);
        assertNull(HojaEscritura.serialSheets("no es una fecha"));
    }

    @Test void unaNotaConComillasYBarraInvertidaSaleEscapadaEnElJson() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());
        String nota = "caja \"azul\" en C:\\estante\\2";

        hoja.escribir("hoja-secreta", 77, List.of(new PlanVolcado.Celda(13, "L", nota, null)));

        String texto = cuerpo(peticion());
        JsonNode v = JSON.readTree(texto).path("requests").get(0).path("updateCells").path("rows").get(0).path("values").get(0);
        assertEquals(nota, v.path("userEnteredValue").path("stringValue").asText());
        assertTrue(texto.contains("\\\"azul\\\"") && texto.contains("C:\\\\estante\\\\2"), texto);
    }

    @Test void sinPermisoDeEditorLanzaIOExceptionCon403SinElIdDeLaHoja() {
        doReturn(respuesta(403, "{\"error\":{\"message\":\"The caller does not have permission hoja-secreta\"}}"))
                .when(http).sendAsync(any(HttpRequest.class), any());

        IOException e = assertThrows(IOException.class,
                () -> hoja.escribir("hoja-secreta", 77, List.of(new PlanVolcado.Celda(13, "M", "OK", "#B6D7A8"))));
        assertTrue(e.getMessage().contains("403"), e.getMessage());
        assertFalse(e.getMessage().contains("hoja-secreta"), e.getMessage());
    }

    @Test void sinCeldasNoHacePeticion() throws Exception {
        hoja.escribir("hoja-secreta", 77, List.of());
        verifyNoInteractions(http);
    }

    @Test void unaColumnaQueNoEsLMoRNoSeEscribe() {
        assertThrows(IllegalArgumentException.class,
                () -> hoja.escribir("hoja-secreta", 77, List.of(new PlanVolcado.Celda(13, "E", "x", null))));
        assertThrows(IllegalArgumentException.class,
                () -> hoja.escribir("hoja-secreta", 77, List.of(new PlanVolcado.Celda(1, "L", "x", null))));
        verifyNoInteractions(http);
    }

    @Test void elIdDeLaPestanaSaleDeSuTitulo() throws Exception {
        doReturn(respuesta(200, "{\"sheets\":[{\"properties\":{\"sheetId\":0,\"title\":\"Otra\"}},"
                + "{\"properties\":{\"sheetId\":1234567,\"title\":\"Registro actividad\"}}]}"))
                .when(http).sendAsync(any(HttpRequest.class), any());

        assertEquals(1234567, hoja.idPestana("hoja-secreta", "Registro actividad"));
        HttpRequest p = peticion();
        assertEquals("GET", p.method());
        assertTrue(p.uri().getQuery().contains("fields=sheets.properties(sheetId,title)"), p.uri().getQuery());
    }

    @Test void unaPestanaSinSheetIdEsLaCero() throws Exception {
        doReturn(respuesta(200, "{\"sheets\":[{\"properties\":{\"title\":\"Registro actividad\"}},"
                + "{\"properties\":{\"sheetId\":55,\"title\":\"Otra\"}}]}"))
                .when(http).sendAsync(any(HttpRequest.class), any());
        assertEquals(0, hoja.idPestana("hoja-secreta", "Registro actividad"));
    }

    @Test void sinLaPestanaLanzaIOException() {
        doReturn(respuesta(200, "{\"sheets\":[{\"properties\":{\"sheetId\":0,\"title\":\"Otra\"}}]}"))
                .when(http).sendAsync(any(HttpRequest.class), any());
        IOException e = assertThrows(IOException.class, () -> hoja.idPestana("hoja-secreta", "Registro actividad"));
        assertFalse(e.getMessage().contains("hoja-secreta"));
    }
}
