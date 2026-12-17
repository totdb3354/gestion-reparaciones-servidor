package com.reparaciones.servidor.service;

import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Glass automática con el horario de cada técnico (1.11.0): la carga cuenta en proporción a sus horas de la semana. */
class PrediccionGlassHorarioTest {

    private static final String IMEI_GLASS = "000000000000009";
    private static final Tecnico ANA = new Tecnico(1, "Ana", true, true, true);
    private static final Tecnico BEA = new Tecnico(2, "Bea", true, true, true);

    private static ReparacionResumen normal(String idRep, int idTec) {
        return new ReparacionResumen(idRep, "000000000000001", null, null, null, null, null,
                false, false, null, null, idTec, 0, null, null, null, 0, false, null, null, null);
    }

    private static Tecnico elegir(List<ReparacionResumen> abiertas, double horasAna, double horasBea) {
        return PrediccionGlass.elegir(List.of(ANA, BEA), abiertas, List.of(), List.of(), IMEI_GLASS, false, null,
                id -> id == 1 ? horasAna : horasBea);
    }

    @Test void conLaMismaCargaGanaQuienTieneMasHoras() {
        List<ReparacionResumen> abiertas = List.of(normal("A_1", 1), normal("A_2", 2));
        assertEquals("Bea", elegir(abiertas, 30, 40).getNombre());   // por alfabeto sería Ana
    }

    @Test void conMenosDeTresCuartosDeLaCargaGanaLaDeTreintaHoras() {
        List<ReparacionResumen> abiertas = List.of(normal("A_1", 1), normal("A_2", 2), normal("A_3", 2));
        assertEquals("Ana", elegir(abiertas, 30, 40).getNombre());   // 1/20 × 40/30 < 2/20
    }

    @Test void conElHorarioDelTallerEligeComoAntes() {
        List<ReparacionResumen> abiertas = List.of(normal("A_1", 1), normal("A_2", 2), normal("A_3", 1));
        Tecnico antes = PrediccionGlass.elegir(List.of(ANA, BEA), abiertas, List.of(), List.of(), IMEI_GLASS, false, null);
        Tecnico ahora = elegir(abiertas, Horario.HORAS_SEMANA_TALLER, Horario.HORAS_SEMANA_TALLER);
        assertEquals(antes.getNombre(), ahora.getNombre());
        assertEquals("Bea", ahora.getNombre());
    }
}
