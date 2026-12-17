package com.reparaciones.servidor.rendimiento;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Cada hora: la base del mes (calibración, nivel y objetivo) si falta, y la estimación del día si falta (spec §4). La primera
 *  vuelta, tres minutos después de arrancar: tras desplegar deja la base inicial sola. */
@Component
public class TareaRendimiento {

    private final RendimientoService servicio;

    public TareaRendimiento(RendimientoService servicio) {
        this.servicio = servicio;
    }

    @Scheduled(initialDelay = 180_000, fixedDelay = 3_600_000)
    public void ejecutar() {
        servicio.tareaHoraria();
    }
}
