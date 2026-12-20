package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.model.ValorDificultad;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.service.ValoresDificultadService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.YearMonth;
import java.util.List;

/** Valores de dificultad de las estadísticas por puntos (spec 2026-09-01). */
@RestController
@RequestMapping("/api/valores-dificultad")
public class DificultadController {

    private static final Logger log = LoggerFactory.getLogger(DificultadController.class);

    private final DificultadPuntosDAO dao;
    private final ValoresDificultadService valores;
    private final RendimientoService rendimiento;

    public DificultadController(DificultadPuntosDAO dao, ValoresDificultadService valores, RendimientoService rendimiento) {
        this.dao = dao;
        this.valores = valores;
        this.rendimiento = rendimiento;
    }

    // El modal que los muestra es solo del administrador (spec sp7b §4.3).
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public List<ValorDificultad> getValores() {
        return dao.getAll();
    }

    /** Sin transacción aquí a propósito. El guardado va en la suya (READ COMMITTED, {@link ValoresDificultadService#guardar})
     *  y el mes se rehace cuando esa ya ha terminado: dentro bloquearía las filas mientras lee 6 meses, podría dar el error
     *  1020 de MariaDB y la vista podría guardar en caché datos sin confirmar. Si rehacer falla, los valores quedan guardados
     *  y el mes queda por rehacer: lo rehace la tarea de cada hora. */
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping
    public void actualizarValores(@RequestBody List<ValorDificultad> valores,
                                  @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (!this.valores.guardar(valores, principal.getIdUsu())) return;
        try {
            rendimiento.rehacerMes(YearMonth.from(rendimiento.hoy()));
        } catch (RuntimeException x) {
            log.warn("No se pudo rehacer el mes tras editar los puntos; lo hará la tarea de cada hora", x);
        }
    }
}
