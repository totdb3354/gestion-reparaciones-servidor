package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.reparaciones.servidor.estadisticas.Fabrica.*;
import static org.junit.jupiter.api.Assertions.*;

/** Lo que devuelve cada pestaña (spec §6.1). */
class VistasTest {

    static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 15, 12, 40);
    static final LocalDate LUN = LocalDate.of(2026, 12, 14);
    static final TecnicoEst A = new TecnicoEst(1, "Técnico A", Papel.TALLER), B = new TecnicoEst(2, "Técnico B", Papel.TALLER),
            P = new TecnicoEst(3, "Apoyo P", Papel.APOYO), G = new TecnicoEst(4, "Técnico G", Papel.TALLER),
            Y = new TecnicoEst(5, "Apoyo Y", Papel.APOYO);

    static Foto foto() {
        List<FilaTrabajo> f = new ArrayList<>();
        f.addAll(baterias(1, LocalDate.of(2026, 6, 22), LocalDate.of(2026, 12, 15), 9));
        f.addAll(baterias(2, LocalDate.of(2026, 6, 22), LocalDate.of(2026, 12, 15), 12));
        f.addAll(baterias(3, LocalDate.of(2026, 6, 22), LocalDate.of(2026, 12, 15), 3));
        f.addAll(baterias(4, LocalDate.of(2026, 6, 22), LocalDate.of(2026, 12, 14), 10));      // G no trabaja hoy
        f.addAll(baterias(5, LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 15), 2));
        f.add(r(1, imeiNuevo(), LocalDateTime.of(2026, 12, 12, 10, 0), "bati13"));             // sábado: horas extra
        return Fabrica.foto(AHORA, List.of(A, B, P, G, Y), f).conObjetivos(Map.of(
                1, new Referencias.Objetivo(9.0, 9.5, 10.0), 2, new Referencias.Objetivo(12.0, 12.5, 13.0),
                4, new Referencias.Objetivo(10.0, 10.5, 11.0)));
    }

    @Test void periodos() {
        var p = Vistas.periodos(foto());
        assertEquals("dia:2026-12-15", p.dias().get(0).id());
        assertTrue(p.otros().stream().anyMatch(x -> x.id().equals("ult7")));
        assertEquals("12:40", p.calculadoA());
    }

    @Test void hoyHastaLaHoraDeLaFoto() {
        var d = Vistas.dia(foto(), LocalDate.of(2026, 12, 15)).orElseThrow();
        assertTrue(d.hoy());
        assertEquals("12:40", d.hasta());
        assertTrue(d.sinTrabajo().contains("Técnico G"));
        assertEquals(1, d.grupos().size());
        assertEquals("grupo:taller", d.grupos().get(0).id());
        assertEquals(2, d.apoyo().size());                       // Y y P, que era posventa y ahora es apoyo
        assertTrue(d.diasReferencia() > 0);
        assertTrue(Vistas.dia(foto(), LocalDate.of(2026, 12, 13)).isEmpty());      // domingo sin trabajo: no es un día de la lista
    }

    @Test void equipoConObjetivosYApoyoSinObjetivo() {
        var e = Vistas.equipo(foto(), "semana:2026-12-07", "semana").orElseThrow();
        assertEquals(1, e.grupos().size());
        var taller = e.grupos().get(0);
        assertEquals("grupo:taller", taller.id());
        assertTrue(taller.tecnicos().stream().noneMatch(t -> t.idTec() == 3));
        var p = e.apoyo().stream().filter(t -> t.idTec() == 3).findFirst().orElseThrow();
        assertNull(p.objetivo());
        var a = taller.tecnicos().stream().filter(t -> t.idTec() == 1).findFirst().orElseThrow();
        assertNotNull(a.objetivo());
        assertEquals(8, a.tendencia().size());
        assertEquals("semana:2026-11-30", e.anterior().id());
        assertEquals(8, e.evolucion().etiquetas().size());
        assertTrue(Vistas.equipo(foto(), "semana:1999-01-04", "semana").isEmpty());
    }

    @Test void elEquipoSaleEnUnSoloGrupoTallerYElApoyoAparte() {
        var f = Fabrica.foto(AHORA, List.of(A, G, Y), List.of(r(1, imeiNuevo(), LUN.atTime(10, 0), "bati13"),
                fila('G', 4, imeiNuevo(), LUN.atTime(10, 0), "gi14negra", null), r(5, imeiNuevo(), LUN.atTime(11, 0), "bati13")));
        var e = Vistas.equipo(f, "ult7", "semana").orElseThrow();
        assertEquals(1, e.grupos().size());
        assertEquals("Taller", e.grupos().get(0).nombre());
        assertEquals(List.of("Técnico A", "Técnico G"), e.grupos().get(0).tecnicos().stream().map(Vistas.FilaTec::nombre).toList());
        assertEquals(List.of("Apoyo Y"), e.apoyo().stream().map(Vistas.FilaTec::nombre).toList());
        assertTrue(Vistas.metodo(f).objetivos().stream().allMatch(o -> o.grupo().equals("taller")));
    }

    @Test void productividadConBarrasYHorasExtra() {
        var pr = Vistas.productividad(foto(), "semana:2026-12-07", "semana").orElseThrow();
        assertTrue(pr.composicion().stream().anyMatch(Composicion.Barra::media));
        assertTrue(pr.composicion().stream().noneMatch(b -> b.ambitoId().equals("tec:3")));       // el apoyo no tiene barra
        assertTrue(pr.composicion().stream().anyMatch(b -> b.media() && b.ambitoId().equals("grupo:taller")));
        assertEquals(1, pr.grupos().size());
        var pr2 = Vistas.productividad(foto(), "semana:2026-11-30", "mes").orElseThrow();
        assertEquals("mes", pr2.evolucionRitmo().agrupacion());
        var conExtra = Vistas.productividad(foto(), "ult7", "semana").orElseThrow();
        assertEquals(1, conExtra.horasExtra().size());
    }

    @Test void metodo() {
        var m = Vistas.metodo(foto());
        assertFalse(m.controles().isEmpty());
        assertEquals(3, m.objetivos().size());                 // A, B y G; el apoyo (Y y P, que era posventa) no
        assertEquals(LocalDate.of(2026, 6, 11), m.datosDesde());
    }

    /** Quien se fue (Tecnico.ACTIVO = 0): su trabajo pasado cuenta, pero nadie espera que trabaje. */
    @Test void tecnicoInactivoNoSeEsperaPeroSuHistorialCuenta() {
        var X = new TecnicoEst(6, "Técnico X", Papel.TALLER, false);     // se fue: sin trabajo ni hoy ni en 2 semanas
        var Z = new TecnicoEst(7, "Técnico Z", Papel.TALLER, false);     // se fue, sin ningún dato
        List<FilaTrabajo> f = new ArrayList<>();
        f.addAll(baterias(1, LocalDate.of(2026, 6, 22), LocalDate.of(2026, 12, 15), 9));
        f.addAll(baterias(6, LocalDate.of(2026, 6, 22), LocalDate.of(2026, 11, 20), 6));
        Foto con = Fabrica.foto(AHORA, List.of(A, X, Z), f).conObjetivos(Map.of(
                1, new Referencias.Objetivo(9.0, 9.5, 10.0), 6, new Referencias.Objetivo(6.0, 6.0, 6.5)));
        var d = Vistas.dia(con, LocalDate.of(2026, 12, 15)).orElseThrow();
        assertFalse(d.sinTrabajo().contains("Técnico X"), d.sinTrabajo().toString());
        assertFalse(d.sinTrabajo().contains("Técnico Z"));
        // su historial sigue en el taller y en su fila de un periodo en el que sí trabajó
        Foto sin = Fabrica.foto(AHORA, List.of(A), f.stream().filter(x -> x.idTec() != 6).toList());
        var p = "semana:2026-11-09";
        assertTrue(Vistas.equipo(con, p, "semana").orElseThrow().taller().telefonosTotal()
                > Vistas.equipo(sin, p, "semana").orElseThrow().taller().telefonosTotal());
        var rep = Vistas.equipo(con, p, "semana").orElseThrow().grupos().stream()
                .filter(g -> g.id().equals("grupo:taller")).findFirst().orElseThrow();
        assertTrue(rep.tecnicos().stream().anyMatch(t -> t.idTec() == 6));
        // Método › Objetivos: sin datos y fuera, no sale; con datos, sí
        var ids = Vistas.metodo(con).objetivos().stream().map(Vistas.FilaObjetivo::idTec).toList();
        assertFalse(ids.contains(7), ids.toString());
        assertTrue(ids.contains(6));
    }
}
