package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** De pieza a tarea (spec §5.2; programa externo calidad/cargar.py leer_taller y limpiar_eventos). */
class TareasTest {

    static final String IMEI = "350000000000001";
    static final LocalDateTime L10 = LocalDateTime.of(2026, 12, 14, 10, 0);

    static FilaTrabajo r(String tipo, String obs) { return new FilaTrabajo("R1", 1, IMEI, L10, tipo, obs); }
    static FilaTrabajo g(String tipo, String obs) { return new FilaTrabajo("G1", 2, IMEI, L10, tipo, obs); }

    static List<Evento> ev(FilaTrabajo... filas) { return Tareas.eventos(List.of(filas)).eventos(); }

    @Test void piezasDeReparacionPorSuPrefijo() {
        var e = ev(r("bati13", null), r("chai13pro", null), r("lcdi13negraic", null), r("camtrasi12", null),
                r("faceidi11", null), r("cargi13", null), r("dgi12", null), r("tapai15negra", null));
        assertEquals(List.of(Tarea.BATERIA, Tarea.CHASIS, Tarea.PANTALLA, Tarea.CAMARA, Tarea.FACE_ID,
                Tarea.PUERTO_CARGA, Tarea.DIGITALIZADOR, Tarea.TAPA), e.stream().map(Evento::tarea).toList());
        assertEquals("i13pro", e.get(1).modelo());
    }

    @Test void elOtroSeLeePorSuTexto() {
        var e = ev(r("otroi13", "Lavado cámara"), r("otroi13", "abrir"), r("otroi13", "abrir y cerrar"),
                r("otroi13", "maq laser"), r("otroi13", "cambio altavoz"), r("otroi13", ""), r("otroi13", "pulir"),
                r("otroi13", "algo raro"));
        assertEquals(List.of(Tarea.OTRO, Tarea.ABRIR, Tarea.ABRIR_CERRAR, Tarea.LASER, Tarea.OTRO, Tarea.SIN_COMENTARIO,
                Tarea.PULIDO, Tarea.OTRO), e.stream().map(Evento::tarea).toList());
        assertEquals("lavado/limpieza", e.get(0).detalle());
        assertEquals("altavoz", e.get(4).detalle());
        assertEquals("otro: algo raro", e.get(7).detalle());
    }

    @Test void unOtroQueSoloAnotaUnaPantallaRotaNoEsTrabajo() {
        assertTrue(ev(r("otroi13", "pantalla rota")).isEmpty());
        assertTrue(ev(r("otroi13", "he roto la pantalla")).isEmpty());
        // si el texto es una tarea, la tarea cuenta aunque hable de la pantalla
        assertEquals(Tarea.ABRIR, ev(r("otroi13", "abrir, pantalla rota")).get(0).tarea());
    }

    @Test void enGlassMarcoYGlassSonCristalYElOtroEsLaserAbrirCerrarORefurbish() {
        var e = ev(g("mci14negra", null), g("gi14negra", null), g("otroi14", "maq laser"), g("otroi14", "cerrar"),
                g("otroi14", null), g("otroi14", "rota pantalla verde"));
        assertEquals(List.of(Tarea.MARCO, Tarea.GLASS, Tarea.LASER, Tarea.CERRAR, Tarea.OTRO_REFURBISH,
                Tarea.OTRO_REFURBISH), e.stream().map(Evento::tarea).toList());
    }

    @Test void elPulidoEsUnTrabajoP() {
        var e = ev(new FilaTrabajo("P1", 3, IMEI, L10, null, null));
        assertEquals(Tarea.PULIDO, e.get(0).tarea());
        assertEquals('P', e.get(0).clase());
    }

    @Test void imeiNoValidoYTrabajosSinPiezasNoSonEventos() {
        var res = Tareas.eventos(List.of(new FilaTrabajo("R1", 1, "1234", L10, "bati13", null),
                new FilaTrabajo("R2", 1, IMEI, L10, null, null)));
        assertTrue(res.eventos().isEmpty());
        assertEquals(1, res.imeiNoValido().size());
        assertEquals(1, res.sinPiezas().size());
    }

    @Test void laMismaPiezaElMismoDiaCuentaUnaVez() {
        var res = Tareas.eventos(List.of(r("bati13", null), new FilaTrabajo("R2", 1, IMEI, L10.plusHours(2), "bati13", null)));
        assertEquals(1, res.eventos().size());
        assertEquals(1, res.duplicadosQuitados());
    }

    @Test void pulirEnUnaReparacionNoCuentaSiEseDiaHayPulido() {
        var res = Tareas.eventos(List.of(r("otroi13", "pulir"), new FilaTrabajo("P1", 3, IMEI, L10, null, null)));
        assertEquals(List.of(Tarea.PULIDO), res.eventos().stream().map(Evento::tarea).toList());
        assertEquals(1, res.pulirRepetidos());
    }

    @Test void piezaEscritaALaManoSeLeeComoSuTarea() {
        var e = ev(r("maq laser", null), r("abrir tapa", null), r("lavado cam", null), r("pulir x", null),
                g("abrir tapa", null));
        assertEquals(List.of(Tarea.LASER, Tarea.ABRIR, Tarea.OTRO, Tarea.PULIDO, Tarea.ABRIR),
                e.stream().map(Evento::tarea).toList());
        assertEquals("lavado/limpieza", e.get(2).detalle());
    }

    @Test void unOtroQueSoloAnotaPantallaRotaNoCuentaComoIMEIMalo() {
        var res = Tareas.eventos(List.of(new FilaTrabajo("R1", 1, "123", L10, "otroi13", "pantalla rota")));
        assertTrue(res.eventos().isEmpty());
        assertTrue(res.imeiNoValido().isEmpty());
    }

    @Test void lamismaPiezaEnDosDiasOEnDosTecnicosCuentaDos() {
        var dosDias = ev(r("bati13", null), new FilaTrabajo("R2", 1, IMEI, L10.plusDays(1), "bati13", null));
        assertEquals(2, dosDias.size());
        var dosTecnicos = ev(r("bati13", null), new FilaTrabajo("R2", 2, IMEI, L10, "bati13", null));
        assertEquals(2, dosTecnicos.size());
    }

    @Test void piezasDeDosCaracteresOMenosNoCuentan() {
        assertTrue(ev(r("ab", null)).isEmpty());
    }
}
