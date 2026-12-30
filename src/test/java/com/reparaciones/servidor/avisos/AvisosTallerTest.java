package com.reparaciones.servidor.avisos;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AvisosTallerTest {

    private final ScheduledExecutorService planificador = mock(ScheduledExecutorService.class);
    private final List<SseEmitter> creados = new ArrayList<>();

    /** Los emisores son mocks: así se ve cada send sin servlet de por medio. */
    private AvisosTaller avisos(boolean activo) {
        return new AvisosTaller(activo, planificador) {
            @Override protected SseEmitter crearEmisor() {
                SseEmitter e = mock(SseEmitter.class);
                creados.add(e);
                return e;
            }
        };
    }

    private Runnable programado() {
        ArgumentCaptor<Runnable> tarea = ArgumentCaptor.forClass(Runnable.class);
        verify(planificador).schedule(tarea.capture(), eq(AvisosTaller.VENTANA_MS), eq(TimeUnit.MILLISECONDS));
        return tarea.getValue();
    }

    @Test void variosAvisosSeguidosProgramanUnSoloEnvio() throws IOException {
        AvisosTaller a = avisos(true);
        SseEmitter e = a.abrir();
        clearInvocations(e);
        for (int i = 0; i < 20; i++) a.avisarCambio();
        programado().run();
        verify(e, times(1)).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test void trasEnviarUnAvisoNuevoVuelveAProgramar() {
        AvisosTaller a = avisos(true);
        a.avisarCambio();
        programado().run();
        a.avisarCambio();
        verify(planificador, times(2)).schedule(any(Runnable.class), eq(AvisosTaller.VENTANA_MS), eq(TimeUnit.MILLISECONDS));
    }

    @Test void apagadoNoProgramaNada() {
        AvisosTaller a = avisos(false);
        a.avisarCambio();
        verifyNoInteractions(planificador);
        assertFalse(a.activo());
    }

    @Test void loDeAntesCorreEnCadaCambioYAntesDeProgramarElAviso() {
        List<String> orden = new ArrayList<>();
        when(planificador.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(i -> {
            orden.add("aviso");
            return null;
        });
        AvisosTaller a = avisos(true);
        a.antesDeAvisar(() -> orden.add("olvidar"));
        a.avisarCambio();
        a.avisarCambio();                                        // misma ventana: no hay otro aviso, pero sí que olvidar
        assertEquals(List.of("olvidar", "aviso", "olvidar"), orden);
    }

    @Test void loDeAntesCorreAunqueElCanalEsteApagado() {
        Runnable olvidar = mock(Runnable.class);
        AvisosTaller a = avisos(false);
        a.antesDeAvisar(olvidar);
        a.avisarCambio();
        verify(olvidar).run();
        verifyNoInteractions(planificador);
    }

    @Test void siLoDeAntesLanzaElAvisoSaleIgual() {
        Runnable otra = mock(Runnable.class);
        AvisosTaller a = avisos(true);
        a.antesDeAvisar(() -> { throw new IllegalStateException("raro"); });
        a.antesDeAvisar(otra);
        assertDoesNotThrow(a::avisarCambio);
        verify(otra).run();
        verify(planificador).schedule(any(Runnable.class), eq(AvisosTaller.VENTANA_MS), eq(TimeUnit.MILLISECONDS));
    }

    @Test void unEmisorCaidoSeQuitaYLosDemasSiguen() throws IOException {
        AvisosTaller a = avisos(true);
        SseEmitter caido = a.abrir();
        SseEmitter vivo = a.abrir();
        clearInvocations(caido, vivo);
        doThrow(new IOException("cliente ido")).when(caido).send(any(SseEmitter.SseEventBuilder.class));
        a.emitir();
        assertEquals(1, a.conectados());
        a.emitir();
        verify(caido, times(1)).send(any(SseEmitter.SseEventBuilder.class));
        verify(vivo, times(2)).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test void elLatidoLlegaATodosYQuitaLosCaidos() throws IOException {
        AvisosTaller a = avisos(true);
        SseEmitter caido = a.abrir();
        SseEmitter vivo = a.abrir();
        clearInvocations(caido, vivo);
        doThrow(new IllegalStateException("completado")).when(caido).send(any(SseEmitter.SseEventBuilder.class));
        a.latir();
        verify(vivo).send(any(SseEmitter.SseEventBuilder.class));
        assertEquals(1, a.conectados());
    }

    @Test void abrirRegistraElEmisorYSusSalidas() {
        AvisosTaller a = avisos(true);
        SseEmitter e = a.abrir();
        assertEquals(1, a.conectados());
        verify(e).onCompletion(any());
        verify(e).onTimeout(any());
        verify(e).onError(any());
    }

    @Test void abrirEnviaUnComentarioInicialParaVaciarLasCabeceras() throws IOException {
        AvisosTaller a = avisos(true);
        SseEmitter e = a.abrir();
        verify(e, times(1)).send(any(SseEmitter.SseEventBuilder.class));
    }

    @Test void avisarCambioNoLanzaSiElPlanificadorYaParo() {
        when(planificador.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)))
                .thenThrow(new java.util.concurrent.RejectedExecutionException("parado"));
        AvisosTaller a = avisos(true);
        assertDoesNotThrow(a::avisarCambio);
        assertDoesNotThrow(a::avisarCambio);
        verify(planificador, times(2)).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
    }

    @Test void unEmisorQueLanzaOtraExcepcionNoMataElLatido() throws IOException {
        AvisosTaller a = avisos(true);
        SseEmitter malo = a.abrir();
        SseEmitter vivo = a.abrir();
        clearInvocations(malo, vivo);
        doThrow(new RuntimeException("raro")).when(malo).send(any(SseEmitter.SseEventBuilder.class));
        assertDoesNotThrow(a::latir);
        verify(vivo).send(any(SseEmitter.SseEventBuilder.class));
        assertEquals(1, a.conectados());
    }
}
