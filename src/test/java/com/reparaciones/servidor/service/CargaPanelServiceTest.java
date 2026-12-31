package com.reparaciones.servidor.service;

import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.avisos.AvisosTaller;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.estadisticas.FilaTrabajo;
import com.reparaciones.servidor.estadisticas.Valores;
import com.reparaciones.servidor.model.CargaTecnicosRespuesta;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.CargaPuntos;
import com.reparaciones.servidor.rendimiento.Niveles;
import com.reparaciones.servidor.rendimiento.RendimientoDAO;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.rendimiento.TipoAsignacion;
import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.ToDoubleFunction;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.*;

/** La carga del panel en un solo sitio (spec 2026-12-29-progreso-tecnicos §5.1). Hoy = lunes 28/12/2026. */
class CargaPanelServiceTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 28);
    static final List<Tecnico> TECNICOS = List.of(new Tecnico(1, "Técnico A", true, false),
            new Tecnico(2, "Técnico B", true, false));

    /** Reloj que se mueve a mano. */
    private static final class Reloj extends Clock {
        private volatile Instant ahora;

        Reloj(LocalDateTime madrid) { ahora = madrid.atZone(Jornada.MADRID).toInstant(); }

        void poner(LocalDateTime madrid) { ahora = madrid.atZone(Jornada.MADRID).toInstant(); }

        void pasan(Duration d) { ahora = ahora.plus(d); }

        @Override public ZoneId getZone() { return Jornada.MADRID; }
        @Override public Clock withZone(ZoneId zona) { return this; }
        @Override public Instant instant() { return ahora; }
    }

    final CargaAsignacionesService asignaciones = mock(CargaAsignacionesService.class);
    final TecnicoDAO tecnicoDao = mock(TecnicoDAO.class);
    final RendimientoService rendimiento = mock(RendimientoService.class);
    /** De verdad, con el canal apagado: así se ve que olvidar va enganchado a cada cambio. */
    final AvisosTaller avisos = new AvisosTaller(false);
    final Reloj reloj = new Reloj(HOY.atTime(10, 0));
    final ExecutorService hilos = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r);
        t.setDaemon(true);
        return t;
    });
    CargaPanelService s;

    @BeforeEach void montar() {
        s = new CargaPanelService(asignaciones, tecnicoDao, rendimiento, avisos, reloj);
        when(asignaciones.cargar(any())).thenAnswer(i -> estado(Set.of(), Map.of()));
        when(tecnicoDao.getAllActivos()).thenReturn(TECNICOS);
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenReturn(puntos());
    }

    @AfterEach void parar() {
        hilos.shutdownNow();
    }

    private static CargaAsignacionesService.Estado estado(Set<Integer> ausentes, Map<Integer, Salidas.Marca> salidas) {
        return new CargaAsignacionesService.Estado(List.of(), List.of(), HOY.atStartOfDay(), Map.of(), ausentes, salidas);
    }

    private static RendimientoService.CargaHoy puntos() {
        var a = new CargaPuntos.Fila(1, 9.0, 3.0, 18.0, 50.0, 16.6667, List.of());
        var b = new CargaPuntos.Fila(2, 4.0, 2.0, 16.0, 25.0, 12.5, List.of());
        var nivelB = new RendimientoDAO.NivelGuardado(2, "TALLER", 800, 50, 14.0, false, null, null, 14.5);
        return new RendimientoService.CargaHoy(Map.of(1, a, 2, b), Map.of(1, a, 2, b), Map.of(2, nivelB), Map.of(2, 16.0));
    }

    private static Salidas.Marca salida(int hora) {
        return new Salidas.Marca(LocalTime.of(hora, 0), "Responsable");
    }

    /** Una asignación abierta a medianoche; con cierre, la que se cerró a la mañana siguiente. */
    private static ReparacionResumen asig(String idRep, int idTec, LocalDateTime asignada, LocalDateTime cierre) {
        return new ReparacionResumen(idRep, "000000000000001", null, asignada, cierre, null, null,
                false, false, null, null, idTec, 0, null, null, null, 0, false, null, null, null);
    }

    // ── La de hoy ──

    @Test void deHoyPideTodoDelMismoDiaYConLasHorasDeHoy() {
        when(asignaciones.cargar(HOY)).thenReturn(estado(Set.of(), Map.of(2, salida(20))));
        CargaPanelService.Carga c = s.deHoy();
        assertEquals(HOY, c.dia());
        assertSame(TECNICOS, c.tecnicos());
        assertEquals(50.0, c.puntos().total().get(1).pctHecho(), 1e-9);
        ArgumentCaptor<ToDoubleFunction<Integer>> horas = ArgumentCaptor.captor();
        verify(rendimiento).cargaDe(eq(HOY), any(), same(TECNICOS), horas.capture());
        assertEquals(9.0, horas.getValue().applyAsDouble(1), 1e-9);
        assertEquals(11.0, horas.getValue().applyAsDouble(2), 1e-9);    // de 8:30 a 20:00, menos la comida
    }

    @Test void siFallanLosPuntosDeHoyVanANullYNoLanza() {
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenThrow(new IllegalStateException("sin niveles"));
        assertNull(s.deHoy().puntos());
    }

    /** La fecha se fija una vez: un cálculo que cruza la medianoche no mezcla la fecha de ayer con los puntos de hoy. */
    @Test void losPuntosSePidenParaElDiaDeLaCargaAunqueCruceLaMedianoche() {
        reloj.poner(HOY.atTime(23, 59, 59));
        when(asignaciones.cargar(any())).thenAnswer(i -> {
            reloj.pasan(Duration.ofSeconds(2));
            return estado(Set.of(), Map.of());
        });
        assertEquals(HOY, s.deHoy().dia());
        verify(rendimiento).cargaDe(eq(HOY), any(), any(), any());
    }

    // ── La de un día cerrado ──

    @Test void deDiaCerradoUsaLoDeEseDia() {
        LocalDate viernes = LocalDate.of(2026, 12, 25);
        when(asignaciones.cargarCerrado(viernes)).thenReturn(estado(Set.of(1), Map.of(2, salida(18))));
        when(rendimiento.cargaDe(eq(viernes), any(), any(), any())).thenReturn(puntos());
        CargaPanelService.Carga c = s.deDiaCerrado(viernes);
        assertEquals(viernes, c.dia());
        assertEquals(Set.of(1), c.estado().ausentes());
        assertNotNull(c.puntos());
        ArgumentCaptor<ToDoubleFunction<Integer>> horas = ArgumentCaptor.captor();
        verify(rendimiento).cargaDe(eq(viernes), any(), same(TECNICOS), horas.capture());
        assertEquals(6.0, horas.getValue().applyAsDouble(1), 1e-9);     // un viernes del taller; ausente, pero con sus horas
        assertEquals(9.0, horas.getValue().applyAsDouble(2), 1e-9);     // ese viernes salió a las 18:00
        verify(asignaciones, never()).cargar(any());
    }

    @Test void deDiaCerradoLanzaSiAlgoFalla() {
        when(asignaciones.cargarCerrado(any())).thenReturn(estado(Set.of(), Map.of()));
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenThrow(new IllegalStateException("sin niveles"));
        assertThrows(IllegalStateException.class, () -> s.deDiaCerrado(HOY.minusDays(1)));
        when(asignaciones.cargarCerrado(any())).thenThrow(new IllegalStateException("sin base"));
        assertThrows(IllegalStateException.class, () -> s.deDiaCerrado(HOY.minusDays(1)));
    }

    /** Con el RendimientoService de verdad: el 30/11 se mide con el objetivo de noviembre, aunque se cierre en diciembre. */
    @Test void elDiaCerradoSeMideConElObjetivoDeSuMesYConLoQueQuedabaAMedianoche() {
        LocalDate dia = LocalDate.of(2026, 11, 30);                     // lunes: 9 h
        RendimientoDAO rdao = mock(RendimientoDAO.class);
        DificultadPuntosDAO puntosDao = mock(DificultadPuntosDAO.class);
        when(puntosDao.getValores()).thenReturn(Valores.v7().mapa());
        when(rdao.parametros()).thenReturn(Niveles.Parametros.porDefecto());
        when(rdao.niveles(YearMonth.of(2026, 11))).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 800, 50, 9.0, false, null, null, 10.0),
                2, new RendimientoDAO.NivelGuardado(2, "TALLER", 800, 50, 8.0, false, null, null, null)));
        when(rdao.niveles(YearMonth.of(2026, 12))).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 800, 50, 19.0, false, null, null, 20.0)));
        when(rdao.estimacionVigente()).thenReturn(Map.of(TipoAsignacion.NORMAL, 1.14, TipoAsignacion.PULIDO, 0.5));
        when(rdao.filas(dia.minusDays(14), dia)).thenReturn(List.of(new RendimientoDAO.Fila(
                new FilaTrabajo("R9", 1, "350000000000001", dia.atTime(9, 30), "bati13", null), false)));
        when(asignaciones.cargarCerrado(dia)).thenReturn(new CargaAsignacionesService.Estado(List.of(
                asig("A_1", 1, dia.atTime(9, 0), dia.plusDays(1).atTime(9, 0)),
                asig("AP_2", 1, dia.atTime(9, 0), null)),
                List.of(), dia.atStartOfDay(), Map.of(), Set.of(), Map.of()));
        var deVerdad = new RendimientoService(rdao, puntosDao, mock(HorarioDAO.class), mock(CalendarioLaboral.class), tecnicoDao,
                mock(LogDAO.class), mock(AusenciaDAO.class), mock(EstadisticasService.class));

        var c = new CargaPanelService(asignaciones, tecnicoDao, deVerdad, avisos, reloj).deDiaCerrado(dia);

        CargaPuntos.Fila a = c.puntos().total().get(1);
        assertEquals(10.0 * 9 / 8, a.cien(), 1e-9);                     // el objetivo de noviembre, no el de diciembre
        assertEquals(1.0, a.hecho(), 1e-9);
        assertEquals(1.14 + 0.5, a.pendiente(), 1e-9);                  // la que se cerró por la mañana y el pulido
        assertTrue(c.puntos().objetivoDia().containsKey(1));
        assertFalse(c.puntos().objetivoDia().containsKey(2));
    }

    // ── La respuesta del panel ──

    @Test void laRespuestaPoneElAusenteACeroYLosPuntosSoloAQuienPuedeVerlos() {
        var c = new CargaPanelService.Carga(HOY, estado(Set.of(1), Map.of(2, salida(20))), TECNICOS, puntos());

        CargaTecnicosRespuesta.FilaCarga a = s.respuesta(c, true).total().get(0), b = s.respuesta(c, true).total().get(1);
        assertTrue(a.ausente());
        assertEquals(0, a.pctHecho(), 1e-9);
        assertNull(a.puntosHecho());
        assertEquals(25.0, b.pctHecho(), 1e-9);
        assertEquals(4.0, b.puntosHecho(), 1e-9);
        assertEquals(16.0, b.objetivoDia(), 1e-9);
        assertEquals(false, b.usaMediana());
        assertEquals(11.0, b.horasHoy(), 1e-9);
        assertEquals("20:00", b.salidaHoy());
        assertEquals("Responsable", b.salidaHoyPor());

        CargaTecnicosRespuesta.FilaCarga sinPuntos = s.respuesta(c, false).pedidos().get(1);
        assertEquals(25.0, sinPuntos.pctHecho(), 1e-9);
        assertNull(sinPuntos.puntosHecho());
        assertNull(sinPuntos.objetivoDia());
        assertNull(sinPuntos.usaMediana());
    }

    // ── La compartida ──

    private static void esperarA(BooleanSupplier condicion) throws InterruptedException {
        long inicio = System.nanoTime();
        while (!condicion.getAsBoolean()) {
            if (System.nanoTime() - inicio > TimeUnit.SECONDS.toNanos(5)) fail("No ha llegado en 5 s");
            Thread.sleep(5);
        }
    }

    /** n hilos haciendo lo mismo, ya parados esperando. */
    private static List<Thread> parados(int n, Runnable accion) throws InterruptedException {
        List<Thread> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Thread t = new Thread(accion);
            t.setDaemon(true);
            t.start();
            out.add(t);
        }
        esperarA(() -> out.stream().allMatch(t -> t.getState() == Thread.State.WAITING));
        return out;
    }

    @Test void laCompartidaValeDiezSegundosComoMucho() {
        CargaPanelService.Carga primera = s.compartida();
        reloj.pasan(Duration.ofMillis(9_999));
        assertSame(primera, s.compartida());
        reloj.pasan(Duration.ofMillis(1));
        assertNotSame(primera, s.compartida());
        verify(asignaciones, times(2)).cargar(HOY);
    }

    @Test void variosALaVezHacenUnSoloCalculo() throws Exception {
        CountDownLatch seguir = new CountDownLatch(1);
        when(asignaciones.cargar(any())).thenAnswer(i -> {
            seguir.await();
            return estado(Set.of(), Map.of());
        });
        List<CargaPanelService.Carga> vistas = Collections.synchronizedList(new ArrayList<>());
        List<Thread> lanzados = parados(6, () -> vistas.add(s.compartida()));
        seguir.countDown();
        for (Thread t : lanzados) t.join(5_000);
        assertEquals(6, vistas.size());
        for (CargaPanelService.Carga c : vistas) assertSame(vistas.get(0), c);
        verify(asignaciones, times(1)).cargar(any());
    }

    @Test void unaEscrituraDelTallerLaOlvidaAunqueElCanalEsteApagado() {
        CargaPanelService.Carga primera = s.compartida();
        avisos.avisarCambio();
        assertNotSame(primera, s.compartida());
    }

    @Test void unCalculoEmpezadoAntesDeUnaEscrituraNiSeQuedaNiLoRecibeQuienLlegaDespues() throws Exception {
        CountDownLatch dentro = new CountDownLatch(1), seguir = new CountDownLatch(1);
        AtomicInteger veces = new AtomicInteger();
        when(asignaciones.cargar(any())).thenAnswer(i -> {
            if (veces.getAndIncrement() > 0) return estado(Set.of(1), Map.of());    // lo de después de la escritura
            dentro.countDown();
            seguir.await();
            return estado(Set.of(), Map.of());
        });
        CompletableFuture<CargaPanelService.Carga> vieja = CompletableFuture.supplyAsync(s::compartida, hilos);
        assertTrue(dentro.await(5, TimeUnit.SECONDS));
        avisos.avisarCambio();
        // en otro hilo y con límite: si esperase a la vieja, la prueba no acabaría nunca
        CargaPanelService.Carga nueva = CompletableFuture.supplyAsync(s::compartida, hilos).get(5, TimeUnit.SECONDS);
        assertEquals(Set.of(1), nueva.estado().ausentes());
        seguir.countDown();
        assertEquals(Set.of(), vieja.get(5, TimeUnit.SECONDS).estado().ausentes());
        assertSame(nueva, s.compartida());                               // la vieja, al acabar, no pisa la nueva
    }

    @Test void alCambiarElDiaNoVale() {
        reloj.poner(HOY.atTime(23, 59, 57));
        assertEquals(HOY, s.compartida().dia());
        reloj.pasan(Duration.ofSeconds(4));
        assertEquals(HOY.plusDays(1), s.compartida().dia());
        verify(asignaciones).cargar(HOY.plusDays(1));
    }

    @Test void sinPuntosNoSeQuedaYLaSiguienteLoIntentaOtraVez() {
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenThrow(new IllegalStateException("sin base")).thenReturn(puntos());
        assertNull(s.compartida().puntos());
        assertNotNull(s.compartida().puntos());
    }

    @Test void siElCalculoLanzaLanzaParaTodosYLaSiguienteLoIntentaOtraVez() throws Exception {
        CountDownLatch seguir = new CountDownLatch(1);
        AtomicInteger veces = new AtomicInteger();
        when(asignaciones.cargar(any())).thenAnswer(i -> {
            if (veces.getAndIncrement() > 0) return estado(Set.of(), Map.of());
            seguir.await();
            throw new IllegalStateException("sin base");
        });
        List<RuntimeException> fallos = Collections.synchronizedList(new ArrayList<>());
        List<Thread> lanzados = parados(3, () -> {
            try {
                s.compartida();
            } catch (RuntimeException e) {
                fallos.add(e);
            }
        });
        seguir.countDown();
        for (Thread t : lanzados) t.join(5_000);
        assertEquals(3, fallos.size());
        for (RuntimeException e : fallos) assertInstanceOf(IllegalStateException.class, e);    // el fallo de verdad, sin envolver
        assertNotNull(s.compartida());
        verify(asignaciones, times(2)).cargar(any());
    }
}
