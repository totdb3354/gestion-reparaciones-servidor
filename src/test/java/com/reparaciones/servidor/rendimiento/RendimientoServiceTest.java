package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.AusenciaDAO;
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
    final AusenciaDAO ausenciaDao = mock(AusenciaDAO.class);
    final Clock reloj = Clock.fixed(HOY.atTime(10, 0).atZone(Jornada.MADRID).toInstant(), Jornada.MADRID);
    RendimientoService s;

    @BeforeEach void montar() {
        s = new RendimientoService(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, ausenciaDao, reloj);
        when(puntosDao.getValores()).thenReturn(Valores.v7().mapa());
        when(horarioDao.todos()).thenReturn(Map.of());
        when(horarioDao.vigentes(any())).thenReturn(Map.of());
        when(calendario.festivos()).thenReturn(Set.of());
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, true, false),
                new Tecnico(2, "Técnico B", true, true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "APOYO"));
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
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 800, 50, 16.0, false, 17.0, 20.0, 17.0),
                2, new RendimientoDAO.NivelGuardado(2, "APOYO", 0, 5, 15.0, true, null, null, null)));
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
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 800, 50, 16.0, false, null, null, 16.0)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDeHoy(List.of(), tecnicoDao.getAllActivos(), id -> 8.0);
        assertEquals(16.0, c.total().get(2).cien(), 1e-9);
    }

    @Test void rehacerElMesLeeLosDiasQueNoVieneDeLaVentana() {
        s.rehacerMes(DIC);
        verify(ausenciaDao).entre(LocalDate.of(2026, 7, 6), LocalDate.of(2026, 11, 30));
    }

    @Test void unDiaQueNoVieneNoCuentaEnElEsteMesDeLaVista() {
        LocalDate lun = LocalDate.of(2026, 12, 14), mar = LocalDate.of(2026, 12, 15);
        when(dao.filas(any(), any())).thenReturn(List.of(
                new RendimientoDAO.Fila(new FilaTrabajo("R1", 1, A, lun.atTime(10, 0), "bati13", null), false),
                new RendimientoDAO.Fila(new FilaTrabajo("R2", 1, "350000000000002", mar.atTime(10, 0), "bati13", null), false)));
        when(ausenciaDao.entre(any(), any())).thenReturn(Map.of(1, Set.of(mar)));
        var f = s.vistaTecnicos().filas().stream().filter(x -> x.idTec() == 1).findFirst().orElseThrow();
        assertEquals(1.0 / 1.125, f.estaSemana(), 1e-9);   // solo el lunes es jornada
        assertEquals(2.0, s.vistaTecnicos().produccion().puntos(), 1e-9);   // lo que genera el taller cuenta los dos
    }

    @Test void losPuntosDelDiaQueNoVieneNoSubenSuRitmo() {
        // la prueba de arriba da lo mismo con y sin el día (1 / 1,125 = 2 / 2,25): aquí el martes tiene más puntos
        LocalDate lun = LocalDate.of(2026, 12, 14), mar = LocalDate.of(2026, 12, 15);
        when(dao.filas(any(), any())).thenReturn(List.of(
                new RendimientoDAO.Fila(new FilaTrabajo("R1", 1, A, lun.atTime(10, 0), "bati13", null), false),
                new RendimientoDAO.Fila(new FilaTrabajo("R2", 1, "350000000000002", mar.atTime(10, 0), "bati13", null), false),
                new RendimientoDAO.Fila(new FilaTrabajo("R3", 1, "350000000000003", mar.atTime(11, 0), "bati13", null), false)));
        when(ausenciaDao.entre(any(), any())).thenReturn(Map.of(1, Set.of(mar)));
        var v = s.vistaTecnicos();
        var f = v.filas().stream().filter(x -> x.idTec() == 1).findFirst().orElseThrow();
        assertEquals(1.0 / 1.125, f.estaSemana(), 1e-9);
        assertEquals(1.0 / 1.125, f.esteMes(), 1e-9);
        assertEquals(3.0, v.produccion().puntos(), 1e-9);
    }

    @Test void laVistaSeGuardaHastaQueSeInvalida() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, null, null, 16.0),
                2, new RendimientoDAO.NivelGuardado(2, "APOYO", 0, 50, 16.0, true, null, null, null)));
        var v = s.vistaTecnicos();
        assertEquals(HOY.minusDays(1), v.hasta());
        assertNull(v.filas().get(0).esteMes());                     // sin trabajo este mes
        assertEquals(List.of(), v.filas().get(0).mesPorCategoria());
        assertEquals(16.0, v.equipo().nivel(), 1e-9);              // «Media del grupo»
        assertNull(v.equipo().esteMes());
        assertEquals(0.0, v.taller().esteMes(), 1e-9);                        // días laborables del 1 al 15, sin puntos
        assertNull(RendimientoService.porDiaLaborable(List.of(), LocalDate.of(2026, 12, 19), LocalDate.of(2026, 12, 20), Set.of()));
        s.vistaTecnicos();
        verify(dao, times(1)).filas(any(), any());
        s.invalidar();
        s.vistaTecnicos();
        verify(dao, times(2)).filas(any(), any());
    }

    @Test void laVistaSoloPromediaConLosQueLlegaranAlMinimoDelEquipoYLosInactivosNoSalen() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, true, false),
                new Tecnico(2, "Técnico B", true, true, false), new Tecnico(3, "Técnico C", true, true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "TALLER", 3, "TALLER", 9, "TALLER"));
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, null, null, 16.0),
                2, new RendimientoDAO.NivelGuardado(2, "TALLER", 300, 30, 10.0, false, 16.0, 16.0, 11.5),
                3, new RendimientoDAO.NivelGuardado(3, "TALLER", 0, 0, 16.0, true, null, null, null),
                9, new RendimientoDAO.NivelGuardado(9, "TALLER", 5000, 100, 50.0, false, null, null, null)));
        when(dao.filas(any(), any())).thenReturn(List.of(new RendimientoDAO.Fila(
                new FilaTrabajo("R9", 9, A, HOY.minusDays(1).atTime(9, 30), "bati13", null), false)));
        var vista = s.vistaTecnicos();
        assertTrue(vista.taller().esteMes() > 0);                            // lo del inactivo sigue en la línea «Taller»
        assertEquals(3, vista.filas().size());                               // el 9 (inactivo) no sale
        assertEquals(16.0, vista.media(), 1e-9);                             // el de 30 jornadas y el de 0 no cuentan
        assertEquals(16.0, vista.mejor(), 1e-9);
        assertEquals(16.0, vista.equipo().nivel(), 1e-9);
        assertEquals(16.0, vista.equipo().objetivo(), 1e-9);                 // el objetivo de B (11,5) no entra en la fila
    }

    @Test void laVistaTieneUnaSolaTablaYElApoyoAparte() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, null, null, 16.0),
                2, new RendimientoDAO.NivelGuardado(2, "APOYO", 0, 10, 16.0, true, null, null, null)));
        LocalDate mar = LocalDate.of(2026, 12, 15);
        when(dao.filas(any(), any())).thenReturn(List.of(
                new RendimientoDAO.Fila(new FilaTrabajo("R1", 1, A, mar.atTime(10, 0), "bati13", null), false),
                new RendimientoDAO.Fila(new FilaTrabajo("R2", 1, "350000000000002", mar.atTime(20, 30), "bati13", null), false),
                new RendimientoDAO.Fila(new FilaTrabajo("R3", 2, "350000000000003", mar.atTime(11, 0), "lcdi13", null), false)));
        var v = s.vistaTecnicos();
        assertEquals(List.of(1), v.filas().stream().map(VistaTecnicos.FilaTecnico::idTec).toList());
        assertEquals(List.of(2), v.apoyo().stream().map(VistaTecnicos.FilaApoyo::idTec).toList());
        assertEquals(16.0, v.media(), 1e-9);
        var p = v.produccion();
        assertEquals(1.0, p.puntos(), 1e-9);            // la batería de las 10:00
        assertEquals(1, p.telefonos());
        assertEquals(1.0, p.puntosExtra(), 1e-9);       // la de las 20:30
        assertEquals(1, p.telefonosExtra());
        assertEquals(1.5, p.puntosApoyo(), 1e-9);       // la pantalla del apoyo
        assertEquals(1, p.telefonosApoyo());
        assertEquals(1.0 / 11, v.taller().esteMes(), 1e-9);   // del 1 al 15/12, 11 días laborables; sin extra ni apoyo
        var ap = v.apoyo().get(0);
        assertEquals(1.5, ap.puntosMes(), 1e-9);
        assertEquals(1, ap.telefonosMes());
        assertEquals(1.5, ap.puntosSemana(), 1e-9);
        assertEquals(0, ap.telefonosMesAnterior());
    }

    @Test void unTelefonoConLineasEnHorarioYFueraCuentaEnHorario() {
        LocalDate mar = LocalDate.of(2026, 12, 15);
        when(dao.filas(any(), any())).thenReturn(List.of(
                new RendimientoDAO.Fila(new FilaTrabajo("R1", 1, A, mar.atTime(10, 0), "bati13", null), false),
                new RendimientoDAO.Fila(new FilaTrabajo("R2", 1, A, mar.atTime(20, 30), "lcdi13", null), false)));
        var p = s.vistaTecnicos().produccion();
        assertEquals(1, p.telefonos());
        assertEquals(0, p.telefonosExtra());
        assertTrue(p.puntosExtra() > 0);
    }

    @Test void laMedianaDeHoyNoCuentaApoyoNiLosQueNoLlegaranAlMinimo() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, true, false),
                new Tecnico(2, "Técnico B", true, true, false), new Tecnico(3, "Técnico C", true, true, false),
                new Tecnico(4, "Técnico D", true, true, false)));
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, null, null, 16.0),
                2, new RendimientoDAO.NivelGuardado(2, "TALLER", 300, 30, 10.0, false, null, null, null),
                3, new RendimientoDAO.NivelGuardado(3, "APOYO", 4000, 100, 40.0, false, null, null, null)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDeHoy(List.of(), tecnicoDao.getAllActivos(), id -> 8.0);
        assertEquals(16.0, c.total().get(4).cien(), 1e-9);
    }

    @Test void unInactivoNoEntraEnLaMedianaDeHoy() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, null, null, 16.0),
                9, new RendimientoDAO.NivelGuardado(9, "TALLER", 5000, 100, 50.0, false, null, null, null),
                8, new RendimientoDAO.NivelGuardado(8, "TALLER", 5000, 100, 52.0, false, null, null, null)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDeHoy(List.of(), tecnicoDao.getAllActivos(), id -> 8.0);
        assertEquals(16.0, c.total().get(2).cien(), 1e-9);                   // mediana de solo el activo, no 50 ni 52
        assertFalse(c.niveles().containsKey(9));
    }

    @Test void laCalibracionSeHaceUnaVezAlMesAunqueFalleElNivelYLaEstimacionSigue() {
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY.minusDays(1));
        doThrow(new RuntimeException("sin base")).when(dao).guardarNiveles(any(), any(), any());
        when(puntosDao.getFilas()).thenReturn(List.of(), List.of(new DificultadPuntosDAO.FilaPuntos(
                "bati13", 1.0, 1.0, false, 15.0, 30, HOY.atTime(10, 1))));
        s.tareaHoraria();
        s.tareaHoraria();
        verify(logDao, times(1)).insertarIntento(eq("ERP"), eq("CALIBRACION_PUNTOS"), anyString());
        verify(dao, times(2)).guardarNiveles(any(), any(), any());      // rehacerMes corre aunque calibrar fallase o se saltase
        verify(dao, times(2)).guardarEstimacionErp(TipoAsignacion.NORMAL, null, 0);
    }

    @Test void siFallaLaCalibracionElNivelDelMesSeCalculaIgual() {
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        when(puntosDao.getFilas()).thenThrow(new RuntimeException("sin base"));
        s.tareaHoraria();
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap());
    }

    @Test void elDetalleDeLaCalibracionSoloListaLoQueCambia() {
        var cambia = new CalibracionFilas.Medida("bati13", 30, 40, 3);          // 2,0 puntos
        var igual = new CalibracionFilas.Medida("pant13", 15, 35, 3);           // 1,0 punto
        var aMano = new CalibracionFilas.Medida("cam13", 45, 33, 3);            // 3,0 pero a mano
        var antes = List.of(
                new DificultadPuntosDAO.FilaPuntos("bati13", 1.5, 1.5, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("pant13", 1.0, 1.0, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("cam13", 2.0, 2.5, true, null, null, null));
        String d = RendimientoService.detalleCalibracion(
                new TreeMap<>(Map.of("bati13", cambia, "pant13", igual, "cam13", aMano)), antes);
        assertEquals("bati13: 1,5 -> 2,0 (30,0 min, 40 casos)", d);
        assertEquals("sin cambios en los puntos (medidas: 1)",
                RendimientoService.detalleCalibracion(Map.of("pant13", igual), antes));
    }

    @Test void siSeInvalidaMientrasSeConstruyeLaVistaNoSeGuardaLaViejaYSeReconstruye() {
        when(dao.niveles(DIC)).thenAnswer(inv -> { s.invalidar(); return Map.of(); });
        s.vistaTecnicos();
        verify(dao, times(1)).filas(any(), any());
        when(dao.niveles(DIC)).thenReturn(Map.of());
        s.vistaTecnicos();
        verify(dao, times(2)).filas(any(), any());
        s.vistaTecnicos();
        verify(dao, times(2)).filas(any(), any());
    }

    @Test void sinNivelesNiMedianaLaCargaNoSeInventaYLanza() {
        when(dao.niveles(DIC)).thenReturn(Map.of());
        when(dao.estimacionVigente()).thenReturn(Map.of());
        assertThrows(IllegalStateException.class, () -> s.cargaDeHoy(List.of(), tecnicoDao.getAllActivos(), id -> 8.0));
    }

    @Test void laTareaSePuedeApagarConLaPropiedad() {
        var c = TareaRendimiento.class.getAnnotation(org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"rendimiento.tarea.activa"}, c.name());
        assertEquals("true", c.havingValue());
        assertTrue(c.matchIfMissing());
    }
}
