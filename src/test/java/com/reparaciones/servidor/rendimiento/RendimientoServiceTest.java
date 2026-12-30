package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.estadisticas.Evento;
import com.reparaciones.servidor.estadisticas.FilaTrabajo;
import com.reparaciones.servidor.estadisticas.Tarea;
import com.reparaciones.servidor.estadisticas.Valores;
import com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha;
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
    final com.reparaciones.servidor.estadisticas.EstadisticasService estadisticas =
            mock(com.reparaciones.servidor.estadisticas.EstadisticasService.class);
    final Clock reloj = Clock.fixed(HOY.atTime(10, 0).atZone(Jornada.MADRID).toInstant(), Jornada.MADRID);
    RendimientoService s;

    @BeforeEach void montar() {
        s = new RendimientoService(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, ausenciaDao, estadisticas, reloj);
        when(puntosDao.getValores()).thenReturn(Valores.v7().mapa());
        when(horarioDao.todos()).thenReturn(Map.of());
        when(horarioDao.vigentes(any())).thenReturn(Map.of());
        when(calendario.festivos()).thenReturn(Set.of());
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(2, "Técnico B", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "APOYO"));
        when(dao.parametros()).thenReturn(Niveles.Parametros.porDefecto());
        when(dao.filas(any(), any())).thenReturn(List.of());
        when(dao.asignacionesCerradas(any(), any())).thenReturn(List.of());
        when(dao.hayIgualacion(any())).thenReturn(true);
        when(dao.calibracionIntentada(any())).thenReturn(true);      // por defecto, el mes ya está calibrado
        when(dao.hayNivelesConRacha(any())).thenReturn(true);        // por defecto, los niveles guardados ya son de la racha
    }

    // ── Objetivo por racha (spec 2026-12-23-objetivo-por-racha §5, §6 y §8) ──

    @Test void conNivelesDeLaReglaViejaLosRehaceConLaNueva() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.hayNivelesConRacha(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap(), any());
        verify(estadisticas).invalidar();                      // Estadísticas lee el objetivo guardado
    }

    @Test void siNoSePuedeLeerLaReglaDeLosNivelesSeRehaceElMes() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.hayNivelesConRacha(DIC)).thenThrow(new RuntimeException("sin base"));
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        assertDoesNotThrow(() -> s.tareaHoraria());
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap(), any());
    }

    @Test void conNivelesDeLaReglaNuevaNoLosRehace() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.hayNivelesConRacha(DIC)).thenReturn(true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verify(dao, never()).guardarNiveles(any(), any(), any(), any());
    }

    @Test void losPesosJuntosTienenQueSumarMenosDeCien() {
        var e = assertThrows(ResponseStatusException.class,
                () -> s.cambiarObjetivos(new VistasRendimiento.Objetivos(40, 60, 60, 20), 1));
        assertEquals("Los dos pesos juntos tienen que sumar menos de 100.", e.getReason());
        var r = assertThrows(ResponseStatusException.class,
                () -> s.previaObjetivos(new VistasRendimiento.Objetivos(10, 25, 60, 4)));
        assertEquals("Las jornadas del mejor tramo van de 5 a 120.", r.getReason());
        assertThrows(ResponseStatusException.class, () -> s.previaObjetivos(new VistasRendimiento.Objetivos(10, 25, 60, 121)));
        assertThrows(ResponseStatusException.class, () -> s.previaObjetivos(new VistasRendimiento.Objetivos(10, 25, 0, 20)));
        when(dao.niveles(DIC)).thenReturn(Map.of());
        assertDoesNotThrow(() -> s.previaObjetivos(new VistasRendimiento.Objetivos(0, 99, 60, 5)));
        verify(dao, never()).guardarParametros(any());
    }

    @Test void laVistaPreviaConOtraRachaUsaLaSerieDelUltimoRehacerSinVolverALeer() {
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();                                     // rehace: guarda la serie en memoria
        clearInvocations(dao);
        when(dao.niveles(DIC)).thenReturn(Map.of());
        s.previaObjetivos(new VistasRendimiento.Objetivos(10, 25, 60, 15));
        verify(dao, never()).filas(any(), any());
    }

    @Test void sinSerieEnMemoriaLaVistaPreviaLeeElAnoUnaVez() {
        when(dao.niveles(DIC)).thenReturn(Map.of());
        s.previaObjetivos(new VistasRendimiento.Objetivos(10, 25, 60, 15));
        s.previaObjetivos(new VistasRendimiento.Objetivos(10, 25, 60, 30));
        verify(dao, times(1)).filas(LocalDate.of(2026, 7, 3), LocalDate.of(2026, 11, 30));
    }

    @Test void elNivelLeeUnAnoYLaCalibracionSeisMeses() {
        // 16/12/2027: el año empieza el 01/12/2026 y la tabla el 01/06/2027, cada uno con los días de antes de la unión de días
        int union = Valores.v7().unionDias();
        Clock otro = Clock.fixed(LocalDate.of(2027, 12, 16).atTime(10, 0).atZone(Jornada.MADRID).toInstant(), Jornada.MADRID);
        s = new RendimientoService(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, ausenciaDao, estadisticas, otro);
        when(dao.hayNiveles(any())).thenReturn(false);
        when(dao.calibracionIntentada(any())).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(LocalDate.of(2027, 12, 16));
        s.tareaHoraria();
        verify(dao).filas(LocalDate.of(2026, 12, 1).minusDays(union), LocalDate.of(2027, 11, 30));
        verify(dao, atLeastOnce()).filas(LocalDate.of(2027, 6, 1).minusDays(union), LocalDate.of(2027, 11, 30));
        verify(ausenciaDao).entre(LocalDate.of(2026, 12, 1), LocalDate.of(2027, 11, 30));
    }

    /** Técnico A (Taller) con baterías cada laborable de noviembre de 2026 a 16 puntos por jornada de 8 h (horario del
     *  taller, 9/9/8/8/6 h: 18, 18, 16, 16 y 12 baterías; 21,1 jornadas). */
    private void unMesDeBaterias() {
        List<RendimientoDAO.Fila> filas = new ArrayList<>();
        long imei = 350000000000100L;
        int n = 0;
        for (LocalDate d = LocalDate.of(2026, 11, 2); !d.isAfter(LocalDate.of(2026, 11, 30)); d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() > 5) continue;
            for (int i = 0; i < Math.round(2 * com.reparaciones.servidor.util.Horario.TALLER.horasDe(d.getDayOfWeek())); i++)
                filas.add(new RendimientoDAO.Fila(new FilaTrabajo("R" + ++n, 1, Long.toString(++imei), d.atTime(9, 30 + i),
                        "bati13", null), false));
        }
        when(dao.filas(any(), any())).thenReturn(filas);
    }

    @SuppressWarnings("unchecked")
    @Test void alRehacerElMesConDiasSuficientesSaleUnObjetivo() {
        // guarda contra volver a pasar una serie vacía a Niveles.calcular (todos los objetivos saldrían null)
        unMesDeBaterias();
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        org.mockito.ArgumentCaptor<List<Niveles.Nivel>> niveles = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(dao).guardarNiveles(eq(DIC), niveles.capture(), anyMap(), any());
        var a = niveles.getValue().stream().filter(n -> n.idTec() == 1).findFirst().orElseThrow();
        assertNotNull(a.objetivo());
        assertEquals(16.0, a.racha().media(), 1e-9);             // 2 baterías por hora = 16 por jornada de 8 h
        assertEquals(16.0, a.objetivo(), 1e-9);                  // con menos de 60 jornadas nadie cuenta: objetivo = racha
        assertNull(niveles.getValue().stream().filter(n -> n.idTec() == 2).findFirst().orElseThrow().objetivo());   // apoyo
    }

    @Test void porCategoriaCuentaLasUnidadesQueDieronPuntos() {
        LocalDate d = LocalDate.of(2026, 12, 9);
        var ev = List.of(
                new Evento(1, A, d.atTime(10, 0), Tarea.CHASIS, null, "chasis13", 'R', null, null, null, false, 3.19),
                new Evento(1, A, d.atTime(10, 5), Tarea.BATERIA, null, "bati13", 'R', null, null, null, false, 0.25),
                new Evento(1, A, d.atTime(10, 6), Tarea.TAPA, null, "tapa13", 'R', null, null, null, false, 0.0));
        var l = RendimientoService.porCategoria(ev, 1, d, d, DiasAusente.NINGUNO);
        assertEquals(2, l.size());                                            // la tapa con chasis vale 0: no sale
        assertEquals(1, l.get(0).unidades());
        assertEquals(1, l.stream().filter(c -> c.puntos() == 0.25).findFirst().orElseThrow().unidades());
    }

    @Test void laVistaLlevaLaRachaLaSemanaYLaCabeceraDelEquipoGuardadas() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(3, "Técnico C", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 3, "TALLER"));
        LocalDate d1 = LocalDate.of(2026, 10, 6), d2 = LocalDate.of(2026, 11, 2), lun = LocalDate.of(2026, 11, 16);
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, 18.75, 21.0, 18.0,
                        16.5, d1, d2, 22, 19.0, lun, 5, 22.5, 3, null, null, null, null),
                3, new RendimientoDAO.NivelGuardado(3, "TALLER", 1400, 70, 20.0, false, 18.75, 21.0, 21.4,
                        21.0, d1, d2, 21, 24.0, lun, 5, 22.5, 3, null, null, null, null)));
        var v = s.vistaTecnicos();
        assertEquals(18.75, v.media(), 1e-9);                      // media de rachas guardada
        assertEquals(21.0, v.mejor(), 1e-9);                       // racha del mejor
        assertEquals(24.0, v.semanaMejor(), 1e-9);                 // la mejor semana del mejor, no la de otro
        assertEquals(22.5, v.referencia(), 1e-9);
        assertEquals(3, v.idMejor());
        var a = v.filas().stream().filter(x -> x.idTec() == 1).findFirst().orElseThrow();
        assertEquals(16.5, a.racha(), 1e-9);
        assertEquals(d1, a.rachaDesde());
        assertEquals(d2, a.rachaHasta());
        assertEquals(22, a.rachaDias());
        assertEquals(19.0, a.semana(), 1e-9);
        assertEquals(lun, a.semanaDesde());
        assertEquals(5, a.semanaDias());
        assertEquals((16.5 + 21.0) / 2, v.equipo().racha(), 1e-9);  // fila «Media del equipo»: media de rachas
        assertNull(v.parametros());                                // filas sin sus parámetros guardados
    }

    // ── Los parámetros de Objetivos entran el día 1 (spec 2026-12-23-objetivo-por-racha §6) ──

    static final Niveles.Parametros DEL_MES = new Niveles.Parametros(10, 25, 60, 20),
            NUEVOS = new Niveles.Parametros(15, 30, 25, 60);

    @SuppressWarnings("unchecked")
    @Test void aMitadDeMesSeRehaceConLosParametrosDelMesAunqueHayanCambiado() {
        unMesDeBaterias();
        when(dao.parametrosDelMes(DIC)).thenReturn(Optional.of(DEL_MES));
        when(dao.parametros()).thenReturn(NUEVOS);                    // alguien los cambió en Objetivos
        s.rehacerMes(DIC);                                            // p. ej. al guardar la tabla de puntos
        var niveles = org.mockito.ArgumentCaptor.forClass(List.class);
        var param = org.mockito.ArgumentCaptor.forClass(Niveles.Parametros.class);
        verify(dao).guardarNiveles(eq(DIC), niveles.capture(), anyMap(), param.capture());
        assertEquals(DEL_MES, param.getValue());
        var a = ((List<Niveles.Nivel>) niveles.getValue()).stream().filter(n -> n.idTec() == 1).findFirst().orElseThrow();
        assertEquals(20, a.racha().dias());                           // racha de 20 jornadas, no de 60
        assertEquals(16.0, a.objetivo(), 1e-9);
    }

    @Test void laTareaDeCadaHoraConCambioDeTablaTambienUsaLosDelMes() {
        when(dao.parametrosDelMes(DIC)).thenReturn(Optional.of(DEL_MES));
        when(dao.parametros()).thenReturn(NUEVOS);
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.hayIgualacion(DIC)).thenReturn(false);               // la igualación cambia la tabla: rehace el mes
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap(), eq(DEL_MES));
    }

    @Test void sinParametrosGuardadosDelMesSeCalculaConLosVigentes() {
        when(dao.parametrosDelMes(DIC)).thenReturn(Optional.empty()); // día 1, o filas de la regla vieja
        when(dao.parametros()).thenReturn(NUEVOS);
        s.rehacerMes(DIC);
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap(), eq(NUEVOS));
    }

    @Test void laVistaPreviaCalculaConLosValoresEditadosAunqueElMesTengaLosSuyos() {
        // protección: la vista previa no lee los parámetros del mes; con ellos (racha de 20) saldría racha 16 y objetivo 16
        unMesDeBaterias();
        when(dao.parametrosDelMes(DIC)).thenReturn(Optional.of(DEL_MES));
        when(dao.parametros()).thenReturn(DEL_MES);
        when(dao.niveles(DIC)).thenReturn(Map.of(1, new RendimientoDAO.NivelGuardado(1, "TALLER", 320, 20, 16.0, false,
                null, null, 16.0, 16.0, null, null, 20, null, null, null, null, null, 10.0, 25.0, 20, 60)));
        var conSesenta = s.previaObjetivos(new VistasRendimiento.Objetivos(10, 25, 60, 60)).get(0);
        assertNull(conSesenta.racha());                              // 60 jornadas seguidas: el mes no las tiene
        assertEquals(16.0, conSesenta.objetivoActual(), 1e-9);
        var conVeinte = s.previaObjetivos(new VistasRendimiento.Objetivos(10, 25, 60, 20)).get(0);
        assertEquals(16.0, conVeinte.racha(), 1e-9);
        verify(dao, never()).parametrosDelMes(any());
    }

    @Test void cambiarObjetivosNoRehaceElMes() {
        s.cambiarObjetivos(new VistasRendimiento.Objetivos(15, 30, 25, 60), 1);
        verify(dao).guardarParametros(NUEVOS);
        verify(dao, never()).guardarNiveles(any(), any(), any(), any());
        verify(dao, never()).parametrosDelMes(any());
    }

    @Test void laVistaExplicaElObjetivoConLosParametrosDelMesYElEquipoCuentaConSuMinimo() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(3, "Técnico C", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 3, "TALLER"));
        when(dao.parametros()).thenReturn(Niveles.Parametros.porDefecto());   // vigente: 60 jornadas para contar
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 300, 30, 10.0, false, 15.0, 20.0, 12.0,
                        null, null, null, null, null, null, null, null, 3, 15.0, 30.0, 60, 25),
                3, new RendimientoDAO.NivelGuardado(3, "TALLER", 1400, 70, 20.0, false, 15.0, 20.0, 21.0,
                        null, null, null, null, null, null, null, null, 3, 15.0, 30.0, 60, 25)));
        var v = s.vistaTecnicos();
        assertEquals(new VistasRendimiento.Objetivos(15, 30, 25, 60), v.parametros());
        assertEquals(15.0, v.equipo().nivel(), 1e-9);               // con 25 jornadas del mes cuentan los dos (con 60, solo C)
        assertEquals(16.5, v.equipo().objetivo(), 1e-9);
    }

    @Test void sinNivelesDelMesLosCalculaSinCalibrar() {
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verify(logDao, never()).insertarIntento(any(), eq("CALIBRACION_PUNTOS"), any());
        verify(dao).guardarNiveles(eq(DIC), argThat(l -> l.size() == 2), anyMap(), any());
        verify(dao).filas(LocalDate.of(2026, 7, 3), LocalDate.of(2026, 11, 30));   // 6 meses (suelo 06/07) con 3 días antes
        verify(dao, never()).asignacionesCerradas(any(), any());
    }

    @Test void conNivelesYEstimacionDeAyerSoloRehaceLaEstimacion() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY.minusDays(1));
        s.tareaHoraria();
        verify(dao, never()).guardarNiveles(any(), any(), any(), any());
        for (TipoAsignacion t : TipoAsignacion.values()) verify(dao).guardarEstimacionErp(t, null, 0);
    }

    @Test void conLaCalibracionDelMesHechaLaTareaSoloIgualaGlassMarcoYLaser() {
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.hayIgualacion(DIC)).thenReturn(false, true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        treintaDiasDeReparacionYDeGlass();
        s.tareaHoraria();
        s.tareaHoraria();
        verify(puntosDao, never()).guardarErp(any(), anyDouble());
        verify(puntosDao, never()).guardarMedida(any(), any(), any(), any(), anyInt());
        verify(puntosDao, never()).guardarIgualado(argThat(c -> !IgualacionGlass.CLAVES.contains(c)), anyDouble());
        verify(puntosDao, never()).actualizar(any(), anyDouble());
        verify(puntosDao, never()).fijarAMano(any(), anyDouble());
        verify(puntosDao, never()).quitarAMano(any());
        verify(logDao, never()).insertarIntento(any(), eq("CALIBRACION_PUNTOS"), any());
        verify(dao, never()).apuntarCalibracion(any());
        verify(puntosDao).guardarIgualado(eq("glass"), anyDouble());
    }

    @Test void sinIgualacionPendienteLaTareaNoEscribeEnLaTabla() {
        // con la calibración y la igualación del mes hechas, nada que escribir
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verifyNoInteractions(estadisticas);
        verify(puntosDao, never()).guardarErp(any(), anyDouble());
        verify(puntosDao, never()).guardarIgualado(any(), anyDouble());
        verify(dao, never()).guardarNiveles(any(), any(), any(), any());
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
        var c = s.cargaDe(HOY, List.of(abierta), tecnicoDao.getAllActivos(), id -> 9.0);
        var t1 = c.total().get(1);
        assertEquals(17.0 * 9 / 8, t1.cien(), 1e-9);      // su objetivo (17) × 9 / 8, no su nivel (16)
        assertEquals(1.0, t1.hecho(), 1e-9);
        assertEquals(1.14, t1.pendiente(), 1e-9);
        assertEquals(17.0 * 9 / 8, c.objetivoDia().get(1), 1e-9);
        assertEquals(1.0, c.pedidos().get(1).hecho(), 1e-9);    // el IMEI tiene cliente
        assertEquals(0, c.pedidos().get(1).pendiente(), 1e-9);  // la abierta no
        assertEquals(15.0 * 9 / 8, c.total().get(2).cien(), 1e-9);
        assertFalse(c.objetivoDia().containsKey(2));
        // 1.20.0: de punta a punta, la fila «bati13» de hoy es «1 Batería» en los dos alcances (su IMEI tiene cliente)
        assertEquals(List.of(new TareaHecha("Batería", 1, null)), t1.tareas());
        assertEquals(List.of(new TareaHecha("Batería", 1, null)), c.pedidos().get(1).tareas());
        assertEquals(List.of(), c.total().get(2).tareas());
    }

    @Test void sinObjetivoElCienEsSuNivelYConObjetivoEsElObjetivo() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 800, 50, 16.0, false, 16.0, 16.0, null),
                2, new RendimientoDAO.NivelGuardado(2, "TALLER", 800, 50, 15.0, false, 15.0, 15.0, 20.0)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDe(HOY, List.of(), tecnicoDao.getAllActivos(), id -> 4.0);
        assertEquals(16.0 * 4 / 8, c.total().get(1).cien(), 1e-9);    // sin objetivo: su nivel
        assertFalse(c.objetivoDia().containsKey(1));
        assertEquals(20.0 * 4 / 8, c.total().get(2).cien(), 1e-9);    // con objetivo: el objetivo
        assertEquals(20.0 * 4 / 8, c.objetivoDia().get(2), 1e-9);
    }

    @Test void unTecnicoSinNivelDelMesVaConLaMediana() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 800, 50, 16.0, false, null, null, 16.0)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDe(HOY, List.of(), tecnicoDao.getAllActivos(), id -> 8.0);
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
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(2, "Técnico B", true, false), new Tecnico(3, "Técnico C", true, false)));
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
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, 16.0, 16.0, 16.0),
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
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(2, "Técnico B", true, false), new Tecnico(3, "Técnico C", true, false),
                new Tecnico(4, "Técnico D", true, false)));
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, null, null, 16.0),
                2, new RendimientoDAO.NivelGuardado(2, "TALLER", 300, 30, 10.0, false, null, null, null),
                3, new RendimientoDAO.NivelGuardado(3, "APOYO", 4000, 100, 40.0, false, null, null, null)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDe(HOY, List.of(), tecnicoDao.getAllActivos(), id -> 8.0);
        assertEquals(16.0, c.total().get(4).cien(), 1e-9);
    }

    @Test void laMedianaDeHoyCuentaConElMinimoDelEquipoDelMes() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(2, "Técnico B", true, false), new Tecnico(4, "Técnico D", true, false)));
        when(dao.parametros()).thenReturn(Niveles.Parametros.porDefecto());   // vigente: 60 jornadas
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, null, null, 16.0,
                        null, null, null, null, null, null, null, null, null, 10.0, 25.0, 20, 25),
                2, new RendimientoDAO.NivelGuardado(2, "TALLER", 300, 30, 10.0, false, null, null, null,
                        null, null, null, null, null, null, null, null, null, 10.0, 25.0, 20, 25)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDe(HOY, List.of(), tecnicoDao.getAllActivos(), id -> 8.0);
        assertEquals(13.0, c.total().get(4).cien(), 1e-9);                   // con 25 jornadas del mes cuentan los dos
    }

    @Test void unInactivoNoEntraEnLaMedianaDeHoy() {
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 1120, 70, 16.0, false, null, null, 16.0),
                9, new RendimientoDAO.NivelGuardado(9, "TALLER", 5000, 100, 50.0, false, null, null, null),
                8, new RendimientoDAO.NivelGuardado(8, "TALLER", 5000, 100, 52.0, false, null, null, null)));
        when(dao.estimacionVigente()).thenReturn(Map.of());
        var c = s.cargaDe(HOY, List.of(), tecnicoDao.getAllActivos(), id -> 8.0);
        assertEquals(16.0, c.total().get(2).cien(), 1e-9);                   // mediana de solo el activo, no 50 ni 52
        assertFalse(c.niveles().containsKey(9));
    }

    @Test void laIgualacionSeHaceUnaVezAlMesAunqueFalleElNivelYLaEstimacionSigue() {
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.hayIgualacion(DIC)).thenReturn(false, true);         // la primera vuelta la guarda
        when(dao.estimacionCalculadaEl()).thenReturn(HOY.minusDays(1));
        doThrow(new RuntimeException("sin base")).when(dao).guardarNiveles(any(), any(), any(), any());
        s.tareaHoraria();
        s.tareaHoraria();
        verify(logDao, times(1)).insertarIntento(eq("ERP"), eq("IGUALACION_GLASS"), anyString());
        verify(dao, times(1)).guardarIgualacion(eq(DIC), any());
        verify(dao, times(2)).guardarNiveles(any(), any(), any(), any());      // rehacerMes corre aunque se saltase la igualación
        verify(dao, times(2)).guardarEstimacionErp(TipoAsignacion.NORMAL, null, 0);
    }

    @Test void siFallaLaIgualacionElNivelDelMesSeCalculaIgual() {
        when(dao.hayNiveles(DIC)).thenReturn(false);
        when(dao.hayIgualacion(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        when(puntosDao.getFilas()).thenThrow(new RuntimeException("sin base"));
        s.tareaHoraria();
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap(), any());
    }

    @Test void elDetalleDeLaCalibracionDiceDiasBateriaYQueHaceConCadaFila() {
        var medidas = new LinkedHashMap<String, CalibracionDias.Medida>();
        medidas.put("bateria", new CalibracionDias.Medida("bateria", 3175, 20.5, null, null));
        medidas.put("chasis", new CalibracionDias.Medida("chasis", 896, 66.6, 3.26, 7.2));
        medidas.put("pantalla", new CalibracionDias.Medida("pantalla", 258, 25.6, 1.25, 35.0));
        medidas.put("otro", new CalibracionDias.Medida("otro", 293, 16.8, 0.82, 9.0));
        var r = new CalibracionDias.Resultado(320, 288, 4, 20.5, medidas, null, 12);
        var acciones = new LinkedHashMap<String, CalibracionDias.Accion>();
        acciones.put("chasis", CalibracionDias.Accion.APLICAR);
        acciones.put("pantalla", CalibracionDias.Accion.MARGEN);
        acciones.put("otro", CalibracionDias.Accion.IGUAL);
        var antes = List.of(new DificultadPuntosDAO.FilaPuntos("chasis", 3.0, 3.0, false, null, null, null));
        assertEquals("Calibración por días mezclados: 288 días de 4 técnicos, batería 20,5 min. chasis 3,0 → 3,26; pantalla: margen; otro: igual",
                RendimientoService.detalleCalibracion(r, acciones, antes));
        var sin = new CalibracionDias.Resultado(150, 135, 3, null, Map.of(), "pocos días (135; hacen falta 200)", 0);
        assertEquals("Calibración por días mezclados: pocos días (135; hacen falta 200). Se quedan los valores de antes",
                RendimientoService.detalleCalibracion(sin, Map.of(), antes));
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
        assertThrows(IllegalStateException.class, () -> s.cargaDe(HOY, List.of(), tecnicoDao.getAllActivos(), id -> 8.0));
    }

    @Test void elDiaUnoIgualaYRehaceElMes() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.hayIgualacion(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verify(dao).guardarIgualacion(eq(DIC), any());
        verify(logDao).insertarIntento(eq("ERP"), eq("IGUALACION_GLASS"), contains("pocos días"));
        verify(puntosDao, never()).guardarIgualado(any(), anyDouble());     // sin datos: se quedan los valores
        verify(dao).guardarNiveles(eq(DIC), any(), anyMap(), any());              // aunque ya hubiera niveles
        // la igualación toca la tabla que lee la foto de la 1.15.0, y el rehacer, el objetivo que lee Estadísticas
        verify(estadisticas, times(2)).invalidar();
    }

    @Test void conNivelesEIgualacionDelMesNoRehaceNada() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        verify(logDao, never()).insertarIntento(any(), eq("CALIBRACION_PUNTOS"), any());
        verify(dao, never()).guardarNiveles(any(), any(), any(), any());
        verifyNoInteractions(estadisticas);   // la tabla no cambia: la foto de las estadísticas sigue valiendo
    }

    @Test void siLaIgualacionFallaAMediasLaFotoSeAvisaIgualYElMesSeRehace() {
        // sin igualación este mes: la igualación escribe glass y se cae al escribir marco (cada UPDATE se confirma solo,
        // así que glass ya cambió en la tabla que lee la foto de la 1.15.0)
        mesYaHecho();
        when(dao.hayIgualacion(DIC)).thenReturn(false);
        treintaDiasDeReparacionYDeGlass();
        doThrow(new RuntimeException("caída")).when(puntosDao).guardarIgualado(eq("marco"), anyDouble());
        assertDoesNotThrow(() -> s.tareaHoraria());
        verify(puntosDao).guardarIgualado(eq("glass"), anyDouble());
        verify(dao, never()).guardarIgualacion(any(), any());          // se reintenta en una hora
        verify(estadisticas, times(2)).invalidar();                      // por la tabla y por el rehacer del mes
        verify(dao).guardarNiveles(eq(DIC), any(), anyMap(), any());          // aunque ya hubiera niveles
    }

    @Test void dosRehacerMesAlMismoTiempoSeSerializan() throws Exception {
        // el primero se queda dentro de guardarNiveles hasta que lo soltamos; el segundo tiene que esperar fuera del cerrojo
        var dentro = new java.util.concurrent.CountDownLatch(1);
        var soltar = new java.util.concurrent.CountDownLatch(1);
        var concurrentes = new java.util.concurrent.atomic.AtomicInteger();
        var maximo = new java.util.concurrent.atomic.AtomicInteger();
        var entradas = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(inv -> {
            maximo.accumulateAndGet(concurrentes.incrementAndGet(), Math::max);
            if (entradas.incrementAndGet() == 1) { dentro.countDown(); soltar.await(); }
            concurrentes.decrementAndGet();
            return null;
        }).when(dao).guardarNiveles(any(), any(), any(), any());
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var f1 = pool.submit(() -> s.rehacerMes(DIC));
            assertTrue(dentro.await(10, java.util.concurrent.TimeUnit.SECONDS));
            var f2 = pool.submit(() -> s.rehacerMes(DIC));
            // determinista: el segundo está en la cola del cerrojo (no depende de un sueño)
            long limite = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (!s.rehacerLock.hasQueuedThreads() && System.nanoTime() < limite) Thread.onSpinWait();
            assertTrue(s.rehacerLock.hasQueuedThreads(), "el segundo rehacerMes debería esperar al primero");
            assertEquals(1, entradas.get());
            soltar.countDown();
            f1.get(10, java.util.concurrent.TimeUnit.SECONDS);
            f2.get(10, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            soltar.countDown();
            pool.shutdownNow();
        }
        assertEquals(2, entradas.get());
        assertEquals(1, maximo.get(), "nunca dos guardarNiveles a la vez");
    }

    // ── Peticiones que rehacen el mes: no esperan al cerrojo más de unos segundos (spec 2026-12-23-objetivo-por-racha §5) ──

    @Test void unaPeticionNoEsperaAlRehacerDeLaTareaYDejaElMesPendiente() throws Exception {
        // la tarea de cada hora se queda dentro de guardarNiveles hasta que la soltamos; la petición no la espera
        mesYaHecho();
        s.esperaPeticionMs = 100;
        var dentro = new java.util.concurrent.CountDownLatch(1);
        var soltar = new java.util.concurrent.CountDownLatch(1);
        var entradas = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(inv -> {
            if (entradas.incrementAndGet() == 1) { dentro.countDown(); soltar.await(); }
            return null;
        }).when(dao).guardarNiveles(any(), any(), any(), any());
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            var tarea = pool.submit(() -> s.rehacerMes(DIC));
            assertTrue(dentro.await(10, java.util.concurrent.TimeUnit.SECONDS));
            long t0 = System.nanoTime();
            assertFalse(s.rehacerMesDesdePeticion(DIC));
            long ms = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
            assertTrue(ms < 2000, "la petición esperó " + ms + " ms");
            assertEquals(1, entradas.get());                      // la petición no rehízo nada
            soltar.countDown();
            tarea.get(10, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            soltar.countDown();
            pool.shutdownNow();
        }
        // el mes quedó por rehacer: la siguiente tarea de cada hora lo rehace aunque ya haya niveles, y solo una vez
        s.tareaHoraria();
        assertEquals(2, entradas.get());
        s.tareaHoraria();
        assertEquals(2, entradas.get());
    }

    @Test void unaPeticionConElCerrojoLibreRehaceElMesEnElMomento() {
        mesYaHecho();
        assertTrue(s.rehacerMesDesdePeticion(DIC));
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap(), any());
        assertFalse(s.rehacerLock.isLocked());
        s.tareaHoraria();                                          // no quedó pendiente
        verify(dao, times(1)).guardarNiveles(any(), any(), any(), any());
    }

    @Test void unaPeticionDesdeElHiloQueYaTieneElCerrojoRehaceIgual() {
        s.rehacerLock.lock();                                       // reentrante, como la tarea de cada hora
        try {
            assertTrue(s.rehacerMesDesdePeticion(DIC));
        } finally {
            s.rehacerLock.unlock();
        }
        verify(dao).guardarNiveles(eq(DIC), anyList(), anyMap(), any());
        assertFalse(s.rehacerLock.isLocked());
    }

    @Test void siLaPeticionFallaElMesQuedaPendienteYLaExcepcionSigue() {
        mesYaHecho();
        doThrow(new RuntimeException("sin base")).doNothing().when(dao).guardarNiveles(any(), any(), any(), any());
        assertThrows(RuntimeException.class, () -> s.rehacerMesDesdePeticion(DIC));
        assertFalse(s.rehacerLock.isLocked());
        s.tareaHoraria();
        verify(dao, times(2)).guardarNiveles(eq(DIC), any(), anyMap(), any());
    }

    @Test void unaPeticionInterrumpidaDejaElMesPendienteYConservaLaInterrupcion() {
        mesYaHecho();
        Thread.currentThread().interrupt();
        boolean hecho = s.rehacerMesDesdePeticion(DIC);
        assertTrue(Thread.interrupted());                           // la interrupción sigue (y aquí se limpia)
        assertFalse(hecho);
        verify(dao, never()).guardarNiveles(any(), any(), any(), any());
        s.tareaHoraria();
        verify(dao, times(1)).guardarNiveles(eq(DIC), any(), anyMap(), any());
    }

    // ── Mes por rehacer (un rehacerMes que falla se reintenta en la tarea de cada hora) ──

    /** Niveles, igualación (el setUp) y estimación de hoy ya hechos. */
    private void mesYaHecho() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
    }

    @Test void siRehacerElMesFallaLaTareaDeCadaHoraLoRehaceUnaVez() {
        // como tras marcar un día pasado en los días que no viene: los niveles del mes ya estaban, así que sin el apunte la
        // tarea no volvería a calcularlos hasta el día 1
        mesYaHecho();
        doThrow(new RuntimeException("sin base")).doNothing().when(dao).guardarNiveles(any(), any(), any(), any());
        assertThrows(RuntimeException.class, () -> s.rehacerMes(DIC));
        s.tareaHoraria();
        verify(dao, times(2)).guardarNiveles(eq(DIC), any(), anyMap(), any());
        s.tareaHoraria();
        verify(dao, times(2)).guardarNiveles(eq(DIC), any(), anyMap(), any());   // ya rehecho: no se repite
    }

    @Test void siFallaElNivelDentroDeLaTareaSeReintentaALaHoraSiguiente() {
        // el día 1 con niveles ya hechos: la igualación cambia la tabla y el rehacerMes de la tarea falla
        mesYaHecho();
        when(dao.hayIgualacion(DIC)).thenReturn(false, true);
        doThrow(new RuntimeException("sin base")).doNothing().when(dao).guardarNiveles(any(), any(), any(), any());
        s.tareaHoraria();
        s.tareaHoraria();
        verify(dao, times(2)).guardarNiveles(eq(DIC), any(), anyMap(), any());
        s.tareaHoraria();
        verify(dao, times(2)).guardarNiveles(eq(DIC), any(), anyMap(), any());
    }

    @Test void siRehacerElMesFallaLaVistaSeVuelveACalcular() {
        when(dao.niveles(DIC)).thenReturn(Map.of());
        s.vistaTecnicos();
        doThrow(new RuntimeException("sin base")).when(dao).guardarNiveles(any(), any(), any(), any());
        assertThrows(RuntimeException.class, () -> s.rehacerMes(DIC));
        s.vistaTecnicos();
        verify(dao, times(2)).filas(any(), eq(HOY.minusDays(1)));   // la vista lee hasta ayer; rehacerMes, hasta el 30/11
    }

    // ── Igualación: una vez al mes, detrás de la calibración ──

    @Test void conElMesCalibradoLaIgualacionSeHaceUnaVez() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.hayIgualacion(DIC)).thenReturn(false, true);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        s.tareaHoraria();
        s.tareaHoraria();
        s.tareaHoraria();
        verify(dao, times(1)).guardarIgualacion(eq(DIC), any());
        verify(logDao, times(1)).insertarIntento(eq("ERP"), eq("IGUALACION_GLASS"), anyString());
        verify(logDao, never()).insertarIntento(any(), eq("CALIBRACION_PUNTOS"), any());
    }

    @Test void siLaIgualacionFallaNoSeGuardaYSeReintentaALaHoraSiguiente() {
        when(dao.hayNiveles(DIC)).thenReturn(true);
        when(dao.hayIgualacion(DIC)).thenReturn(false);
        when(dao.estimacionCalculadaEl()).thenReturn(HOY);
        when(dao.filas(any(), any())).thenThrow(new RuntimeException("sin base"));
        s.tareaHoraria();
        s.tareaHoraria();
        verify(dao, never()).guardarIgualacion(any(), any());
        verify(dao, times(2)).hayIgualacion(DIC);
    }

    // ── La vista ──

    @Test void cambiarLosObjetivosVuelveACalcularLaVista() {
        // técnico 1 con 30 jornadas: con el mínimo de 60 no cuenta para la media del equipo; con 20, sí
        Niveles.Parametros[] p = {Niveles.Parametros.porDefecto()};
        when(dao.parametros()).thenAnswer(i -> p[0]);
        doAnswer(i -> { p[0] = i.getArgument(0); return null; }).when(dao).guardarParametros(any());
        when(dao.niveles(DIC)).thenReturn(Map.of(
                1, new RendimientoDAO.NivelGuardado(1, "TALLER", 300, 30, 10.0, false, null, null, 11.0)));
        assertNull(s.vistaTecnicos().equipo().nivel());
        s.cambiarObjetivos(new VistasRendimiento.Objetivos(10, 20, 20, 20), 7);
        assertEquals(10.0, s.vistaTecnicos().equipo().nivel(), 1e-9);
    }

    @Test void losPuntosDelDiaQueNoVieneNoEntranEnLaCategoriaDelMes() {
        LocalDate lun = LocalDate.of(2026, 12, 14), mar = LocalDate.of(2026, 12, 15);
        when(dao.filas(any(), any())).thenReturn(List.of(
                new RendimientoDAO.Fila(new FilaTrabajo("R1", 1, A, lun.atTime(10, 0), "bati13", null), false),
                new RendimientoDAO.Fila(new FilaTrabajo("R2", 1, "350000000000002", mar.atTime(10, 0), "lcdi13", null), false)));
        when(ausenciaDao.entre(any(), any())).thenReturn(Map.of(1, Set.of(mar)));
        var f = s.vistaTecnicos().filas().stream().filter(x -> x.idTec() == 1).findFirst().orElseThrow();
        assertEquals(1, f.mesPorCategoria().size());                      // la pantalla del martes no sale
        assertEquals(1.0, f.mesPorCategoria().get(0).puntos(), 1e-9);    // la batería del lunes
    }

    @Test void laTablaDiceComoSeIguala() {
        when(puntosDao.getFilas()).thenReturn(List.of(new DificultadPuntosDAO.FilaPuntos("glass", 0.679, 0.679, false, null, null, null)));
        when(dao.ultimaIgualacion()).thenReturn(new IgualacionGlass.Medida(16.4, 15.1, 412, 184));
        var f = s.tablaPuntos().filas().stream().filter(x -> x.clave().equals("glass")).findFirst().orElseThrow();
        assertTrue(f.medible());
        assertEquals("igualado: día de glass 15,1 → día de reparación 16,4 (factor 1,09; 184 y 412 días)", f.medido());
    }

    @Test void siLaCalibracionFallaDejaUnaFilaEnElLogPorDiaYLaIgualacionEspera() {
        mesYaHecho();
        when(dao.calibracionIntentada(any())).thenReturn(false);
        when(dao.hayIgualacion(any())).thenReturn(false);
        when(puntosDao.getFilas()).thenThrow(new RuntimeException("sin base"));
        Instant[] ahora = {HOY.atTime(10, 0).atZone(Jornada.MADRID).toInstant()};
        Clock cambiante = new Clock() {
            @Override public ZoneId getZone() { return Jornada.MADRID; }
            @Override public Clock withZone(ZoneId z) { return this; }
            @Override public Instant instant() { return ahora[0]; }
        };
        s = new RendimientoService(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, ausenciaDao, estadisticas, cambiante);
        s.tareaHoraria();
        s.tareaHoraria();
        verify(logDao, times(1)).insertarIntento(eq("ERP"), eq("CALIBRACION_PUNTOS"),
                contains("falló: sin base; se reintenta cada hora y la igualación de glass espera"));
        ahora[0] = HOY.plusDays(1).atTime(10, 0).atZone(Jornada.MADRID).toInstant();
        s.tareaHoraria();
        verify(logDao, times(2)).insertarIntento(eq("ERP"), eq("CALIBRACION_PUNTOS"), contains("falló"));
        verify(dao, never()).guardarIgualacion(any(), any());          // la igualación espera a la calibración
        verify(dao, never()).apuntarCalibracion(any());
    }

    @Test void laColumnaMedidoExplicaCadaFila() {
        var dia1 = LocalDateTime.of(2027, 1, 1, 7, 0);
        assertEquals("referencia · 1 punto = 20,5 min · 3.175 casos", RendimientoService.textoMedido("bateria",
                new DificultadPuntosDAO.FilaPuntos("bateria", 1.0, null, false, 20.5, 3175, dia1, null, null), null));
        assertEquals("medido 3,26 · 66,6 min · ±7 % · 896 casos · aplicado el 01/01", RendimientoService.textoMedido("chasis",
                new DificultadPuntosDAO.FilaPuntos("chasis", 3.26, 3.26, false, 66.6, 896, dia1, 3.26, 7.2), null));
        assertEquals("medido 0,82 · 16,8 min · ±9 % · 293 casos · igual", RendimientoService.textoMedido("otro",
                new DificultadPuntosDAO.FilaPuntos("otro", 0.8, 0.8, false, 16.8, 293, dia1, 0.82, 9.0), null));
        assertEquals("medido 1,25 · ±35 % · 258 casos · poco preciso, no se aplica", RendimientoService.textoMedido("pantalla",
                new DificultadPuntosDAO.FilaPuntos("pantalla", 1.5, 1.5, false, 25.6, 258, dia1, 1.25, 35.0), null));
        assertEquals("medido 0,82 · ±9 % · 293 casos · igual", RendimientoService.textoMedido("otro",
                new DificultadPuntosDAO.FilaPuntos("otro", 0.8, 0.8, false, null, 293, dia1, 0.82, 9.0), null));
        assertEquals("pocos casos (12; hacen falta 40)", RendimientoService.textoMedido("face_id",
                new DificultadPuntosDAO.FilaPuntos("face_id", 1.0, 1.0, false, null, 12, dia1, null, null), null));
        assertEquals("medido 0,92 · ±12 % · manda el valor a mano", RendimientoService.textoMedido("tapa",
                new DificultadPuntosDAO.FilaPuntos("tapa", 1.1, 0.92, true, 19.0, 150, dia1, 0.92, 12.0), null));
        assertEquals("se mide el día 1 con los días de trabajo", RendimientoService.textoMedido("camara",
                new DificultadPuntosDAO.FilaPuntos("camara", 0.7, 0.7, false, null, null, null), null));
        assertEquals("se mide el día 1 con los días de trabajo", RendimientoService.textoMedido("bateria",
                new DificultadPuntosDAO.FilaPuntos("bateria", 1.0, null, false, null, null, null), null));
        for (String c : List.of("abrir", "cerrar", "revision"))
            assertEquals("a mano", RendimientoService.textoMedido(c, new DificultadPuntosDAO.FilaPuntos(c, 0.375, null, false, null, null, null), null));
        assertEquals("se iguala el día 1 con la línea de reparación", RendimientoService.textoMedido("glass",
                new DificultadPuntosDAO.FilaPuntos("glass", 0.625, null, false, null, null, null), null));
        assertEquals("3.175", RendimientoService.miles(3175));
        assertEquals("896", RendimientoService.miles(896));
        assertEquals("12.345.678", RendimientoService.miles(12345678));
    }

    @Test void elDetalleDeLaIgualacionDiceAntesYDespuesYLoPuestoAMano() {
        var med = new IgualacionGlass.Medida(16.4, 15.1, 412, 184);
        var antes = List.of(
                new DificultadPuntosDAO.FilaPuntos("glass", 0.625, null, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("marco", 0.625, null, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("laser", 0.25, null, false, null, null, null));
        var despues = List.of(
                new DificultadPuntosDAO.FilaPuntos("glass", 0.679, 0.679, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("marco", 0.679, 0.679, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("laser", 0.272, 0.272, false, null, null, null));
        assertEquals("Igualación de glass: día de glass 15,1 → día de reparación 16,4 (factor 1,09; 184 y 412 días). "
                + "glass 0,625 → 0,679; marco 0,625 → 0,679; laser 0,25 → 0,272",
                RendimientoService.detalleIgualacion(med, antes, despues));
        var aMano = List.of(
                new DificultadPuntosDAO.FilaPuntos("glass", 0.7, 0.679, true, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("marco", 0.625, 0.625, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("laser", 0.25, 0.25, false, null, null, null));
        assertEquals("Igualación de glass: día de glass 15,1 → día de reparación 16,4 (factor 1,09; 184 y 412 días). "
                + "glass 0,7 (a mano; el ERP calcula 0,679)",
                RendimientoService.detalleIgualacion(med, antes, aMano));
        assertEquals("Igualación de glass: pocos días para igualar (12 de glass y 40 de reparación; hacen falta 30 de cada). "
                + "Se quedan los valores de antes",
                RendimientoService.detalleIgualacion(new IgualacionGlass.Medida(16.2, 15.0, 40, 12), antes, antes));
    }

    /** 30 días de reparación (técnico 1) y 30 de glass (técnico 3) desde el lunes 06/07/2026, todos del grupo Taller. */
    private void treintaDiasDeReparacionYDeGlass() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(3, "Técnico C", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 3, "TALLER"));
        List<RendimientoDAO.Fila> filas = new ArrayList<>();
        int n = 0;
        for (LocalDate d = LocalDate.of(2026, 7, 6); n < 30; d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() > 5) continue;
            n++;
            filas.add(new RendimientoDAO.Fila(new FilaTrabajo("R" + n, 1, "3500000000001" + (10 + n), d.atTime(10, 0), "bati13", null), false));
            filas.add(new RendimientoDAO.Fila(new FilaTrabajo("G" + n, 3, "3500000000002" + (10 + n), d.atTime(10, 0), "gi13negra", null), false));
        }
        when(dao.filas(any(), any())).thenReturn(filas);
    }

    @Test void laIgualacionMideGEnV7AunqueLaTablaYaEsteIgualada() {
        // spec §14.1: el factor va siempre sobre la v7 y no se acumula. Con glass, marco y láser ya igualados en la tabla, G
        // tiene que salir igual que con la v7 pura, y los valores guardados también.
        treintaDiasDeReparacionYDeGlass();
        var conV7 = s.igualarGlass(DIC);
        Map<String, Double> igualada = new HashMap<>(Valores.v7().mapa());
        igualada.put("glass", 0.9);
        igualada.put("marco", 0.9);
        igualada.put("laser", 0.9);
        when(puntosDao.getValores()).thenReturn(igualada);
        var conTablaIgualada = s.igualarGlass(DIC);
        assertEquals(conV7.g(), conTablaIgualada.g(), 1e-9);
        assertEquals(conV7.factor(), conTablaIgualada.factor(), 1e-9);
        verify(puntosDao, times(2)).guardarIgualado("glass", IgualacionGlass.valores(conV7.factor()).get("glass"));
    }

    @Test void conFactorGuardaLosTresValoresDelErp() {
        treintaDiasDeReparacionYDeGlass();
        var med = s.igualarGlass(DIC);
        assertEquals(30, med.diasR());
        assertEquals(30, med.diasG());
        assertNotNull(med.factor());
        verify(puntosDao).guardarIgualado(eq("glass"), anyDouble());
        verify(puntosDao).guardarIgualado(eq("marco"), anyDouble());
        verify(puntosDao).guardarIgualado(eq("laser"), anyDouble());
        verify(dao).guardarIgualacion(DIC, med);
        verify(logDao).insertarIntento(eq("ERP"), eq("IGUALACION_GLASS"), startsWith("Igualación de glass: día de glass"));
    }

    @Test void laEscalaDeGlassValidaElRango() {
        var e = assertThrows(ResponseStatusException.class,
                () -> s.escalaGlass(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 3, 1), true));
        assertEquals("Rango de 1 a 400 días.", e.getReason());
    }

    @Test void laTareaSePuedeApagarConLaPropiedad() {
        var c = TareaRendimiento.class.getAnnotation(org.springframework.boot.autoconfigure.condition.ConditionalOnProperty.class);
        assertArrayEquals(new String[]{"rendimiento.tarea.activa"}, c.name());
        assertEquals("true", c.havingValue());
        assertTrue(c.matchIfMissing());
    }

    // ── Calibración por días mezclados (spec 2026-12-22-calibracion-dias-mezclados §3, §4 y §7) ──

    /** 106 días laborables (06/07 a 30/11) de tres técnicos del Taller (el 4 está inactivo: solo sale en papeles) con batería
     *  20 min, chasis 66 y otro 18; y uno de Apoyo (el 2) con un chasis al día, que no debe entrar. */
    private void diasExactosDelTaller() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(2, "Técnico B", true, false), new Tecnico(3, "Técnico C", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "APOYO", 3, "TALLER", 4, "TALLER"));
        int[][] semana = {{6, 5, 5}, {15, 2, 6}, {6, 3, 9}, {12, 2, 6}, {9, 0, 10}};   // de lunes a viernes: 540, 540, 480, 480, 360 min
        String[] piezas = {"bati13", "chai13", "otroi13"};
        List<RendimientoDAO.Fila> filas = new ArrayList<>();
        long imei = 350000000000000L;
        int n = 0;
        for (LocalDate d = LocalDate.of(2026, 7, 6); !d.isAfter(LocalDate.of(2026, 11, 30)); d = d.plusDays(1)) {
            int dia = d.getDayOfWeek().getValue();
            if (dia > 5) continue;
            for (int tec : new int[]{1, 3, 4})
                for (int p = 0; p < 3; p++)
                    for (int u = 0; u < semana[dia - 1][p]; u++)
                        filas.add(new RendimientoDAO.Fila(new FilaTrabajo("R" + ++n, tec, Long.toString(++imei), d.atTime(10, 0),
                                piezas[p], p == 2 ? "cambio altavoz" : null), false));
            filas.add(new RendimientoDAO.Fila(new FilaTrabajo("R" + ++n, 2, Long.toString(++imei), d.atTime(10, 0), "chai13", null), false));
        }
        when(dao.filas(any(), any())).thenReturn(filas);
    }

    @Test void calibrarMideConLosDiasDelTallerYAplicaLoQueToca() {
        diasExactosDelTaller();
        when(puntosDao.getFilas()).thenReturn(List.of(
                new DificultadPuntosDAO.FilaPuntos("bateria", 1.0, null, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("chasis", 3.0, 3.0, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("pantalla", 1.5, 1.5, false, null, null, null),
                new DificultadPuntosDAO.FilaPuntos("otro", 0.8, 0.75, true, null, null, null)));
        var r = s.calibrar(DIC);
        assertEquals(318, r.diasAntesDelRecorte());          // 106 días × los 3 del Taller (el inactivo también; Apoyo no)
        assertEquals(288, r.dias());                         // sin el 5 % de cada lado
        verify(puntosDao).guardarMedida("bateria", null, null, 20.0, 2727);
        verify(puntosDao).guardarMedida("chasis", 3.3, 0.0, 66.0, 696);
        verify(puntosDao).guardarMedida("pantalla", null, null, null, 0);
        verify(puntosDao).guardarMedida("otro", 0.9, 0.0, 18.0, 2058);
        verify(puntosDao).guardarErp("chasis", 3.3);        // pasa el margen y se mueve 0,3
        verify(puntosDao).guardarErp("otro", 0.9);          // a mano: solo el valor del ERP (no pisa lo puesto)
        verify(puntosDao, never()).guardarErp(eq("pantalla"), anyDouble());
        verify(puntosDao, never()).guardarErp(eq("bateria"), anyDouble());
        verify(logDao).insertarIntento("ERP", "CALIBRACION_PUNTOS",
                "Calibración por días mezclados: 288 días de 3 técnicos, batería 20,0 min. chasis 3,0 → 3,3; pantalla: pocas; otro: a mano");
        verifyNoInteractions(estadisticas);                  // el aviso y el rehacer los hace la tarea de cada hora
        verify(dao, never()).guardarNiveles(any(), any(), any(), any());
    }

    @Test void elDiaUnoCalibraAntesDeIgualarYDespuesRehaceElMes() {
        mesYaHecho();
        when(dao.calibracionIntentada(DIC)).thenReturn(false);
        when(dao.hayIgualacion(DIC)).thenReturn(false);
        s.tareaHoraria();
        var orden = inOrder(logDao, dao, estadisticas);
        orden.verify(logDao).insertarIntento(eq("ERP"), eq("CALIBRACION_PUNTOS"), contains("pocos días (0; hacen falta 200)"));
        orden.verify(dao).apuntarCalibracion(DIC);
        orden.verify(dao).guardarIgualacion(eq(DIC), any());
        orden.verify(estadisticas).invalidar();
        orden.verify(dao).guardarNiveles(eq(DIC), any(), anyMap(), any());
    }

    @Test void laCalibracionSeHaceUnaVezAlMes() {
        mesYaHecho();
        when(dao.calibracionIntentada(DIC)).thenReturn(false, true);
        s.tareaHoraria();
        s.tareaHoraria();
        s.tareaHoraria();
        verify(dao, times(1)).apuntarCalibracion(DIC);
        verify(logDao, times(1)).insertarIntento(eq("ERP"), eq("CALIBRACION_PUNTOS"), anyString());
        verify(dao, times(1)).guardarNiveles(eq(DIC), any(), anyMap(), any());      // solo tras la calibración
    }

    @Test void siLaCalibracionFallaSeReintentaALaHoraSiguienteYLaIgualacionEspera() {
        mesYaHecho();
        when(dao.calibracionIntentada(DIC)).thenReturn(false);
        when(dao.hayIgualacion(DIC)).thenReturn(false);
        when(puntosDao.getFilas()).thenThrow(new RuntimeException("sin base"));
        s.tareaHoraria();
        s.tareaHoraria();
        verify(dao, never()).apuntarCalibracion(any());
        verify(dao, never()).hayIgualacion(any());             // la igualación espera a la tabla calibrada
        verify(dao, times(2)).calibracionIntentada(DIC);
        verify(estadisticas, times(4)).invalidar();            // pudo escribir a medias: la foto se avisa (y al rehacer)
        verify(dao, times(2)).guardarNiveles(eq(DIC), any(), anyMap(), any());
    }
}
