package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** La foto se rehace a los 5 minutos o al invalidarla (spec §6.1). */
class EstadisticasServiceTest {

    static final class Reloj extends Clock {
        Instant ahora;
        Reloj(Instant ahora) { this.ahora = ahora; }
        @Override public ZoneId getZone() { return Jornada.MADRID; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return ahora; }
    }

    @Test void reutilizaLaFotoCincoMinutosYLaRehaceAlInvalidar() {
        EstadisticasDAO dao = mock(EstadisticasDAO.class);
        when(dao.trabajos()).thenReturn(List.of());
        when(dao.tecnicos()).thenReturn(List.of());
        when(dao.festivos()).thenReturn(Map.of());
        DificultadPuntosDAO valores = mock(DificultadPuntosDAO.class);
        when(valores.getValores()).thenReturn(Valores.v7().mapa());
        HorarioDAO horarios = mock(HorarioDAO.class);
        when(horarios.todos()).thenReturn(Map.of());
        Reloj reloj = new Reloj(Instant.parse("2026-12-15T10:00:00Z"));
        EstadisticasService s = new EstadisticasService(dao, valores, horarios, reloj);

        Foto a = s.foto();
        assertSame(a, s.foto());
        assertEquals(LocalDateTime.of(2026, 12, 15, 11, 0), a.calculadoA());      // hora de Madrid
        reloj.ahora = reloj.ahora.plusSeconds(299);
        assertSame(a, s.foto());
        reloj.ahora = reloj.ahora.plusSeconds(2);
        Foto b = s.foto();
        assertNotSame(a, b);
        s.invalidar();
        assertNotSame(b, s.foto());
        verify(dao, times(3)).trabajos();
    }

    @SuppressWarnings("unchecked")
    @Test void siLaFotoNuevaFallaNoSirveLaViejaYLaSiguienteLoVuelveAIntentar() {
        List<FilaTrabajo> rota = mock(List.class);
        when(rota.iterator()).thenThrow(new IllegalStateException("fallo al construir"));
        EstadisticasDAO dao = mock(EstadisticasDAO.class);
        when(dao.trabajos()).thenReturn(List.of(), rota, List.of());
        when(dao.tecnicos()).thenReturn(List.of());
        when(dao.festivos()).thenReturn(Map.of());
        DificultadPuntosDAO valores = mock(DificultadPuntosDAO.class);
        when(valores.getValores()).thenReturn(Valores.v7().mapa());
        HorarioDAO horarios = mock(HorarioDAO.class);
        when(horarios.todos()).thenReturn(Map.of());
        EstadisticasService s = new EstadisticasService(dao, valores, horarios, new Reloj(Instant.parse("2026-12-15T10:00:00Z")));

        Foto a = s.foto();
        s.invalidar();
        assertThrows(IllegalStateException.class, s::foto);        // Foto.construir falla
        Foto b = s.foto();                                          // no la vieja: vuelve a construir
        assertNotSame(a, b);
        assertSame(b, s.foto());
        verify(dao, times(3)).trabajos();
    }

    private static EstadisticasService servicio(EstadisticasDAO dao) {
        when(dao.trabajos()).thenReturn(List.of());
        when(dao.tecnicos()).thenReturn(List.of());
        when(dao.festivos()).thenReturn(Map.of());
        DificultadPuntosDAO valores = mock(DificultadPuntosDAO.class);
        when(valores.getValores()).thenReturn(Valores.v7().mapa());
        HorarioDAO horarios = mock(HorarioDAO.class);
        when(horarios.todos()).thenReturn(Map.of());
        return new EstadisticasService(dao, valores, horarios, new Reloj(Instant.parse("2026-12-31T23:30:00Z")));
    }

    @Test void laFotoPideLosObjetivosDelMesDeSuReloj() {
        EstadisticasDAO dao = mock(EstadisticasDAO.class);
        var o = new Referencias.Objetivo(15.0, 16.0, 17.8);
        // 23:30 UTC del 31/12 ya es enero en Madrid
        when(dao.objetivos(YearMonth.of(2027, 1))).thenReturn(Map.of(1, o));
        Foto f = servicio(dao).foto();
        verify(dao).objetivos(YearMonth.of(2027, 1));
        assertEquals(Map.of(1, o), f.objetivos());
    }

    @Test void siLosObjetivosFallanLaFotoSaleSinObjetivos() {
        EstadisticasDAO dao = mock(EstadisticasDAO.class);
        when(dao.objetivos(any())).thenThrow(new IllegalStateException("tabla no disponible"));
        Foto f = assertDoesNotThrow(() -> servicio(dao).foto());
        assertTrue(f.objetivos().isEmpty());
    }

    @Test void laFotoPuntuaElGlassConLaTablaIgualada() {
        // la foto puntúa con la tabla vigente, que la igualación del día 1 deja igualada (spec 2026-12-17 §10.3)
        Map<String, Double> igualada = new HashMap<>(Valores.v7().mapa());
        igualada.put("glass", 1.25);                               // factor 2: la línea de glass a la escala de reparación
        EstadisticasDAO dao = mock(EstadisticasDAO.class);
        when(dao.trabajos()).thenReturn(List.of(new FilaTrabajo("G1", 1, "350000000000001", LocalDateTime.of(2026, 12, 14, 10, 0), "gi14negra", null)));
        when(dao.tecnicos()).thenReturn(List.of(new TecnicoEst(1, "Técnico A", Papel.TALLER)));
        when(dao.festivos()).thenReturn(Map.of());
        DificultadPuntosDAO valoresDao = mock(DificultadPuntosDAO.class);
        when(valoresDao.getValores()).thenReturn(igualada);
        HorarioDAO horarioDao = mock(HorarioDAO.class);
        when(horarioDao.todos()).thenReturn(Map.of());
        EstadisticasService servicio = new EstadisticasService(dao, valoresDao, horarioDao, new Reloj(Instant.parse("2026-12-15T10:00:00Z")));
        Foto f = servicio.foto();
        assertEquals(1.25, f.porDia().firstEntry().getValue().get(0).puntos(), 1e-9);
    }
}
