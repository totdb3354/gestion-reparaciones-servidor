package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.List;
import java.util.Set;

import static com.reparaciones.servidor.estadisticas.Fabrica.*;
import static org.junit.jupiter.api.Assertions.*;

/** Indicadores por ámbito y periodo (spec §5.6; programa externo indicadores.kpi). 2026-12-14 es lunes. */
class IndicadoresTest {

    static final LocalDate LUN = LocalDate.of(2026, 12, 14), MAR = LUN.plusDays(1), SAB = LocalDate.of(2026, 12, 12);
    static final LocalDateTime AHORA = MAR.atTime(20, 0);
    static final TecnicoEst A = new TecnicoEst(1, "Técnico A", Papel.REPARACION), B = new TecnicoEst(2, "Técnico B", Papel.REPARACION),
            P = new TecnicoEst(3, "Técnico P", Papel.POSVENTA), Y = new TecnicoEst(4, "Apoyo Y", Papel.APOYO),
            N = new TecnicoEst(5, "Fuera N", Papel.NO_CUENTA), C = new TecnicoEst(6, "Cristal C", Papel.CRISTAL);
    static final List<TecnicoEst> TODOS = List.of(A, B, P, Y, N, C);

    static Indicadores.Seleccion dias(LocalDate desde, LocalDate hasta) { return new Indicadores.Seleccion(desde, hasta, null, null); }

