package com.reparaciones.servidor.rendimiento;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.service.CargaAsignacionesService;
import com.reparaciones.servidor.service.CargaPanelService;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** El cierre de cada día (spec 2026-12-29-progreso-tecnicos §3 y §3.1). Hoy = miércoles 16/12/2026; ayer, martes 15. */
class CierreDiasTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 16), LUNES = LocalDate.of(2026, 12, 14), MARTES = LocalDate.of(2026, 12, 15);
    static final Tecnico A = new Tecnico(1, "Técnico A", true, false), B = new Tecnico(2, "Técnico B", true, false),
            C = new Tecnico(3, "Técnico C", true, false);

    final RendimientoDAO dao = mock(RendimientoDAO.class);
    final CargaPanelService cargas = mock(CargaPanelService.class);
    final RendimientoService rendimiento = mock(RendimientoService.class);
    final CierreDias cierre = new CierreDias(dao, cargas, rendimiento);

    @BeforeEach void montar() {
        when(rendimiento.hoy()).thenReturn(HOY);
        when(rendimiento.equipo()).thenReturn(Set.of(1, 2, 3));
        // cualquier día: el Técnico A con 9 puntos hechos de 18, y nada pendiente
        when(cargas.deDiaCerrado(any())).thenAnswer(i -> carga(i.getArgument(0), estado(Map.of(), Set.of(), Map.of()),
                List.of(A), Set.of(1), fila(1, 9, 18, 50, 0)));
    }

    private static CargaAsignacionesService.Estado estado(Map<Integer, Horario> horarios, Set<Integer> ausentes,
                                                          Map<Integer, Salidas.Marca> salidas) {
        return new CargaAsignacionesService.Estado(List.of(), List.of(), MARTES.atStartOfDay(), horarios, ausentes, salidas);
    }

    private static CargaPuntos.Fila fila(int id, double hecho, double cien, double pctHecho, double pctPendiente) {
        return new CargaPuntos.Fila(id, hecho, pctPendiente * cien / 100, cien, pctHecho, pctPendiente, List.of());
    }

    private static CargaPanelService.Carga carga(LocalDate dia, CargaAsignacionesService.Estado estado, List<Tecnico> tecnicos,
                                                 Set<Integer> conObjetivo, CargaPuntos.Fila... filas) {
        Map<Integer, CargaPuntos.Fila> total = new HashMap<>();
        for (CargaPuntos.Fila f : filas) total.put(f.idTec(), f);
        Map<Integer, Double> objetivo = new HashMap<>();
        for (Integer id : conObjetivo) objetivo.put(id, 18.0);
        // el alcance Pedidos va vacío a propósito: la foto sale del Total
        return new CargaPanelService.Carga(dia, estado, tecnicos,
                new RendimientoService.CargaHoy(total, Map.of(), Map.of(), objetivo));
    }

    /** Las líneas que deja CierreDias en el registro del servidor mientras cierra. */
    private List<String> registroAlCerrar() {
        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(CierreDias.class);
        ListAppender<ILoggingEvent> lineas = new ListAppender<>();
        lineas.start();
        logger.addAppender(lineas);
        try {
            cierre.cerrarPendientes();
        } finally {
            logger.detachAppender(lineas);
        }
        return lineas.list.stream().map(e -> e.getLevel() + " " + e.getFormattedMessage()).toList();
    }

    // ── Qué se guarda ──

    @Test void guardaLoDelPanelRedondeadoComoElPanel() {
        when(dao.cerradoHasta()).thenReturn(LUNES);
        doReturn(carga(MARTES, estado(Map.of(), Set.of(), Map.of(2, new Salidas.Marca(LocalTime.of(20, 0), "Responsable"))),
                List.of(A, B, C), Set.of(1, 2),
                fila(1, 17.91, 18, 99.5, 0.49), fila(2, 21.89, 22, 99.49, 0.5), fila(3, 6, 15, 40, 60)))
                .when(cargas).deDiaCerrado(MARTES);
        cierre.cerrarPendientes();
        verify(dao).cerrarDia(MARTES, List.of(
                new FotoDia(1, MARTES, 100, 0, true, 9.0, 17.91, 18),      // 99,5 es 100
                new FotoDia(2, MARTES, 99, 1, true, 11.0, 21.89, 22),      // 99,49 es 99; 11 h con su salida marcada
                new FotoDia(3, MARTES, 40, 60, false, 9.0, 6, 15)));       // sin objetivo: contra su nivel o la mediana
    }

    @Test void soloLosDelTallerConHorasEseDia() {
        when(dao.cerradoHasta()).thenReturn(LUNES);
        when(rendimiento.equipo()).thenReturn(Set.of(1, 3));               // el 2 es de Apoyo
        Horario soloLunes = new Horario(Map.of(DayOfWeek.MONDAY, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30))), true);
        doReturn(carga(MARTES, estado(Map.of(3, soloLunes), Set.of(), Map.of()), List.of(A, B, C), Set.of(1, 2, 3),
                fila(1, 9, 18, 50, 0), fila(2, 9, 18, 50, 0), fila(3, 0, 0, 0, 0))).when(cargas).deDiaCerrado(MARTES);
        cierre.cerrarPendientes();
        verify(dao).cerrarDia(MARTES, List.of(new FotoDia(1, MARTES, 50, 0, true, 9.0, 9, 18)));
    }

    /** El panel enseña al ausente a cero; la foto guarda lo que hizo, por si después se le quita la ausencia. */
    @Test void elAusenteSeGuardaConLoQueHizo() {
        when(dao.cerradoHasta()).thenReturn(LUNES);
        doReturn(carga(MARTES, estado(Map.of(), Set.of(1), Map.of()), List.of(A), Set.of(1), fila(1, 7.2, 18, 40, 25)))
                .when(cargas).deDiaCerrado(MARTES);
        cierre.cerrarPendientes();
        verify(dao).cerrarDia(MARTES, List.of(new FotoDia(1, MARTES, 40, 25, true, 9.0, 7.2, 18)));
    }

    // ── Qué días ──

    @Test void cierraLosQueFaltanDelMasAntiguoAlMasNuevoTambienElFinDeSemana() {
        LocalDate viernes = LocalDate.of(2026, 12, 11);
        when(dao.cerradoHasta()).thenReturn(viernes);
        cierre.cerrarPendientes();
        InOrder orden = inOrder(dao);
        orden.verify(dao).cerrarDia(viernes.plusDays(1), List.of());       // sábado: sin horas, pero queda cerrado
        orden.verify(dao).cerrarDia(viernes.plusDays(2), List.of());
        orden.verify(dao).cerrarDia(LUNES, List.of(new FotoDia(1, LUNES, 50, 0, true, 9.0, 9, 18)));
        orden.verify(dao).cerrarDia(MARTES, List.of(new FotoDia(1, MARTES, 50, 0, true, 9.0, 9, 18)));
        verify(dao, times(4)).cerrarDia(any(), anyList());                 // hoy no
    }

    @Test void conMasDeSieteDiasCierraLosSieteUltimosYAvisa() {
        when(dao.cerradoHasta()).thenReturn(LocalDate.of(2026, 12, 5));
        List<String> lineas = registroAlCerrar();
        verify(cargas, never()).deDiaCerrado(LocalDate.of(2026, 12, 8));
        InOrder orden = inOrder(dao);
        for (LocalDate d = LocalDate.of(2026, 12, 9); !d.isAfter(MARTES); d = d.plusDays(1))
            orden.verify(dao).cerrarDia(eq(d), anyList());
        verify(dao, times(7)).cerrarDia(any(), anyList());
        assertEquals("WARN Progreso: los días del 2026-12-06 al 2026-12-08 se quedan sin foto (solo se cierran los 7 últimos)",
                lineas.get(0));
    }

    @Test void conSieteDiasJustosLosCierraTodosSinAvisar() {
        when(dao.cerradoHasta()).thenReturn(LocalDate.of(2026, 12, 8));
        List<String> lineas = registroAlCerrar();
        verify(dao, times(7)).cerrarDia(any(), anyList());
        assertTrue(lineas.stream().noneMatch(l -> l.startsWith("WARN")), lineas::toString);
    }

    @Test void conAyerCerradoNoHaceNada() {
        when(dao.cerradoHasta()).thenReturn(MARTES);
        cierre.cerrarPendientes();
        verifyNoInteractions(cargas);
        verify(dao, never()).cerrarDia(any(), any());
    }

    @Test void sinElParametroNoCierraNada() {
        when(dao.cerradoHasta()).thenReturn(null);
        List<String> lineas = registroAlCerrar();
        verifyNoInteractions(cargas);
        verify(dao, never()).cerrarDia(any(), any());
        assertEquals(1, lineas.size());
    }

    // ── Si algo falla ──

    @Test void siUnDiaNoSePuedeCalcularNoSigueConLosSiguientesYLoReintenta() {
        when(dao.cerradoHasta()).thenReturn(LocalDate.of(2026, 12, 12));
        doThrow(new IllegalStateException("sin niveles")).when(cargas).deDiaCerrado(LUNES);
        List<String> lineas = registroAlCerrar();
        verify(dao).cerrarDia(eq(LocalDate.of(2026, 12, 13)), anyList());  // el de antes queda hecho
        verify(dao, times(1)).cerrarDia(any(), anyList());
        verify(cargas, never()).deDiaCerrado(MARTES);                      // si se cerrase, el lunes se quedaría sin foto
        assertTrue(lineas.stream().anyMatch(l -> l.startsWith("WARN") && l.contains("2026-12-14")), lineas::toString);

        // a la hora siguiente, desde donde se quedó
        when(dao.cerradoHasta()).thenReturn(LocalDate.of(2026, 12, 13));
        doReturn(carga(LUNES, estado(Map.of(), Set.of(), Map.of()), List.of(A), Set.of(1), fila(1, 9, 18, 50, 0)))
                .when(cargas).deDiaCerrado(LUNES);
        cierre.cerrarPendientes();
        verify(dao).cerrarDia(eq(LUNES), anyList());
        verify(dao).cerrarDia(eq(MARTES), anyList());
    }

    @Test void siUnDiaNoSePuedeGuardarTampocoSigue() {
        when(dao.cerradoHasta()).thenReturn(LocalDate.of(2026, 12, 13));
        doThrow(new IllegalStateException("sin base")).when(dao).cerrarDia(eq(LUNES), any());
        assertDoesNotThrow(cierre::cerrarPendientes);
        verify(dao, never()).cerrarDia(eq(MARTES), any());
    }

    @Test void nuncaLanzaAunqueNoSePuedaLeerHastaDondeEstaCerrado() {
        when(dao.cerradoHasta()).thenThrow(new IllegalStateException("sin base"));
        assertDoesNotThrow(cierre::cerrarPendientes);
        verifyNoInteractions(cargas);
    }

    /** Sin día que nombrar, el registro dice qué no se pudo leer, no «el día null». */
    @Test void siNoSePuedeLeerHastaDondeEstaCerradoElRegistroLoDice() {
        String esperado = "WARN Progreso: no se pudo leer hasta qué día está cerrado; se reintenta en una hora";
        when(dao.cerradoHasta()).thenThrow(new IllegalStateException("sin base"));
        assertEquals(List.of(esperado), registroAlCerrar());
        when(rendimiento.hoy()).thenThrow(new IllegalStateException("sin reloj"));
        assertEquals(List.of(esperado), registroAlCerrar());
    }
}
