package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** «Sale hoy a las…» (spec 2026-12-28-salida-del-dia §4 y §5): horas, días que se marcan y texto del Log. */
class SalidasTest {

    static final LocalDate LUNES = LocalDate.of(2026, 12, 28);
    static LocalTime t(String hm) { return LocalTime.parse(hm); }

    /** De lunes a viernes de 8:30 a 14:30 (6 h); el miércoles de 15:00 a 21:00. */
    static Horario reducida() {
        Map<DayOfWeek, Horario.Franja> m = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY))
            m.put(d, new Horario.Franja(t("08:30"), t("14:30")));
        m.put(DayOfWeek.WEDNESDAY, new Horario.Franja(t("15:00"), t("21:00")));
        return new Horario(m, true);
    }

    @Test void conSalidaLasHorasSalenDeSuEntradaYLaSalidaConLaComida() {
        Horario h = reducida();
        assertEquals(6.0, Salidas.horas(h, DayOfWeek.MONDAY, null), 1e-9);
        assertEquals(9.0, Salidas.horas(h, DayOfWeek.MONDAY, t("18:00")), 1e-9);    // 9,5 h − 30 min
        assertEquals(8.0, Salidas.horas(h, DayOfWeek.MONDAY, t("17:00")), 1e-9);
        assertEquals(4.0, Salidas.horas(h, DayOfWeek.MONDAY, t("12:30")), 1e-9);    // se va antes: sin comida
        assertEquals(6.0, Salidas.horas(h, DayOfWeek.MONDAY, t("14:30")), 1e-9);
    }

    @Test void unaSalidaQueNoEsPosteriorALaEntradaNoVale() {
        Horario h = reducida();
        assertNull(Salidas.queVale(h, DayOfWeek.WEDNESDAY, t("13:00")));
        assertNull(Salidas.queVale(h, DayOfWeek.WEDNESDAY, t("15:00")));
        assertEquals(6.0, Salidas.horas(h, DayOfWeek.WEDNESDAY, t("13:00")), 1e-9);   // valen las de su horario
        assertNull(Salidas.queVale(h, DayOfWeek.SATURDAY, t("18:00")));               // sin franja
        assertEquals(0.0, Salidas.horas(h, DayOfWeek.SATURDAY, t("18:00")), 1e-9);
        assertEquals(t("18:00"), Salidas.queVale(h, DayOfWeek.MONDAY, t("18:00")));
    }

    @Test void laborablesSaltaFinDeSemanaFestivoAusenciaYDiasSinFranja() {
        Periodos p = new Periodos(List.of(new Periodos.Periodo(LocalDate.of(2026, 1, 1), reducida())));
        Set<LocalDate> festivos = Set.of(LocalDate.of(2027, 1, 1));
        Set<LocalDate> ausencias = Set.of(LocalDate.of(2026, 12, 31));
        List<Salidas.DiaLab> d = Salidas.laborables(p, festivos, ausencias, LUNES, LocalDate.of(2027, 1, 4));
        assertEquals(List.of(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 29), LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 4)),
                d.stream().map(Salidas.DiaLab::fecha).toList());
        assertEquals(t("15:00"), d.get(2).entrada());
        assertEquals(t("21:00"), d.get(2).salidaNormal());
    }

    @Test void laborablesSaltaUnDiaDeLaSemanaQueNoEstaEnSuHorario() {
        Map<DayOfWeek, Horario.Franja> sinMartes = new EnumMap<>(reducida().dias());
        sinMartes.remove(DayOfWeek.TUESDAY);
        Periodos p = new Periodos(List.of(new Periodos.Periodo(LocalDate.of(2026, 1, 1), new Horario(sinMartes, true))));
        List<Salidas.DiaLab> d = Salidas.laborables(p, Set.of(), Set.of(), LUNES, LocalDate.of(2026, 12, 30));
        assertEquals(List.of(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 30)), d.stream().map(Salidas.DiaLab::fecha).toList());
    }

    @Test void planearPoneSustituyeBorraLaNormalYSaltaLaQueNoCuadra() {
        List<Salidas.DiaLab> dias = List.of(
                new Salidas.DiaLab(LocalDate.of(2026, 12, 28), t("08:30"), t("14:30")),
                new Salidas.DiaLab(LocalDate.of(2026, 12, 29), t("08:30"), t("14:30")),
                new Salidas.DiaLab(LocalDate.of(2026, 12, 30), t("15:00"), t("21:00")));
        Map<LocalDate, LocalTime> ya = Map.of(LocalDate.of(2026, 12, 29), t("13:00"));

        Salidas.Plan p = Salidas.planear(dias, t("13:00"), ya);
        assertEquals(List.of(LocalDate.of(2026, 12, 28)), p.poner());                 // el 29 ya está a las 13:00
        assertEquals(List.of(), p.quitar());
        assertEquals(List.of(new Salidas.Salto(LocalDate.of(2026, 12, 30), t("15:00"))), p.saltados());

        Salidas.Plan normal = Salidas.planear(dias.subList(0, 2), t("14:30"), ya);
        assertEquals(List.of(), normal.poner());
        assertEquals(List.of(LocalDate.of(2026, 12, 29)), normal.quitar());           // vuelve a su salida normal

        assertTrue(Salidas.planear(dias.subList(1, 2), t("13:00"), ya).vacio());
    }

    @Test void planearCambiaUnaMarcaDistintaYElDiaSaltadoConservaLaSuya() {
        List<Salidas.DiaLab> dias = List.of(
                new Salidas.DiaLab(LocalDate.of(2026, 12, 28), t("08:30"), t("14:30")),
                new Salidas.DiaLab(LocalDate.of(2026, 12, 29), t("08:30"), t("14:30")),
                new Salidas.DiaLab(LocalDate.of(2026, 12, 30), t("15:00"), t("21:00")));
        Map<LocalDate, LocalTime> ya = Map.of(LocalDate.of(2026, 12, 28), t("17:00"), LocalDate.of(2026, 12, 29), t("13:00"),
                LocalDate.of(2026, 12, 30), t("19:00"));

        Salidas.Plan cambia = Salidas.planear(dias.subList(0, 2), t("18:00"), ya);
        assertEquals(List.of(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 29)), cambia.poner());
        assertEquals(List.of(), cambia.quitar());
        assertEquals(List.of(), cambia.saltados());

        Salidas.Plan salta = Salidas.planear(dias.subList(2, 3), t("13:00"), ya);
        assertTrue(salta.vacio());                                                    // ni se cambia ni se borra: sigue a las 19:00
        assertEquals(List.of(new Salidas.Salto(LocalDate.of(2026, 12, 30), t("15:00"))), salta.saltados());
    }

    @Test void leerSalidaSoloEnCuartosDeHoraDe6A21() {
        assertEquals(t("18:00"), Salidas.leerSalida("18:00", null));
        assertEquals(t("06:00"), Salidas.leerSalida("06:00", null));
        assertEquals(t("21:00"), Salidas.leerSalida("21:00", null));
        assertEquals(t("18:15"), Salidas.leerSalida("18:15", null));
        assertEquals(t("06:15"), Salidas.leerSalida("06:15", null));
        assertEquals(t("14:45"), Salidas.leerSalida("14:45", null));
        for (String mal : List.of("18:10", "5:30", "05:45", "21:15", "21:30", "8:00", "abc", ""))
            assertEquals(422, assertThrows(ResponseStatusException.class, () -> Salidas.leerSalida(mal, null)).getStatusCode().value(), mal);
        assertEquals(422, assertThrows(ResponseStatusException.class, () -> Salidas.leerSalida(null, null)).getStatusCode().value());
    }

    @Test void suSalidaNormalDeHoyValeFueraDeLosLimites() {
        assertEquals(t("22:10"), Salidas.leerSalida("22:10", t("22:10")));
        assertEquals(t("18:00"), Salidas.leerSalida("18:00", t("22:10")));
        for (String mal : List.of("22:15", "22:1", "abc"))
            assertEquals(422, assertThrows(ResponseStatusException.class, () -> Salidas.leerSalida(mal, t("22:10"))).getStatusCode().value(), mal);
    }

    @Test void fueraDeLosLimitesSoloParaLosDiasQueSalenAEsaHora() {
        var tarde = new Salidas.DiaLab(LUNES, t("15:00"), t("22:10"));
        var manana = new Salidas.DiaLab(LUNES.plusDays(1), t("08:30"), t("14:30"));
        assertDoesNotThrow(() -> Salidas.exigirQueValga(t("22:10"), List.of(tarde)));
        assertDoesNotThrow(() -> Salidas.exigirQueValga(t("22:10"), List.of()));                 // hoy festivo: no hay nada que tocar
        assertDoesNotThrow(() -> Salidas.exigirQueValga(t("18:00"), List.of(tarde, manana)));    // dentro de los límites, como siempre
        assertEquals(422, assertThrows(ResponseStatusException.class,
                () -> Salidas.exigirQueValga(t("22:10"), List.of(tarde, manana))).getStatusCode().value());
    }

    @Test void textoDelLog() {
        assertEquals("Salida de Técnico A: 18:00 el 28/12, 29/12 (2 días)",
                Salidas.textoLog("Técnico A", t("18:00"), List.of(LocalDate.of(2026, 12, 29), LocalDate.of(2026, 12, 28)), List.of()));
        assertEquals("Salida de Técnico A: 18:00 el 28/12 (1 día); quitada el 30/12",
                Salidas.textoLog("Técnico A", t("18:00"), List.of(LocalDate.of(2026, 12, 28)), List.of(LocalDate.of(2026, 12, 30))));
        assertEquals("Salida de Técnico A: quitada el 29/12",
                Salidas.textoLog("Técnico A", null, List.of(), List.of(LocalDate.of(2026, 12, 29))));
    }
}
