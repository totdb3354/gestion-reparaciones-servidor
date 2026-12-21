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
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Ritmo por rango para comparar con el programa externo (spec 2026-12-17-carga-por-puntos §14.3). */
class RendimientoRitmoTest {

    final RendimientoDAO dao = mock(RendimientoDAO.class);
    final DificultadPuntosDAO puntosDao = mock(DificultadPuntosDAO.class);
    final HorarioDAO horarioDao = mock(HorarioDAO.class);
    final CalendarioLaboral calendario = mock(CalendarioLaboral.class);
    final TecnicoDAO tecnicoDao = mock(TecnicoDAO.class);
    final LogDAO logDao = mock(LogDAO.class);
    final AusenciaDAO ausenciaDao = mock(AusenciaDAO.class);
    final Clock reloj = Clock.fixed(LocalDate.of(2026, 12, 16).atTime(10, 0).atZone(Jornada.MADRID).toInstant(), Jornada.MADRID);
    RendimientoService s;

    @BeforeEach void montar() {
        s = new RendimientoService(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, ausenciaDao, mock(com.reparaciones.servidor.estadisticas.EstadisticasService.class), reloj);
        when(horarioDao.todos()).thenReturn(Map.of());
        when(horarioDao.vigentes(any())).thenReturn(Map.of());
        when(calendario.festivos()).thenReturn(Set.of());
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false),
                new Tecnico(2, "Técnico B", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "APOYO"));
        when(dao.filas(any(), any())).thenReturn(List.of());
    }

    @Test void ritmoDeUnRangoConLosValoresV7() {
        when(puntosDao.getValores()).thenReturn(Map.of("bateria", 2.0));   // tabla calibrada: no debe usarse con v7
        when(dao.filas(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 30))).thenReturn(List.of(new RendimientoDAO.Fila(
                new FilaTrabajo("R1", 1, "350000000000001", LocalDateTime.of(2026, 11, 30, 10, 0), "bati13", null), false)));
        var r = s.ritmo(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30), true);
        var t1 = r.stream().filter(x -> x.idTec() == 1).findFirst().orElseThrow();
        assertEquals("Técnico A", t1.nombre());
        assertEquals("TALLER", t1.papel());
        assertEquals(1.0, t1.puntos(), 1e-9);
        assertEquals(1.125, t1.jornadas(), 1e-9);    // lunes con horario del taller: 9 h / 8 = 1,125 (JornadasTest)
        var t2 = r.stream().filter(x -> x.idTec() == 2).findFirst().orElseThrow();
        assertEquals("APOYO", t2.papel());
        assertEquals(0.0, t2.puntos(), 1e-9);
    }

    @Test void unDiaQueNoVieneNoEsJornadaEnElRitmoDelRango() {
        when(dao.filas(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 30))).thenReturn(List.of(new RendimientoDAO.Fila(
                new FilaTrabajo("R1", 1, "350000000000001", LocalDateTime.of(2026, 11, 30, 10, 0), "bati13", null), false)));
        when(ausenciaDao.entre(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30)))
                .thenReturn(Map.of(1, Set.of(LocalDate.of(2026, 11, 30))));
        var t1 = s.ritmo(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30), true).stream()
                .filter(x -> x.idTec() == 1).findFirst().orElseThrow();
        assertEquals(0.0, t1.puntos(), 1e-9);
        assertEquals(0.0, t1.jornadas(), 1e-9);
        assertEquals(1.0, t1.puntosExtra(), 1e-9);   // lo editado ese día sale aparte: el script lo enseña como diferencia
    }

    @Test void sinGrupoGuardadoVaEnTaller() {
        when(dao.papeles()).thenReturn(Map.of(1, "APOYO"));
        var r = s.ritmo(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30), true);
        assertEquals("TALLER", r.stream().filter(x -> x.idTec() == 2).findFirst().orElseThrow().papel());
    }

    @Test void sinV7UsaLaTablaVigente() {
        when(puntosDao.getValores()).thenReturn(Valores.v7().mapa().entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> e.getKey().equals("bateria") ? 2.0 : e.getValue())));
        when(dao.filas(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 30))).thenReturn(List.of(new RendimientoDAO.Fila(
                new FilaTrabajo("R1", 1, "350000000000001", LocalDateTime.of(2026, 11, 30, 10, 0), "bati13", null), false)));
        var r = s.ritmo(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30), false);
        assertEquals(2.0, r.stream().filter(x -> x.idTec() == 1).findFirst().orElseThrow().puntos(), 1e-9);
    }

    @Test void unRangoDemasiadoLargoEs422() {
        var e = assertThrows(ResponseStatusException.class, () -> s.ritmo(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 12, 1), true));
        assertEquals(422, e.getStatusCode().value());
        verifyNoInteractions(dao);
    }

    @Test void cuatrocientosDiasIncluidosLosDosExtremosSeAceptan() {
        assertDoesNotThrow(() -> s.ritmo(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 2, 4), true));
    }

    @Test void cuatrocientosUnDiasEs422SinTocarLaBase() {
        var e = assertThrows(ResponseStatusException.class, () -> s.ritmo(LocalDate.of(2026, 1, 1), LocalDate.of(2027, 2, 5), true));
        assertEquals(422, e.getStatusCode().value());
        verifyNoInteractions(dao);
    }

    @Test void unRangoAlReves422() {
        var e = assertThrows(ResponseStatusException.class, () -> s.ritmo(LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 1), false));
        assertEquals(422, e.getStatusCode().value());
        verifyNoInteractions(dao);
    }

    @Test void quienYaNoEstaPeroTrabajoEnElRangoSigueContando() {
        var baja = new Tecnico(3, "Técnico C", false, true);
        when(tecnicoDao.getAll()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false), baja));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "APOYO", 3, "APOYO"));
        when(dao.filas(LocalDate.of(2026, 11, 27), LocalDate.of(2026, 11, 30))).thenReturn(List.of(new RendimientoDAO.Fila(
                new FilaTrabajo("R1", 3, "350000000000001", LocalDateTime.of(2026, 11, 30, 10, 0), "bati13", null), false)));
        var r = s.ritmo(LocalDate.of(2026, 11, 30), LocalDate.of(2026, 11, 30), true);
        var c = r.stream().filter(x -> x.idTec() == 3).findFirst().orElseThrow();
        assertEquals("Técnico C", c.nombre());
        assertEquals("APOYO", c.papel());
        assertEquals(1.0, c.puntos(), 1e-9);
        assertEquals(3, r.size());    // A y B (activos, a cero) y C (de baja, con trabajo)
    }
}
