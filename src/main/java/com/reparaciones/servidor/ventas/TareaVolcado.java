package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.nsys.ImportadorNsys;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** Cada 20 s, una pasada del {@link Volcador}. Solo existe con {@code ventas.simulador.escribir=true}. */
@Component
@ConditionalOnProperty(name = "ventas.simulador.escribir", havingValue = "true")
public class TareaVolcado {

    private final Volcador volcador;

    public TareaVolcado(Volcador volcador) {
        this.volcador = volcador;
    }

    @Scheduled(initialDelay = 60_000, fixedDelay = 20_000)
    public void ejecutar() {
        volcador.pasada(LocalDateTime.now(ImportadorNsys.MADRID));
    }
}
