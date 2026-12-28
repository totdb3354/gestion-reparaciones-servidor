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
    static final TecnicoEst A = new TecnicoEst(1, "Técnico A", Papel.TALLER), B = new TecnicoEst(2, "Técnico B", Papel.TALLER),
            Y = new TecnicoEst(4, "Apoyo Y", Papel.APOYO), G = new TecnicoEst(6, "Técnico G", Papel.TALLER);
    static final List<TecnicoEst> TODOS = List.of(A, B, Y, G);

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
        Kpi g = Indicadores.kpi(f, Indicadores.equipo(f), dias(LUN, LUN));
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

    @Test void unSoloEquipoTallerConGlassYReparacionJuntos() {
        var f = foto(AHORA, TODOS, List.of(r(1, imeiNuevo(), LUN.atTime(10, 0), "bati13"),
                fila('G', 6, imeiNuevo(), LUN.atTime(10, 0), "gi14negra", null),
                r(4, imeiNuevo(), LUN.atTime(11, 0), "bati13")));
        Ambito eq = Indicadores.equipo(f);
        assertEquals("grupo:taller", eq.id());
        assertEquals("Taller", eq.nombre());
        assertEquals(Set.of(1, 2, 6), eq.tecnicos());           // el apoyo no
        Kpi k = Indicadores.kpi(f, eq, dias(LUN, LUN));
        assertEquals(1.0 + 0.625, k.puntos(), 1e-9);             // la batería del apoyo no entra en el ritmo del equipo
    }

    @Test void elEquipoIncluyeAQuienSeFueYUnTecnicoDelTallerEsDelGrupoTaller() {
        var x = new TecnicoEst(7, "Técnico X", Papel.TALLER, false);
        var f = foto(AHORA, List.of(A, Y, x), List.of());
        assertEquals(Set.of(1, 7), Indicadores.equipo(f).tecnicos());
        assertEquals("taller", Indicadores.tecnico(f, 1).grupo());
        assertNull(Indicadores.tecnico(f, 4).grupo());
        assertEquals(Ambito.Tipo.APOYO, Indicadores.tecnico(f, 4).tipo());
    }

    @Test void unEquipoDeUnaPersonaCuentaComoUnTecnico() {
        String t = imeiNuevo();
        // Dos cierres de G con más de unionDias (3) de hueco, en días laborables; el apoyo cierra en medio y une el teléfono.
        LocalDate d1 = LocalDate.of(2026, 12, 1), d7 = LocalDate.of(2026, 12, 7);
        var f = foto(AHORA, List.of(G, Y), List.of(fila('G', 6, t, d1.atTime(10, 0), "gi14negra", null),
                fila('G', 6, t, d7.atTime(10, 0), "gi14negra", null), r(4, t, LocalDate.of(2026, 12, 4).atTime(10, 0), "bati13")));
        assertEquals(2, Indicadores.kpi(f, Indicadores.equipo(f), dias(d1, d7)).telefonos());   // por técnico, como el programa externo
        assertEquals(1, Indicadores.kpi(f, Indicadores.taller(), dias(d1, d7)).telefonos());    // por teléfono
    }

    @Test void unTecnicoQueNoEstaEnTecnicoSeDescarta() {
        var f = foto(AHORA, TODOS, List.of(r(9, imeiNuevo(), LUN.atTime(10, 0), "bati13")));
        assertEquals(0, Indicadores.kpi(f, Indicadores.taller(), dias(LUN, LUN)).telefonosTotal());
        assertEquals(Papel.APOYO, f.papel(9));                   // no cuenta en el equipo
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
