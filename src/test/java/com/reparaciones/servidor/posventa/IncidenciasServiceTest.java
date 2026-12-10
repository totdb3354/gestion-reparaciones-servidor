package com.reparaciones.servidor.posventa;

import com.reparaciones.servidor.posventa.IncidenciasDAO.*;
import com.reparaciones.servidor.posventa.VistasIncidencias.*;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.reparaciones.servidor.posventa.ReglasIncidencia.ZONA;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class IncidenciasServiceTest {

    // 10/12/2026 09:30 en Madrid
    private static final Clock RELOJ = Clock.fixed(Instant.parse("2026-12-10T08:30:00Z"), ZONA);
    private final IncidenciasDAO dao = mock(IncidenciasDAO.class);
    private final IncidenciasService s = new IncidenciasService(dao, true, RELOJ);

    private static FilaResumen fila(int id, String estado, LocalDateTime creada, LocalDateTime desde) {
        return new FilaResumen(id, "INC-" + id, null, creada, "web", "Cliente Prueba Uno", null, LocalDate.of(2026, 1, 10), null,
                "iPhone Prueba", "3500000000" + String.format("%05d", id), null, "Pantalla", estado, desde, "recogida_pendiente".equals(estado) ? "recogida_pendiente" : null,
                false, "llegada".equals(estado) ? desde : null, "cerrada".equals(estado) ? "reparado" : null);
    }

    private static Mini mini(int id, boolean archivo) {
        return new Mini(id, "INC-" + id, "iPhone Prueba", "cerrada", LocalDateTime.of(2026, 1, 1, 10, 0), null, null, archivo);
    }

    private static FilaFicha ficha(FilaResumen r) {
        return new FilaFicha(r, false, null, null, null, null, false, false, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    @Test void laListaCalculaAvisoQuienTocaGarantiaYDias() {
        LocalDateTime hace3 = LocalDateTime.of(2026, 12, 7, 9, 0);
        when(dao.resumenes()).thenReturn(List.of(
                fila(1, "llegada", LocalDateTime.of(2026, 11, 1, 9, 0), hace3),
                fila(2, "cerrada", LocalDateTime.of(2026, 11, 1, 9, 0), LocalDateTime.of(2026, 11, 11, 9, 0))));
        when(dao.motivosCliente()).thenReturn(Map.of(1, List.of("lcd")));
        when(dao.pedidosPorCliente()).thenReturn(Map.of(Nombres.normalizar("Cliente Prueba Uno"), 5));
        when(dao.catalogoMotivos()).thenReturn(Map.of("lcd", "Pantalla"));
        when(dao.importaciones(10)).thenReturn(List.of());
        when(dao.ultimaOk()).thenReturn(Optional.empty());

        Lista l = s.lista();
        Resumen a = l.incidencias().get(0), b = l.incidencias().get(1);
        assertEquals("Lleva 3 días sin revisar", a.avisoTarde());
        assertEquals("TOCA", a.quienToca());
        assertTrue(a.llegada());
        assertEquals(List.of("lcd"), a.motivos());
        assertEquals(5, a.pedidosCliente());
        assertEquals(Boolean.FALSE, a.fueraDeGarantia());
        assertEquals(39, a.dias());
        assertNull(b.avisoTarde());
        assertNull(b.quienToca());
        assertEquals(10, b.dias());
        assertEquals(List.of(), b.motivos());
        assertEquals(Map.of("lcd", "Pantalla"), l.motivos());
    }

    private void importaciones(String resultado, LocalDate copia) {
        when(dao.importaciones(10)).thenReturn(List.of(new Importacion(1, "f.xlsx", copia, null, LocalDateTime.of(2026, 12, 10, 3, 0), resultado, 10, null)));
    }

    private static IncidenciasService en(IncidenciasDAO dao, boolean activo, String instante) {
        return new IncidenciasService(dao, activo, Clock.fixed(Instant.parse(instante), ZONA));
    }

    @Test void faltaLaCopiaDeHoyDesdeLasNueve() {
        when(dao.importaciones(10)).thenReturn(List.of(new Importacion(1, "f.xlsx", LocalDate.of(2026, 12, 9), null, null, "OK", 10, null)));
        when(dao.ultimaOk()).thenReturn(Optional.of(new UltimaOk(7, LocalDate.of(2026, 12, 9), null, true, null, null)));
        assertFalse(en(dao, true, "2026-12-10T07:59:00Z").estadoEspejo().faltaCopiaDeHoy());   // 8:59
        assertTrue(en(dao, true, "2026-12-10T08:00:00Z").estadoEspejo().faltaCopiaDeHoy());    // 9:00
        EstadoEspejo e = s.estadoEspejo();
        assertEquals(LocalDateTime.of(2026, 12, 8, 23, 0), e.fechaDatos()); // 00:00 de Madrid en UTC
        assertTrue(e.modoPrueba());
        importaciones("RECHAZADO", LocalDate.of(2026, 12, 10));
        EstadoEspejo r = s.estadoEspejo();
        assertFalse(r.faltaCopiaDeHoy());
        assertEquals("RECHAZADO", r.ultimoResultado());
        assertEquals("f.xlsx", r.ultimoFichero());
    }

    @Test void unErrorDeHoyNoOcultaQueFaltaLaCopia() {
        when(dao.ultimaOk()).thenReturn(Optional.empty());
        when(dao.importaciones(10)).thenReturn(List.of(new Importacion(1, "f.xlsx", LocalDate.of(2026, 12, 10), null,
                LocalDateTime.of(2026, 12, 10, 9, 30), "ERROR", null, "fallo")));
        assertTrue(s.estadoEspejo().faltaCopiaDeHoy());
        importaciones("RECHAZADO", LocalDate.of(2026, 12, 10));
        assertFalse(s.estadoEspejo().faltaCopiaDeHoy());
        importaciones("OK", LocalDate.of(2026, 12, 10));
        assertFalse(s.estadoEspejo().faltaCopiaDeHoy());
    }

    @Test void sinActivoNoAvisaDeLaCopia() {
        when(dao.importaciones(10)).thenReturn(List.of());
        when(dao.ultimaOk()).thenReturn(Optional.empty());
        EstadoEspejo e = en(dao, false, "2026-12-10T08:30:00Z").estadoEspejo();
        assertFalse(e.faltaCopiaDeHoy());
        assertNull(e.fechaDatos());
        assertFalse(e.activo());
    }

    private void fichaBase(FilaResumen r) {
        when(dao.fila(r.id())).thenReturn(Optional.of(ficha(r)));
        when(dao.motivos(r.id())).thenReturn(Map.of("CLIENTE", List.of("lcd"), "ENCONTRADO", List.of("bat")));
        when(dao.pedidosPorCliente()).thenReturn(Map.of());
        when(dao.tecnicos(r.id())).thenReturn(List.of());
        when(dao.notas(r.id())).thenReturn(List.of());
        when(dao.historial(r.id())).thenReturn(List.of());
        when(dao.minisPorCaja(any())).thenReturn(List.of());
        when(dao.minisAbiertasDeCliente(any())).thenReturn(List.of());
        when(dao.minisPorImei(any())).thenReturn(List.of());
        when(dao.miniConImeiNuevo(any())).thenReturn(Optional.empty());
        when(dao.nsys(any())).thenReturn(List.of());
        when(dao.ventas(any())).thenReturn(List.of());
        when(dao.taller(any())).thenReturn(List.of());
    }

    @Test void laFichaTraeOrigenHastaSeisSaltosSinBucles() {
        FilaResumen r = fila(100, "abierta", LocalDateTime.of(2026, 12, 1, 9, 0), LocalDateTime.of(2026, 12, 9, 9, 0));
        fichaBase(r);
        // cadena infinita: cada IMEI viene de otra incidencia, siempre distinta
        when(dao.miniConImeiNuevo(anyString())).thenAnswer(i -> {
            String imei = i.getArgument(0);
            int n = Integer.parseInt(imei.substring(imei.length() - 5)) - 1;
            return Optional.of(new Origen(mini(n, false), "3500000000" + String.format("%05d", n)));
        });
        Ficha f = s.ficha(100).orElseThrow();
        assertEquals(6, f.origen().size());
        assertEquals(99, f.origen().get(0).id());
        assertEquals(List.of("bat"), f.encontrado());
        assertEquals(List.of("lcd"), f.resumen().motivos());

        // un bucle (la 100 viene de la 99 y la 99 de la 100) se corta
        doAnswer(i ->
                Optional.of(new Origen(mini(i.getArgument(0).equals(r.imei()) ? 99 : 100, false), i.getArgument(0).equals(r.imei()) ? "3500000000" + "00099" : r.imei())))
                .when(dao).miniConImeiNuevo(anyString());
        assertEquals(1, s.ficha(100).orElseThrow().origen().size());
    }

    @Test void yaVinoIncluyeElArchivoYMismaCajaNo() {
        FilaResumen base = fila(10, "abierta", LocalDateTime.of(2026, 12, 1, 9, 0), LocalDateTime.of(2026, 12, 9, 9, 0));
        FilaResumen r = new FilaResumen(10, base.numero(), "CAJA-1", base.creada(), base.aviso(), base.cliente(), null, base.compra(), null,
                base.modelo(), base.imei(), null, null, "abierta", base.estadoDesde(), null, false, null, null);
        fichaBase(r);
        when(dao.minisPorCaja("CAJA-1")).thenReturn(List.of(mini(10, false), mini(11, false), mini(12, true)));
        when(dao.minisPorImei(r.imei())).thenReturn(List.of(mini(10, false), mini(13, true)));
        when(dao.minisAbiertasDeCliente(r.cliente())).thenReturn(List.of(mini(10, false), mini(14, false)));
        Ficha f = s.ficha(10).orElseThrow();
        assertEquals(List.of(11), f.mismaCaja().stream().map(Mini::id).toList());
        assertEquals(List.of(13), f.yaVino().stream().map(Mini::id).toList());
        assertTrue(f.yaVino().get(0).archivo());
        assertEquals(List.of(14), f.otrasAbiertas().stream().map(Mini::id).toList());
        assertTrue(s.ficha(999).isEmpty());
    }

    @Test void elReparadorDiceSiEsDelErpExternoOTexto() {
        FilaResumen r = fila(20, "reparacion", LocalDateTime.of(2026, 12, 1, 9, 0), LocalDateTime.of(2026, 12, 9, 9, 0));
        fichaBase(r);
        when(dao.tecnicos(20)).thenReturn(List.of(new FilaTecnico(3, null, "Tecnico Prueba"), new FilaTecnico(null, 4, "Taller Prueba"),
                new FilaTecnico(null, null, "Otro texto")));
        List<ReparadorVista> t = s.ficha(20).orElseThrow().tecnicos();
        assertEquals(List.of("ERP", "EXTERNO", "TEXTO"), t.stream().map(ReparadorVista::tipo).toList());
        assertEquals(3, t.get(0).idTec());
        assertEquals(4, t.get(1).idExt());
        assertNull(s.ficha(20).orElseThrow().reparador());
    }

    @Test void elContadorSeGuardaUnMinuto() {
        when(dao.resumenes()).thenReturn(List.of(fila(1, "llegada", LocalDateTime.of(2026, 11, 1, 9, 0), LocalDateTime.of(2026, 12, 7, 9, 0)),
                fila(2, "cerrada", LocalDateTime.of(2026, 11, 1, 9, 0), LocalDateTime.of(2026, 11, 11, 9, 0))));
        MutableClock reloj = new MutableClock(Instant.parse("2026-12-10T08:30:00Z"));
        IncidenciasService sv = new IncidenciasService(dao, true, reloj);
        assertEquals(1, sv.contador().avisos());
        reloj.instante = reloj.instante.plusSeconds(30);
        assertEquals(1, sv.contador().avisos());
        verify(dao, times(1)).resumenes();
        reloj.instante = Instant.parse("2026-12-10T08:31:01Z");
        sv.contador();
        verify(dao, times(2)).resumenes();
    }

    @Test void elContadorNoSeCongelaSiElRelojMadridRetrocedeUnaHora() {
        when(dao.resumenes()).thenReturn(List.of());
        // 25/10/2026 02:59 CEST -> 02:00 CET (misma hora local una hora después): 61 s reales
        MutableClock reloj = new MutableClock(Instant.parse("2026-10-25T00:59:30Z"));
        IncidenciasService sv = new IncidenciasService(dao, true, reloj);
        sv.contador();
        reloj.instante = Instant.parse("2026-10-25T01:00:40Z");
        sv.contador();
        verify(dao, times(2)).resumenes();
    }

    private static class MutableClock extends Clock {
        Instant instante;
        MutableClock(Instant i) { instante = i; }
        @Override public ZoneId getZone() { return ZONA; }
        @Override public Clock withZone(ZoneId z) { return this; }
        @Override public Instant instant() { return instante; }
    }

    @Test void losImeisAbiertosVanPorImeiYPorImeiNuevo() {
        when(dao.imeisAbiertos()).thenReturn(List.of(new FilaImei(1, "INC-1", "llegada", "350000000000001", "350000000000002"),
                new FilaImei(2, "INC-2", "abierta", "350000000000003", null)));
        List<ImeiAbierto> r = s.imeisAbiertos();
        assertEquals(List.of("350000000000001", "350000000000002", "350000000000003"), r.stream().map(ImeiAbierto::imei).toList());
        assertEquals(1, r.get(1).idInc());
    }

    @Test void importacionesLeeElJsonDeLaUltimaAplicada() {
        when(dao.importaciones(10)).thenReturn(List.of());
        when(dao.ultimaOk()).thenReturn(Optional.of(new UltimaOk(7, LocalDate.of(2026, 12, 10), null,false, "{\"abierta\":3,\"cerrada\":9}",
                "[{\"tipo\":\"ESTADO\",\"valor\":\"raro\",\"cuantas\":2,\"ejemplo\":\"INC-5\"}]")));
        Importaciones i = s.importaciones();
        assertEquals(Map.of("abierta", 3, "cerrada", 9), i.porEstado());
        assertEquals(List.of(new NoTraducidoVista("ESTADO", "raro", 2, "INC-5")), i.noTraducido());
        when(dao.ultimaOk()).thenReturn(Optional.empty());
        assertTrue(s.importaciones().porEstado().isEmpty());
        assertTrue(s.importaciones().noTraducido().isEmpty());
    }

    @Test void unJsonIlegibleNoTumbaLasImportaciones() {
        Importacion ultima = new Importacion(7, "f.xlsx", LocalDate.of(2026, 12, 10), null, LocalDateTime.of(2026, 12, 10, 3, 0), "OK", 10, null);
        when(dao.importaciones(10)).thenReturn(List.of(ultima));
        when(dao.ultimaOk()).thenReturn(Optional.of(new UltimaOk(7, LocalDate.of(2026, 12, 10), null,false, "{\"abierta\":3,\"cerrada\":9}",
                "[{\"tipo\":\"ESTADO\",\"valor\":\"roto\"")));
        Importaciones i = s.importaciones();
        assertEquals(List.of(new Importacion(7, "f.xlsx", LocalDate.of(2026, 12, 10), null, LocalDateTime.of(2026, 12, 10, 2, 0), "OK", 10, null)),
                i.ultimas());
        assertEquals(Map.of("abierta", 3, "cerrada", 9), i.porEstado());
        assertEquals(List.of(), i.noTraducido());
    }

    @Test void unPorEstadoIlegibleNoTumbaLasImportaciones() {
        when(dao.importaciones(10)).thenReturn(List.of());
        when(dao.ultimaOk()).thenReturn(Optional.of(new UltimaOk(7, LocalDate.of(2026, 12, 10), null,false, "no es json",
                "[{\"tipo\":\"ESTADO\",\"valor\":\"raro\",\"cuantas\":2,\"ejemplo\":\"INC-5\"}]")));
        Importaciones i = s.importaciones();
        assertTrue(i.porEstado().isEmpty());
        assertEquals(List.of(new NoTraducidoVista("ESTADO", "raro", 2, "INC-5")), i.noTraducido());
    }

    @Test void unCampoDesconocidoEnElJsonNoImpideLeerlo() {
        when(dao.importaciones(10)).thenReturn(List.of());
        when(dao.ultimaOk()).thenReturn(Optional.of(new UltimaOk(7, LocalDate.of(2026, 12, 10), null,false, null,
                "[{\"tipo\":\"ESTADO\",\"valor\":\"raro\",\"cuantas\":2,\"ejemplo\":\"INC-5\",\"nuevo\":\"futuro\"}]")));
        assertEquals(List.of(new NoTraducidoVista("ESTADO", "raro", 2, "INC-5")), s.importaciones().noTraducido());
    }

    private Resumen unResumen(LocalDateTime creada, LocalDateTime desde) {
        when(dao.resumenes()).thenReturn(List.of(fila(1, "llegada", creada, desde)));
        when(dao.motivosCliente()).thenReturn(Map.of());
        when(dao.pedidosPorCliente()).thenReturn(Map.of());
        when(dao.catalogoMotivos()).thenReturn(Map.of());
        when(dao.importaciones(10)).thenReturn(List.of());
        when(dao.ultimaOk()).thenReturn(Optional.empty());
        return s.lista().incidencias().get(0);
    }

    @Test void lasHorasSalenEnUtcEnInviernoYEnVerano() {
        Resumen inv = unResumen(LocalDateTime.of(2026, 12, 10, 2, 0), LocalDateTime.of(2026, 12, 9, 11, 0));
        assertEquals(LocalDateTime.of(2026, 12, 10, 1, 0), inv.creada());
        assertEquals(LocalDateTime.of(2026, 12, 9, 10, 0), inv.estadoDesde());
        Resumen ver = unResumen(LocalDateTime.of(2026, 7, 10, 2, 0), null);
        assertEquals(LocalDateTime.of(2026, 7, 10, 0, 0), ver.creada());
        assertNull(ver.estadoDesde());
    }

    @Test void elEstadoDelEspejoSacaLasHorasEnUtc() {
        when(dao.importaciones(10)).thenReturn(List.of(new Importacion(1, "f.xlsx", LocalDate.of(2026, 12, 10), null,
                LocalDateTime.of(2026, 12, 10, 3, 0), "OK", 10, null)));
        when(dao.ultimaOk()).thenReturn(Optional.of(new UltimaOk(1, LocalDate.of(2026, 12, 10),
                LocalDateTime.of(2026, 12, 10, 2, 30), false, null, null)));
        EstadoEspejo e = s.estadoEspejo();
        assertEquals(LocalDateTime.of(2026, 12, 10, 1, 30), e.fechaDatos());
        assertEquals(LocalDateTime.of(2026, 12, 10, 2, 0), e.ultimoFin());
    }

    @Test void laFichaConvierteSusHorasPeroNoLasDelTallerDelErp() {
        FilaResumen r = fila(30, "llegada", LocalDateTime.of(2026, 12, 1, 9, 0), LocalDateTime.of(2026, 12, 9, 9, 0));
        fichaBase(r);
        LocalDateTime erpAsig = LocalDateTime.of(2026, 12, 2, 8, 0), erpFin = LocalDateTime.of(2026, 12, 3, 8, 0);
        when(dao.taller(any())).thenReturn(List.of(new TallerVista("R1", erpAsig, erpFin, "Ana")));
        when(dao.notas(30)).thenReturn(List.of(new NotaVista(LocalDateTime.of(2026, 12, 5, 10, 0), new Persona("Ana", null), "hola")));
        when(dao.historial(30)).thenReturn(List.of(new CambioVista(LocalDateTime.of(2026, 7, 5, 10, 0), new Persona("Ana", null), "estado", "a", "b")));
        Ficha f = s.ficha(30).orElseThrow();
        assertEquals(LocalDateTime.of(2026, 12, 9, 8, 0), f.llegada());
        assertEquals(LocalDateTime.of(2026, 12, 5, 9, 0), f.notas().get(0).fecha());
        assertEquals(LocalDateTime.of(2026, 7, 5, 8, 0), f.historial().get(0).fecha());
        assertEquals(erpAsig, f.erp().taller().get(0).fechaAsig());
        assertEquals(erpFin, f.erp().taller().get(0).fechaFin());
    }

    @Test void diasEnPasoSonDiasNaturalesCompletosDesdeElCambioDeEstado() {
        // ahora = 10/12 09:30 Madrid; 5/12 10:30 -> 4 días y 23 h
        assertEquals(4, unResumen(LocalDateTime.of(2026, 11, 1, 9, 0), LocalDateTime.of(2026, 12, 5, 10, 30)).diasEnPaso());
        assertEquals(0, unResumen(LocalDateTime.of(2026, 11, 1, 9, 0), null).diasEnPaso());
    }
}
