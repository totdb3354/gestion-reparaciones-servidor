package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.rendimiento.MiProgreso.Resultado;
import com.reparaciones.servidor.service.CargaAsignacionesService;
import com.reparaciones.servidor.service.CargaPanelService;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.web.server.ResponseStatusException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Lo que ve el técnico de su día (spec 2026-12-29-progreso-tecnicos §5.1). Hoy = miércoles 16/12/2026. La carga, el histórico y la
 *  racha van simulados: cada pieza tiene sus pruebas y MismaCifraTest las junta. */
class MiProgresoServiceTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 16), AYER = LocalDate.of(2026, 12, 15);

    final CargaPanelService panel = mock(CargaPanelService.class);
    final HistoricoProgreso historico = mock(HistoricoProgreso.class);
    final RendimientoDAO dao = mock(RendimientoDAO.class);
    final MiProgresoService s = new MiProgresoService(panel, historico, dao);

    @BeforeEach void montar() {
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "APOYO"));
        when(historico.todos(AYER)).thenReturn(Map.of());
        when(historico.laborable(1, HOY)).thenReturn(true);
    }

    private static CargaPuntos.Fila fila(double pctHecho, double pctPendiente) {
        return new CargaPuntos.Fila(1, pctHecho / 10, pctPendiente / 10, 10, pctHecho, pctPendiente,
                pctHecho > 0 ? List.of(new TareaHecha("Batería", 1, null)) : List.of());
    }

    private static CargaPanelService.Carga carga(CargaPuntos.Fila fila, boolean conObjetivo, Set<Integer> ausentes,
                                                 Map<Integer, Horario> horarios) {
        var estado = new CargaAsignacionesService.Estado(List.of(), List.of(), HOY.atStartOfDay(), horarios, ausentes, Map.of());
        var puntos = fila == null ? null : new RendimientoService.CargaHoy(Map.of(1, fila), Map.of(), Map.of(),
                conObjetivo ? Map.of(1, 10.0) : Map.of());
        return new CargaPanelService.Carga(HOY, estado, List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(2, "Técnico B", true, false)), puntos);
    }

    private void hoyLleva(double pctHecho, double pctPendiente) {
        when(panel.compartida()).thenReturn(carga(fila(pctHecho, pctPendiente), true, Set.of(), Map.of()));
    }

    /** Racha de los días cerrados: la que sigue abierta y la mejor (0 = no hay). */
    private static RachaDias.Resumen cerrados(int actual, int mejor) {
        return new RachaDias.Resumen(List.of(), tramo(actual), tramo(mejor));
    }

    private static RachaDias.Tramo tramo(int dias) {
        return dias == 0 ? null : new RachaDias.Tramo(AYER.minusDays(dias), AYER, dias, null, null);
    }

    private MiProgreso pedir(int idTec, RachaDias.Resumen resumen) {
        try (MockedStatic<RachaDias> racha = mockStatic(RachaDias.class)) {
            racha.when(() -> RachaDias.de(any())).thenReturn(resumen);
            return s.de(idTec);
        }
    }

    // ── El porcentaje ──

    @Test void elPorcentajeEsElHechoDelPanelRedondeado() {
        hoyLleva(91.6, 20);
        MiProgreso p = pedir(1, cerrados(0, 0));
        assertEquals(HOY, p.fecha());
        assertTrue(p.visible());
        assertTrue(p.mide());
        assertEquals(92, p.pct());
        assertTrue(p.conObjetivo());
        assertFalse(p.terminado());
    }

    @Test void noventaYNueveYMedioSumaYUnPocoMenosNo() {
        hoyLleva(99.5, 20);
        MiProgreso si = pedir(1, cerrados(4, 12));
        assertEquals(100, si.pct());
        assertEquals(5, si.racha());
        hoyLleva(99.49, 20);
        MiProgreso no = pedir(1, cerrados(4, 12));
        assertEquals(99, no.pct());
        assertEquals(4, no.racha());
    }

    @Test void sinPuntosResponde503() {
        when(panel.compartida()).thenReturn(carga(null, true, Set.of(), Map.of()));
        var e = assertThrows(ResponseStatusException.class, () -> s.de(1));
        assertEquals(503, e.getStatusCode().value());
        assertEquals("No se puede calcular tu progreso ahora.", e.getReason());
    }

    // ── Quién lo ve ──

    @Test void apoyoNoVeNadaNiAunqueFallenLosPuntos() {
        hoyLleva(50, 0);
        assertEquals(MiProgreso.oculto(HOY), s.de(2));
        when(panel.compartida()).thenReturn(carga(null, true, Set.of(), Map.of()));
        assertEquals(MiProgreso.oculto(HOY), s.de(2));
        verifyNoInteractions(historico);
    }

    @Test void quienNoEstaActivoNoVeNada() {
        hoyLleva(50, 0);
        assertEquals(MiProgreso.oculto(HOY), s.de(9));
    }

    // ── Días sin medida ──

    @Test void siHoyNoVieneNoMideYSoloSeVeLaRacha() {
        when(panel.compartida()).thenReturn(carga(fila(120, 0), true, Set.of(1), Map.of()));
        MiProgreso p = pedir(1, cerrados(3, 12));
        assertTrue(p.visible());
        assertFalse(p.mide());
        assertNull(p.pct());
        assertFalse(p.terminado());
        assertEquals(3, p.racha());
        assertEquals(12, p.mejor());
        assertFalse(p.esRecord());
    }

    @Test void sinHorasHoyNoMide() {
        Horario soloLunes = new Horario(Map.of(DayOfWeek.MONDAY,
                new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30))), true);
        when(panel.compartida()).thenReturn(carga(fila(0, 0), true, Set.of(), Map.of(1, soloLunes)));
        MiProgreso p = pedir(1, cerrados(3, 12));
        assertFalse(p.mide());
        assertNull(p.pct());
        assertEquals(3, p.racha());
    }

    // ── Todo terminado ──

    @Test void terminadoPideAlgoHechoMenosDeCienYNadaPendiente() {
        hoyLleva(82, 0.4);                                   // 0,4 se ve 0
        assertTrue(pedir(1, cerrados(3, 12)).terminado());
        hoyLleva(82, 0.5);                                   // 0,5 se ve 1
        assertFalse(pedir(1, cerrados(3, 12)).terminado());
        hoyLleva(0, 0);                                      // no ha hecho nada
        assertFalse(pedir(1, cerrados(3, 12)).terminado());
        hoyLleva(100, 0);                                    // con el 100 % manda la llama
        assertFalse(pedir(1, cerrados(3, 12)).terminado());
    }

    // ── La racha con hoy ──

    @Test void hoySumaYEstrenaMejorRacha() {
        hoyLleva(104, 20);
        MiProgreso p = pedir(1, cerrados(12, 12));
        assertEquals(13, p.racha());
        assertEquals(13, p.mejor());
        assertTrue(p.esRecord());
    }

    @Test void igualarLaMejorRachaNoEsRecord() {
        hoyLleva(104, 20);
        MiProgreso p = pedir(1, cerrados(11, 12));
        assertEquals(12, p.racha());
        assertEquals(12, p.mejor());
        assertFalse(p.esRecord());
    }

    @Test void conMenosDeCienLaRachaNoSeRompeHoy() {
        hoyLleva(20, 60);
        MiProgreso p = pedir(1, cerrados(4, 12));
        assertEquals(4, p.racha());
        assertEquals(12, p.mejor());
        assertFalse(p.esRecord());
    }

    @Test void siHoyNoEsLaborableLaBarraFuncionaYLaRachaNoSeMueve() {
        when(historico.laborable(1, HOY)).thenReturn(false);     // festivo, y ha venido
        hoyLleva(130, 0);
        MiProgreso p = pedir(1, cerrados(4, 12));
        assertTrue(p.mide());
        assertEquals(130, p.pct());
        assertEquals(4, p.racha());
        assertFalse(p.esRecord());
    }

    @Test void sinObjetivoVeLaBarraPeroHoyNoSuma() {
        when(panel.compartida()).thenReturn(carga(fila(115, 0), false, Set.of(), Map.of()));
        MiProgreso p = pedir(1, cerrados(0, 0));
        assertEquals(115, p.pct());
        assertFalse(p.conObjetivo());
        assertEquals(0, p.racha());
        assertEquals(0, p.mejor());
        assertFalse(p.esRecord());
    }

    // ── Los días anteriores ──

    @Test void losNueveDiasAnterioresDelMasAntiguoAlMasNuevoSinHoy() {
        SortedMap<LocalDate, RachaDias.Dia> suyos = new TreeMap<>();
        suyos.put(LocalDate.of(2026, 12, 6), new RachaDias.Dia(ResultadoDia.SUMA, 140));       // hace diez: no sale
        suyos.put(LocalDate.of(2026, 12, 11), new RachaDias.Dia(ResultadoDia.CORTA, 60));
        suyos.put(LocalDate.of(2026, 12, 12), new RachaDias.Dia(ResultadoDia.NO_LABORABLE, null));
        suyos.put(LocalDate.of(2026, 12, 14), new RachaDias.Dia(ResultadoDia.TERMINADO, 80));
        suyos.put(AYER, new RachaDias.Dia(ResultadoDia.SUMA, 101));
        when(historico.todos(AYER)).thenReturn(Map.of(1, suyos));
        hoyLleva(20, 60);
        List<MiProgreso.Dia> dias = pedir(1, cerrados(1, 1)).dias();
        assertEquals(9, dias.size());
        assertEquals(LocalDate.of(2026, 12, 7), dias.get(0).fecha());
        assertEquals(AYER, dias.get(8).fecha());
        assertEquals(List.of(Resultado.NEUTRO, Resultado.NEUTRO, Resultado.NEUTRO, Resultado.NEUTRO, Resultado.CORTA,
                Resultado.NEUTRO, Resultado.NEUTRO, Resultado.NEUTRO, Resultado.SUMA),
                dias.stream().map(MiProgreso.Dia::resultado).toList());
    }

    @Test void sinNingunaFotoLosNueveSalenNeutros() {
        hoyLleva(20, 60);
        List<MiProgreso.Dia> dias = pedir(1, cerrados(0, 0)).dias();
        assertEquals(9, dias.size());
        assertTrue(dias.stream().allMatch(d -> d.resultado() == Resultado.NEUTRO));
    }

    // ── Coste ──

    @Test void elHistoricoSeLeeUnaVezPorCargaCompartida() {
        hoyLleva(20, 60);
        pedir(1, cerrados(0, 0));
        pedir(1, cerrados(0, 0));
        verify(historico, times(1)).todos(AYER);
        hoyLleva(30, 50);                                    // otra carga: ha habido una escritura
        pedir(1, cerrados(0, 0));
        verify(historico, times(2)).todos(AYER);
    }

    @Test void dosPeticionesALaVezLeenElHistoricoUnaSolaVez() throws Exception {
        hoyLleva(20, 60);
        var leyendo = new CountDownLatch(1);
        var seguir = new CountDownLatch(1);
        when(historico.todos(AYER)).thenAnswer(x -> {
            leyendo.countDown();
            seguir.await(5, TimeUnit.SECONDS);
            return Map.of();
        });
        RachaDias.Resumen nada = cerrados(0, 0);
        var una = new FutureTask<>(() -> pedir(1, nada));
        var otra = new FutureTask<>(() -> pedir(1, nada));
        Thread segunda = new Thread(otra);
        new Thread(una).start();
        assertTrue(leyendo.await(5, TimeUnit.SECONDS));
        segunda.start();
        segunda.join(500);                                   // llega con la primera aún leyendo
        seguir.countDown();
        assertEquals(una.get(5, TimeUnit.SECONDS), otra.get(5, TimeUnit.SECONDS));   // get relanza el fallo del hilo
        verify(historico, times(1)).todos(AYER);
    }

    @Test void unFalloAlLeerElHistoricoNoSeQuedaGuardado() {
        hoyLleva(20, 60);                                    // la misma carga en las dos llamadas
        when(historico.todos(AYER)).thenThrow(new IllegalStateException("sin base")).thenReturn(Map.of());
        assertThrows(IllegalStateException.class, () -> pedir(1, cerrados(0, 0)));
        assertEquals(20, pedir(1, cerrados(0, 0)).pct());
        verify(historico, times(2)).todos(AYER);
    }
}
