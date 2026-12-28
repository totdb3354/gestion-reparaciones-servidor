package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.FilaTrabajo;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.estadisticas.Tareas;
import com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** «Hecho hoy» de la burbuja del panel (spec 2026-12-28-salida-del-dia §8.2.4): etiquetas, agrupación, orden y detalle. */
class HechoPorTareaTest {

    static final LocalDateTime HOY = LocalDateTime.of(2026, 12, 28, 10, 0);

    static Evento ev(Tarea t, String detalle) {
        return new Evento(1, "350000000000001", HOY, t, detalle, "x", 'R', null, null, null, false, 0);
    }

    @Test void unaLineaPorPiezaOTareaEnElOrdenFijoNoPorCantidad() {
        var l = HechoPorTarea.lineas(List.of(ev(Tarea.LASER, null), ev(Tarea.CHASIS, null), ev(Tarea.BATERIA, null),
                ev(Tarea.CHASIS, null), ev(Tarea.GLASS, null), ev(Tarea.BATERIA, null), ev(Tarea.BATERIA, null),
                ev(Tarea.CHASIS, null), ev(Tarea.CHASIS, null)));
        assertEquals(List.of(
                new TareaHecha("Batería", 3, null),
                new TareaHecha("Chasis", 4, null),
                new TareaHecha("Glass", 1, null),
                new TareaHecha("Láser", 1, null)), l);
    }

    @Test void abrirYCerrarPulidoYLosTresOtroVanJuntosYCuentanAunqueDenCeroPuntos() {
        var l = HechoPorTarea.lineas(List.of(ev(Tarea.ABRIR, null), ev(Tarea.CERRAR, null), ev(Tarea.ABRIR_CERRAR, null),
                ev(Tarea.PULIDO, null), ev(Tarea.PULIR, null),
                ev(Tarea.OTRO, "altavoz"), ev(Tarea.SIN_COMENTARIO, null), ev(Tarea.OTRO_REFURBISH, null)));
        assertEquals(List.of(
                new TareaHecha("Pulido", 2, null),
                new TareaHecha("Abrir y cerrar", 3, null),
                new TareaHecha("Otro", 3, "altavoz")), l);
    }

    @Test void elDetalleDeOtroSinTextoLibreNiPiezaDesconocidaSinRepetirYEnOrden() {
        var l = HechoPorTarea.lineas(List.of(ev(Tarea.OTRO, "lavado/limpieza"), ev(Tarea.OTRO, "altavoz"),
                ev(Tarea.OTRO, "altavoz"), ev(Tarea.OTRO, "otro: cambio de tornillo"), ev(Tarea.OTRO, "pieza desconocida")));
        assertEquals(List.of(new TareaHecha("Otro", 5, "altavoz, lavado/limpieza")), l);
        assertEquals(List.of(new TareaHecha("Otro", 1, null)), HechoPorTarea.lineas(List.of(ev(Tarea.OTRO, "otro: algo"))));
    }

    /** Desde las filas del ERP: el texto libre que no se reconoce y la pieza desconocida cuentan, pero su detalle no sale. */
    @Test void elTextoLibreDeUnOtroYLaPiezaDesconocidaNoSalenEnElDetalle() {
        var eventos = Tareas.eventos(List.of(
                new FilaTrabajo("R1", 1, "350000000000001", HOY, "otroi13", "cambio de tornillo"),
                new FilaTrabajo("R2", 1, "350000000000002", HOY, "zzi13", null))).eventos();
        assertEquals(List.of("otro: cambio de tornillo", "pieza desconocida"), eventos.stream().map(Evento::detalle).toList());
        assertEquals(List.of(new TareaHecha("Otro", 2, null)), HechoPorTarea.lineas(eventos));
    }

    @Test void sinEventosNoHayLineas() {
        assertEquals(List.of(), HechoPorTarea.lineas(List.of()));
    }

    @Test void todaTareaTieneEtiquetaYSuEtiquetaEstaEnElOrden() {
        for (Tarea t : Tarea.values()) {
            assertNotNull(HechoPorTarea.ETIQUETA.get(t), t.name());
            assertTrue(HechoPorTarea.ORDEN.contains(HechoPorTarea.ETIQUETA.get(t)), t.name());
        }
        assertEquals(14, HechoPorTarea.ORDEN.size());
    }
}
