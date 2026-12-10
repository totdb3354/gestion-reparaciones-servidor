package com.reparaciones.servidor.posventa;

import com.reparaciones.servidor.nsys.ClienteDrive;
import com.reparaciones.servidor.nsys.ClienteDrive.FicheroDrive;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ImportadorIncidenciasTest {

    private static final Instant AHORA = Instant.parse("2026-12-10T08:00:00Z");
    private static final Instant ANTIGUA = Instant.parse("2026-12-10T03:00:00Z");
    private final Clock reloj = Clock.fixed(AHORA, ReglasIncidencia.ZONA);
    private final ClienteDrive drive = mock(ClienteDrive.class);
    private final EspejoDAO dao = mock(EspejoDAO.class);
    @TempDir Path dir;

    private ImportadorIncidencias importador(String carpeta) {
        return new ImportadorIncidencias(drive, dao, carpeta, " Web, Excel ,", reloj);
    }

    @BeforeEach void base() {
        when(dao.empezar(any(), any(), any(), any(), any())).thenReturn(7);
        when(dao.ultimaFechaCopia(any())).thenReturn(Optional.empty());
        when(dao.totalUltimaAplicada()).thenReturn(Optional.empty());
        when(dao.emparejador(any())).thenReturn(new Emparejador(Map.of(), Map.of(), Map.of(), Set.of()));
        when(dao.motivosConocidos()).thenReturn(Set.of("bat"));
    }

    private static FicheroDrive f(String id, String nombre, Instant mod) { return new FicheroDrive(id, nombre, mod); }


    /** descargarA copia a {@code destino} la copia escrita por la prueba. */
    private void descargaDe(Path origen) throws Exception {
        doAnswer(i -> { Files.copy(origen, i.<Path>getArgument(1), StandardCopyOption.REPLACE_EXISTING); return null; })
                .when(drive).descargarA(anyString(), any(Path.class));
    }

    private Path copia(int n) throws Exception {
        CopiaDePrueba c = new CopiaDePrueba(dir.resolve("origen-" + n + ".db"));
        for (int i = 1; i <= n; i++) c.inc(i, "R" + i, "{}");
        return c.escribir();
    }

    private void unaCopiaEnDrive() throws Exception {
        when(drive.listar("c1", "incidencias-")).thenReturn(List.of(f("d10", "incidencias-2026-12-10.db", ANTIGUA)));
    }

    @Test void sinCarpetaNoHaceNada() throws Exception {
        importador("").pasada();
        verifyNoInteractions(drive, dao);
    }

    @Test void eligeLaMasRecienteYSaltaLasDemas() throws Exception {
        when(drive.listar("c1", "incidencias-")).thenReturn(List.of(
                f("d08", "incidencias-2026-12-08.db", ANTIGUA), f("d10", "incidencias-2026-12-10.db", ANTIGUA),
                f("d09", "incidencias-2026-12-09.db", ANTIGUA)));
        descargaDe(copia(2));
        importador("c1").pasada();
        verify(drive).descargarA(eq("d10"), any(Path.class));
        verify(drive, times(1)).descargarA(anyString(), any(Path.class));
    }

    @Test void unaCopiaRecienSubidaSeEspera() throws Exception {
        when(drive.listar("c1", "incidencias-")).thenReturn(List.of(
                f("d10", "incidencias-2026-12-10.db", AHORA.minusSeconds(60))));
        importador("c1").pasada();
        verify(dao, never()).empezar(any(), any(), any(), any(), any());
    }

    @Test void noRepiteUnaYaAplicadaORechazada() throws Exception {
        unaCopiaEnDrive();
        when(dao.ultimaFechaCopia(Set.of("OK", "RECHAZADO"))).thenReturn(Optional.of(LocalDate.of(2026, 12, 10)));
        importador("c1").pasada();
        verify(dao, never()).empezar(any(), any(), any(), any(), any());
    }

    @Test void aplicaYGuardaOkConElRecuento() throws Exception {
        unaCopiaEnDrive();
        descargaDe(copia(2));
        importador("c1").pasada();
        verify(dao).empezar(eq("incidencias-2026-12-10.db"), eq("d10"), eq(LocalDate.of(2026, 12, 10)),
                eq(LocalDateTime.of(2026, 12, 10, 4, 0)), eq(LocalDateTime.of(2026, 12, 10, 9, 0)));
        verify(dao).reemplazar(any(Espejo.Completo.class));
        verify(dao).terminar(eq(7), eq("OK"), eq(2), anyString(), anyString(), eq(false), isNull(), any());
    }

    @Test void unaCopiaSinTablasSeRechazaSinTocarElEspejo() throws Exception {
        unaCopiaEnDrive();
        descargaDe(new CopiaDePrueba(dir.resolve("x.db")).inc(1, "R1", "{}").sinTabla("hist").escribir());
        importador("c1").pasada();
        verify(dao, never()).reemplazar(any());
        verify(dao).terminar(eq(7), eq("RECHAZADO"), isNull(), isNull(), isNull(), eq(false),
                eq("La copia no tiene la tabla «hist»"), any());
    }

    @Test void unaCopiaVaciaSeRechaza() throws Exception {
        unaCopiaEnDrive();
        descargaDe(copia(0));
        importador("c1").pasada();
        verify(dao, never()).reemplazar(any());
        verify(dao).terminar(eq(7), eq("RECHAZADO"), eq(0), isNull(), isNull(), eq(false),
                eq("La copia no trae incidencias"), any());
    }

    @Test void menosDelNoventaPorCientoSeRechaza() throws Exception {
        unaCopiaEnDrive();
        when(dao.totalUltimaAplicada()).thenReturn(Optional.of(100));
        descargaDe(copia(89));
        importador("c1").pasada();
        verify(dao, never()).reemplazar(any());
        verify(dao).terminar(eq(7), eq("RECHAZADO"), eq(89), isNull(), isNull(), eq(false),
                eq("Trae 89 incidencias frente a las 100 de la última aplicada: se trata como incompleta"), any());
    }

    @Test void noventaPorCientoSeAplica() throws Exception {
        unaCopiaEnDrive();
        when(dao.totalUltimaAplicada()).thenReturn(Optional.of(100));
        descargaDe(copia(90));
        importador("c1").pasada();
        verify(dao).reemplazar(any(Espejo.Completo.class));
        verify(dao).terminar(eq(7), eq("OK"), eq(90), anyString(), anyString(), eq(false), isNull(), any());
    }

    @Test void unFalloDeDriveEsErrorYSeReintenta() throws Exception {
        unaCopiaEnDrive();
        doThrow(new IOException("Drive respondió 500")).when(drive).descargarA(anyString(), any(Path.class));
        importador("c1").pasada();
        verify(dao).terminar(eq(7), eq("ERROR"), isNull(), isNull(), isNull(), eq(false), contains("Drive respondió 500"), any());
        verify(dao, never()).reemplazar(any());
    }

    @Test void elTemporalSeBorraSiempre() throws Exception {
        unaCopiaEnDrive();
        List<Path> vistos = new ArrayList<>();
        Path origen = copia(1);
        doAnswer(i -> { Path p = i.getArgument(1); vistos.add(p); Files.copy(origen, p, StandardCopyOption.REPLACE_EXISTING); return null; })
                .when(drive).descargarA(anyString(), any(Path.class));
        importador("c1").pasada();
        assertEquals(1, vistos.size());
        assertFalse(Files.exists(vistos.get(0)));
    }

    @Test void elTemporalSeBorraTambienEnUnFallo() throws Exception {
        unaCopiaEnDrive();
        List<Path> vistos = new ArrayList<>();
        doAnswer(i -> { vistos.add(i.getArgument(1)); throw new IOException("x"); })
                .when(drive).descargarA(anyString(), any(Path.class));
        importador("c1").pasada();
        assertFalse(Files.exists(vistos.get(0)));
    }

    @Test void unaExcepcionInesperadaTambienTerminaEnErrorYBorraElTemporal() throws Exception {
        unaCopiaEnDrive();
        List<Path> vistos = new ArrayList<>();
        Path origen = copia(1);
        doAnswer(i -> { Path p = i.getArgument(1); vistos.add(p); Files.copy(origen, p, StandardCopyOption.REPLACE_EXISTING); return null; })
                .when(drive).descargarA(anyString(), any(Path.class));
        when(dao.emparejador(any())).thenThrow(new IllegalStateException("fallo raro"));
        importador("c1").pasada();
        verify(dao).terminar(eq(7), eq("ERROR"), isNull(), isNull(), isNull(), eq(false), contains("fallo raro"), any());
        verify(dao, never()).reemplazar(any());
        assertFalse(Files.exists(vistos.get(0)));
    }

    @Test void unaInterrupcionDespuesDeEmpezarRestauraLaSenalYTerminaEnError() throws Exception {
        unaCopiaEnDrive();
        doThrow(new InterruptedException("parar")).when(drive).descargarA(anyString(), any(Path.class));
        try {
            importador("c1").pasada();
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(dao).terminar(eq(7), eq("ERROR"), isNull(), isNull(), isNull(), eq(false), eq("Importación interrumpida"), any());
    }

    @Test void siTerminarFallaAlRegistrarElErrorPasadaNoLanza() throws Exception {
        unaCopiaEnDrive();
        doThrow(new IOException("Drive respondió 500")).when(drive).descargarA(anyString(), any(Path.class));
        doThrow(new IllegalStateException("BD caída")).when(dao)
                .terminar(eq(7), eq("ERROR"), any(), any(), any(), anyBoolean(), any(), any());
        assertDoesNotThrow(() -> importador("c1").pasada());
        verify(dao).terminar(eq(7), eq("ERROR"), any(), any(), any(), anyBoolean(), any(), any());
    }

    @Test void fechaDelNombre() {
        assertEquals(Optional.of(LocalDate.of(2026, 12, 10)), ImportadorIncidencias.fechaDelNombre("incidencias-2026-12-10.db"));
        assertEquals(Optional.empty(), ImportadorIncidencias.fechaDelNombre("incidencias-2026-13-01.db"));
        assertEquals(Optional.empty(), ImportadorIncidencias.fechaDelNombre("otra.db"));
    }

    @Test void unFalloDeLibreriaNativaTambienTerminaEnError() throws Exception {
        unaCopiaEnDrive();
        descargaDe(copia(1));
        when(dao.emparejador(any())).thenThrow(new UnsatisfiedLinkError("sqlite-jdbc"));
        assertDoesNotThrow(() -> importador("c1").pasada());
        verify(dao).terminar(eq(7), eq("ERROR"), isNull(), isNull(), isNull(), eq(false), contains("sqlite-jdbc"), any());
    }

    @Test void laListaDeNoTraducidoSeLimitaAlPrimerosCincuentaPorTipoYConservaElTotal() {
        List<Espejo.NoTraducido> todas = new ArrayList<>();
        for (int k = 0; k < 60; k++) todas.add(new Espejo.NoTraducido("persona", "P" + k, 60 - k, "R1"));
        todas.add(new Espejo.NoTraducido("tecnico", "T", 3, "R2"));
        List<Espejo.NoTraducido> r = ImportadorIncidencias.limitar(todas);
        assertEquals(50 + 1 + 1, r.size());
        assertEquals("P0", r.get(0).valor());
        Espejo.NoTraducido resto = r.get(50);
        assertEquals("persona", resto.tipo());
        assertEquals("… y 10 más", resto.valor());
        assertEquals(10 + 9 + 8 + 7 + 6 + 5 + 4 + 3 + 2 + 1, resto.cuantas());
        assertEquals(todas.stream().mapToInt(Espejo.NoTraducido::cuantas).sum(), r.stream().mapToInt(Espejo.NoTraducido::cuantas).sum());
        assertEquals(List.of(todas.get(60)), r.subList(51, 52));
        assertEquals(todas.subList(0, 3), ImportadorIncidencias.limitar(todas.subList(0, 3)));
    }
}