    @Test void unTecnicoCuentaSusReparacionesYSusPuntos() {
        String t1 = imeiNuevo(), t2 = imeiNuevo();
        var f = foto(AHORA, TODOS, List.of(r(1, t1, LUN.atTime(10, 0), "bati13"),
                fila('R', 1, t1, MAR.atTime(10, 0), "otroi13", "lavado"), r(1, t2, LUN.atTime(11, 0), "chai13")));
        Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, 1), dias(LUN, MAR));
        assertEquals(2, k.telefonos());                         // t1 en dos días seguidos es una reparación
        assertEquals(1.0 + 0.75 + 3.0, k.puntos(), 1e-9);
        assertEquals(2.25, k.jornadas(), 1e-9);                  // lunes y martes, 9 h cada uno
        assertEquals(k.puntos() / k.jornadas(), k.puntosPorJornada(), 1e-9);
        assertEquals(2 / 2.25, k.telPorJornada(), 1e-9);
        assertEquals(2, k.diasTrabajados());
    }

    @Test void enElGrupoUnTelefonoQueTocanDosEsUnoPeroCadaUnoSumaSuReparacion() {
        String t = imeiNuevo();
        var f = foto(AHORA, TODOS, List.of(r(1, t, LUN.atTime(10, 0), "bati13"), r(2, t, LUN.atTime(11, 0), "lcdi13")));
        Kpi g = Indicadores.kpi(f, Indicadores.grupo(f, "reparacion"), dias(LUN, LUN));
        assertEquals(1, g.telefonos());
        assertEquals(2.25, g.jornadas(), 1e-9);
        assertEquals(2 / 2.25, g.telPorJornada(), 1e-9);
    }

    @Test void elApoyoCuentaEnLosTelefonosDelTallerPeroNoEnSusJornadasNiEnSusPuntos() {
        var f = foto(AHORA, TODOS, List.of(r(1, imeiNuevo(), LUN.atTime(10, 0), "bati13"), r(4, imeiNuevo(), LUN.atTime(10, 0), "bati13")));
        Kpi t = Indicadores.kpi(f, Indicadores.taller(), dias(LUN, LUN));
        assertEquals(2, t.telefonos());
        assertEquals(1, t.telefonosApoyo());
        assertEquals(1.125, t.jornadas(), 1e-9);
        assertEquals(1.0, t.puntos(), 1e-9);
        Ambito y = Indicadores.tecnico(f, 4);
        assertEquals(Ambito.Tipo.APOYO, y.tipo());
        assertEquals(1, Indicadores.kpi(f, y, dias(LUN, LUN)).telefonos());
    }

    @Test void laPosventaNoEntraEnElRitmoDelGrupoPeroSiEnElTaller() {
        var f = foto(AHORA, TODOS, List.of(r(1, imeiNuevo(), LUN.atTime(10, 0), "bati13"), r(3, imeiNuevo(), LUN.atTime(10, 0), "bati13")));
        Kpi g = Indicadores.kpi(f, Indicadores.grupo(f, "reparacion"), dias(LUN, LUN));
        assertEquals(1, g.telefonos());
        assertEquals(1.125, g.jornadas(), 1e-9);
        Kpi t = Indicadores.kpi(f, Indicadores.taller(), dias(LUN, LUN));
        assertEquals(2, t.telefonos());
        assertEquals(2.25, t.jornadas(), 1e-9);
    }

    @Test void unGrupoDeUnaPersonaCuentaComoUnTecnico() {
        String t = imeiNuevo();
        // Dos cierres de C con más de unionDias (3) de hueco, en días laborables; A cierra en medio y une el teléfono.
        LocalDate d1 = LocalDate.of(2026, 12, 1), d7 = LocalDate.of(2026, 12, 7);
        var f = foto(AHORA, TODOS, List.of(fila('G', 6, t, d1.atTime(10, 0), "gi14negra", null),
                fila('G', 6, t, d7.atTime(10, 0), "gi14negra", null), r(1, t, LocalDate.of(2026, 12, 4).atTime(10, 0), "bati13")));
        assertEquals(2, Indicadores.kpi(f, Indicadores.grupo(f, "cristal"), dias(d1, d7)).telefonos());   // por técnico, como el programa externo
        assertEquals(1, Indicadores.kpi(f, Indicadores.taller(), dias(d1, d7)).telefonos());              // por teléfono
    }

    @Test void noCuentaNoEntraEnNada() {
        var f = foto(AHORA, TODOS, List.of(r(5, imeiNuevo(), LUN.atTime(10, 0), "bati13")));
        assertEquals(0, Indicadores.kpi(f, Indicadores.taller(), dias(LUN, LUN)).telefonosTotal());
        assertEquals(1, f.deNoCuenta().size());
    }

    @Test void loDeHorasExtraVaAparte() {
        var f = foto(AHORA, TODOS, List.of(r(1, imeiNuevo(), LUN.atTime(10, 0), "bati13"), r(1, imeiNuevo(), SAB.atTime(10, 0), "bati13")));
        Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, 1), dias(SAB, LUN));
        assertEquals(1, k.telefonos());
        assertEquals(2, k.telefonosTotal());
        assertEquals(1, k.telefonosSoloExtra());
        assertEquals(1.5, k.horasExtra(), 1e-9);                // sábado desde las 8:30 hasta las 10:00
        assertEquals(1.0, k.puntosExtra(), 1e-9);
        assertEquals(1 / 1.5, k.puntosPorHoraExtra(), 1e-9);
        assertEquals(1.125, k.jornadas(), 1e-9);
        assertEquals(1, k.diasConExtra());
        assertEquals(2, k.diasConTrabajo());
    }

    @Test void hoyHastaUnaHoraCuentaSoloLoCerradoYLaParteDeJornadaQueHaPasado() {
        var f = foto(AHORA, TODOS, List.of(r(1, imeiNuevo(), MAR.atTime(10, 0), "bati13"), r(1, imeiNuevo(), MAR.atTime(16, 0), "bati13")));
        Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, 1), new Indicadores.Seleccion(MAR, MAR, null, LocalTime.of(12, 0)));
        assertEquals(1, k.telefonos());
        assertEquals(9 * (210.0 / 570) / 8, k.jornadas(), 1e-9);
    }

    @Test void unaListaDeDiasSueltos() {
        var f = foto(AHORA, TODOS, List.of(r(1, imeiNuevo(), LUN.atTime(10, 0), "bati13"),
                r(1, imeiNuevo(), LUN.minusDays(7).atTime(10, 0), "bati13"), r(1, imeiNuevo(), LUN.minusDays(3).atTime(10, 0), "bati13")));
        Kpi k = Indicadores.kpi(f, Indicadores.tecnico(f, 1), Indicadores.Seleccion.lista(Set.of(LUN, LUN.minusDays(7)), null));
        assertEquals(2, k.telefonos());
        assertEquals(2, k.diasTrabajados());
        assertEquals(Kpi.VACIO, Indicadores.kpi(f, Indicadores.tecnico(f, 1), Indicadores.Seleccion.lista(Set.of(), null)));
    }

    @Test void festivosYLaborables() {
        var f = foto(AHORA, TODOS, List.of(), java.util.Map.of(LocalDate.of(2026, 12, 8), "Inmaculada"), java.util.Map.of());
        assertEquals(List.of(LocalDate.of(2026, 12, 8)), f.festivosLaborables(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13)));
        assertEquals(4, f.laborables(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13)));
    }
}
