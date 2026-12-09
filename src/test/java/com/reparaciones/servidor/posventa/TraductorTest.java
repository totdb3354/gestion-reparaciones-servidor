package com.reparaciones.servidor.posventa;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TraductorTest {

    @TempDir Path dir;
    private Emparejador emp;

    @BeforeEach void preparar() {
        emp = new Emparejador(Map.of(3, "Técnico Ana"), Map.of(1, "Taller Uno"), Map.of(10, List.of("Pablo")), Set.of("Web", "Excel", "Bot"));
    }

    private Espejo.Completo traducir(CopiaDePrueba copia) throws Exception {
        return new Traductor(emp, Set.of("bat", "lcd", "reinicia", "placa", "cam")).traducir(LectorCopia.leer(copia.escribir()));
    }

    private CopiaDePrueba copia() { return new CopiaDePrueba(dir.resolve("c.db")); }

    private static Espejo.NoTraducido buscar(Espejo.Completo e, String tipo, String valor) {
        return e.noTraducido().stream().filter(n -> n.tipo().equals(tipo) && n.valor().equals(valor)).findFirst().orElse(null);
    }

    @Test void unaIncidenciaCompletaPasaACadaColumna() throws Exception {
        String json = """
            {"numero":"R2051","caja":"C0045","creada":"2026-11-20T10:12","aviso":"web","cliente":"Cliente Prueba Uno","pedido":"Web 88123",
             "compra":"2026-06-02","sku":"i13128NegroA","modelo":"iPhone 13 128 GB Negro","imei":"350000000012345","imei_nuevo":"350000000098765",
             "motivo_cat":["bat","reinicia"],"motivo":"Se apaga solo.","estado":"devolver","estado_desde":"2026-12-09T12:40",
             "como_llega":"recogida_pedida","recogida_num":"R-55","seguimiento":"S-1","llegada":"2026-11-24T09:05","llegada_quien":"Pablo",
             "llega_con":["caja"],"reparador":"técnico ana","tecnicos":["Técnico Ana"],"solucion":"reemplazado","solucion_motivo":"",
             "presupuesto":45.5,"acepta":true,"diagnostico_cat":"placa","diagnostico":"humedad",
             "vuelta":{"transportista":"GLS","seguimiento":"613","fecha":"2026-12-10","junto":"R2050"},"cierre_motivo":"",
             "doc_tipo":"NIF","doc_num":"B00000000","telefono":"600000001","email":"a@ejemplo.test","direccion":"Calle Prueba 1",
             "fotos":["f1.jpg"],"fotos_pendientes":["https://web.test/f2.jpg"],
             "web":{"caso_id":7781,"envio":"E9921","cliente_id":55,"email":"w@ejemplo.test","telefono":"600","recogida":"lunes","seguimiento":"T1"},
             "excel":{"k":"reparando","tecnicos":["Técnico Ana","Otro"],"check_imei":"OK","fecha_recepcion":"31/10/2026"},
             "atascada":false,"archivo":false,"fecha_aprox":true,"version":7,"notas":[{"t":"2026-11-25T11:02","quien":"Pablo","texto":"Placa con humedad."}]}
            """;
        Espejo.Completo e = traducir(copia().inc(2051, "R2051", json));
        Espejo.Incidencia i = e.incidencias().get(0);
        assertEquals(2051, i.idInc());
        assertEquals(LocalDateTime.of(2026, 11, 20, 10, 12), i.creada());
        assertTrue(i.fechaAprox());
        assertEquals(LocalDate.of(2026, 6, 2), i.compra());
        assertEquals("350000000098765", i.imeiNuevo());
        assertEquals(10, i.llegadaIdUsu());
        assertTrue(i.llegaCaja()); assertFalse(i.llegaComplementos());
        assertEquals(3, i.reparadorIdTec()); assertNull(i.reparadorIdExt()); assertEquals("técnico ana", i.reparadorTexto());
        assertEquals(new BigDecimal("45.5"), i.presupuesto()); assertEquals(Boolean.TRUE, i.acepta());
        assertEquals("humedad", i.diagnosticoTexto());
        assertEquals(LocalDate.of(2026, 12, 10), i.vueltaFecha()); assertEquals("R2050", i.vueltaJunto());
        assertEquals(7781, i.webCasoId()); assertEquals(55, i.webClienteId());
        assertEquals("Técnico Ana, Otro", i.excelTecnicos()); assertEquals("31/10/2026", i.excelRecepcion());
        assertEquals(7, i.version());
        assertEquals(List.of(new Espejo.Motivo(2051, "CLIENTE", "bat", 1), new Espejo.Motivo(2051, "CLIENTE", "reinicia", 2),
                new Espejo.Motivo(2051, "ENCONTRADO", "placa", 1)), e.motivos());
        assertEquals(List.of(new Espejo.Tecnico(2051, 1, 3, null, "Técnico Ana")), e.tecnicos());
        assertEquals(List.of(new Espejo.Nota(2051, LocalDateTime.of(2026, 11, 25, 11, 2), "Pablo", 10, "Placa con humedad.")), e.notas());
        assertEquals(List.of(new Espejo.Foto(2051, "f1.jpg", false), new Espejo.Foto(2051, "https://web.test/f2.jpg", true)), e.fotos());
        assertTrue(e.noTraducido().isEmpty());
    }

    @Test void unMotivoEnTextoEsUnaListaDeUno() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"motivo_cat\":\"bat\"}"));
        assertEquals(List.of(new Espejo.Motivo(1, "CLIENTE", "bat", 1)), e.motivos());
    }

    @Test void unaClaveDesconocidaEntraYSeApunta() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"motivo_cat\":[\"raro\"]}"));
        assertEquals(List.of(new Espejo.Motivo(1, "CLIENTE", "raro", 1)), e.motivos());
        assertEquals(new Espejo.NoTraducido("motivo", "raro", 1, "R1"), buscar(e, "motivo", "raro"));
    }

    @Test void losMotivosAnadidosVanAlCatalogo() throws Exception {
        Espejo.Completo e = traducir(copia().motivos("nuevo").inc(1, "R1", "{\"motivo_cat\":[\"nuevo\"]}"));
        assertEquals(List.of("nuevo"), e.motivosAnadidos());
        assertNull(buscar(e, "motivo", "nuevo"));
    }

    @Test void unEstadoDesconocidoEntraYSeApunta() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"estado\":\"misterio\"}"));
        assertEquals("misterio", e.incidencias().get(0).estado());
        assertNotNull(buscar(e, "estado", "misterio"));
    }

    @Test void unImeiConLetrasSeApuntaConSuNumero() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"imei\":\"35000000001A345\",\"imei_nuevo\":\"350000000098765\"}"));
        assertEquals(new Espejo.NoTraducido("imei", "35000000001A345", 1, "R1"), buscar(e, "imei", "35000000001A345"));
        assertNull(buscar(e, "imei", "350000000098765"));
    }

    @Test void unTecnicoSinEmparejarSeCuentaPorIncidencias() throws Exception {
        Espejo.Completo e = traducir(copia()
                .inc(1, "R1", "{\"reparador\":\"Técnico Z\",\"tecnicos\":[\"Técnico Z\",\"Técnico Z\"]}")
                .inc(2, "R2", "{\"tecnicos\":[\"Técnico Z\"]}"));
        Espejo.NoTraducido t = buscar(e, "tecnico", "Técnico Z");
        assertEquals(2, t.cuantas());
        assertEquals("R1", t.ejemplo());
        assertEquals(null, e.incidencias().get(0).reparadorIdTec());
        assertEquals("Técnico Z", e.incidencias().get(0).reparadorTexto());
    }

    @Test void unTallerExternoSeEmpareja() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"reparador\":\"Taller Uno\",\"tecnicos\":[\"Taller Uno\"]}"));
        Espejo.Incidencia i = e.incidencias().get(0);
        assertNull(i.reparadorIdTec()); assertEquals(1, i.reparadorIdExt());
        assertEquals(List.of(new Espejo.Tecnico(1, 1, null, 1, "Taller Uno")), e.tecnicos());
        assertTrue(e.noTraducido().isEmpty());
    }

    @Test void unaPersonaSinEmparejarSeApuntaYLasFirmasNo() throws Exception {
        Espejo.Completo e = traducir(copia()
                .inc(1, "R1", "{\"llegada_quien\":\"Becario\",\"notas\":[{\"t\":\"2026-11-25T11:02\",\"quien\":\"Web\",\"texto\":\"a\"},"
                        + "{\"t\":\"2026-11-25T11:03\",\"quien\":\"Becario\",\"texto\":\"b\"}]}")
                .hist(1, "2026-11-25T11:04", "Bot", "estado", "\"abierta\"", "\"llegada\"")
                .hist(1, "2026-11-25T11:05", "Becario", "estado", "\"llegada\"", "\"reparacion\""));
        assertEquals(3, buscar(e, "persona", "Becario").cuantas());
        assertNull(buscar(e, "persona", "Web"));
        assertNull(buscar(e, "persona", "Bot"));
        assertEquals(1, e.noTraducido().size());
    }

    @Test void elHistorialGuardaTextosSinComillasYJsonCompacto() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{}")
                .hist(1, "2026-11-25T11:04", "Pablo", "estado", "\"abierta\"", "{\"a\": 1}")
                .hist(1, "2026-11-25T11:05:30", "Pablo", "caja", null, "null"));
        Espejo.Historial a = e.historial().get(0), b = e.historial().get(1);
        assertEquals("abierta", a.antes()); assertEquals("{\"a\":1}", a.despues());
        assertNull(b.antes()); assertNull(b.despues());
        assertEquals(10, a.idUsu());
        assertEquals(LocalDateTime.of(2026, 11, 25, 11, 5, 30), b.fecha());
    }

    @Test void historialDeListasLlevaIdIncNulo() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{}").hist(0, "2026-11-25T11:04", "Pablo", "motivos", "[]", "[\"x\"]"));
        assertNull(e.historial().get(0).idInc());
        assertEquals("[\"x\"]", e.historial().get(0).despues());
        assertNull(buscar(e, "historial", "0"));
    }

    @Test void historialHuerfanoSeDescartaYSeApunta() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{}").hist(99, "2026-11-25T11:04", "Pablo", "estado", "null", "\"x\""));
        assertTrue(e.historial().isEmpty());
        assertEquals(1, buscar(e, "historial", "99").cuantas());
    }

    @Test void unaFechaQueNoSeLeeQuedaNulaYSeApunta() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"creada\":\"ayer\",\"compra\":\"02/06/2026\",\"estado_desde\":\"2026-12-09T12:40:15\"}"));
        Espejo.Incidencia i = e.incidencias().get(0);
        assertNull(i.creada()); assertNull(i.compra());
        assertEquals(LocalDateTime.of(2026, 12, 9, 12, 40, 15), i.estadoDesde());
        assertEquals(new Espejo.NoTraducido("fecha", "ayer", 1, "R1"), buscar(e, "fecha", "ayer"));
        assertNotNull(buscar(e, "fecha", "02/06/2026"));
    }

    @Test void unJsonRotoEntraComoAbiertaYSeApunta() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{no es json"));
        Espejo.Incidencia i = e.incidencias().get(0);
        assertEquals("R1", i.numero()); assertEquals("abierta", i.estado());
        assertNull(i.cliente());
        assertEquals(new Espejo.NoTraducido("datos", "R1", 1, "R1"), buscar(e, "datos", "R1"));
    }

    @Test void porEstadoCuentaSinArchivoYAparteAtascadasYArchivo() throws Exception {
        Espejo.Completo e = traducir(copia()
                .inc(1, "R1", "{\"estado\":\"abierta\"}")
                .inc(2, "R2", "{\"estado\":\"abierta\",\"atascada\":true}")
                .inc(3, "R3", "{\"estado\":\"cerrada\",\"archivo\":true}")
                .inc(4, "R4", "{\"estado\":\"devolver\"}"));
        assertEquals(2, e.porEstado().get("abierta"));
        assertEquals(1, e.porEstado().get("devolver"));
        assertNull(e.porEstado().get("cerrada"));
        assertEquals(1, e.porEstado().get("atascadas"));
        assertEquals(1, e.porEstado().get("archivo"));
    }

    @Test void elModoPruebaPasaAlResultado() throws Exception {
        assertTrue(traducir(copia().modoPrueba(true).inc(1, "R1", "{}")).modoPrueba());
        Espejo.Completo e = traducir(new CopiaDePrueba(dir.resolve("d.db")).inc(1, "R1", "{}"));
        assertFalse(e.modoPrueba());
    }
}
