package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.estadisticas.FilaTrabajo;
import com.reparaciones.servidor.estadisticas.Valores;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

/**
 * El cierre con las piezas reales y unos DAO con memoria (spec 2026-12-29-progreso-tecnicos §3.1). De lunes a viernes, de 8:30 a 17:00
 * (8 h), desde el 06/07/2026 cada día: el 1 hace 16 baterías; el 2, 16 glass; el 3 es de Apoyo. La tabla de puntos empieza en la v7
 * (glass 0,625) y la igualación del día 1 la cambia: el glass pasa a valer lo que una batería.
 */
class CierreConPiezasRealesTest extends ConPiezasReales {

    private static final List<Tecnico> TECNICOS = List.of(new Tecnico(1, "Técnico A", true, false),
            new Tecnico(2, "Técnico B", true, false), new Tecnico(3, "Técnico C", true, false));
    private static final Horario OCHO_HORAS = deLunesAViernes();

    // lo que guardaría la base
    private final Map<String, Double> tabla = new HashMap<>(Valores.v7().mapa());
    private final Map<YearMonth, Map<Integer, RendimientoDAO.NivelGuardado>> niveles = new HashMap<>();
    private final Set<YearMonth> calibrados = new HashSet<>(), igualados = new HashSet<>();
    private final SortedMap<LocalDate, List<FotoDia>> cerrados = new TreeMap<>();
    private final List<LocalDate> avances = new ArrayList<>();
    private LocalDate cerradoHasta;
    /** Los días en que no hicieron 16. */
    private final Map<LocalDate, Integer> hechos = new HashMap<>();

