package com.reparaciones.servidor.rendimiento;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.estadisticas.FilaTrabajo;
import com.reparaciones.servidor.estadisticas.Valores;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * El panel de carga, la barra del técnico y la foto del cierre dan la misma cifra (spec 2026-12-29-progreso-tecnicos §5.1 y §11), con
 * todas las piezas reales y solo los DAO simulados. Seis técnicos de 8:30 a 14:30 (6 h) todos los días:
 * 1 normal, con trabajo pendiente; 2 con la salida a las 18:00 (9 h); 3 sin objetivo; 4 hoy no viene; 5 sin fila en Objetivo_mes (va contra
 * la mediana); 6 en el 99,6 %, que se ve 100. El mismo trabajo se sirve en el último día que se pida (hoy para el panel, ayer para el cierre).
 */
class MismaCifraTest extends ConPiezasReales {

    private static final LocalDate HOY = LocalDate.of(2026, 12, 16), AYER = HOY.minusDays(1), SABADO = LocalDate.of(2026, 12, 19);

    /** Baterías (1 punto cada una) que cierra cada técnico en el día. */
    private static final Map<Integer, Integer> BATERIAS = new TreeMap<>(Map.of(1, 6, 2, 9, 3, 3, 5, 3, 6, 12));
    private static final List<Integer> MEDIDOS = List.of(1, 2, 3, 5, 6);
    /** Con este objetivo, 12 puntos en 6 h son el 99,6 %. */
    private static final double OBJETIVO_99_6 = 12 / 0.996 * 8 / 6;

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    @BeforeEach void montar() {
        reloj.poner(HOY.atTime(12, 0));
        List<Tecnico> tecnicos = new ArrayList<>();
        Map<Integer, String> papeles = new HashMap<>();
        Map<Integer, Horario> vigentes = new HashMap<>();
        Map<Integer, Periodos> periodos = new HashMap<>();
        Horario seisHoras = todosLosDias(LocalTime.of(8, 30), LocalTime.of(14, 30));
        for (int id = 1; id <= 6; id++) {
            tecnicos.add(new Tecnico(id, "Técnico " + "ABCDEF".charAt(id - 1), true, false));
            papeles.put(id, "TALLER");
            vigentes.put(id, seisHoras);
            periodos.put(id, new Periodos(List.of(new Periodos.Periodo(LocalDate.of(2026, 1, 1), seisHoras))));
        }
        when(tecnicoDao.getAllActivos()).thenReturn(tecnicos);
        when(dao.papeles()).thenReturn(papeles);
        when(horarioDao.vigentes(any())).thenReturn(vigentes);
        when(horarioDao.todos()).thenReturn(periodos);
        when(horarioDao.periodos(anyInt())).thenAnswer(i -> periodos.get(i.<Integer>getArgument(0)));
        when(calendario.festivos()).thenReturn(Set.of());
        when(ausenciaDao.ausentesEl(any())).thenReturn(Set.of(4));
        when(ausenciaDao.salidasEl(any())).thenReturn(Map.of(2, new Salidas.Marca(LocalTime.of(18, 0), "Responsable")));
        when(puntosDao.getValores()).thenReturn(Valores.v7().mapa());
        when(dao.parametros()).thenReturn(Niveles.Parametros.porDefecto());
        when(dao.estimacionVigente()).thenReturn(Map.of(TipoAsignacion.NORMAL, 1.5));
        when(dao.niveles(any())).thenReturn(Map.of(
                1, nivel(1, 16, 17.0), 2, nivel(2, 16, 16.0), 3, nivel(3, 10, null), 4, nivel(4, 16, 17.0),
                6, nivel(6, 16, OBJETIVO_99_6)));
        when(dao.filas(any(), any())).thenAnswer(i -> trabajoDe(i.getArgument(1)));
        List<ReparacionResumen> abiertas = List.of(new ReparacionResumen("A_1", "350000000009999", null, null, null, null, null,
                false, false, null, null, 1, 0, null, null, null, 0, false, null, null, null));
        when(reparacionDao.getAsignaciones(any())).thenReturn(abiertas);
        when(reparacionDao.getAsignacionesAbiertasAl(any())).thenReturn(abiertas);
    }

