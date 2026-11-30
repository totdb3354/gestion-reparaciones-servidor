package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.avisos.AvisosTaller;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Canal de avisos en directo del taller (spec 2026-11-30 §3.1). Cualquier rol con sesión. Con el interruptor
 *  `avisos.en-directo.activo=false`, 204: la web se queda en el sondeo de 60 s. */
@RestController
@RequestMapping("/api")
public class EventosController {

    private final AvisosTaller avisos;

    public EventosController(AvisosTaller avisos) {
        this.avisos = avisos;
    }

    @GetMapping(path = "/eventos", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> eventos() {
        if (!avisos.activo()) return ResponseEntity.noContent().build();
        return ResponseEntity.ok()
                .header("X-Accel-Buffering", "no")
                .header(HttpHeaders.CACHE_CONTROL, "no-cache")
                .body(avisos.abrir());
    }
}
