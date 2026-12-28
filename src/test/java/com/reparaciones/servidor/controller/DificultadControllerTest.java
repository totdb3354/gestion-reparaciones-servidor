package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.model.ValorDificultad;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.Niveles;
import com.reparaciones.servidor.rendimiento.RendimientoDAO;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.service.ValoresDificultadService;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DificultadControllerTest {

    private final DificultadPuntosDAO dao = mock(DificultadPuntosDAO.class);
    private final LogDAO logDao = mock(LogDAO.class);
    private final RendimientoService rendimiento = mock(RendimientoService.class);
    private final ValoresDificultadService valores = spy(new ValoresDificultadService(dao, logDao));
    private final EstadisticasService est = mock(EstadisticasService.class);
    private final DificultadController ctl = new DificultadController(dao, valores, rendimiento, est);
    private final UsuarioPrincipal admin = new UsuarioPrincipal(1, "admin", "x", "ADMIN", null);

    @org.junit.jupiter.api.BeforeEach void hoy() { when(rendimiento.hoy()).thenReturn(LocalDate.of(2026, 12, 16)); }

    @Test void getDevuelveLaTabla() {
        when(dao.getAll()).thenReturn(List.of(new ValorDificultad("bateria", 1.0)));
        assertEquals(1, ctl.getValores().size());
    }

    @Test void putActualizaYLogueaSoloLosCambios() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0, "chasis", 2.0));
        when(dao.fijarAMano("chasis", 3.0)).thenReturn(1);
        ctl.actualizarValores(List.of(
                new ValorDificultad("bateria", 1.0),   // sin cambio → ni update ni log
                new ValorDificultad("chasis", 3.0)), admin);
        verify(dao, never()).actualizar(eq("bateria"), anyDouble());
        verify(dao, never()).actualizar(anyString(), anyDouble());
        verify(dao).fijarAMano("chasis", 3.0);   // chasis lo calibra el ERP: queda a mano para que la calibración no lo pise
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("chasis: 2,0 -> 3,0"));
    }

    @Test void elLogLlevaTresDecimales() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        when(dao.fijarAMano("glass", 0.625)).thenReturn(1);
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("glass: 0,5 -> 0,625"));
    }

    @Test void putRechazaNegativosYNoEscribe() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> ctl.actualizarValores(List.of(new ValorDificultad("bateria", -0.5)), admin));
        assertEquals(422, ex.getStatusCode().value());
        verify(dao, never()).actualizar(anyString(), anyDouble());
        verifyNoInteractions(logDao);
    }

    @Test void putRechazaClaveDesconocida() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> ctl.actualizarValores(List.of(new ValorDificultad("revision", 0.13)), admin));
        assertEquals(422, ex.getStatusCode().value());
        verify(dao, never()).actualizar(anyString(), anyDouble());
    }

    @Test void putConservaDosDecimalesEnElLog() {
        when(dao.getValores()).thenReturn(Map.of("pulido", 0.25));
        when(dao.actualizar("pulido", 0.75)).thenReturn(1);
        ctl.actualizarValores(List.of(new ValorDificultad("pulido", 0.75)), admin);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("pulido: 0,25 -> 0,75"));
    }

    @Test void unaIgualadaSeFijaAManoYLasDemasSeActualizanSinMarca() {
        // desde el 22/12 solo glass, marco y láser los calcula el ERP; batería (antes medida por tiempo) va como revisión
        when(dao.getValores()).thenReturn(Map.of("glass", 0.625, "bateria", 1.0, "revision", 0.2));
        when(rendimiento.hoy()).thenReturn(LocalDate.of(2026, 12, 16));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.7), new ValorDificultad("bateria", 2.0),
                new ValorDificultad("revision", 0.25)), admin);
        verify(dao).fijarAMano("glass", 0.7);
        verify(dao, never()).fijarAMano(eq("bateria"), anyDouble());
        verify(dao, never()).fijarAMano(eq("revision"), anyDouble());
        verify(dao).actualizar("bateria", 2.0);
        verify(dao).actualizar("revision", 0.25);
        verify(dao, never()).actualizar(eq("glass"), anyDouble());
        verify(rendimiento).rehacerMesDesdePeticion(java.time.YearMonth.of(2026, 12));
    }

    @Test void glassMarcoYLaserQuedanAManoPorqueLosIgualaElErp() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.625, "laser", 0.25));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.7), new ValorDificultad("laser", 0.3)), admin);
        verify(dao).fijarAMano("glass", 0.7);
        verify(dao).fijarAMano("laser", 0.3);
        verify(dao, never()).actualizar(anyString(), anyDouble());
    }

    @Test void elMesSeRehaceCuandoElGuardadoYaHaTerminado() {
        // el guardado (con su transacción) termina antes: rehacerMes no corre dentro de ella (error 1020, filas bloqueadas
        // mientras lee 6 meses y la vista viendo datos sin confirmar)
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ctl.actualizarValores(List.of(new ValorDificultad("bateria", 2.0)), admin);
        InOrder orden = inOrder(valores, dao, logDao, rendimiento);
        orden.verify(valores).guardar(anyList(), eq(1));
        orden.verify(dao).actualizar("bateria", 2.0);
        orden.verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), anyString());
        orden.verify(rendimiento).rehacerMesDesdePeticion(YearMonth.of(2026, 12));
    }

    @Test void laTransaccionEsLaDelGuardadoEnReadCommittedYElControladorNoTieneNinguna() throws Exception {
        // leer y luego actualizar las mismas filas en REPEATABLE READ da el error 1020 de MariaDB si otra las cambia entre medias
        var g = ValoresDificultadService.class.getMethod("guardar", List.class, int.class);
        assertEquals(Isolation.READ_COMMITTED, g.getAnnotation(Transactional.class).isolation());
        var put = DificultadController.class.getMethod("actualizarValores", List.class, UsuarioPrincipal.class);
        assertNull(put.getAnnotation(Transactional.class));
        assertNull(DificultadController.class.getAnnotation(Transactional.class));
    }

    @Test void siRehacerElMesFallaLosValoresQuedanGuardadosYElMesQuedaPendiente() {
        // con el RendimientoService de verdad: el fallo deja el mes apuntado y la tarea de cada hora lo rehace (una vez)
        RendimientoDAO rDao = mock(RendimientoDAO.class);
        when(rDao.parametros()).thenReturn(Niveles.Parametros.porDefecto());
        when(rDao.hayNiveles(any())).thenReturn(true);
        when(rDao.hayNivelesConRacha(any())).thenReturn(true);   // el mes ya está con la regla por racha
        when(rDao.hayIgualacion(any())).thenReturn(true);
        when(rDao.calibracionIntentada(any())).thenReturn(true);
        doThrow(new RuntimeException("sin base")).doNothing().when(rDao).guardarNiveles(any(), any(), any(), any());
        RendimientoService real = new RendimientoService(rDao, dao, mock(HorarioDAO.class), mock(CalendarioLaboral.class),
                mock(TecnicoDAO.class), logDao, mock(AusenciaDAO.class), est);
        DificultadController c = new DificultadController(dao, valores, real, est);
        when(dao.getValores()).thenReturn(com.reparaciones.servidor.estadisticas.Valores.v7().mapa());   // bateria 1,0
        assertDoesNotThrow(() -> c.actualizarValores(List.of(new ValorDificultad("bateria", 2.0)), admin));
        verify(dao).actualizar("bateria", 2.0);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("bateria: 1,0 -> 2,0"));
        verify(rDao, times(1)).guardarNiveles(any(), any(), any(), any());
        real.tareaHoraria();
        verify(rDao, times(2)).guardarNiveles(any(), any(), any(), any());   // estaba pendiente
        real.tareaHoraria();
        verify(rDao, times(2)).guardarNiveles(any(), any(), any(), any());   // ya no
    }

    @Test void sinCambiosNoRehaceElMesNiAvisaALasEstadisticas() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ctl.actualizarValores(List.of(new ValorDificultad("bateria", 1.0)), admin);
        verifyNoInteractions(rendimiento, est);
    }

    // ── De la 1.15.0 (tres decimales y aviso a la foto de las estadísticas), con el guardado de la carga por puntos ──

    @Test void putConservaTresDecimalesYAvisaALasEstadisticas() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin);
        verify(dao).fijarAMano("glass", 0.625);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("glass: 0,5 -> 0,625"));
        verify(est).invalidar();
    }

    @Test void unCambioDeUnaMilesimaCuentaComoCambio() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.010, "marco", 0.008));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.011), new ValorDificultad("marco", 0.009)), admin);
        verify(dao).fijarAMano("glass", 0.011);
        verify(dao).fijarAMano("marco", 0.009);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("glass: 0,01 -> 0,011"));
        verify(est).invalidar();
    }

    @Test void masDeTresDecimalesSeRedondeanComoLaBase() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5, "revision", 0.2));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.6254), new ValorDificultad("revision", 0.2506)), admin);
        verify(dao).fijarAMano("glass", 0.625);
        verify(dao).actualizar("revision", 0.251);
        verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), contains("glass: 0,5 -> 0,625"));
    }

    @Test void unValorQueSoloDifiereDeMasDeTresDecimalesNoEsCambio() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.625));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.6254)), admin);
        verify(dao, never()).fijarAMano(anyString(), anyDouble());
        verify(dao, never()).actualizar(anyString(), anyDouble());
        verifyNoInteractions(est, logDao, rendimiento);
    }

    @Test void putRechazaNaN() {
        when(dao.getValores()).thenReturn(Map.of("bateria", 1.0));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> ctl.actualizarValores(List.of(new ValorDificultad("bateria", Double.NaN)), admin));
        assertEquals(422, ex.getStatusCode().value());
        verify(dao, never()).fijarAMano(anyString(), anyDouble());
        verifyNoInteractions(logDao, est);
    }

    @Test void avisaALaFotoDespuesDeGuardarYAntesDeRehacerElMes() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin);
        InOrder orden = inOrder(valores, dao, logDao, est, rendimiento);
        orden.verify(valores).guardar(anyList(), eq(1));
        orden.verify(dao).fijarAMano("glass", 0.625);
        orden.verify(logDao).insertar(eq(1), eq("EDITAR_PUNTOS"), anyString());
        orden.verify(est).invalidar();
        orden.verify(rendimiento).rehacerMesDesdePeticion(YearMonth.of(2026, 12));
    }

    @Test void siElRegistroFallaNoAvisaNiRehaceElMes() {
        // el registro va en la transacción del guardado (todo o nada): si falla no queda nada escrito que avisar
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        doThrow(new RuntimeException("fallo del registro")).when(logDao).insertar(anyInt(), anyString(), anyString());
        assertThrows(RuntimeException.class, () -> ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin));
        verifyNoInteractions(est, rendimiento);
    }

    @Test void siLaEscrituraFallaNoAvisaALaFoto() {
        when(dao.getValores()).thenReturn(Map.of("glass", 0.5));
        doThrow(new RuntimeException("fallo")).when(dao).fijarAMano(anyString(), anyDouble());
        assertThrows(RuntimeException.class, () -> ctl.actualizarValores(List.of(new ValorDificultad("glass", 0.625)), admin));
        verifyNoInteractions(est, logDao, rendimiento);
    }
}
