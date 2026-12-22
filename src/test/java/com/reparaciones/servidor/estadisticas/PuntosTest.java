package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Valoración v7 (spec §5.4; programa externo modelo.puntos_y_jornadas, modelo.combinar_tareas; VALORACION_V7.md §3). */
class PuntosTest {

    static final Valores V = Valores.v7();
    static final LocalDateTime LUN = LocalDateTime.of(2026, 12, 14, 10, 0);

    static Evento e(int tec, String imei, LocalDateTime cuando, Tarea t) {
        return new Evento(tec, imei, cuando, t, t == Tarea.OTRO ? "lavado/limpieza" : null, "x", 'R', null, null, null, false, 0);
    }

    static double total(Evento... ev) {
        var conRep = Reparaciones.asignar(List.of(ev), V.unionDias());
        return Puntos.calcular(conRep, V).stream().mapToDouble(Evento::puntos).sum();
    }

    static final String A = "350000000000001";

    @Test void bateriaSola() { assertEquals(1.0, total(e(1, A, LUN, Tarea.BATERIA)), 1e-9); }

    @Test void bateriaYPantallaLaDeMasValorEnteraYLaOtraALaMitad() {
        assertEquals(2.0, total(e(1, A, LUN, Tarea.BATERIA), e(1, A, LUN, Tarea.PANTALLA)), 1e-9);
    }

    @Test void chasisYBateriaSoloSumaUnCuarto() {
        assertEquals(3.25, total(e(1, A, LUN, Tarea.CHASIS), e(1, A, LUN, Tarea.BATERIA)), 1e-9);
    }

    @Test void laTapaConChasisNoSuma() {
        assertEquals(3.0, total(e(1, A, LUN, Tarea.CHASIS), e(1, A, LUN, Tarea.TAPA)), 1e-9);
    }

    @Test void laTapaConChasisYPantallaNoSuma() {
        // chasis 3 entero + pantalla 1,5 × 0,5; la tapa, 0
        assertEquals(3.75, total(e(1, A, LUN, Tarea.PANTALLA), e(1, A, LUN, Tarea.CHASIS), e(1, A, LUN, Tarea.TAPA)), 1e-9);
    }

    @Test void laTapaConChasisNoSumaAunqueElChasisNoSeaLoQueMasVale() {
        var m = new java.util.HashMap<>(V.mapa());
        m.put("pantalla", 4.0);  // la pantalla por encima del chasis: antes la tapa iba × 0,5
        Valores v = new Valores(m);
        var ev = Reparaciones.asignar(List.of(e(1, A, LUN, Tarea.PANTALLA), e(1, A, LUN, Tarea.CHASIS),
                e(1, A, LUN, Tarea.TAPA)), v.unionDias());
        var out = Puntos.calcular(ev, v);
        assertEquals(0.0, out.stream().filter(x -> x.tarea() == Tarea.TAPA).mapToDouble(Evento::puntos).sum(), 1e-9);
    }

    @Test void chasisBateriaYTapaSoloSumaElCuartoDeLaBateria() {
        assertEquals(3.25, total(e(1, A, LUN, Tarea.CHASIS), e(1, A, LUN, Tarea.BATERIA), e(1, A, LUN, Tarea.TAPA)), 1e-9);
    }

    @Test void laTapaSinChasisSumaComoSiempre() {
        assertEquals(1.0, total(e(1, A, LUN, Tarea.TAPA)), 1e-9);
        assertEquals(1.5, total(e(1, A, LUN, Tarea.BATERIA), e(1, A, LUN, Tarea.TAPA)), 1e-9);
    }

    @Test void bateriaYLavado() {
        assertEquals(1.75, total(e(1, A, LUN, Tarea.BATERIA), e(1, A, LUN, Tarea.OTRO)), 1e-9);
    }

