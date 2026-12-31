package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** La pestaña «Días al 100 %» (spec 2026-12-29-progreso-tecnicos §5.2 y §7). Hoy = miércoles 16/12/2026. */
class Dias100ServiceTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 16), AYER = LocalDate.of(2026, 12, 15);
    static final YearMonth DIC = YearMonth.of(2026, 12), NOV = YearMonth.of(2026, 11), OCT = YearMonth.of(2026, 10);
    static final RachaDias.Resumen SIN_RACHAS = new RachaDias.Resumen(List.of(), null, null);

    final HistoricoProgreso historico = mock(HistoricoProgreso.class);
    final RendimientoDAO dao = mock(RendimientoDAO.class);
    final TecnicoDAO tecnicoDao = mock(TecnicoDAO.class);
    final CalendarioLaboral calendario = mock(CalendarioLaboral.class);
    final Clock reloj = Clock.fixed(HOY.atTime(10, 0).atZone(Jornada.MADRID).toInstant(), Jornada.MADRID);
    final Dias100Service s = new Dias100Service(historico, dao, tecnicoDao, calendario, reloj);

    @BeforeEach void montar() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(1, "Técnico A", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER"));
        when(dao.primeraFoto()).thenReturn(nov(2));
        when(dao.parametros()).thenReturn(Niveles.Parametros.porDefecto());
        nivelesDe(new TreeMap<>());
        when(calendario.festivos()).thenReturn(Set.of(dic(25), dic(8), nov(9)));
        when(historico.todos(AYER)).thenReturn(Map.of());
    }

    private static LocalDate dic(int d) { return LocalDate.of(2026, 12, d); }

    private static LocalDate nov(int d) { return LocalDate.of(2026, 11, d); }

    private static RachaDias.Dia dia(ResultadoDia r, Integer pct) { return new RachaDias.Dia(r, pct); }

    private void nivelesDe(SortedMap<YearMonth, Map<Integer, RendimientoDAO.NivelGuardado>> meses) {
        when(dao.nivelesEntre(YearMonth.of(2026, 7), DIC)).thenReturn(meses);
    }

    private void nivelDeDiciembre(RendimientoDAO.NivelGuardado n) {
        SortedMap<YearMonth, Map<Integer, RendimientoDAO.NivelGuardado>> meses = new TreeMap<>();
        meses.put(DIC, Map.of(1, n));
        nivelesDe(meses);
    }

    /** Histórico del Técnico A: empieza el martes 24/11 (el taller, el 02/11). */
    private static SortedMap<LocalDate, RachaDias.Dia> historicoA() {
        SortedMap<LocalDate, RachaDias.Dia> m = new TreeMap<>();
        m.put(nov(2), dia(ResultadoDia.SIN_FOTO, null));
        m.put(nov(9), dia(ResultadoDia.FESTIVO, null));
        m.put(nov(24), dia(ResultadoDia.SUMA, 130));
        m.put(nov(25), dia(ResultadoDia.SIN_FOTO, null));
        m.put(nov(27), dia(ResultadoDia.NO_LABORABLE, null));       // viernes sin franja en su horario
        m.put(nov(28), dia(ResultadoDia.NO_LABORABLE, null));       // sábado
        m.put(nov(29), dia(ResultadoDia.NO_LABORABLE, 150));        // domingo con foto
        m.put(nov(30), dia(ResultadoDia.CORTA, 50));
        m.put(dic(1), dia(ResultadoDia.SUMA, 130));
        m.put(dic(2), dia(ResultadoDia.CORTA, 80));
        m.put(dic(3), dia(ResultadoDia.TERMINADO, 91));
        m.put(dic(4), dia(ResultadoDia.NO_VINO, 0));
        m.put(dic(7), dia(ResultadoDia.SIN_OBJETIVO, 160));
        m.put(dic(8), dia(ResultadoDia.FESTIVO, null));
        m.put(dic(9), dia(ResultadoDia.SUMA, 101));
        return m;
    }

    private Dias100 pedir(YearMonth mes, RachaDias.Resumen resumen) {
        try (MockedStatic<RachaDias> racha = mockStatic(RachaDias.class)) {
            racha.when(() -> RachaDias.de(any())).thenReturn(resumen);
            return s.vista(mes);
        }
    }

    private static RendimientoDAO.NivelGuardado nivel(double jornadas, Double objetivo, Double tramo, LocalDate desde, LocalDate hasta,
                                                      Integer jornadasTramo) {
        Double peso = jornadasTramo == null ? null : 10.0;
        return new RendimientoDAO.NivelGuardado(1, "TALLER", 100, jornadas, 15.0, false, null, null, objetivo, tramo, desde, hasta,
                tramo == null ? null : 20, null, null, null, null, null, peso, peso, jornadasTramo, jornadasTramo == null ? null : 60);
    }

    // ── Cabecera y mes ──

    @Test void sinMesEsElActualYLlevaSusFestivosEnOrden() {
        Dias100 v = pedir(null, SIN_RACHAS);
        assertEquals(HOY, v.hoy());
        assertEquals(nov(2), v.desde());
        assertEquals("2026-12", v.mes());
        assertEquals("2026-12", v.mesActual());
        assertEquals(20, v.jornadasTramo());
        assertEquals(List.of(dic(8), dic(25)), v.festivos());
    }

    @Test void hoyNoEntraEnNingunaCuenta() {
        pedir(null, SIN_RACHAS);
        verify(historico).todos(AYER);
        verifyNoMoreInteractions(historico);
    }

    @Test void unMesFuturoOAnteriorAlPrimerDiaGuardadoEs422() {
        var futuro = assertThrows(ResponseStatusException.class, () -> s.vista(YearMonth.of(2027, 1)));
        assertEquals(422, futuro.getStatusCode().value());
        assertEquals("Ese mes todavía no ha llegado.", futuro.getReason());
        var antes = assertThrows(ResponseStatusException.class, () -> s.vista(OCT));
        assertEquals(422, antes.getStatusCode().value());
        assertEquals("No hay datos de ese mes.", antes.getReason());
        assertDoesNotThrow(() -> pedir(NOV, SIN_RACHAS));
    }

    @Test void elPrimerDiaSoloValeElMesActualYSalenTodosVacios() {
        when(dao.primeraFoto()).thenReturn(null);
        Dias100 v = pedir(DIC, SIN_RACHAS);
        assertNull(v.desde());
        Dias100.FilaTecnico f = v.tecnicos().get(0);
        assertEquals("Técnico A", f.nombre());
        assertNull(f.racha());
        assertNull(f.mejorRacha());
        assertNull(f.ultimoCorte());
        assertEquals(new Dias100.Cuenta(0, 0), f.esteMes());
        assertEquals(new Dias100.Cuenta(0, 0), f.mesAnterior());
        assertNull(f.mediaMes());
        assertNull(f.mejorDia());
        assertEquals(List.of(), f.rachas());
        assertEquals(List.of(), f.dias());
        assertThrows(ResponseStatusException.class, () -> s.vista(NOV));
    }

    @Test void lasJornadasDelTramoSonLasDelMesSiLasTiene() {
        nivelDeDiciembre(nivel(70, 16.0, 15.5, nov(2), nov(27), 25));
        assertEquals(25, pedir(null, SIN_RACHAS).jornadasTramo());
    }

    // ── Quién sale ──

    @Test void soloLosActivosDelTallerYPorNombre() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(3, "Técnico C", true, false),
                new Tecnico(2, "Técnico B", true, false), new Tecnico(1, "Técnico Á", true, false)));
        when(dao.papeles()).thenReturn(Map.of(1, "TALLER", 2, "APOYO", 7, "TALLER"));   // 3 sin grupo guardado: Taller; 7, no activo
        when(historico.todos(AYER)).thenReturn(Map.of(7, historicoA()));
        assertEquals(List.of(1, 3), pedir(null, SIN_RACHAS).tecnicos().stream().map(Dias100.FilaTecnico::idTec).toList());
    }

    // ── Cuentas ──

    @Test void cuentaLosDiasMedidosDeEsteMesYDelAnterior() {
        when(historico.todos(AYER)).thenReturn(Map.of(1, historicoA()));
        Dias100.FilaTecnico f = pedir(null, SIN_RACHAS).tecnicos().get(0);
        assertEquals(new Dias100.Cuenta(2, 4), f.esteMes());                 // sin NO_VINO, SIN_OBJETIVO ni FESTIVO
        assertEquals(new Dias100.Cuenta(1, 2), f.mesAnterior());             // sin el domingo con foto
        assertEquals(101, f.mediaMes());                                     // (130 + 80 + 91 + 101) / 4 = 100,5
        assertEquals(new Dias100.DiaPct(dic(1), 130), f.mejorDia());         // empata con el 24/11: el más reciente
        assertEquals(dic(2), f.ultimoCorte());
    }

    @Test void lasCuentasSonLasDeHoyAunqueSePidaOtroMes() {
        when(historico.todos(AYER)).thenReturn(Map.of(1, historicoA()));
        Dias100 v = pedir(NOV, SIN_RACHAS);
        assertEquals("2026-11", v.mes());
        assertEquals("2026-12", v.mesActual());
        assertEquals(List.of(nov(9)), v.festivos());
        assertEquals(new Dias100.Cuenta(2, 4), v.tecnicos().get(0).esteMes());
        assertEquals(new Dias100.Cuenta(1, 2), v.tecnicos().get(0).mesAnterior());
    }

    // ── Rachas ──

    @Test void lasRachasVanConLoQueCortoCadaUna() {
        when(historico.todos(AYER)).thenReturn(Map.of(1, historicoA()));
        var abierta = new RachaDias.Tramo(dic(9), dic(9), 1, null, null);
        var larga = new RachaDias.Tramo(nov(24), dic(1), 2, dic(2), 80);
        Dias100.FilaTecnico f = pedir(null, new RachaDias.Resumen(List.of(abierta, larga), abierta, larga)).tecnicos().get(0);
        var a = new Dias100.Tramo(dic(9), dic(9), 1, null, null);
        var l = new Dias100.Tramo(nov(24), dic(1), 2, dic(2), 80);
        assertEquals(a, f.racha());
        assertEquals(l, f.mejorRacha());
        assertEquals(List.of(a, l), f.rachas());
    }

    // ── Mejor tramo y objetivo ──

    @Test void mejorTramoYObjetivoDeCadaMesGuardado() {
        LocalDate d1 = LocalDate.of(2026, 9, 1), d2 = LocalDate.of(2026, 9, 28);
        SortedMap<YearMonth, Map<Integer, RendimientoDAO.NivelGuardado>> meses = new TreeMap<>();
        meses.put(YearMonth.of(2026, 9), Map.of(1, nivel(18, null, null, null, null, 20)));     // sin 20 jornadas
        meses.put(OCT, Map.of(1, nivel(40, 16.5, null, null, null, null)));                     // de antes de guardar el tramo
        meses.put(NOV, Map.of(1, nivel(60, 17.1, 16.0, d1, d2, 20)));
        meses.put(DIC, Map.of(1, nivel(81.5, 17.4, 16.4, d1, d2, 20)));
        nivelesDe(meses);
        Dias100.FilaTecnico f = pedir(null, SIN_RACHAS).tecnicos().get(0);
        assertEquals(List.of(new Dias100.Mes("2026-11", 16.0, d1, d2, 17.1), new Dias100.Mes("2026-12", 16.4, d1, d2, 17.4)), f.meses());
        assertTrue(f.conObjetivo());
        assertEquals(81.5, f.jornadas(), 1e-9);
    }

    @Test void sinObjetivoEsteMesDiceLasJornadasQueLleva() {
        nivelDeDiciembre(nivel(12, null, null, null, null, 20));
        Dias100.FilaTecnico f = pedir(null, SIN_RACHAS).tecnicos().get(0);
        assertFalse(f.conObjetivo());
        assertEquals(12, f.jornadas(), 1e-9);
        assertEquals(List.of(), f.meses());
    }

    // ── El calendario ──

    @Test void losDiasDelMesPedidoConSuMotivo() {
        when(historico.todos(AYER)).thenReturn(Map.of(1, historicoA()));
        assertEquals(List.of(
                new Dias100.Dia(dic(1), ResultadoDia.SUMA, 130),
                new Dias100.Dia(dic(2), ResultadoDia.CORTA, 80),
                new Dias100.Dia(dic(3), ResultadoDia.TERMINADO, 91),
                new Dias100.Dia(dic(4), ResultadoDia.NO_VINO, 0),
                new Dias100.Dia(dic(7), ResultadoDia.SIN_OBJETIVO, 160),
                new Dias100.Dia(dic(8), ResultadoDia.FESTIVO, null),
                new Dias100.Dia(dic(9), ResultadoDia.SUMA, 101)), pedir(DIC, SIN_RACHAS).tecnicos().get(0).dias());
    }

    @Test void elCalendarioEmpiezaEnSuPrimeraFotoYNoLlevaFinesDeSemana() {
        when(historico.todos(AYER)).thenReturn(Map.of(1, historicoA()));
        assertEquals(List.of(
                new Dias100.Dia(nov(24), ResultadoDia.SUMA, 130),
                new Dias100.Dia(nov(25), ResultadoDia.SIN_FOTO, null),
                new Dias100.Dia(nov(27), ResultadoDia.NO_LABORABLE, null),
                new Dias100.Dia(nov(30), ResultadoDia.CORTA, 50)), pedir(NOV, SIN_RACHAS).tecnicos().get(0).dias());
    }
}
