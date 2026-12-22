package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.estadisticas.Valores;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Cambios de las tablas y los objetivos, vista previa y calculadora (spec 2026-12-17-carga-por-puntos §10 y §12.2). */
class RendimientoCambiosTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 16);
    static final YearMonth DIC = YearMonth.of(2026, 12);

    final RendimientoDAO dao = mock(RendimientoDAO.class);
    final DificultadPuntosDAO puntosDao = mock(DificultadPuntosDAO.class);
    final HorarioDAO horarioDao = mock(HorarioDAO.class);
    final CalendarioLaboral calendario = mock(CalendarioLaboral.class);
    final TecnicoDAO tecnicoDao = mock(TecnicoDAO.class);
    final LogDAO logDao = mock(LogDAO.class);
    final AusenciaDAO ausenciaDao = mock(AusenciaDAO.class);
    final com.reparaciones.servidor.estadisticas.EstadisticasService estadisticas =
            mock(com.reparaciones.servidor.estadisticas.EstadisticasService.class);
    RendimientoService s;

    static DificultadPuntosDAO.FilaPuntos fila(String clave, double puntos, Double erp, boolean aMano) {
        return new DificultadPuntosDAO.FilaPuntos(clave, puntos, erp, aMano, null, null, null);
    }

    @BeforeEach void montar() {
        s = new RendimientoService(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, ausenciaDao, estadisticas,
                Clock.fixed(HOY.atTime(10, 0).atZone(Jornada.MADRID).toInstant(), Jornada.MADRID));
        when(puntosDao.getValores()).thenReturn(Valores.v7().mapa());
        when(puntosDao.getFilas()).thenReturn(List.of(fila("pantalla", 1.5, 1.5, false), fila("marco", 0.75, 0.679, true),
                fila("glass", 0.625, null, false), fila("comb_segunda", 0.5, null, false), fila("abrir", 0.375, null, false)));
        when(horarioDao.todos()).thenReturn(Map.of());
        when(calendario.festivos()).thenReturn(Set.of());
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(2, "Técnico B", true, false), new Tecnico(3, "Técnico C", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "TALLER", 3, "TALLER"));
        when(dao.parametros()).thenReturn(Niveles.Parametros.porDefecto());
        when(dao.filas(any(), any())).thenReturn(List.of());
    }

    @Test void fijarAManoYVolverAlErpRehaceElMes() {
        s.cambiarPuntos(List.of(new VistasRendimiento.CambioValor("glass", 0.7),
                new VistasRendimiento.CambioValor("marco", null)), 7);
        verify(puntosDao).fijarAMano("glass", 0.7);
        verify(puntosDao).quitarAMano("marco");
        verify(logDao).insertar(7, "PUNTOS_FILA", "glass: 0,625 -> 0,7 (a mano), marco: 0,75 (a mano) -> 0,679 (ERP)");
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap());
        var orden = inOrder(puntosDao, estadisticas);   // la foto de la 1.15.0 lee la misma tabla: se avisa ya escrita
        orden.verify(puntosDao).quitarAMano("marco");
        orden.verify(estadisticas).invalidar();
    }

    @Test void siCambiarPuntosFallaAMediasLaFotoSeAvisaYElMesQuedaPorRehacer() {
        doThrow(new RuntimeException("caída")).when(puntosDao).fijarAMano(eq("marco"), anyDouble());
        assertThrows(RuntimeException.class, () -> s.cambiarPuntos(List.of(new VistasRendimiento.CambioValor("glass", 0.7),
                new VistasRendimiento.CambioValor("marco", 1.3)), 7));
        verify(puntosDao).fijarAMano("glass", 0.7);                    // escrito: se queda (cada UPDATE se confirma solo)
        verify(estadisticas).invalidar();
        verify(logDao, never()).insertar(anyInt(), any(), any());
        verify(dao, never()).guardarNiveles(any(), any(), any());
        // el mes queda por rehacer: la siguiente tarea de cada hora lo rehace aunque ya haya niveles
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.hayIgualacion(DIC)).thenReturn(true);
        when(dao.calibracionIntentada(DIC)).thenReturn(true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap());
    }

    @Test void loQueNoCalculaElErpSeCambiaSinMarcaYNoSePuedeDevolverAlErp() {
        // abrir, cerrar, batería, revisión y las reglas: solo a mano (ni calibración ni igualación)
        s.cambiarPuntos(List.of(new VistasRendimiento.CambioValor("comb_segunda", 0.6),
                new VistasRendimiento.CambioValor("abrir", 0.4)), 7);
        verify(puntosDao).actualizar("comb_segunda", 0.6);
        verify(puntosDao).actualizar("abrir", 0.4);
        verify(puntosDao, never()).fijarAMano(any(), anyDouble());
        verify(logDao).insertar(7, "PUNTOS_FILA", "comb_segunda: 0,5 -> 0,6, abrir: 0,375 -> 0,4");
        for (String clave : List.of("comb_segunda", "abrir")) {
            var e = assertThrows(ResponseStatusException.class,
                    () -> s.cambiarPuntos(List.of(new VistasRendimiento.CambioValor(clave, null)), 7));
            assertEquals(422, e.getStatusCode().value());
            assertTrue(e.getReason().contains("solo se cambia a mano"), e.getReason());
        }
    }

    @Test void unaFilaCalibrableCambiadaQuedaAManoParaQueLaCalibracionNoLaPise() {
        s.cambiarPuntos(List.of(new VistasRendimiento.CambioValor("pantalla", 1.6)), 7);
        verify(puntosDao).fijarAMano("pantalla", 1.6);
        verify(puntosDao, never()).actualizar(any(), anyDouble());
        verify(logDao).insertar(7, "PUNTOS_FILA", "pantalla: 1,5 -> 1,6 (a mano)");
    }

    @Test void elGlassSePuedeQuitarDeAManoPorqueElErpLoCalcula() {
        // glass a mano 0,7 con valor del ERP 0,679
        when(puntosDao.getFilas()).thenReturn(List.of(fila("glass", 0.7, 0.679, true)));
        s.cambiarPuntos(List.of(new VistasRendimiento.CambioValor("glass", null)), 1);
        verify(puntosDao).quitarAMano("glass");
    }

    @Test void elGlassCambiadoQuedaAManoParaQueLaIgualacionNoLoPise() {
        s.cambiarPuntos(List.of(new VistasRendimiento.CambioValor("glass", 0.7)), 7);
        verify(puntosDao).fijarAMano("glass", 0.7);
        verify(puntosDao, never()).actualizar(any(), anyDouble());
    }

    @Test void validaAntesDeEscribirNada() {
        assertThrows(ResponseStatusException.class, () -> s.cambiarPuntos(List.of(
                new VistasRendimiento.CambioValor("pantalla", 1.6), new VistasRendimiento.CambioValor("jefe", 1.0)), 7));
        assertThrows(ResponseStatusException.class, () -> s.cambiarPuntos(List.of(
                new VistasRendimiento.CambioValor("pantalla", -1.0)), 7));
        verify(puntosDao, never()).fijarAMano(any(), anyDouble());
        verify(puntosDao, never()).actualizar(any(), anyDouble());
    }

    @Test void sinCambiosNoEscribeNiRehace() {
        s.cambiarPuntos(List.of(new VistasRendimiento.CambioValor("comb_segunda", 0.5)), 7);
        verifyNoInteractions(logDao, estadisticas);
        verify(dao, never()).guardarNiveles(any(), any(), any());
    }

    @Test void estimacionAManoYVuelta() {
        when(dao.estimacion()).thenReturn(List.of(
                new RendimientoDAO.FilaEstimacion(TipoAsignacion.NORMAL, 1.14, 1.2, false, 640),
                new RendimientoDAO.FilaEstimacion(TipoAsignacion.GLASS, 1.43, 1.71, true, 300)));
        s.cambiarEstimacion(List.of(new VistasRendimiento.CambioValor("NORMAL", 1.3),
                new VistasRendimiento.CambioValor("GLASS", null)), 7);
        verify(dao).fijarEstimacion(TipoAsignacion.NORMAL, 1.3);
        verify(dao).quitarEstimacionAMano(TipoAsignacion.GLASS);
        verify(logDao).insertar(7, "ESTIMACION_CARGA", "NORMAL: 1,14 -> 1,3 (a mano), GLASS: 1,43 (a mano) -> 1,71 (ERP)");
        verify(dao, never()).guardarNiveles(any(), any(), any());
    }

    @Test void objetivosSeGuardanYSeValidan() {
        s.cambiarObjetivos(new VistasRendimiento.Objetivos(15, 20, 60, 20), 7);
        verify(dao).guardarParametros(new Niveles.Parametros(15, 20, 60, 20));
        verify(logDao).insertar(7, "OBJETIVOS_RENDIMIENTO", "peso media: 10 -> 15");
        assertThrows(ResponseStatusException.class, () -> s.cambiarObjetivos(new VistasRendimiento.Objetivos(150, 20, 60, 20), 7));
        assertThrows(ResponseStatusException.class, () -> s.cambiarObjetivos(new VistasRendimiento.Objetivos(10, 20, 0, 20), 7));
        s.cambiarObjetivos(new VistasRendimiento.Objetivos(10, 20, 90, 20), 7);
        verify(logDao).insertar(7, "OBJETIVOS_RENDIMIENTO", "mínimo equipo: 60 -> 90");
    }

    @Test void laVistaPreviaUsaLosNivelesGuardados() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1078, 70, 15.4, false, 17.6, 20.2, 16.58),
                2, new RendimientoDAO.NivelGuardado(2, "TALLER", 975, 65, 15.0, false, null, null, null),
                3, new RendimientoDAO.NivelGuardado(3, "TALLER", 1616, 80, 20.2, false, null, null, 20.2)));
        var p = s.previaObjetivos(new VistasRendimiento.Objetivos(0, 50, 60, 20));
        var t1 = p.stream().filter(x -> x.idTec() == 1).findFirst().orElseThrow();
        assertEquals("Técnico A", t1.nombre());
        assertEquals(16.58, t1.objetivoActual(), 1e-9);
        assertEquals(15.4 + 0.5 * 4.8, t1.objetivoNuevo(), 1e-9);
        verify(dao, never()).guardarParametros(any());
    }

    @Test void laVistaPreviaDejaFueraALosInactivos() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1078, 70, 15.4, false, null, null, 15.4),
                9, new RendimientoDAO.NivelGuardado(9, "TALLER", 5000, 100, 50.0, false, null, null, null)));
        var p = s.previaObjetivos(new VistasRendimiento.Objetivos(10, 20, 60, 20));
        assertEquals(1, p.size());
        assertEquals(15.4, p.get(0).objetivoNuevo(), 1e-9);                  // sin el 50 del inactivo como «mejor»
    }

    @Test void calculadoraConLasReglasV7() {
        var c = s.calcular(List.of("bateria", "pantalla"));
        assertEquals(2.0, c.total(), 1e-9);
        assertEquals(List.of("Batería", "Pantalla"), c.lineas().stream().map(VistasRendimiento.LineaCalculo::nombre).toList());
        assertEquals(0.5, c.lineas().get(0).puntos(), 1e-9);
        assertEquals(1.0, c.lineas().get(0).base(), 1e-9);
        assertEquals(0.75, s.calcular(List.of("abrir", "cerrar")).total(), 1e-9);
        assertEquals(3.25, s.calcular(List.of("chasis", "bateria")).total(), 1e-9);
        assertThrows(ResponseStatusException.class, () -> s.calcular(List.of("jefe")));
    }
}
