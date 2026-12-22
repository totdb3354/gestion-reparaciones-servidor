package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import jakarta.annotation.PreDestroy;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Las piezas de la foto se adelantan en pocos hilos propios, sin repetir lo hecho y sin trabajar para una foto vieja. */
class HilosEstadisticasTest {

    /** Lo que adelanta {@link Vistas#empezarPiezas} con la foto de {@link VistasTest}: 4 piezas y el objetivo de A, B y G. */
    static final List<String> PIEZAS = List.of("controles", "ritmo", "calibracion", "anotacion", "objetivo:1", "objetivo:2", "objetivo:4");

    static Set<Thread> hilosPropios() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().startsWith(HilosEstadisticas.NOMBRE)).collect(Collectors.toSet());
    }

    static void esperar(List<Future<?>> tareas) throws Exception {
        for (Future<?> t : tareas) t.get(30, TimeUnit.SECONDS);
    }

    static void esperarQue(BooleanSupplier condicion) throws InterruptedException {
        long fin = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condicion.getAsBoolean()) {
            assertTrue(System.nanoTime() < fin, "no pasó en 10 s");
            Thread.sleep(10);
        }
    }

    @Test void lasPiezasVanEnPocosHilosPropiosDaemonYConNombre() throws Exception {
        Foto f = VistasTest.foto();
        List<Future<?>> tareas = Vistas.empezarPiezas(f);
        assertEquals(PIEZAS.size(), tareas.size());
        esperar(tareas);
        assertTrue(f.memo().keySet().containsAll(PIEZAS), f.memo().keySet().toString());

        Set<Thread> hilos = hilosPropios();
        assertFalse(hilos.isEmpty());
        assertTrue(hilos.size() <= HilosEstadisticas.HILOS, hilos.toString());
        assertTrue(hilos.stream().allMatch(Thread::isDaemon));
        assertTrue(HilosEstadisticas.HILOS >= 2 && HilosEstadisticas.HILOS <= 4);
        ThreadPoolExecutor e = HilosEstadisticas.ejecutor();
        assertEquals(HilosEstadisticas.HILOS, e.getMaximumPoolSize());
        assertTrue(e.getQueue().remainingCapacity() <= HilosEstadisticas.COLA);
    }

    @Test void noVuelveAMandarLoQueYaEstaHecho() throws Exception {
        Foto f = VistasTest.foto();
        Vistas.metodo(f);
        RitmoDelDia.calcular(f);
        assertEquals(List.of(), Vistas.empezarPiezas(f));
        Vistas.productividad(f, "semana:2026-12-07", "semana");
        assertEquals(List.of(), Vistas.empezarPiezas(f));
    }

    @Test void paraUnaFotoRetiradaNoSeAdelantaNadaPeroLasPestanasSiguenCalculando() throws Exception {
        Foto f = VistasTest.foto();
        f.retirar();
        assertFalse(f.vigente());
        esperar(Vistas.empezarPiezas(f));
        assertTrue(f.memo().isEmpty(), f.memo().keySet().toString());
        var m = Vistas.metodo(f);                                 // lo que se pide se calcula igual
        assertEquals(3, m.objetivos().size());                   // A, B y G (el apoyo no tiene fila de objetivo)
        assertFalse(m.controles().isEmpty());
    }

    @Test void alCerrarElServicioSeParanLosHilosYLuegoSeCreanOtros() throws Exception {
        assertNotNull(EstadisticasService.class.getMethod("cerrar").getAnnotation(PreDestroy.class));
        esperar(Vistas.empezarPiezas(VistasTest.foto()));
        assertFalse(hilosPropios().isEmpty());

        new EstadisticasService(mock(EstadisticasDAO.class), mock(DificultadPuntosDAO.class), mock(HorarioDAO.class)).cerrar();
        esperarQue(() -> hilosPropios().isEmpty());

        Foto g = VistasTest.foto();
        esperar(Vistas.empezarPiezas(g));
        assertTrue(g.memo().keySet().containsAll(PIEZAS));
        assertFalse(hilosPropios().isEmpty());
    }
}