    private static Horario deLunesAViernes() {
        Map<DayOfWeek, Horario.Franja> dias = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values())
            if (d.getValue() <= 5) dias.put(d, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(17, 0)));
        return new Horario(dias, true);
    }

    @BeforeEach void montar() {
        Periodos periodos = new Periodos(List.of(new Periodos.Periodo(LocalDate.of(2026, 1, 1), OCHO_HORAS)));
        when(tecnicoDao.getAllActivos()).thenReturn(TECNICOS);
        when(horarioDao.vigentes(any())).thenReturn(Map.of(1, OCHO_HORAS, 2, OCHO_HORAS, 3, OCHO_HORAS));
        when(horarioDao.todos()).thenReturn(Map.of(1, periodos, 2, periodos, 3, periodos));

        when(puntosDao.getValores()).thenAnswer(i -> Map.copyOf(tabla));
        when(puntosDao.getFilas()).thenAnswer(i -> tabla.entrySet().stream()
                .map(e -> new DificultadPuntosDAO.FilaPuntos(e.getKey(), e.getValue(), null, false, null, null, null)).toList());
        doAnswer(i -> tabla.put(i.getArgument(0), i.getArgument(1))).when(puntosDao).guardarErp(anyString(), anyDouble());
        doAnswer(i -> tabla.put(i.getArgument(0), i.getArgument(1))).when(puntosDao).guardarIgualado(anyString(), anyDouble());

        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "TALLER", 3, "APOYO"));
        when(dao.parametros()).thenReturn(Niveles.Parametros.porDefecto());
        when(dao.parametrosDelMes(any())).thenReturn(Optional.empty());
        when(dao.estimacionVigente()).thenReturn(Map.of(TipoAsignacion.NORMAL, 1.6));
        when(dao.filas(any(), any())).thenAnswer(i -> trabajo(i.getArgument(0), i.getArgument(1)));
        when(dao.niveles(any())).thenAnswer(i -> niveles.getOrDefault(i.<YearMonth>getArgument(0), Map.of()));
        when(dao.hayNiveles(any())).thenAnswer(i -> niveles.containsKey(i.<YearMonth>getArgument(0)));
        when(dao.hayNivelesConRacha(any())).thenAnswer(i -> niveles.containsKey(i.<YearMonth>getArgument(0)));
        doAnswer(i -> niveles.put(i.getArgument(0), guardados(i.getArgument(1)))).when(dao)
                .guardarNiveles(any(), anyList(), anyMap(), any());
        when(dao.calibracionIntentada(any())).thenAnswer(i -> calibrados.contains(i.<YearMonth>getArgument(0)));
        doAnswer(i -> calibrados.add(i.getArgument(0))).when(dao).apuntarCalibracion(any());
        when(dao.hayIgualacion(any())).thenAnswer(i -> igualados.contains(i.<YearMonth>getArgument(0)));
        doAnswer(i -> igualados.add(i.getArgument(0))).when(dao).guardarIgualacion(any(), any());

        when(dao.cerradoHasta()).thenAnswer(i -> cerradoHasta);
        doAnswer(i -> {
            cerradoHasta = i.getArgument(0);
            avances.add(cerradoHasta);
            return cerrados.put(cerradoHasta, List.copyOf(i.<List<FotoDia>>getArgument(1)));
        }).when(dao).cerrarDia(any(), anyList());
    }

    private static Map<Integer, RendimientoDAO.NivelGuardado> guardados(List<Niveles.Nivel> calculados) {
        Map<Integer, RendimientoDAO.NivelGuardado> out = new LinkedHashMap<>();
        for (Niveles.Nivel n : calculados)
            out.put(n.idTec(), new RendimientoDAO.NivelGuardado(n.idTec(), n.papel().name(), 0, n.jornadas(), n.nivel(),
                    n.usaMediana(), n.mediaGrupo(), n.mejorGrupo(), n.objetivo()));
        return out;
    }

    private static RendimientoDAO.NivelGuardado nivel(int idTec, String papel, double nivel, Double objetivo) {
        return new RendimientoDAO.NivelGuardado(idTec, papel, nivel * 60, 60, nivel, false, null, null, objetivo);
    }

    /** Lo cerrado entre dos días. En fin de semana, solo si {@link #hechos} lo dice. */
    private List<RendimientoDAO.Fila> trabajo(LocalDate desde, LocalDate hasta) {
        List<RendimientoDAO.Fila> out = new ArrayList<>();
        LocalDate primero = desde.isBefore(Niveles.SUELO) ? Niveles.SUELO : desde;
        for (LocalDate d = primero; !d.isAfter(hasta); d = d.plusDays(1)) {
            int cuantas = hechos.getOrDefault(d, d.getDayOfWeek().getValue() <= 5 ? 16 : 0);
            for (int i = 0; i < cuantas; i++) {
                out.add(fila("R", 1, d, i, "bati13"));
                out.add(fila("G", 2, d, i, "gi13"));
            }
        }
        return out;
    }

    private static RendimientoDAO.Fila fila(String clase, int idTec, LocalDate dia, int i, String pieza) {
        String imei = Long.toString(350000000000000L + idTec * 1_000_000_000L + dia.toEpochDay() * 100 + i);
        return new RendimientoDAO.Fila(new FilaTrabajo(clase + imei, idTec, imei, dia.atTime(9, 0).plusMinutes(10L * i), pieza, null), false);
    }

    /** Servidor parado desde el martes 29/09: el viernes 02/10 faltan el 29, el 30 y el 1, que cae en otro mes. */
    @Test void alCambiarDeMesCadaDiaSeCierraConLaTablaYElObjetivoDeSuMes() {
        LocalDate d29 = LocalDate.of(2026, 9, 29), d30 = d29.plusDays(1), d1 = d29.plusDays(2);
        YearMonth septiembre = YearMonth.of(2026, 9), octubre = YearMonth.of(2026, 10);
        reloj.poner(LocalDate.of(2026, 10, 2).atTime(0, 10));
        hechos.put(d29, 12);
        hechos.put(d1, 8);
        niveles.put(septiembre, Map.of(1, nivel(1, "TALLER", 16, 20.0), 2, nivel(2, "TALLER", 10, 25.0)));
        calibrados.add(septiembre);
        igualados.add(septiembre);
        cerradoHasta = d29.minusDays(1);
        TareaRendimiento tarea = new TareaRendimiento(cierre, rendimiento);

        tarea.ejecutar();
        assertEquals(List.of(d29, d30), avances, "el día 1 no tiene niveles: ni se guarda ni se da por cerrado");
        assertEquals(d30, cerradoHasta);
        assertEquals(List.of(new FotoDia(1, d29, 60, 0, true, 8, 12, 20), new FotoDia(2, d29, 30, 0, true, 8, 7.5, 25)),
                cerrados.get(d29));
        assertEquals(List.of(new FotoDia(1, d30, 80, 0, true, 8, 16, 20), new FotoDia(2, d30, 40, 0, true, 8, 10, 25)),
                cerrados.get(d30));
        // detrás del cierre, la misma vuelta deja la tabla y los objetivos de octubre
        assertEquals(1.0, tabla.get("glass"), 1e-9);
        assertEquals(16, niveles.get(octubre).get(1).objetivo(), 1e-9);
        assertEquals(16, niveles.get(octubre).get(2).objetivo(), 1e-9);

        tarea.ejecutar();
        assertEquals(List.of(d29, d30, d1), avances);
        List<FotoDia> primero = cerrados.get(d1);
        assertEquals(List.of(1, 2), primero.stream().map(FotoDia::idTec).toList());
        for (FotoDia f : primero) {
            assertEquals(50, f.pct(), "técnico " + f.idTec());
            assertEquals(8, f.puntos(), 1e-9);
            assertEquals(16, f.cien(), 1e-9);
        }
    }

    /** Del viernes 11/12 al martes 15/12: el fin de semana se cierra vacío, aunque alguien viniera, y el lunes con la carga de ese día. */
    @Test void loGuardadoEsLaCargaDeEseDiaEnTotalYElFinDeSemanaTambienAvanza() {
        LocalDate sabado = LocalDate.of(2026, 12, 12), domingo = sabado.plusDays(1), lunes = sabado.plusDays(2);
        reloj.poner(lunes.plusDays(1).atTime(0, 10));
        hechos.put(sabado, 3);
        hechos.put(lunes, 10);
        niveles.put(YearMonth.of(2026, 12), Map.of(1, nivel(1, "TALLER", 15, 16.0), 2, nivel(2, "TALLER", 10, null),
                3, nivel(3, "APOYO", 12, null)));
        when(ausenciaDao.salidasEl(lunes)).thenReturn(Map.of(1, new Salidas.Marca(LocalTime.of(19, 0), "Responsable")));
        List<ReparacionResumen> abiertas = List.of(new ReparacionResumen("A_1", "350000000009999", null, null, null, null, null,
                false, false, null, null, 1, 0, null, null, null, 0, false, null, null, null));
        when(reparacionDao.getAsignacionesAbiertasAl(any())).thenReturn(abiertas);
        cerradoHasta = sabado.minusDays(1);

        cierre.cerrarPendientes();

        assertEquals(List.of(sabado, domingo, lunes), avances);
        assertEquals(List.of(), cerrados.get(sabado));
        assertEquals(List.of(), cerrados.get(domingo));
        // el 1, 10 h por su salida marcada; el 2 no tiene objetivo; el 3 es de Apoyo y no tiene foto
        assertEquals(List.of(1, 2), cerrados.get(lunes).stream().map(FotoDia::idTec).toList());
        var total = rendimiento.cargaDe(lunes, abiertas.stream().map(RendimientoService::asignacion).toList(), TECNICOS,
                id -> id == 1 ? 10 : 8).total();
        for (FotoDia f : cerrados.get(lunes)) {
            CargaPuntos.Fila c = total.get(f.idTec());
            assertEquals(new FotoDia(f.idTec(), lunes, FotoDia.redondeado(c.pctHecho()), FotoDia.redondeado(c.pctPendiente()),
                    f.idTec() == 1, f.idTec() == 1 ? 10 : 8, c.hecho(), c.cien()), f);
        }
        assertEquals(List.of(50, 63), cerrados.get(lunes).stream().map(FotoDia::pct).toList());         // 10 de 20 y 6,25 de 10
        assertEquals(List.of(8, 0), cerrados.get(lunes).stream().map(FotoDia::pctPendiente).toList());  // 1,6 de 20
    }
}
