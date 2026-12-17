package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** La memoria de la foto: cada clave se calcula una vez y un cálculo que pide su propia clave falla, no espera siempre. */
class FotoMemoTest {

    static Foto vacia() {
        return Fabrica.foto(LocalDateTime.of(2026, 12, 15, 12, 0), List.of(), List.of());
    }

    @Test void unCalculoQuePideSuPropiaClaveFallaEnVezDeQuedarseEsperando() {
        Foto f = vacia();
        IllegalStateException e = assertTimeoutPreemptively(Duration.ofSeconds(5),
                () -> assertThrows(IllegalStateException.class, () -> f.memo("ciclo", () -> f.memo("ciclo", () -> 1))));
        assertTrue(e.getMessage().contains("ciclo"), e.getMessage());
        assertEquals(2, f.memo("ciclo", () -> 2));          // el fallo no se guarda: se puede volver a pedir
    }

    @Test void unCalculoPuedePedirOtraClave() {
        Foto f = vacia();
        assertEquals(3, f.memo("a", () -> f.memo("b", () -> 1) + 2));
        assertEquals(1, f.memo("b", () -> 99));
    }

    @Test void otroHiloQuePideLaMismaClaveEsperaAlQueLaCalcula() throws Exception {
        Foto f = vacia();
        CountDownLatch empezado = new CountDownLatch(1), seguir = new CountDownLatch(1);
        CompletableFuture<Integer> primero = CompletableFuture.supplyAsync(() -> f.memo("lenta", () -> {
            empezado.countDown();
            try {
                seguir.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return 7;
        }));
        assertTrue(empezado.await(5, TimeUnit.SECONDS));
        CompletableFuture<Integer> segundo = CompletableFuture.supplyAsync(() -> f.memo("lenta", () -> 8));
        Thread.sleep(50);
        assertFalse(segundo.isDone());                      // espera, no falla: no es su propia clave
        seguir.countDown();
        assertEquals(7, primero.get(5, TimeUnit.SECONDS));
        assertEquals(7, segundo.get(5, TimeUnit.SECONDS));
    }
}
