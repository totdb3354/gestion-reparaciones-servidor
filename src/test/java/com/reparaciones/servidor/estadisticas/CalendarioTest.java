package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Periodos como el programa externo (indicadores.periodos), con semanas de lunes a domingo (spec §4.1). */
class CalendarioTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 15);      // martes
    static final Calendario C = new Calendario(HOY, List.of(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 12),
            LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 10)));

    @Test void dias() {
        var d = C.de(Calendario.Tipo.DIA);
        assertEquals(List.of("dia:2026-12-15", "dia:2026-12-14", "dia:2026-12-12", "dia:2026-12-11", "dia:2026-12-10"),
                d.stream().map(Calendario.Periodo::id).toList());
        assertEquals("Hoy, martes 15 de diciembre", d.get(0).etiqueta());
        assertTrue(d.get(0).enCurso());
        assertEquals("Lunes 14 de diciembre", d.get(1).etiqueta());
    }

    @Test void ultimos7DiasYSuAnterior() {
        var p = C.buscar("ult7").orElseThrow();
        assertEquals(LocalDate.of(2026, 12, 9), p.desde());
        assertEquals("Últimos 7 días (9-dic a 15-dic)", p.etiqueta());
        var a = C.anterior(p).orElseThrow();
        assertEquals(LocalDate.of(2026, 12, 2), a.desde());
        assertEquals(LocalDate.of(2026, 12, 8), a.hasta());
    }

    @Test void semanasDeLunesADomingoYLaEnCursoHastaHoy() {
        var s = C.de(Calendario.Tipo.SEMANA);
        assertEquals(26, s.size());
        assertEquals("semana:2026-12-14", s.get(0).id());
        assertEquals(HOY, s.get(0).hasta());
        assertTrue(s.get(0).enCurso());
        assertEquals("Semana del 14-dic al 20-dic (en curso)", s.get(0).etiqueta());
        assertEquals(LocalDate.of(2026, 6, 22), s.get(25).desde());
        assertEquals("semana:2026-12-07", C.anterior(s.get(0)).orElseThrow().id());
    }

    @Test void bloquesDeDosSemanas() {
        var b = C.de(Calendario.Tipo.BLOQUE);
        assertEquals("bloque:2026-12-07", b.get(0).id());
        assertEquals(HOY, b.get(0).hasta());
        assertEquals("Bloque del 7-dic al 20-dic (en curso)", b.get(0).etiqueta());
        assertEquals(LocalDate.of(2026, 11, 23), b.get(1).desde());
        assertEquals(LocalDate.of(2026, 12, 6), b.get(1).hasta());
    }

    @Test void mesesDesdeQueEmpiezaElErp() {
        var m = C.de(Calendario.Tipo.MES);
        assertEquals("mes:2026-12", m.get(0).id());
        assertEquals("Diciembre de 2026 (en curso)", m.get(0).etiqueta());
        var junio = m.get(m.size() - 1);
        assertEquals("mes:2026-06", junio.id());
        assertTrue(junio.incompleto());
        assertEquals("Junio de 2026 (incompleto: el ERP empieza el 11/06/2026)", junio.etiqueta());
    }

    @Test void seisMeses() {
        var p = C.seisMeses();
        assertEquals(LocalDate.of(2026, 6, 22), p.desde());
        assertEquals(HOY, p.hasta());
        assertFalse(p.incompleto());
    }

    @Test void ultimasParaLasEvoluciones() {
        var u = C.ultimas(Calendario.Tipo.SEMANA, 8);
        assertEquals(8, u.size());
        assertEquals("semana:2026-12-14", u.get(7).id());
    }

    @Test void volumenMinimo() {
        assertEquals(2, Calendario.minJornadas(Calendario.Tipo.SEMANA), 1e-9);
        assertEquals(20, Calendario.minJornadas(Calendario.Tipo.ULT6M), 1e-9);
        assertEquals(0.5, Calendario.minJornadas(Calendario.Tipo.DIA), 1e-9);
    }
}
