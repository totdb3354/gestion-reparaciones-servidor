package com.reparaciones.servidor.rendimiento;

import org.springframework.stereotype.Service;

/** Lo que ve cada técnico de su día (spec 2026-12-29-progreso-tecnicos §5.1). */
@Service
public class MiProgresoService {

    /** @throws org.springframework.web.server.ResponseStatusException 503 si la carga en puntos no se puede calcular. */
    public MiProgreso de(int idTec) {
        throw new UnsupportedOperationException("Task S6");
    }
}
