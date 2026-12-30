package com.reparaciones.servidor.rendimiento;

import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Map;
import java.util.SortedMap;

/** Los días ya cerrados de cada técnico con su resultado (spec 2026-12-29-progreso-tecnicos §4): las fotos leídas con las ausencias,
 *  los festivos y los horarios de ahora. Lo usan la vista del técnico y la del responsable, para que la racha sea la misma. */
@Service
public class HistoricoProgreso {

    /** Por técnico con alguna foto, todos los días desde la primera foto del taller hasta {@code hasta} (incluido), en orden. Un día
     *  sin foto sale igual, con su motivo. Vacío si aún no hay ninguna foto. */
    public Map<Integer, SortedMap<LocalDate, RachaDias.Dia>> todos(LocalDate hasta) {
        throw new UnsupportedOperationException("Task S2");
    }

    /** ¿Ese día es laborable para él? De lunes a viernes, no festivo, con franja en su horario y sin ausencia. */
    public boolean laborable(int idTec, LocalDate dia) {
        throw new UnsupportedOperationException("Task S2");
    }
}
