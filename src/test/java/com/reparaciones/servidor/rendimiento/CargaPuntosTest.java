package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Estimación por asignación y carga de hoy (spec 2026-12-17-carga-por-puntos §5.3 y §6). */
class CargaPuntosTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 16);
    static final String A = "350000000000001", B = "350000000000002", C = "350000000000003", D = "350000000000004";
    static final Map<TipoAsignacion, Double> EST = Map.of(TipoAsignacion.NORMAL, 1.14, TipoAsignacion.CHASIS, 3.38,
            TipoAsignacion.GLASS, 1.43, TipoAsignacion.PULIDO, 0.75);

    static Evento e(int tec, String imei, LocalDateTime cuando, double puntos, char clase) {
        return new Evento(tec, imei, cuando, Tarea.BATERIA, null, "x", clase, null, null, null, false, puntos);
    }

    static Asignacion abierta(String id, int tec, String imei, LocalDateTime cuando, TipoAsignacion t, boolean espera, boolean cliente) {
        return new Asignacion(id, tec, imei, cuando, null, t, espera, cliente);
    }

    @Test void tipoDeAsignacion() {
        assertEquals(TipoAsignacion.GLASS, TipoAsignacion.de("AG12", false));
        assertEquals(TipoAsignacion.PULIDO, TipoAsignacion.de("AP3", false));
        assertEquals(TipoAsignacion.CHASIS, TipoAsignacion.de("A77", true));
        assertEquals(TipoAsignacion.NORMAL, TipoAsignacion.de("A78", false));
        assertEquals('G', TipoAsignacion.GLASS.clase());
    }

    @Test void loHechoEnUnaAsignacion() {
        var a = new Asignacion("A1", 1, A, HOY.atTime(9, 0), HOY.atTime(12, 0), TipoAsignacion.NORMAL, false, false);
        var ev = List.of(
                e(1, A, HOY.atTime(10, 0), 1.0, 'R'),          // cuenta
                e(1, A, HOY.atTime(12, 0).plusSeconds(30), 0.5, 'R'), // guardado al cerrar: cuenta
                e(1, A, HOY.atTime(8, 0), 9.0, 'R'),           // antes de asignar
                e(1, A, HOY.atTime(10, 0), 9.0, 'G'),          // glass: es de otra asignación
                e(2, A, HOY.atTime(10, 0), 9.0, 'R'),          // otro técnico
                e(1, A, HOY.atTime(13, 0), 9.0, 'R'));         // después de cerrar
        assertEquals(1.5, Estimaciones.hechoEn(a, ev), 1e-9);
    }

    @Test void mediaPorTipoSinLasQueSeCerraronSinHacerNada() {
        var a1 = new Asignacion("A1", 1, A, HOY.atTime(9, 0), HOY.atTime(10, 0), TipoAsignacion.NORMAL, false, false);
        var a2 = new Asignacion("A2", 1, B, HOY.atTime(9, 0), HOY.atTime(11, 0), TipoAsignacion.NORMAL, false, false);
        var a3 = new Asignacion("A3", 1, C, HOY.atTime(9, 0), HOY.atTime(11, 0), TipoAsignacion.NORMAL, false, false);
        var ev = List.of(e(1, A, HOY.atTime(9, 30), 1.0, 'R'), e(1, B, HOY.atTime(10, 30), 2.0, 'R'));
        var m = Estimaciones.medias(List.of(a1, a2, a3), ev);
        assertEquals(1.5, m.get(TipoAsignacion.NORMAL).media(), 1e-9);
        assertEquals(2, m.get(TipoAsignacion.NORMAL).casos());
        assertFalse(m.containsKey(TipoAsignacion.CHASIS));
    }

    @Test void cargaDeHoyConVerdeYLoQueQueda() {
        var ev = List.of(
                e(1, A, HOY.atTime(9, 30), 1.0, 'R'),                  // asignación ya cerrada hoy
                e(1, B, HOY.atTime(10, 0), 1.0, 'R'),                  // de la abierta B
                e(1, D, HOY.minusDays(1).atTime(10, 0), 5.0, 'R'));    // ayer: no es verde de hoy
        var abiertas = List.of(
                abierta("A2", 1, B, HOY.atTime(9, 0), TipoAsignacion.NORMAL, false, false),   // queda 0,14
                abierta("A3", 1, C, HOY.atTime(9, 0), TipoAsignacion.NORMAL, true, false),    // en espera: 0
                abierta("A4", 1, D, HOY.minusDays(1).atTime(9, 0), TipoAsignacion.CHASIS, false, false)); // 3,38 − 5 → 0
        var f = CargaPuntos.calcular(HOY, ev, abiertas, EST, Map.of(1, 18.0), null).get(1);
        assertEquals(2.0, f.hecho(), 1e-9);
        assertEquals(0.14, f.pendiente(), 1e-9);
        assertEquals(18.0, f.cien(), 1e-9);
        assertEquals(2.0 / 18 * 100, f.pctHecho(), 1e-9);
        assertEquals(0.14 / 18 * 100, f.pctPendiente(), 1e-9);
    }

    @Test void laDeArribaNuncaQuedaPorDebajoDeLaVerde() {
        var ev = List.of(e(1, B, HOY.atTime(10, 0), 3.0, 'R'));
        var abiertas = List.of(abierta("A2", 1, B, HOY.atTime(9, 0), TipoAsignacion.NORMAL, false, false));
        var f = CargaPuntos.calcular(HOY, ev, abiertas, EST, Map.of(1, 18.0), null).get(1);
        assertEquals(3.0, f.hecho(), 1e-9);
        assertEquals(0, f.pendiente(), 1e-9);
    }

    @Test void alcancePedidosSoloConCliente() {
        var ev = List.of(e(1, A, HOY.atTime(9, 30), 1.0, 'R'), e(1, B, HOY.atTime(9, 30), 2.0, 'R'));
        var abiertas = List.of(abierta("A5", 1, C, HOY.atTime(9, 0), TipoAsignacion.NORMAL, false, true),
                abierta("A6", 1, D, HOY.atTime(9, 0), TipoAsignacion.NORMAL, false, false));
        var f = CargaPuntos.calcular(HOY, ev, abiertas, EST, Map.of(1, 18.0), Set.of(A, C)::contains).get(1);
        assertEquals(1.0, f.hecho(), 1e-9);
        assertEquals(1.14, f.pendiente(), 1e-9);
    }

    @Test void sinCienElPorcentajeEsCeroYSaleTodoTecnicoDelMapa() {
        var m = CargaPuntos.calcular(HOY, List.of(e(1, A, HOY.atTime(9, 30), 1.0, 'R')), List.of(), EST,
                Map.of(1, 0.0, 2, 18.0), null);
        assertEquals(0, m.get(1).pctHecho(), 1e-9);
        assertEquals(1.0, m.get(1).hecho(), 1e-9);
        assertEquals(0, m.get(2).hecho(), 1e-9);
    }

    static Evento t(int tec, String imei, LocalDateTime cuando, Tarea tarea) {
        return new Evento(tec, imei, cuando, tarea, null, "x", 'R', null, null, null, false, 0);
    }

    /** 1.20.0 (spec 2026-12-28-salida-del-dia §8.2.3): lo hecho hoy por pieza o tarea, en la misma pasada que los puntos. */
    @Test void loHechoHoyPorPiezaOTareaPorTecnicoYAlcance() {
        var ev = List.of(
                t(1, A, HOY.atTime(9, 0), Tarea.BATERIA),
                t(1, A, HOY.atTime(9, 5), Tarea.CHASIS),
                t(1, B, HOY.atTime(10, 0), Tarea.BATERIA),
                t(1, C, HOY.minusDays(1).atTime(10, 0), Tarea.PANTALLA),   // ayer: no cuenta
                t(2, A, HOY.atTime(11, 0), Tarea.GLASS),                    // otro técnico
                t(3, A, HOY.atTime(11, 0), Tarea.GLASS));                   // no está en el panel (inactivo)
        var total = CargaPuntos.calcular(HOY, ev, List.of(), EST, Map.of(1, 18.0, 2, 18.0), null);
        assertEquals(List.of(new TareaHecha("Batería", 2, null), new TareaHecha("Chasis", 1, null)), total.get(1).tareas());
        assertEquals(List.of(new TareaHecha("Glass", 1, null)), total.get(2).tareas());
        assertFalse(total.containsKey(3));
        var pedidos = CargaPuntos.calcular(HOY, ev, List.of(), EST, Map.of(1, 18.0, 2, 18.0), Set.of(B)::contains);
        assertEquals(List.of(new TareaHecha("Batería", 1, null)), pedidos.get(1).tareas());   // solo el IMEI con cliente
        assertEquals(List.of(), pedidos.get(2).tareas());
    }

    @Test void laFilaDeSeisArgumentosVaSinRecuentos() {
        assertEquals(List.of(), new CargaPuntos.Fila(1, 0, 0, 18.0, 0, 0).tareas());
    }
}
