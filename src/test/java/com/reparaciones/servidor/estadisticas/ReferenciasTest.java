package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.reparaciones.servidor.estadisticas.Fabrica.*;
import static org.junit.jupiter.api.Assertions.*;

/** Objetivos, color, destacable y de dónde salen los puntos (spec §4.3, §4.4, §5.9). */
class ReferenciasTest {

    static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 15, 20, 0);
    static final LocalDate DESDE = LocalDate.of(2026, 6, 22), HASTA = LocalDate.of(2026, 12, 15);
    static final TecnicoEst A = new TecnicoEst(1, "Técnico A", Papel.TALLER), B = new TecnicoEst(2, "Técnico B", Papel.TALLER),
            P = new TecnicoEst(3, "Apoyo P", Papel.APOYO), G = new TecnicoEst(4, "Técnico G", Papel.TALLER);

    /** A hace 8 baterías al día y B 16, los mismos días: A está a la mitad que B. */
    static Foto dosRitmos() {
        List<FilaTrabajo> f = new ArrayList<>(baterias(1, DESDE, HASTA, 8));
        f.addAll(baterias(2, DESDE, HASTA, 16));
        f.addAll(baterias(3, DESDE, HASTA, 2));
        return foto(AHORA, List.of(A, B, P), f);
    }

    /** dosRitmos con objetivos guardados: A (id 1) nivel 15, objetivo 17,8; B (id 2) nivel 10, objetivo 11; el apoyo
     *  (id 3) con una fila que no debe usarse. */
    static Foto conObjetivos() {
        return dosRitmos().conObjetivos(java.util.Map.of(1, new Referencias.Objetivo(15.0, 16.0, 17.8),
                2, new Referencias.Objetivo(10.0, 10.5, 11.0), 3, new Referencias.Objetivo(5.0, 5.0, 6.0)));
    }

    @Test void elObjetivoEsElGuardadoDelMesYSoloDelEquipo() {
        Foto f = conObjetivos();
        assertEquals(new Referencias.Objetivo(15.0, 16.0, 17.8), Referencias.objetivo(f, 1).orElseThrow());
        assertTrue(Referencias.objetivo(f, 3).isEmpty());             // el apoyo no tiene objetivo de ritmo
        assertTrue(Referencias.objetivo(dosRitmos(), 1).isEmpty());   // sin fila guardada: sin objetivo
    }

    @Test void colorFrenteAlObjetivoYAlNivelGuardados() {
        Foto f = conObjetivos();
        var semana = f.calendario().de(Calendario.Tipo.SEMANA).get(1);
        Kpi kA = Indicadores.kpi(f, Indicadores.tecnico(f, 1), Indicadores.Seleccion.de(semana));
        Kpi kB = Indicadores.kpi(f, Indicadores.tecnico(f, 2), Indicadores.Seleccion.de(semana));
        assertEquals("malo", Referencias.color(f, 1, kA, Calendario.Tipo.SEMANA));
        assertEquals("bueno", Referencias.color(f, 2, kB, Calendario.Tipo.SEMANA));
        assertNull(Referencias.color(f, 2, kB, Calendario.Tipo.DIA));       // un día, sin colores
        assertNull(Referencias.color(dosRitmos(), 2, kB, Calendario.Tipo.SEMANA));   // sin objetivo, sin color
    }

    @Test void destacableConUnaSemanaMala() {
        List<FilaTrabajo> filas = new ArrayList<>(baterias(1, DESDE, LocalDate.of(2026, 12, 6), 10));
        filas.addAll(baterias(1, LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13), 5));   // la semana del 7, a la mitad
        filas.addAll(baterias(2, DESDE, HASTA, 10));
        Foto f = foto(AHORA, List.of(A, B), filas);
        var sem = f.calendario().buscar("semana:2026-12-07").orElseThrow();
        var frases = Referencias.destacable(f, sem);
        assertEquals("mal", frases.get(0).tono());
        assertEquals("Técnico A", frases.get(0).nombre());
        assertTrue(frases.get(0).texto().contains("por debajo de sus 6 meses"), frases.get(0).texto());
        var semB = Referencias.destacable(f, f.calendario().buscar("semana:2026-11-30").orElseThrow());
        assertEquals(1, semB.size());
        assertNull(semB.get(0).nombre());
    }

    @Test void tendenciaDeOchoSemanas() {
        var t = Referencias.tendencia(dosRitmos(), Indicadores.tecnico(dosRitmos(), 1));
        assertEquals(8, t.size());
        assertNotNull(t.get(7));
    }

    @Test void deDondeSalenLosPuntosSumaLosPuntosPorJornada() {
        String t = imeiNuevo();
        var lunes = LocalDate.of(2026, 12, 14).atTime(10, 0);
        Foto f = foto(AHORA, List.of(A, B), List.of(r(1, t, lunes, "chai13"), r(1, t, lunes, "bati13"),
                r(1, imeiNuevo(), lunes, "tapai15"), fila('R', 1, imeiNuevo(), lunes, "otroi13", "lavado")));
        var sel = new Indicadores.Seleccion(lunes.toLocalDate(), lunes.toLocalDate(), null, null);
        var barra = Composicion.de(f, Indicadores.tecnico(f, 1), sel, false);
        Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, 1), sel);
        assertEquals(k.puntosPorJornada(), barra.total(), 1e-9);
        assertEquals(3.0 / 1.125, barra.porCategoria().get("Chasis"), 1e-9);
        assertEquals(0.25 / 1.125, barra.porCategoria().get("Batería"), 1e-9);
        assertEquals((1.0 + 0.75) / 1.125, barra.porCategoria().get("Tareas con comentario"), 1e-9);   // tapa y lavado
        assertEquals(Tarea.CATEGORIAS, List.copyOf(barra.porCategoria().keySet()));
    }
}