    @Test void chasisPantallaYTresOtrosLlegaAlMaximoDeCuatro() {
        assertEquals(4.0, total(e(1, A, LUN, Tarea.CHASIS), e(1, A, LUN, Tarea.PANTALLA), e(1, A, LUN, Tarea.OTRO),
                e(1, A, LUN, Tarea.OTRO), e(1, A, LUN, Tarea.OTRO)), 1e-9);
    }

    @Test void losOtroNoPasanDeUnoYMedio() {
        assertEquals(1.5, total(e(1, A, LUN, Tarea.OTRO), e(1, A, LUN, Tarea.OTRO), e(1, A, LUN, Tarea.OTRO)), 1e-9);
    }

    @Test void abrirYCerrarSolosValenTresCuartos() {
        assertEquals(0.75, total(e(1, A, LUN, Tarea.ABRIR), e(1, A, LUN.plusHours(3), Tarea.CERRAR)), 1e-9);
        assertEquals(0.75, total(e(1, A, LUN, Tarea.ABRIR_CERRAR)), 1e-9);
        assertEquals(0.75, total(e(1, A, LUN, Tarea.ABRIR_CERRAR), e(1, A, LUN, Tarea.ABRIR_CERRAR)), 1e-9);   // máximo
    }

    @Test void abrirHoyYBateriaMananaEsUnaReparacionYLaAperturaNoSePaga() {
        assertEquals(1.0, total(e(1, A, LUN, Tarea.ABRIR), e(1, A, LUN.plusDays(1), Tarea.BATERIA)), 1e-9);
    }

    @Test void elLaserNoAnulaAbrirNiCerrar() {
        assertEquals(0.375 + 0.25, total(e(1, A, LUN, Tarea.ABRIR), e(1, A, LUN, Tarea.LASER)), 1e-9);
    }

    @Test void conPantallaAbrirNoSePaga() {
        assertEquals(1.5, total(e(1, A, LUN, Tarea.ABRIR), e(1, A, LUN, Tarea.PANTALLA)), 1e-9);
    }

    @Test void cadaTecnicoTieneSuReparacion() {
        // dos técnicos en el mismo teléfono: abrir de uno y batería del otro no se juntan
        assertEquals(0.375 + 1.0, total(e(1, A, LUN, Tarea.ABRIR), e(2, A, LUN, Tarea.BATERIA)), 1e-9);
    }

    @Test void masDeTresDiasDeHuecoSonDosReparaciones() {
        var ev = Reparaciones.asignar(List.of(e(1, A, LUN, Tarea.BATERIA), e(1, A, LUN.plusDays(4), Tarea.BATERIA)), 3);
        assertNotEquals(ev.get(0).repTec(), ev.get(1).repTec());
        var ev2 = Reparaciones.asignar(List.of(e(1, A, LUN, Tarea.BATERIA), e(1, A, LUN.plusDays(3), Tarea.BATERIA)), 3);
        assertEquals(ev2.get(0).repTec(), ev2.get(1).repTec());
        assertEquals("1|" + A + "|2026-12-14", ev2.get(1).repTec());
        assertEquals(A + "|2026-12-14", ev2.get(1).repTel());
    }

    @Test void laReparacionDelTelefonoJuntaATodosLosTecnicos() {
        var ev = Reparaciones.asignar(List.of(e(1, A, LUN, Tarea.ABRIR), e(2, A, LUN.plusDays(1), Tarea.GLASS)), 3);
        assertEquals(ev.get(0).repTel(), ev.get(1).repTel());
        assertNotEquals(ev.get(0).repTec(), ev.get(1).repTec());
    }

    @Test void conservaElOrden() {
        List<Evento> ev = new ArrayList<>(List.of(e(2, A, LUN, Tarea.CHASIS), e(1, A, LUN, Tarea.BATERIA)));
        var out = Puntos.calcular(Reparaciones.asignar(ev, 3), V);
        assertEquals(Tarea.CHASIS, out.get(0).tarea());
        assertEquals(3.0, out.get(0).puntos(), 1e-9);
    }
}
