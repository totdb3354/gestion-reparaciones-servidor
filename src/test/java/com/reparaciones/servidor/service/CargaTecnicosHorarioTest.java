package com.reparaciones.servidor.service;

import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Carga con el horario de cada técnico (1.11.0): el % va sobre SUS horas de hoy. */
class CargaTecnicosHorarioTest {

    private static ReparacionResumen asig(String idRep, int idTec) {
        ReparacionResumen r = new ReparacionResumen(idRep, "000000000000001", null, null, null, null, null,
                false, false, null, null, idTec, 0, null, null, null, 0, false, null, null, null);
        r.setCliente("CLI");
        return r;
    }

    @Test void unTecnicoDeSeisHorasLlevaNueveSextosDelPorcentaje() {
        List<ReparacionResumen> abiertas = List.of(asig("A_1", 1), asig("A_2", 2));
        var mapa = CargaTecnicos.calcularDia(abiertas, List.of(), id -> id == 2 ? 6.0 : 9.0, false, null);
        assertEquals(5.0, mapa.get(1).pctPendiente(), 1e-9);            // una normal = 1/20 de 9 h
        assertEquals(5.0 * 9 / 6, mapa.get(2).pctPendiente(), 1e-9);
        assertFalse(mapa.get(2).sinJornada());
    }

    @Test void elDiaQueNoTrabajaNoTienePorcentajeYLosDemasSi() {
        List<ReparacionResumen> abiertas = List.of(asig("A_1", 1), asig("A_2", 2));
        var mapa = CargaTecnicos.calcularDia(abiertas, List.of(), id -> id == 2 ? 0.0 : 8.0, false, null);
        assertTrue(mapa.get(2).sinJornada());
        assertEquals(0.0, mapa.get(2).pctTotal(), 1e-9);
        assertEquals(1, mapa.get(2).pendiente().normales());              // el recuento se queda
        assertFalse(mapa.get(1).sinJornada());
        assertEquals(5.0 * 9 / 8, mapa.get(1).pctPendiente(), 1e-9);
    }

    @Test void conElHorarioDelTallerTodoSigueIgualCadaDia() {
        List<ReparacionResumen> abiertas = List.of(asig("A_1", 1), asig("AG_1", 1), asig("A_2", 2));
        for (DayOfWeek dia : DayOfWeek.values()) {
            var antes = CargaTecnicos.calcularDia(abiertas, List.of(), dia, false, null);
            var ahora = CargaTecnicos.calcularDia(abiertas, List.of(), id -> Horario.TALLER.horasDe(dia), false, null);
            assertEquals(antes, ahora, dia.toString());
        }
    }
}
