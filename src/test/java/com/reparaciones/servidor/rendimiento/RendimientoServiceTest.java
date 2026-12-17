package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.estadisticas.FilaTrabajo;
import com.reparaciones.servidor.estadisticas.Valores;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Orquestación de la carga por puntos (spec 2026-12-17-carga-por-puntos §4, §7 y §11.3). Hoy = miércoles 16/12/2026. */
class RendimientoServiceTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 16);
    static final YearMonth DIC = YearMonth.of(2026, 12);
    static final String A = "350000000000001";

    final RendimientoDAO dao = mock(RendimientoDAO.class);
    final DificultadPuntosDAO puntosDao = mock(DificultadPuntosDAO.class);
    final HorarioDAO horarioDao = mock(HorarioDAO.class);
    final CalendarioLaboral calendario = mock(CalendarioLaboral.class);
    final TecnicoDAO tecnicoDao = mock(TecnicoDAO.class);
    final LogDAO logDao = mock(LogDAO.class);
    final Clock reloj = Clock.fixed(HOY.atTime(10, 0).atZone(Jornada.MADRID).toInstant(), Jornada.MADRID);
    RendimientoService s;

    @BeforeEach void montar() {
        s = new RendimientoService(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, reloj);
        when(puntosDao.getValores()).thenReturn(Valores.v7().mapa());
        when(horarioDao.todos()).thenReturn(Map.of());
        when(horarioDao.vigentes(any())).thenReturn(Map.of());
        when(calendario.festivos()).thenReturn(Set.of());
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, true, false),
                new Tecnico(2, "Técnico B", true, true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "REPARACION", 2, "POSVENTA"));
        when(dao.parametros()).thenReturn(Niveles.Parametros.porDefecto());
        when(dao.filas(any(), any())).thenReturn(List.of());
        when(dao.asignacionesCerradas(any(), any())).thenReturn(List.of());
    }

    @Test void sinNivelesDelMesCalibraYLosCalcula() {
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verify(logDao).insertarIntento(eq("ERP"), eq("CALIBRACION_PUNTOS"), anyString());
        verify(dao).guardarNiveles(eq(DIC), argThat(l -> l.size() == 2), anyMap());
        verify(dao).filas(LocalDate.of(2026, 7, 3), LocalDate.of(2026, 11, 30));   // 6 meses (suelo 06/07) con 3 días antes
        verify(dao, never()).asignacionesCerradas(any(), any());
    }

    @Test void conNivelesYEstimacionDeAyerSoloRehaceLaEstimacion() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY.minusDays(1));
        s.tareaHoraria();
        verify(dao, never()).guardarNiveles(any(), any(), any());
        for (TipoAsignacion t : TipoAsignacion.values()) verify(dao).guardarEstimacionErp(t, null, 0);
    }

    @Test void siFallaNoRevienta() {
        when(dao.hayNiveles(any())).thenThrow(new RuntimeException("sin base"));
        assertDoesNotThrow(() -> s.tareaHoraria());
    }

    @Test void cargaDeHoyConSuNivelYSusHoras() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "REPARACION", 800, 50, 16.0, false, 17.0, 20.0, 17.0),
                2, new RendimientoDAO.NivelGuardado(2, "POSVENTA", 0, 5, 15.0, true, null, null, null)));
        when(dao.estimacionVigente()).thenReturn(Map.of(TipoAsignacion.NORMAL, 1.14));
        when(dao.filas(HOY.minusDays(14), HOY)).thenReturn(List.of(new RendimientoDAO.Fila(
                new FilaTrabajo("R9", 1, A, HOY.atTime(9, 30), "bati13", null), true)));
        var abierta = new Asignacion("A9", 1, "350000000000002", HOY.atTime(9, 0), null, TipoAsignacion.NORMAL, false, false);
        var c = s.cargaDeHoy(List.of(abierta), tecnicoDao.getAllActivos(), id -> 9.0);
        var t1 = c.total().get(1);
        assertEquals(18.0, t1.cien(), 1e-9);              // 16 × 9 / 8
        assertEquals(1.0, t1.hecho(), 1e-9);
        assertEquals(1.14, t1.pendiente(), 1e-9);
        assertEquals(17.0 * 9 / 8, c.objetivoDia().get(1), 1e-9);
        assertEquals(1.0, c.pedidos().get(1).hecho(), 1e-9);    // el IMEI tiene cliente
        assertEquals(0, c.pedidos().get(1).pendiente(), 1e-9);  // la abierta no
        assertEquals(15.0 * 9 / 8, c.total().get(2).cien(), 1e-9);
        assertFalse(c.objetivoDia().containsKey(2));
    }

    @Test void unTecnicoSinNivelDelMesVaConLaMediana() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "REPARACION", 800, 50, 16.0, false, null, null, 16.0)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDeHoy(List.of(), tecnicoDao.getAllActivos(), id -> 8.0);
        assertEquals(16.0, c.total().get(2).cien(), 1e-9);
    }

    @Test void laVistaAgrupaPorPapelYSeGuardaHastaQueSeInvalida() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "REPARACION", 800, 50, 16.0, false, null, null, 16.0),
                2, new RendimientoDAO.NivelGuardado(2, "POSVENTA", 900, 50, 18.0, false, null, null, null)));
        var v = s.vistaTecnicos();
        assertEquals(HOY.minusDays(1), v.hasta());
        assertEquals(List.of("REPARACION", "POSVENTA"), v.grupos().stream().map(VistaTecnicos.Grupo::papel).toList());
        assertEquals(16.0, v.grupos().get(0).media(), 1e-9);
        assertNull(v.grupos().get(1).media());
        assertNull(v.grupos().get(0).filas().get(0).esteMes());     // sin trabajo este mes
        assertEquals(List.of(), v.grupos().get(0).filas().get(0).mesPorCategoria());
        assertEquals(16.0, v.grupos().get(0).equipo().nivel(), 1e-9);      // «Media del grupo»
        assertNull(v.grupos().get(0).equipo().esteMes());
        assertEquals(0.0, v.taller().esteMes(), 1e-9);                        // días laborables del 1 al 15, sin puntos
        assertNull(RendimientoService.porDiaLaborable(List.of(), LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 20), Set.of()));
        s.vistaTecnicos();
        verify(dao, times(1)).filas(any(), any());
        s.invalidar();
        s.vistaTecnicos();
        verify(dao, times(2)).filas(any(), any());
    }
}
