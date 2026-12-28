package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static com.reparaciones.servidor.estadisticas.Fabrica.*;
import static org.junit.jupiter.api.Assertions.*;

/** Controles de los datos (spec §5.10; programa externo controles.ejecutar y controles.calendario). */
class ControlesTest {

    static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 15, 20, 0);
    static final TecnicoEst A = new TecnicoEst(1, "Técnico A", Papel.TALLER), B = new TecnicoEst(2, "Técnico B", Papel.TALLER);

    static Controles.Control de(List<Controles.Control> c, String empieza) {
        return c.stream().filter(x -> x.control().startsWith(empieza)).findFirst().orElseThrow(() -> new AssertionError(empieza));
    }

    @Test void unTecnicoConMuchosMenosDiasDeLoNormal() {
        List<FilaTrabajo> f = new ArrayList<>(baterias(1, LocalDate.of(2026, 10, 12), LocalDate.of(2026, 12, 15), 5));
        f.addAll(baterias(2, LocalDate.of(2026, 10, 12), LocalDate.of(2026, 12, 7), 5));     // B no trabaja la última semana
        var c = Controles.calcular(foto(AHORA, List.of(A, B), f));
        var x = de(c, "Técnicos con muchos menos días");
        assertEquals("REVISAR", x.estado());
        assertTrue(x.detalle().contains("Técnico B: 0 días (lo normal, 5)"), x.detalle());
        assertEquals("REVISAR", c.get(0).estado());          // los REVISAR primero
    }

    @Test void otroSinComentario() {
        List<FilaTrabajo> f = new ArrayList<>();
        for (int i = 0; i < 5; i++) f.add(fila('R', 1, imeiNuevo(), LocalDateTime.of(2026, 12, 14, 10, i), "otroi13", null));
        var c = Controles.calcular(foto(AHORA, List.of(A), f));
        assertEquals("REVISAR", de(c, "«Otro» sin comentario").estado());
    }

    @Test void yaNoHayControlDeNoCuenta() {
        var f = foto(AHORA, List.of(A), List.of());
        assertTrue(Controles.calcular(f).stream().noneMatch(c -> c.control().contains("No cuenta")));
    }

    @Test void elApoyoNoDisparaMuchosMenosDias() {
        var y = new TecnicoEst(2, "Apoyo Y", Papel.APOYO);
        List<FilaTrabajo> f = new ArrayList<>(baterias(1, LocalDate.of(2026, 10, 12), LocalDate.of(2026, 12, 15), 5));
        f.addAll(baterias(2, LocalDate.of(2026, 10, 12), LocalDate.of(2026, 12, 7), 5));
        assertEquals("OK", de(Controles.calcular(foto(AHORA, List.of(A, y), f)), "Técnicos con muchos menos días").estado());
    }

    @Test void diasLaborablesSinTrabajoYFestivos() {
        List<FilaTrabajo> f = new ArrayList<>(baterias(1, LocalDate.of(2026, 10, 19), LocalDate.of(2026, 12, 15), 3));
        f.removeIf(x -> x.cierre().toLocalDate().equals(LocalDate.of(2026, 12, 9)));            // un miércoles sin nada
        f.add(r(1, imeiNuevo(), LocalDateTime.of(2026, 12, 8, 10, 0), "bati13"));                // trabajo en festivo
        var c = Controles.calcular(foto(AHORA, List.of(A), f, Map.of(LocalDate.of(2026, 12, 8), "Inmaculada Concepcion"), Map.of()));
        var sin = de(c, "Días laborables sin trabajo");
        assertEquals("REVISAR", sin.estado());
        assertTrue(sin.detalle().contains("09-12-2026"), sin.detalle());
        var fes = de(c, "Trabajo en festivo");
        assertEquals("OK", fes.estado());
        assertTrue(fes.detalle().contains("08-12-2026"), fes.detalle());
    }

    @Test void imeiNoValidoYTrabajosSinPiezas() {
        List<FilaTrabajo> f = new ArrayList<>(baterias(1, LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 15), 10));
        f.add(r(1, "123", LocalDateTime.of(2026, 12, 14, 12, 0), "bati13"));
        f.add(fila('R', 1, imeiNuevo(), LocalDateTime.of(2026, 12, 14, 12, 0), null, null));
        var c = Controles.calcular(foto(AHORA, List.of(A), f));
        assertEquals("REVISAR", de(c, "Piezas sin IMEI válido").estado());     // 1 de 21 baterías: 4,8 %, pasa del 2 %
        assertEquals("1", de(c, "Trabajos cerrados sin piezas").valor());
    }

    @Test void unTecnicoInactivoNoDisparaMuchosMenosDias() {
        var b = new TecnicoEst(2, "Técnico B", Papel.TALLER, false);        // se fue la semana pasada
        List<FilaTrabajo> f = new ArrayList<>(baterias(1, LocalDate.of(2026, 10, 12), LocalDate.of(2026, 12, 15), 5));
        f.addAll(baterias(2, LocalDate.of(2026, 10, 12), LocalDate.of(2026, 12, 7), 5));
        var x = de(Controles.calcular(foto(AHORA, List.of(A, b), f)), "Técnicos con muchos menos días");
        assertEquals("OK", x.estado());
    }
}