    private static Horario todosLosDias(LocalTime entrada, LocalTime salida) {
        Map<DayOfWeek, Horario.Franja> dias = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) dias.put(d, new Horario.Franja(entrada, salida));
        return new Horario(dias, true);
    }

    private static RendimientoDAO.NivelGuardado nivel(int idTec, double nivel, Double objetivo) {
        return new RendimientoDAO.NivelGuardado(idTec, "TALLER", nivel * 50, 50, nivel, false, null, null, objetivo);
    }

    private static List<RendimientoDAO.Fila> trabajoDe(LocalDate dia) {
        List<RendimientoDAO.Fila> out = new ArrayList<>();
        BATERIAS.forEach((id, cuantas) -> {
            for (int i = 0; i < cuantas; i++)
                out.add(new RendimientoDAO.Fila(new FilaTrabajo("R" + id + "_" + i, id, Long.toString(350000000000000L + id * 100 + i),
                        dia.atTime(9, 0).plusMinutes(10L * i), "bati13", null), false));
        });
        return out;
    }

    private MockHttpServletResponse pedir(String ruta, Set<Rol> roles, Integer idTec) throws Exception {
        String token = "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(20, "usuario_u", "", roles, idTec, 0));
        return mvc.perform(get(ruta).header("Authorization", token)).andReturn().getResponse();
    }

    private JsonNode json(String ruta, Set<Rol> roles, Integer idTec) throws Exception {
        MockHttpServletResponse r = pedir(ruta, roles, idTec);
        assertEquals(200, r.getStatus(), ruta);
        return new ObjectMapper().readTree(r.getContentAsByteArray());
    }

    private JsonNode miProgreso(int idTec) throws Exception {
        return json("/api/mi-progreso", Set.of(Rol.TECNICO), idTec);
    }

    private static JsonNode porTecnico(JsonNode lista, int idTec) {
        for (JsonNode n : lista) if (n.path("idTec").asInt() == idTec) return n;
        return fail("Falta el técnico " + idTec);
    }

    private JsonNode filaDelPanel(int idTec) throws Exception {
        return porTecnico(json("/api/reparaciones/carga-tecnicos", Set.of(Rol.RENDIMIENTO), null).path("total"), idTec);
    }

    private static int redondeado(JsonNode fila, String campo) {
        return (int) Math.round(fila.path(campo).asDouble());
    }

    @Test void elPanelYElTecnicoDanLaMismaCifra() throws Exception {
        Map<Integer, Integer> esperado = Map.of(1, 47, 2, 50, 3, 40, 5, 25, 6, 100);
        for (int id : MEDIDOS) {
            int delPanel = redondeado(filaDelPanel(id), "pctHecho");
            JsonNode suyo = miProgreso(id);
            assertEquals(esperado.get(id).intValue(), delPanel, "panel, técnico " + id);
            assertEquals(delPanel, suyo.path("pct").asInt(), "barra, técnico " + id);
            assertTrue(suyo.path("mide").asBoolean());
            assertEquals(id != 3 && id != 5, suyo.path("conObjetivo").asBoolean(), "objetivo, técnico " + id);
            assertEquals(id != 1 && id != 6, suyo.path("terminado").asBoolean(), "terminado, técnico " + id);
        }
    }

    @Test void quienNoVieneHoyNoTienePorcentajeEnNinguno() throws Exception {
        JsonNode fila = filaDelPanel(4);
        assertTrue(fila.path("ausente").asBoolean());
        assertEquals(0, fila.path("pctHecho").asDouble(), 1e-9);
        JsonNode suyo = miProgreso(4);
        assertTrue(suyo.path("visible").asBoolean());
        assertFalse(suyo.path("mide").asBoolean());
        assertTrue(suyo.path("pct").isNull());
    }

    /** D1: si en el panel baja al marcar que sale más tarde, también le baja a él. */
    @Test void alMarcarUnaSalidaCambianLosDos() throws Exception {
        when(ausenciaDao.salidasEl(any())).thenReturn(Map.of());
        assertEquals(75, redondeado(filaDelPanel(2), "pctHecho"));
        assertEquals(75, miProgreso(2).path("pct").asInt());
        when(ausenciaDao.salidasEl(any())).thenReturn(Map.of(2, new Salidas.Marca(LocalTime.of(18, 0), "Responsable")));
        panel.olvidar();   // lo hace el aviso de cada escritura del taller
        assertEquals(50, redondeado(filaDelPanel(2), "pctHecho"));
        assertEquals(50, miProgreso(2).path("pct").asInt());
    }

    @SuppressWarnings("unchecked")
    @Test void laFotoDelCierreEsLoQueEnsenabaElPanel() throws Exception {
        when(dao.cerradoHasta()).thenReturn(AYER.minusDays(1));
        cierre.cerrarPendientes();
        ArgumentCaptor<List<FotoDia>> fotos = ArgumentCaptor.forClass(List.class);
        verify(dao).cerrarDia(eq(AYER), fotos.capture());
        for (int id : MEDIDOS) {
            FotoDia foto = fotos.getValue().stream().filter(f -> f.idTec() == id).findFirst().orElseThrow();
            JsonNode fila = filaDelPanel(id);
            assertEquals(AYER, foto.fecha());
            assertEquals(redondeado(fila, "pctHecho"), foto.pct(), "hecho, técnico " + id);
            assertEquals(redondeado(fila, "pctPendiente"), foto.pctPendiente(), "pendiente, técnico " + id);
            assertEquals(id != 3 && id != 5, foto.conObjetivo(), "objetivo, técnico " + id);
            assertEquals(fila.path("horasHoy").asDouble(), foto.horas(), 1e-9, "horas, técnico " + id);
        }
    }

    @Test void siLosPuntosFallanElPanelSigueYElTecnicoRecibe503() throws Exception {
        when(dao.niveles(any())).thenReturn(Map.of());   // ni niveles ni mediana: no hay carga en puntos
        assertTrue(filaDelPanel(1).path("puntosHecho").isNull());
        assertEquals(503, pedir("/api/mi-progreso", Set.of(Rol.TECNICO), 1).getStatus());
    }

    // ── La racha del técnico es la del responsable, más el día de hoy si ya suma ──

    @Test void laRachaEsLaMismaEnLasDosVistasYHoyYaSuma() throws Exception {
        rachasIguales(HOY, 5, true);
    }

    /** Trabajan también el sábado, pero en fin de semana la racha no se mueve. */
    @Test void enSabadoLaRachaEsLaMismaYHoyNoSuma() throws Exception {
        rachasIguales(SABADO, 4, false);
    }

    private void rachasIguales(LocalDate hoy, int rachaDelSexto, boolean record) throws Exception {
        reloj.poner(hoy.atTime(12, 0));
        List<LocalDate> laborables = new ArrayList<>();
        for (LocalDate d = hoy.minusDays(1); laborables.size() < 5; d = d.minusDays(1))
            if (d.getDayOfWeek().getValue() <= 5) laborables.add(0, d);
        List<FotoDia> guardadas = new ArrayList<>();
        for (int i = 0; i < 5; i++)
            for (int id : List.of(1, 6))   // el primero corta; los otros cuatro suman
                guardadas.add(new FotoDia(id, laborables.get(i), i == 0 ? 80 : 100 + i, i == 0 ? 20 : 0, true, 6, 10, 10));
        when(dao.primeraFoto()).thenReturn(laborables.get(0));
        when(dao.fotos(any(), any())).thenAnswer(inv -> {
            LocalDate desde = inv.getArgument(0), hasta = inv.getArgument(1);
            return guardadas.stream().filter(f -> !f.fecha().isBefore(desde) && !f.fecha().isAfter(hasta)).toList();
        });
        JsonNode tecnicos = json("/api/rendimiento/dias-100", Set.of(Rol.RENDIMIENTO), null).path("tecnicos");
        for (int id : List.of(1, 6)) {
            assertEquals(4, porTecnico(tecnicos, id).path("racha").path("dias").asInt());
            assertEquals(4, porTecnico(tecnicos, id).path("mejorRacha").path("dias").asInt());
        }
        assertEquals(4, miProgreso(1).path("racha").asInt());                       // hoy va por el 47 %
        JsonNode sexto = miProgreso(6);
        assertEquals(rachaDelSexto, sexto.path("racha").asInt());
        assertEquals(record, sexto.path("esRecord").asBoolean());
    }
}
