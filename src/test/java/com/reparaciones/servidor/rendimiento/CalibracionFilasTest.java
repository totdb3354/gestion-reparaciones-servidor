package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Tarea;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Calibración de los puntos por fila (spec 2026-12-17-carga-por-puntos §10.1). */
class CalibracionFilasTest {

    static final LocalDate HASTA = LocalDate.of(2026, 12, 16);
    static int imei = 0;

    static Evento e(int tec, LocalDateTime cuando, Tarea t, char clase, boolean extra) {
        return new Evento(tec, String.valueOf(350000000000000L + imei), cuando, t, null, "x", clase, null, null, null, extra, 0);
    }

    /** Para cada técnico y cada uno de los días, {@code porDia} teléfonos con solo {@code t}, separados {@code min} minutos. */
    static List<Evento> serie(Set<Integer> tecs, int dias, int porDia, int min, Tarea t) {
        List<Evento> out = new ArrayList<>();
        for (int tec : tecs)
            for (int d = 0; d < dias; d++)
                for (int i = 0; i < porDia; i++) {
                    imei++;
                    out.add(e(tec, HASTA.minusDays(d).atTime(9, 0).plusMinutes((long) i * min), t, 'R', false));
                }
        return out;
    }

    @Test void bateriaMedidaEnVeinteMinutos() {
        var m = CalibracionFilas.medir(serie(Set.of(1, 2), 3, 6, 20, Tarea.BATERIA), HASTA, Set.of(1, 2));
        var b = m.get("bateria");
        assertEquals(20.0, b.minutos(), 1e-9);
        assertEquals(30, b.casos());
        assertEquals(2, b.tecnicos());
        assertEquals(1.33, b.puntos(), 1e-9);
    }

    @Test void conMenosDeTreintaCasosNoSale() {
        assertFalse(CalibracionFilas.medir(serie(Set.of(1, 2), 2, 6, 20, Tarea.BATERIA), HASTA, Set.of(1, 2)).containsKey("bateria"));
    }

    @Test void conUnSoloTecnicoNoSale() {
        assertTrue(CalibracionFilas.medir(serie(Set.of(1), 8, 6, 20, Tarea.BATERIA), HASTA, Set.of(1)).isEmpty());
    }

    @Test void quienAnotaEnTandaNoCuenta() {
        List<Evento> ev = new ArrayList<>(serie(Set.of(1, 2), 3, 6, 20, Tarea.BATERIA));
        ev.addAll(serie(Set.of(3), 3, 10, 1, Tarea.BATERIA));            // todo a 1 minuto
        var b = CalibracionFilas.medir(ev, HASTA, Set.of(1, 2, 3)).get("bateria");
        assertEquals(2, b.tecnicos());
        assertEquals(20.0, b.minutos(), 1e-9);
    }

    @Test void unTelefonoConDosTareasNoMideNinguna() {
        List<Evento> ev = new ArrayList<>(serie(Set.of(1, 2), 3, 6, 20, Tarea.BATERIA));
        // a cada teléfono de batería se le añade una pantalla: ya no es «solo batería»
        List<Evento> conPantalla = new ArrayList<>();
        for (Evento x : ev) conPantalla.add(new Evento(x.idTec(), x.imei(), x.cierre().plusMinutes(1), Tarea.PANTALLA,
                null, "x", 'R', null, null, null, false, 0));
        ev.addAll(conPantalla);
        var m = CalibracionFilas.medir(ev, HASTA, Set.of(1, 2));
        assertFalse(m.containsKey("bateria"));
        assertFalse(m.containsKey("pantalla"));
    }

    @Test void elLaserNoEstorbaPeroLaHoraExtraYElGlassNoCuentan() {
        List<Evento> ev = new ArrayList<>(serie(Set.of(1, 2), 3, 6, 20, Tarea.BATERIA));
        for (Evento x : List.copyOf(ev)) ev.add(new Evento(x.idTec(), x.imei(), x.cierre(), Tarea.LASER, null, "x", 'R', null, null, null, false, 0));
        assertTrue(CalibracionFilas.medir(ev, HASTA, Set.of(1, 2)).containsKey("bateria"));
        List<Evento> extra = serie(Set.of(1, 2), 3, 6, 20, Tarea.BATERIA).stream().map(x -> x.conExtra(true)).toList();
        assertTrue(CalibracionFilas.medir(extra, HASTA, Set.of(1, 2)).isEmpty());
    }

    @Test void huecosLargosYMedianasCortasFuera() {
        assertTrue(CalibracionFilas.medir(serie(Set.of(1, 2), 3, 6, 120, Tarea.BATERIA), HASTA, Set.of(1, 2)).isEmpty());
        assertTrue(CalibracionFilas.medir(serie(Set.of(1, 2), 3, 6, 5, Tarea.BATERIA), HASTA, Set.of(1, 2)).isEmpty());
    }

    @Test void otroSeMideComoLasDemas() {
        List<Evento> ev = new ArrayList<>(serie(Set.of(1, 2), 3, 6, 18, Tarea.OTRO));
        var m = CalibracionFilas.medir(ev, HASTA, Set.of(1, 2));
        assertEquals(1.2, m.get("otro").puntos(), 1e-9);
        assertEquals(List.of("bateria", "chasis", "pantalla", "camara", "tapa", "puerto_carga", "face_id", "digitalizador",
                "otro", "pulido"), List.copyOf(CalibracionFilas.MEDIBLES.keySet()));
    }

    /** Abrir y cerrar no se miden por tiempo (22/12, preprod: un «abrir» suelto se apunta entre otros trabajos y el hueco mide
     *  el ritmo de la línea, 16,5 min, como una batería): se quedan a mano. */
    @Test void abrirYCerrarNoSeMiden() {
        List<Evento> ev = new ArrayList<>(serie(Set.of(1, 2), 3, 6, 18, Tarea.ABRIR));
        ev.addAll(serie(Set.of(3, 4), 3, 6, 18, Tarea.CERRAR));
        assertTrue(CalibracionFilas.medir(ev, HASTA, Set.of(1, 2, 3, 4)).isEmpty());
    }

    /** Con otra tarea, abrir y cerrar puntúan 0 (spec §7 regla 1): no estorban para contar el teléfono como de una sola tarea. */
    @Test void unaBateriaConAbrirYCerrarCuentaComoBateria() {
        List<Evento> ev = new ArrayList<>();
        for (Evento b : serie(Set.of(1, 2), 3, 6, 20, Tarea.BATERIA)) {
            ev.add(b);
            for (Tarea t : List.of(Tarea.ABRIR, Tarea.CERRAR, Tarea.ABRIR_CERRAR))
                ev.add(new Evento(b.idTec(), b.imei(), b.cierre(), t, null, "x", 'R', null, null, null, false, 0));
        }
        var b = CalibracionFilas.medir(ev, HASTA, Set.of(1, 2)).get("bateria");
        assertNotNull(b);
        assertEquals(20.0, b.minutos(), 1e-9);
        assertEquals(30, b.casos());
    }

    @Test void fueraDeLasTreceSemanasNoCuenta() {
        List<Evento> viejos = serie(Set.of(1, 2), 3, 6, 20, Tarea.BATERIA).stream()
                .map(x -> new Evento(x.idTec(), x.imei(), x.cierre().minusWeeks(14), x.tarea(), null, "x", 'R', null, null, null, false, 0))
                .toList();
        assertTrue(CalibracionFilas.medir(viejos, HASTA, Set.of(1, 2)).isEmpty());
    }
}
