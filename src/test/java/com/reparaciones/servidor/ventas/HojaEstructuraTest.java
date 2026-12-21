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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class HojaEstructuraTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpClient http = mock(HttpClient.class);
    private final HojaEstructura hoja = new HojaEstructura(http, () -> "tok-1", Duration.ofSeconds(5));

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

    private static OpHoja.FilaNueva fila(int id) {
        return new OpHoja.FilaNueva(id, "6606", null, "", LocalDate.of(2026, 12, 21), "Cliente Uno SL", "SKU-" + id, 1);
    }

    private JsonNode requestsEnviadas() throws Exception {
        return JSON.readTree(cuerpo(peticion())).path("requests");
    }

    private static String meta(int sheetId, int fila, String valor) {
        return "{\"developerMetadata\":{\"metadataKey\":\"erp-vfila\",\"metadataValue\":\"" + valor + "\","
                + "\"location\":{\"dimensionRange\":{\"sheetId\":" + sheetId + ",\"dimension\":\"ROWS\",\"startIndex\":" + fila
                + ",\"endIndex\":" + (fila + 1) + "}}}}";
    }

    @Test void lasMarcasSalenDeUnaSolaBusquedaYSoloDeEstaPestana() throws Exception {
        doReturn(respuesta(200, "{\"matchedDeveloperMetadata\":[" + meta(77, 9, "12") + "," + meta(77, 3, "15") + ","
                + meta(99, 4, "20") + "]}")).when(http).sendAsync(any(HttpRequest.class), any());

        Marcas m = hoja.marcas("hoja-secreta", 77);

        assertEquals(Map.of(12, 10, 15, 4), m.filas());
        assertTrue(m.ambiguas().isEmpty());
        HttpRequest p = peticion();
        assertEquals("POST", p.method());
        assertTrue(p.uri().toString().endsWith("/spreadsheets/hoja-secreta/developerMetadata:search"), p.uri().toString());
        assertEquals("{\"dataFilters\":[{\"developerMetadataLookup\":{\"metadataKey\":\"erp-vfila\"}}]}", cuerpo(p));
    }

    private static String metaSinPestana(int fila, String valor) {
        return "{\"developerMetadata\":{\"metadataKey\":\"erp-vfila\",\"metadataValue\":\"" + valor + "\","
                + "\"location\":{\"dimensionRange\":{\"dimension\":\"ROWS\",\"startIndex\":" + fila + ",\"endIndex\":" + (fila + 1) + "}}}}";
    }

    @Test void unaMarcaSinSheetIdEsDeLaPestanaCeroYSinStartIndexEsLaFilaUno() throws Exception {
        String sinInicio = "{\"developerMetadata\":{\"metadataKey\":\"erp-vfila\",\"metadataValue\":\"8\","
                + "\"location\":{\"dimensionRange\":{\"dimension\":\"ROWS\",\"endIndex\":1}}}}";
        doReturn(respuesta(200, "{\"matchedDeveloperMetadata\":[" + metaSinPestana(9, "12") + "," + sinInicio + "]}"))
                .when(http).sendAsync(any(HttpRequest.class), any());
        assertEquals(Map.of(12, 10, 8, 1), hoja.marcas("hoja-secreta", 0).filas());
    }

    @Test void unaMarcaSinSheetIdSeIgnoraEnOtraPestana() throws Exception {
        doReturn(respuesta(200, "{\"matchedDeveloperMetadata\":[" + metaSinPestana(9, "12") + "]}"))
                .when(http).sendAsync(any(HttpRequest.class), any());
        assertTrue(hoja.marcas("hoja-secreta", 77).filas().isEmpty());
    }

    /** Una marca duplicada (fila copiada a mano) es ambigua: no sale en las filas, pero sí con todas sus filas en las ambiguas
     *  (nunca se confunde con «no está»). */
    @Test void unaMarcaDuplicadaEsAmbiguaYSeDevuelveConSusFilas() throws Exception {
        doReturn(respuesta(200, "{\"matchedDeveloperMetadata\":[" + meta(77, 9, "12") + "," + meta(77, 3, "15") + ","
                + meta(77, 20, "12") + "," + meta(99, 4, "15") + "]}")).when(http).sendAsync(any(HttpRequest.class), any());
        Marcas m = hoja.marcas("hoja-secreta", 77);
        assertEquals(Map.of(15, 4), m.filas());
        assertEquals(Map.of(12, List.of(10, 21)), m.ambiguas());
        assertTrue(m.presente(12));
        assertTrue(m.presente(15));
        assertFalse(m.presente(99));
    }

    @Test void unOrderIdConCeroDelanteSaleComoTexto() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());
        hoja.aplicar("hoja-secreta", 77, List.of(new OpHoja.Renumerar(120, "0123"), new OpHoja.Renumerar(121, "0"),
                new OpHoja.Renumerar(122, "6607")));
        JsonNode r = requestsEnviadas();
        // de mayor a menor: 122, 121, 120
        assertEquals(6607, r.get(0).path("updateCells").path("rows").get(0).path("values").get(0).path("userEnteredValue").path("numberValue").asInt());
        assertEquals(0, r.get(1).path("updateCells").path("rows").get(0).path("values").get(0).path("userEnteredValue").path("numberValue").asInt());
        assertEquals("0123", r.get(2).path("updateCells").path("rows").get(0).path("values").get(0).path("userEnteredValue").path("stringValue").asText());
    }

    @Test void unValorDeMarcaQueNoEsNumeroSeIgnora() throws Exception {
        doReturn(respuesta(200, "{\"matchedDeveloperMetadata\":[" + meta(77, 9, "abc") + "," + meta(77, 3, "15") + "]}"))
                .when(http).sendAsync(any(HttpRequest.class), any());
        assertEquals(Map.of(15, 4), hoja.marcas("hoja-secreta", 77).filas());
    }

    @Test void sinMarcasDevuelveMapaVacio() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());
        assertTrue(hoja.marcas("hoja-secreta", 77).filas().isEmpty());
        assertTrue(hoja.marcas("hoja-secreta", 77).ambiguas().isEmpty());
    }

    @Test void insertarVaConInsertDimensionCeldasYMarcaEnUnaPeticion() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());

        hoja.aplicar("hoja-secreta", 77, List.of(new OpHoja.Insertar(120, List.of(fila(5), fila(6)))));

        HttpRequest p = peticion();
        assertTrue(p.uri().toString().endsWith("/spreadsheets/hoja-secreta:batchUpdate"), p.uri().toString());
        JsonNode r = JSON.readTree(cuerpo(p)).path("requests");
        assertEquals("{\"sheetId\":77,\"dimension\":\"ROWS\",\"startIndex\":119,\"endIndex\":121}",
                r.get(0).path("insertDimension").path("range").toString());
        assertTrue(r.get(0).path("insertDimension").path("inheritFromBefore").asBoolean());

        // celdas de la fila 120: A, D, F, G, H (B y C vacias no se escriben)
        List<JsonNode> celdas120 = new ArrayList<>();
        List<JsonNode> marcas = new ArrayList<>();
        for (JsonNode q : r) {
            if (q.has("updateCells") && q.path("updateCells").path("range").path("startRowIndex").asInt() == 119) celdas120.add(q.get("updateCells"));
            if (q.has("createDeveloperMetadata")) marcas.add(q.get("createDeveloperMetadata"));
        }
        assertEquals(5, celdas120.size());
        JsonNode a = celdaDeColumna(celdas120, 0);
        assertEquals(6606, a.path("rows").get(0).path("values").get(0).path("userEnteredValue").path("numberValue").asInt());
        assertEquals("userEnteredValue", a.path("fields").asText());
        JsonNode d = celdaDeColumna(celdas120, 3);
        JsonNode vd = d.path("rows").get(0).path("values").get(0);
        assertEquals(46377, vd.path("userEnteredValue").path("numberValue").asInt());   // 21/12/2026
        assertEquals("{\"type\":\"DATE\",\"pattern\":\"d/m/yyyy\"}", vd.path("userEnteredFormat").path("numberFormat").toString());
        assertEquals("userEnteredValue,userEnteredFormat.numberFormat", d.path("fields").asText());
        assertEquals("Cliente Uno SL", celdaDeColumna(celdas120, 5).path("rows").get(0).path("values").get(0)
                .path("userEnteredValue").path("stringValue").asText());
        assertEquals("SKU-5", celdaDeColumna(celdas120, 6).path("rows").get(0).path("values").get(0)
                .path("userEnteredValue").path("stringValue").asText());
        assertEquals(1, celdaDeColumna(celdas120, 7).path("rows").get(0).path("values").get(0)
                .path("userEnteredValue").path("numberValue").asInt());
        assertNull(celdaDeColumna(celdas120, 1));
        assertNull(celdaDeColumna(celdas120, 2));

        List<JsonNode> celdas121 = new ArrayList<>();
        for (JsonNode q : r) {
            if (q.has("updateCells") && q.path("updateCells").path("range").path("startRowIndex").asInt() == 120) celdas121.add(q.get("updateCells"));
        }
        assertEquals(5, celdas121.size());
        assertEquals(6606, celdaDeColumna(celdas121, 0).path("rows").get(0).path("values").get(0).path("userEnteredValue").path("numberValue").asInt());
        assertEquals("SKU-6", celdaDeColumna(celdas121, 6).path("rows").get(0).path("values").get(0)
                .path("userEnteredValue").path("stringValue").asText());
        assertEquals(1, celdaDeColumna(celdas121, 7).path("rows").get(0).path("values").get(0)
                .path("userEnteredValue").path("numberValue").asInt());

        assertEquals(2, marcas.size());
        JsonNode m0 = marcas.get(0).path("developerMetadata");
        assertEquals("erp-vfila", m0.path("metadataKey").asText());
        assertEquals("5", m0.path("metadataValue").asText());
        assertEquals("PROJECT", m0.path("visibility").asText());
        assertEquals("{\"sheetId\":77,\"dimension\":\"ROWS\",\"startIndex\":119,\"endIndex\":120}",
                m0.path("location").path("dimensionRange").toString());
        JsonNode m1 = marcas.get(1).path("developerMetadata");
        assertEquals("6", m1.path("metadataValue").asText());
        assertEquals("{\"sheetId\":77,\"dimension\":\"ROWS\",\"startIndex\":120,\"endIndex\":121}",
                m1.path("location").path("dimensionRange").toString());
    }

    private static JsonNode celdaDeColumna(List<JsonNode> celdas, int col) {
        for (JsonNode c : celdas) if (c.path("range").path("startColumnIndex").asInt() == col) return c;
        return null;
    }

    @Test void lasOperacionesVanDeMayorAMenorFila() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());

        hoja.aplicar("hoja-secreta", 77, List.of(new OpHoja.Borrar(50), new OpHoja.Insertar(200, List.of(fila(5))),
                new OpHoja.Cambiar(120, "SKU-X", 2)));

        JsonNode r = requestsEnviadas();
        assertEquals(199, r.get(0).path("insertDimension").path("range").path("startIndex").asInt());
        int cambiar = -1, borrar = -1;
        for (int i = 0; i < r.size(); i++) {
            if (r.get(i).has("updateCells") && r.get(i).path("updateCells").path("range").path("startRowIndex").asInt() == 119) cambiar = i;
            if (r.get(i).has("deleteDimension")) borrar = i;
        }
        // el insertar de la 200: insertDimension, sus celdas (A, D, F, G, H = 5 updateCells) y su marca, justo despues y antes del Cambiar
        assertTrue(r.get(0).has("insertDimension"));
        for (int i = 1; i <= 5; i++) {
            assertTrue(r.get(i).has("updateCells"), "celda del insertar en " + i);
            assertEquals(199, r.get(i).path("updateCells").path("range").path("startRowIndex").asInt());
        }
        assertTrue(r.get(6).has("createDeveloperMetadata"));
        assertEquals(199, r.get(6).path("createDeveloperMetadata").path("developerMetadata").path("location")
                .path("dimensionRange").path("startIndex").asInt());
        assertTrue(cambiar > 6, "el cambio de la 120 va despues del insertar de la 200 completo");
        assertTrue(borrar > cambiar, "el borrado de la 50 va el ultimo");
        assertEquals(r.size() - 1, borrar);
    }

    @Test void borrarEsDeleteDimensionDeUnaFila() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());
        hoja.aplicar("hoja-secreta", 77, List.of(new OpHoja.Borrar(50)));
        JsonNode r = requestsEnviadas();
        assertEquals(1, r.size());
        assertEquals("{\"sheetId\":77,\"dimension\":\"ROWS\",\"startIndex\":49,\"endIndex\":50}",
                r.get(0).path("deleteDimension").path("range").toString());
    }

    @Test void cambiarEscribeSoloGyH() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());
        hoja.aplicar("hoja-secreta", 77, List.of(new OpHoja.Cambiar(120, "SKU-X", 3)));
        JsonNode r = requestsEnviadas();
        assertEquals(1, r.size());
        JsonNode u = r.get(0).path("updateCells");
        assertEquals("{\"sheetId\":77,\"startRowIndex\":119,\"endRowIndex\":120,\"startColumnIndex\":6,\"endColumnIndex\":8}",
                u.path("range").toString());
        assertEquals("userEnteredValue", u.path("fields").asText());
        JsonNode v = u.path("rows").get(0).path("values");
        assertEquals("SKU-X", v.get(0).path("userEnteredValue").path("stringValue").asText());
        assertEquals(3, v.get(1).path("userEnteredValue").path("numberValue").asInt());
    }

    @Test void renumerarEscribeLaA() throws Exception {
        doReturn(respuesta(200, "{}")).when(http).sendAsync(any(HttpRequest.class), any());
        hoja.aplicar("hoja-secreta", 77, List.of(new OpHoja.Renumerar(120, "6607"), new OpHoja.Renumerar(121, "WEB-9")));
        JsonNode r = requestsEnviadas();
        assertEquals(2, r.size());
        // de mayor a menor: primero la 121 (texto), despues la 120 (numero)
        JsonNode u0 = r.get(0).path("updateCells");
        assertEquals("{\"sheetId\":77,\"startRowIndex\":120,\"endRowIndex\":121,\"startColumnIndex\":0,\"endColumnIndex\":1}",
                u0.path("range").toString());
        assertEquals("WEB-9", u0.path("rows").get(0).path("values").get(0).path("userEnteredValue").path("stringValue").asText());
        JsonNode u1 = r.get(1).path("updateCells");
        assertEquals(6607, u1.path("rows").get(0).path("values").get(0).path("userEnteredValue").path("numberValue").asInt());
        assertEquals("userEnteredValue", u1.path("fields").asText());
    }

    @Test void sinPermisoLanzaIOExceptionCon403SinElIdDeLaHoja() {
        doReturn(respuesta(403, "{\"error\":\"hoja-secreta\"}")).when(http).sendAsync(any(HttpRequest.class), any());
        IOException e = assertThrows(IOException.class, () -> hoja.aplicar("hoja-secreta", 77, List.of(new OpHoja.Borrar(50))));
        assertTrue(e.getMessage().contains("403"), e.getMessage());
        assertFalse(e.getMessage().contains("hoja-secreta"), e.getMessage());
        IOException e2 = assertThrows(IOException.class, () -> hoja.marcas("hoja-secreta", 77));
        assertTrue(e2.getMessage().contains("403"), e2.getMessage());
        assertFalse(e2.getMessage().contains("hoja-secreta"), e2.getMessage());
    }

    @Test void sinOperacionesNoHacePeticion() throws Exception {
        hoja.aplicar("hoja-secreta", 77, List.of());
        verifyNoInteractions(http);
    }
}
