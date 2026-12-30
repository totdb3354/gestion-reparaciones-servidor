package com.reparaciones.servidor.avisos;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Avisos en directo del taller (spec 2026-11-30): los canales SSE abiertos (uno por pestaña) y el aviso
 *  «taller-cambiado», sin datos, agrupado en ventanas de {@value #VENTANA_MS} ms. Los envíos van en un hilo propio,
 *  nunca en el de la petición que escribió: un cliente lento no retrasa ninguna respuesta. */
@Service
public class AvisosTaller {

    private static final Logger log = LoggerFactory.getLogger(AvisosTaller.class);

    public static final String EVENTO = "taller-cambiado";
    /** El servidor cierra cada canal a los 10 min; la web reconecta con su token vigente (un usuario desactivado o con la
     *  sesión caducada se queda fuera ahí). */
    static final long VIDA_MS = 600_000;
    /** Comentario SSE para que ni nginx ni la red corten un canal en silencio. */
    static final long LATIDO_MS = 25_000;
    static final long VENTANA_MS = 500;

    private final Set<SseEmitter> emisores = ConcurrentHashMap.newKeySet();
    private final List<Runnable> antes = new CopyOnWriteArrayList<>();
    private final AtomicBoolean pendiente = new AtomicBoolean();
    private final ScheduledExecutorService planificador;
    private final boolean activo;

    @Autowired
    public AvisosTaller(@Value("${avisos.en-directo.activo:true}") boolean activo) {
        this(activo, Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "avisos-taller");
            t.setDaemon(true);
            return t;
        }));
        if (activo) planificador.scheduleAtFixedRate(this::latir, LATIDO_MS, LATIDO_MS, TimeUnit.MILLISECONDS);
    }

    /** Para tests: no programa el latido. */
    AvisosTaller(boolean activo, ScheduledExecutorService planificador) {
        this.activo = activo;
        this.planificador = planificador;
    }

    public boolean activo() {
        return activo;
    }

    public int conectados() {
        return emisores.size();
    }

    /** Un canal nuevo, ya registrado; sale del registro al completarse, caducar o fallar. */
    public SseEmitter abrir() {
        SseEmitter e = crearEmisor();
        // Primera escritura: vacía las cabeceras (nginx, proxies) sin esperar al primer aviso o latido.
        try {
            e.send(SseEmitter.event().comment("ok"));
        } catch (IOException | IllegalStateException ex) {
            // Antes de initialize() el emisor lo guarda y sale al inicializarse.
        }
        emisores.add(e);
        e.onCompletion(() -> emisores.remove(e));
        e.onTimeout(() -> {
            emisores.remove(e);
            e.complete();
        });
        e.onError(t -> emisores.remove(e));
        return e;
    }

    protected SseEmitter crearEmisor() {
        return new SseEmitter(VIDA_MS);
    }

    /** Lo que hay que hacer en cada cambio antes de avisar, esté o no activo el canal (olvidar lo calculado). No debe lanzar. */
    public void antesDeAvisar(Runnable accion) {
        antes.add(accion);
    }

    /** Algo del taller ha cambiado. Desde cualquier hilo, sin bloquear: lo que llegue en {@value #VENTANA_MS} ms sale en un
     *  único aviso. Lo de {@link #antesDeAvisar} corre aquí mismo en cada cambio, también con el canal apagado. */
    public void avisarCambio() {
        for (Runnable accion : antes) {
            try {
                accion.run();
            } catch (RuntimeException ex) {
                log.warn("Falló lo que va antes del aviso del taller", ex);
            }
        }
        if (!activo) return;
        if (pendiente.compareAndSet(false, true)) {
            try {
                planificador.schedule(this::emitir, VENTANA_MS, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException ex) {
                // Planificador parado (apagado): corre en el hilo de una petición, nunca debe lanzar.
                pendiente.set(false);
            }
        }
    }

    void emitir() {
        pendiente.set(false);
        enviarATodos(() -> SseEmitter.event().name(EVENTO).data(""));
    }

    void latir() {
        enviarATodos(() -> SseEmitter.event().comment("ping"));
    }

    private void enviarATodos(Supplier<SseEmitter.SseEventBuilder> evento) {
        for (SseEmitter e : emisores) {
            try {
                e.send(evento.get());
            } catch (IOException | RuntimeException ex) {
                // El cliente se fue (pestaña cerrada, red caída) o el emisor ya estaba completado.
                emisores.remove(e);
                log.debug("Canal de avisos cerrado al enviar: {}", ex.toString());
            }
        }
    }

    @PreDestroy
    void parar() {
        planificador.shutdownNow();
        // Con Spring Boot >= 3.4 (apagado ordenado por defecto) las peticiones SSE abiertas retrasarían el apagado: entonces completar los emisores en un SmartLifecycle.stop().
        emisores.forEach(e -> {
            try {
                e.complete();
            } catch (RuntimeException ex) {
                log.debug("No se pudo completar un canal al parar", ex);
            }
        });
        emisores.clear();
    }
}
