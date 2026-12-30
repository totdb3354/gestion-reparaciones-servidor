package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.rendimiento.ResultadoDia.Situacion;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static com.reparaciones.servidor.rendimiento.ResultadoDia.*;
import static org.junit.jupiter.api.Assertions.*;

/** Qué hace un día cerrado con la racha (spec 2026-12-29-progreso-tecnicos §4). */
class ResultadoDiaTest {

    static final Situacion NORMAL = new Situacion(false, true, false);

    static FotoDia foto(int pct, int pendiente, boolean conObjetivo) {
        return new FotoDia(1, LocalDate.of(2026, 12, 21), pct, pendiente, conObjetivo, 9, 0, 0);
    }

    @Test void conEl100SumaAunqueLeQuedeTrabajo() {
        assertEquals(SUMA, ResultadoDia.de(NORMAL, foto(100, 40, true)));
        assertEquals(SUMA, ResultadoDia.de(NORMAL, foto(153, 0, true)));
    }

    @Test void sinLlegarCortaSiLeQuedabaTrabajo() {
        assertEquals(CORTA, ResultadoDia.de(NORMAL, foto(99, 1, true)));
        assertEquals(CORTA, ResultadoDia.de(NORMAL, foto(0, 80, true)));
    }

    @Test void sinLlegarPeroConTodoTerminadoNiSumaNiCorta() {
        assertEquals(TERMINADO, ResultadoDia.de(NORMAL, foto(78, 0, true)));
        assertEquals(TERMINADO, ResultadoDia.de(NORMAL, foto(0, 0, true)));     // no tenía nada
    }

    @Test void sinFotoOSinObjetivoEsNeutro() {
        assertEquals(SIN_FOTO, ResultadoDia.de(NORMAL, null));
        assertEquals(SIN_OBJETIVO, ResultadoDia.de(NORMAL, foto(120, 0, false)));
        assertEquals(SIN_OBJETIVO, ResultadoDia.de(NORMAL, foto(40, 60, false)));
    }

    /** Un día que no le tocaba trabajar no cuenta ni para bien ni para mal, tenga la foto que tenga. */
    @Test void elDiaQueNoSeTrabajaVaAntesQueLaFoto() {
        for (FotoDia f : new FotoDia[]{null, foto(120, 0, true), foto(30, 70, true), foto(120, 0, false)}) {
            assertEquals(NO_LABORABLE, ResultadoDia.de(new Situacion(false, false, false), f));
            assertEquals(FESTIVO, ResultadoDia.de(new Situacion(true, true, false), f));
            assertEquals(NO_VINO, ResultadoDia.de(new Situacion(false, true, true), f));
        }
    }

    @Test void siCoincidenVariosMotivosVaPrimeroElHorarioYLuegoElFestivo() {
        assertEquals(NO_LABORABLE, ResultadoDia.de(new Situacion(true, false, true), null));
        assertEquals(FESTIVO, ResultadoDia.de(new Situacion(true, true, true), null));
    }

    @Test void soloSumaYCortaMuevenLaRacha() {
        for (ResultadoDia r : values()) assertEquals(r != SUMA && r != CORTA, r.neutro(), r.name());
    }
}
