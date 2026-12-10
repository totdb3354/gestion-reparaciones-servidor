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
        assertEquals("C0045", i.caja()); assertEquals("web", i.aviso()); assertEquals("Cliente Prueba Uno", i.cliente());
        assertEquals("Web 88123", i.pedido()); assertEquals("i13128NegroA", i.sku()); assertEquals("iPhone 13 128 GB Negro", i.modelo());
        assertEquals("350000000012345", i.imei()); assertEquals("Se apaga solo.", i.motivoTexto());
        assertEquals("devolver", i.estado()); assertEquals(LocalDateTime.of(2026, 12, 9, 12, 40), i.estadoDesde());
        assertEquals("recogida_pedida", i.comoLlega()); assertEquals("R-55", i.recogidaNum()); assertEquals("S-1", i.seguimientoLlegada());
        assertEquals(LocalDateTime.of(2026, 11, 24, 9, 5), i.llegada()); assertEquals("Pablo", i.llegadaQuien());
        assertEquals("reemplazado", i.solucion()); assertNull(i.solucionMotivo());
        assertEquals("GLS", i.vueltaTransportista()); assertEquals("613", i.vueltaSeguimiento());
        assertNull(i.cierreMotivo()); assertEquals("NIF", i.docTipo()); assertEquals("B00000000", i.docNum());
        assertEquals("600000001", i.telefono()); assertEquals("a@ejemplo.test", i.email()); assertEquals("Calle Prueba 1", i.direccion());
        assertEquals("E9921", i.webEnvio()); assertEquals("w@ejemplo.test", i.webEmail()); assertEquals("600", i.webTelefono());
        assertEquals("lunes", i.webRecogida()); assertEquals("T1", i.webSeguimiento());
        assertEquals("reparando", i.excelEstado()); assertEquals("OK", i.excelCheckImei());
        assertFalse(i.atascada()); assertFalse(i.archivo());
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
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"estado\":\"abierta\",\"reparador\":\"Taller Uno\",\"tecnicos\":[\"Taller Uno\"]}"));
        Espejo.Incidencia i = e.incidencias().get(0);
        assertNull(i.reparadorIdTec()); assertEquals(1, i.reparadorIdExt());
        assertEquals(List.of(new Espejo.Tecnico(1, 1, null, 1, "Taller Uno")), e.tecnicos());
        assertTrue(e.noTraducido().isEmpty());
    }

    @Test void unaPersonaSinEmparejarSeApuntaYLasFirmasNo() throws Exception {
        Espejo.Completo e = traducir(copia()
                .inc(1, "R1", "{\"estado\":\"abierta\",\"llegada_quien\":\"Becario\",\"notas\":[{\"t\":\"2026-11-25T11:02\",\"quien\":\"Web\",\"texto\":\"a\"},"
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

    private int contador;
    private Espejo.Incidencia unica(String json) throws Exception {
        return traducir(new CopiaDePrueba(dir.resolve("u" + (++contador) + ".db")).inc(1, "R1", json)).incidencias().get(0);
    }

    @Test void noTraducidoSeOrdenaPorTipoYPorCuantasDescendente() throws Exception {
        Espejo.Completo e = traducir(copia()
                .inc(1, "R1", "{\"estado\":\"abierta\",\"motivo_cat\":[\"zeta\",\"alfa\"],\"imei\":\"12A\"}")
                .inc(2, "R2", "{\"estado\":\"abierta\",\"motivo_cat\":[\"alfa\"],\"imei\":\"12A\"}")
                .inc(3, "R3", "{\"estado\":\"abierta\",\"motivo_cat\":[\"alfa\"]}"));
        assertEquals(List.of(2, 3, 1), e.noTraducido().stream().map(Espejo.NoTraducido::cuantas).toList());
        assertEquals(List.of("imei", "motivo", "motivo"), e.noTraducido().stream().map(Espejo.NoTraducido::tipo).toList());
        assertEquals(List.of("alfa", "zeta"), e.noTraducido().stream().filter(n -> n.tipo().equals("motivo")).map(Espejo.NoTraducido::valor).toList());
    }

    @Test void llegaConComplementosYMayusculasYTexto() throws Exception {
        Espejo.Incidencia a = unica("{\"estado\":\"abierta\",\"llega_con\":[\"Complementos\"]}");
        assertTrue(a.llegaComplementos()); assertFalse(a.llegaCaja());
        Espejo.Incidencia b = unica("{\"estado\":\"abierta\",\"llega_con\":[\"CAJA\",\"complemento\"]}");
        assertTrue(b.llegaCaja()); assertTrue(b.llegaComplementos());
        Espejo.Incidencia c = unica("{\"estado\":\"abierta\",\"llega_con\":\"Caja original\"}");
        assertTrue(c.llegaCaja()); assertFalse(c.llegaComplementos());
    }

    @Test void aceptaFalsoYAusente() throws Exception {
        assertEquals(Boolean.FALSE, unica("{\"estado\":\"abierta\",\"acepta\":false}").acepta());
        Espejo.Completo e = traducir(new CopiaDePrueba(dir.resolve("a.db")).inc(1, "R1", "{\"estado\":\"abierta\"}"));
        assertNull(e.incidencias().get(0).acepta());
        assertTrue(e.noTraducido().isEmpty());
    }

    @Test void excelTecnicosEnTextoPlano() throws Exception {
        assertEquals("Técnico Ana", unica("{\"estado\":\"abierta\",\"excel\":{\"tecnicos\":\"Técnico Ana\"}}").excelTecnicos());
    }

    @Test void elPresupuestoEnTextoConComaSeLee() throws Exception {
        assertEquals(new BigDecimal("45.5"), unica("{\"estado\":\"abierta\",\"presupuesto\":\"45,5\"}").presupuesto());
    }

    @Test void unaFechaRotaEnNotaEHistorialQuedaNulaYSeApunta() throws Exception {
        Espejo.Completo e = traducir(copia()
                .inc(1, "R1", "{\"estado\":\"abierta\",\"notas\":[{\"t\":\"mañana\",\"quien\":\"Pablo\",\"texto\":\"x\"}]}")
                .hist(1, "otro día", "Pablo", "estado", "null", "\"x\""));
        assertNull(e.notas().get(0).fecha()); assertNull(e.historial().get(0).fecha());
        assertEquals(1, buscar(e, "fecha", "mañana").cuantas());
        assertEquals(1, buscar(e, "fecha", "otro día").cuantas());
    }

    @Test void unaNotaSinTextoOQueNoEsObjetoSeSaltaYSeApunta() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"estado\":\"abierta\",\"notas\":[{\"quien\":\"Pablo\"},"
                + "{\"quien\":\"Pablo\",\"texto\":\"   \"},{\"quien\":\"Pablo\",\"texto\":null},\"suelta\",7,"
                + "{\"quien\":\"Pablo\",\"texto\":\" vale \"}]}"));
        assertEquals(1, e.notas().size());
        assertEquals("vale", e.notas().get(0).texto());
        assertEquals(new Espejo.NoTraducido("dato", "nota sin texto", 5, "R1"), buscar(e, "dato", "nota sin texto"));
    }

    @Test void unHistorialSinCampoEntraComoSinCampoYElQuienSeRecorta() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"estado\":\"abierta\"}")
                .hist(1, "2026-11-25T11:04", "  Pablo ", null, "null", "\"x\"")
                .hist(1, "2026-11-25T11:05", "   ", "   ", "null", "\"y\""));
        assertEquals(2, e.historial().size());
        assertEquals("(sin campo)", e.historial().get(0).campo()); assertEquals("(sin campo)", e.historial().get(1).campo());
        assertEquals("Pablo", e.historial().get(0).quien()); assertEquals(10, e.historial().get(0).idUsu());
        assertNull(e.historial().get(1).quien()); assertNull(e.historial().get(1).idUsu());
    }

    @Test void sinEstadoEntraAbiertaYSeApuntaVacio() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{}").inc(2, "R2", "{\"estado\":\"  \"}"));
        assertEquals("abierta", e.incidencias().get(0).estado()); assertEquals("abierta", e.incidencias().get(1).estado());
        assertEquals(new Espejo.NoTraducido("estado", "(vacío)", 2, "R1"), buscar(e, "estado", "(vacío)"));
    }

    @Test void losValoresDeTipoRaroSeApuntanYLaColumnaQuedaNula() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"estado\":\"abierta\",\"presupuesto\":\"mucho\",\"acepta\":\"si\","
                + "\"web\":{\"caso_id\":\"abc\",\"cliente_id\":12.5}}"));
        Espejo.Incidencia i = e.incidencias().get(0);
        assertNull(i.presupuesto()); assertNull(i.acepta()); assertNull(i.webCasoId()); assertNull(i.webClienteId());
        assertEquals(new Espejo.NoTraducido("dato", "presupuesto: mucho", 1, "R1"), buscar(e, "dato", "presupuesto: mucho"));
        assertNotNull(buscar(e, "dato", "acepta: si"));
        assertNotNull(buscar(e, "dato", "web.caso_id: abc"));
        assertNotNull(buscar(e, "dato", "web.cliente_id: 12.5"));
    }

    @Test void losEnterosAceptanNumeroTextoYDecimalIntegral() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"estado\":\"abierta\",\"web\":{\"caso_id\":\"7781\",\"cliente_id\":7781.0}}"));
        assertEquals(7781, e.incidencias().get(0).webCasoId()); assertEquals(7781, e.incidencias().get(0).webClienteId());
        assertTrue(e.noTraducido().isEmpty());
    }

    @Test void losMotivosRepetidosEnLaMismaIncidenciaYTipoSeQuedanConElPrimero() throws Exception {
        Espejo.Completo e = traducir(copia().inc(1, "R1", "{\"estado\":\"abierta\",\"motivo_cat\":[\"bat\",\"bat\",\"lcd\",\"bat\"],\"diagnostico_cat\":[\"bat\",\"bat\"]}"));
        assertEquals(List.of(new Espejo.Motivo(1, "CLIENTE", "bat", 1), new Espejo.Motivo(1, "CLIENTE", "lcd", 2),
                new Espejo.Motivo(1, "ENCONTRADO", "bat", 1)), e.motivos());
    }

    @Test void loQueNoCabeEnLaColumnaSeRecortaYSeApunta() throws Exception {
        String largo = "x".repeat(500);
        String json = "{\"estado\":\"abierta\",\"cliente\":\"" + largo + "\",\"caja\":\"" + largo + "\",\"pedido\":\"" + largo
                + "\",\"vuelta\":{\"junto\":\"" + largo + "\"},\"web\":{\"recogida\":\"" + largo + "\"},"
                + "\"excel\":{\"tecnicos\":[\"" + "a".repeat(400) + "\",\"b\"]},\"fotos\":[\"" + largo + "\"],"
                + "\"tecnicos\":[\"" + largo + "\"],\"notas\":[{\"texto\":\"hola\",\"quien\":\"" + largo + "\"}]}";
        Espejo.Completo e = traducir(copia().inc(1, "R1", json).hist(1, "2026-12-01T10:00", largo, largo, "1", "2"));
        Espejo.Incidencia i = e.incidencias().get(0);
        assertEquals(200, i.cliente().length()); assertEquals(30, i.caja().length()); assertEquals(60, i.pedido().length());
        assertEquals(20, i.vueltaJunto().length()); assertEquals(200, i.webRecogida().length()); assertEquals(300, i.excelTecnicos().length());
        assertEquals(300, e.fotos().get(0).archivo().length());
        assertEquals(100, e.tecnicos().get(0).nombre().length());
        assertEquals(100, e.notas().get(0).quien().length());
        assertEquals(100, e.historial().get(0).quien().length()); assertEquals(60, e.historial().get(0).campo().length());
        assertEquals(new Espejo.NoTraducido("dato", "cliente: recortado", 1, "R1"), buscar(e, "dato", "cliente: recortado"));
        assertNotNull(buscar(e, "dato", "vuelta.junto: recortado"));
        assertNotNull(buscar(e, "dato", "historial.campo: recortado"));
    }

    @Test void unNumeroLargoSeRecortaYSiChocaConOtroLlevaSufijo() throws Exception {
        String a = "R".repeat(25), b = "R".repeat(30);
        Espejo.Completo e = traducir(copia().inc(1, a, "{\"estado\":\"abierta\"}").inc(2, b, "{\"estado\":\"abierta\"}")
                .inc(3, "R".repeat(20), "{\"estado\":\"abierta\"}"));
        List<String> nums = e.incidencias().stream().map(Espejo.Incidencia::numero).toList();
        assertEquals("R".repeat(20), nums.get(0));
        assertEquals("R".repeat(18) + "~2", nums.get(1));
        assertEquals("R".repeat(18) + "~3", nums.get(2));
        assertEquals(3, new java.util.HashSet<>(nums).size());
        assertEquals(2, buscar(e, "dato", "numero: recortado").cuantas());
        assertEquals(2, e.noTraducido().stream().filter(n -> n.valor().equals("numero: repetido al recortar")).mapToInt(Espejo.NoTraducido::cuantas).sum());
    }

    @Test void unMotivoAnadidoLargoSeRecorta() throws Exception {
        String clave = "m".repeat(60);
        Espejo.Completo e = traducir(copia().motivos(clave));
        assertEquals(List.of("m".repeat(40)), e.motivosAnadidos());
        assertNotNull(buscar(e, "dato", "motivo.clave: recortado"));
    }
}
