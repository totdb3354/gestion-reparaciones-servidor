package com.reparaciones.servidor.rendimiento;

import org.springframework.stereotype.Service;

/** El cierre de cada día (spec 2026-12-29-progreso-tecnicos §3.1): la foto de los días que falten hasta ayer. Lo llama la tarea de cada hora antes que nada. */
@Service
public class CierreDias {

    /** Cierra los días que falten, del más antiguo al más nuevo. No lanza: si algo falla, queda un warn y se reintenta a la hora. */
    public void cerrarPendientes() {
        throw new UnsupportedOperationException("Task S5");
    }
}
