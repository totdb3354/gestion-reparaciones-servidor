package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.TrabajoAbierto;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/** Lo que acompaña al motivo del aviso de un IMEI (spec 2026-11-24 §3). sim: ESIM (el móvil es eSIM y el pedido no), SIM_FISICA
 *  (al revés) o null. na: el grado que cuenta es n/a. ms: es un Ms. dato: lo que es el móvil para el motivo (modelo, capacidad,
 *  color o grado). trabajos: las asignaciones abiertas (quién lo tiene), con cualquier motivo. color (1.5.5): el color del móvil
 *  cuando, además del motivo, tampoco es del color del pedido (un C sin reparar de otro color); null si no. */
public record DetalleAviso(@Schema(nullable = true) String sim, boolean na, boolean ms, @Schema(nullable = true) String dato,
                           List<TrabajoAbierto> trabajos, @Schema(nullable = true) String color) {

    public DetalleAviso {
        trabajos = trabajos == null ? List.of() : List.copyOf(trabajos);
    }

    public DetalleAviso(String sim, boolean na, boolean ms, String dato, List<TrabajoAbierto> trabajos) {
        this(sim, na, ms, dato, trabajos, null);
    }

    /** null si no hay nada que decir. */
    static DetalleAviso de(String sim, boolean na, boolean ms, String dato, List<TrabajoAbierto> trabajos) {
        return de(sim, na, ms, dato, trabajos, null);
    }

    /** null si no hay nada que decir. */
    static DetalleAviso de(String sim, boolean na, boolean ms, String dato, List<TrabajoAbierto> trabajos, String color) {
        boolean vacio = sim == null && !na && !ms && dato == null && color == null && (trabajos == null || trabajos.isEmpty());
        return vacio ? null : new DetalleAviso(sim, na, ms, dato, trabajos, color);
    }

    /** Lo que queda al validar el SKU: la SIM, el n/a, el Ms y quién lo tiene se siguen viendo; el dato del motivo y el color no
     *  (los dos son del aviso de SKU que se ha dado por bueno). */
    DetalleAviso validado() {
        return de(sim, na, ms, null, trabajos, null);
    }
}
