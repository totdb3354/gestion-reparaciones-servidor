package com.reparaciones.servidor.rendimiento;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Cada hora: el cierre de los días que falten (spec 2026-12-29-progreso-tecnicos §3.1), la base del mes (igualación de glass,
 *  nivel y objetivo) si falta, y la estimación del día si falta (spec §4). El cierre va antes que nada: el día 1 hay que cerrar el
 *  último del mes con la tabla de puntos de ese mes. La primera vuelta, tres minutos después de arrancar: tras desplegar deja la
 *  base inicial sola. */
@Component
@ConditionalOnProperty(name = "rendimiento.tarea.activa", havingValue = "true", matchIfMissing = true)
public class TareaRendimiento {

    private final CierreDias cierre;
    private final RendimientoService servicio;

    public TareaRendimiento(CierreDias cierre, RendimientoService servicio) {
        this.cierre = cierre;
        this.servicio = servicio;
    }

    @Scheduled(initialDelay = 180_000, fixedDelay = 3_600_000)
    public void ejecutar() {
        try {
            cierre.cerrarPendientes();
        } finally {
            servicio.tareaHoraria();   // pase lo que pase con el cierre: sin ella el taller se queda sin objetivos del mes
        }
    }
}
