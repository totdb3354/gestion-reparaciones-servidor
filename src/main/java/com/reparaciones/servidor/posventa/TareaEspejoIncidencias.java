package com.reparaciones.servidor.posventa;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Cada 30 minutos, una pasada de importación del espejo de incidencias. Solo existe con incidencias.espejo.activo=true. */
@Component
@ConditionalOnProperty(name = "incidencias.espejo.activo", havingValue = "true")
public class TareaEspejoIncidencias {

    private final ImportadorIncidencias importador;

    public TareaEspejoIncidencias(ImportadorIncidencias importador) {
        this.importador = importador;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 1_800_000)
    public void ejecutar() {
        importador.pasada();
    }
}
