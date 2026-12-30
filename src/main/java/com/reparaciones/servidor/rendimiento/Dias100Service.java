package com.reparaciones.servidor.rendimiento;

import org.springframework.stereotype.Service;

/** La pestaña «Días al 100 %» del responsable (spec 2026-12-29-progreso-tecnicos §5.2). */
@Service
public class Dias100Service {

    /** @param mes el del calendario; null = el actual
     *  @throws org.springframework.web.server.ResponseStatusException 422 si es futuro o anterior al primer día guardado. */
    public Dias100 vista(java.time.YearMonth mes) {
        throw new UnsupportedOperationException("Task S7");
    }
}
