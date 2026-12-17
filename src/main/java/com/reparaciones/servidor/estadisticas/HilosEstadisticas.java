package com.reparaciones.servidor.estadisticas;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Los hilos propios de las estadísticas: adelantan las piezas de la foto que no dependen del periodo
 * ({@link Vistas#empezarPiezas}) y hacen la agrupación por teléfono al construirla ({@link Reparaciones#asignar}).
 * <ul>
 *   <li>Pocos y fijos: entre 2 y 4 según los núcleos. Daemon y con nombre «estadisticas-N».</li>
 *   <li>La cola tiene tope ({@value #COLA}); lo que no cabe se descarta sin error. Todo lo que se manda aquí es trabajo
 *       adelantado: si no se hace, lo hace quien lo necesita (la pestaña, por {@link Foto#memo}, o quien construye la
 *       foto). Así nunca se crean más hilos ni se acumulan tareas sin fin.</li>
 *   <li>Los hilos sin trabajo se cierran solos a los 30 s. Al cerrar el contexto de Spring,
 *       {@link EstadisticasService#cerrar} los para del todo; si después se vuelve a mandar algo, se crean otros.</li>
 * </ul>
 */
final class HilosEstadisticas {

    static final int HILOS = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
    static final int COLA = 64;
    static final String NOMBRE = "estadisticas-";

    private static final AtomicInteger NUMERO = new AtomicInteger();
    private static ThreadPoolExecutor ejecutor;          // con el cerrojo de la clase

    private HilosEstadisticas() {}

    /** Manda una tarea. Si la cola está llena o los hilos se están parando, no se hace (ver la clase). */
    static void mandar(Runnable tarea) {
        ejecutor().execute(tarea);
    }

    static synchronized ThreadPoolExecutor ejecutor() {
        if (ejecutor == null || ejecutor.isShutdown()) ejecutor = nuevo();
        return ejecutor;
    }

    private static ThreadPoolExecutor nuevo() {
        ThreadFactory fabrica = r -> {
            Thread t = new Thread(r, NOMBRE + NUMERO.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
        ThreadPoolExecutor e = new ThreadPoolExecutor(HILOS, HILOS, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(COLA),
                fabrica, new ThreadPoolExecutor.DiscardPolicy());
        e.allowCoreThreadTimeOut(true);
        return e;
    }

    /** Para los hilos: lo que está en la cola se tira (quien lo necesite lo hará) y lo que está a medias se deja acabar. */
    static void apagar() {
        ThreadPoolExecutor e;
        synchronized (HilosEstadisticas.class) {
            e = ejecutor;
            ejecutor = null;
        }
        if (e == null) return;
        e.shutdownNow();
        try {
            e.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }
}
