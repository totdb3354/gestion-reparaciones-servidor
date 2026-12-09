package com.reparaciones.servidor.posventa;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LectorCopiaTest {

    @TempDir Path dir;

    @Test void leeIncidenciasHistorialMotivosYModoPrueba() throws Exception {
        Path f = new CopiaDePrueba(dir.resolve("c.db"))
                .inc(7, "R7", "{\"numero\":\"R7\",\"estado\":\"abierta\"}").inc(8, "R8", "{\"numero\":\"R8\",\"estado\":\"cerrada\"}")
                .hist(7, "2026-12-01T10:00:00", "Pablo", "estado", "\"abierta\"", "\"llegada\"")
                .motivos("humedad").modoPrueba(true).escribir();
        LectorCopia.Copia c = LectorCopia.leer(f);
        assertEquals(2, c.incidencias().size());
        assertEquals(new LectorCopia.FilaInc(7, "R7", "{\"numero\":\"R7\",\"estado\":\"abierta\"}"), c.incidencias().get(0));
        assertEquals(new LectorCopia.FilaHist(7, "2026-12-01T10:00:00", "Pablo", "estado", "\"abierta\"", "\"llegada\""), c.historial().get(0));
        assertEquals(java.util.List.of("humedad"), c.motivosAnadidos());
        assertTrue(c.modoPrueba());
    }

    @Test void sinUnaTablaEsperadaNoEsValida() throws Exception {
        Path f = new CopiaDePrueba(dir.resolve("c.db")).sinTabla("hist").escribir();
        LectorCopia.CopiaNoValida e = assertThrows(LectorCopia.CopiaNoValida.class, () -> LectorCopia.leer(f));
        assertEquals("La copia no tiene la tabla «hist»", e.getMessage());
    }

    @Test void unFicheroQueNoEsSqliteNoEsValido() throws Exception {
        Path f = Files.writeString(dir.resolve("x.db"), "esto no es una base");
        assertThrows(LectorCopia.CopiaNoValida.class, () -> LectorCopia.leer(f));
    }

    @Test void noEscribeEnLaCopia() throws Exception {
        Path f = new CopiaDePrueba(dir.resolve("c.db")).inc(1, "R1", "{}").escribir();
        long antes = Files.getLastModifiedTime(f).toMillis();
        LectorCopia.leer(f);
        assertEquals(antes, Files.getLastModifiedTime(f).toMillis());
    }
}
