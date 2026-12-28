package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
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

/** Valores de dificultad de las estadísticas (valoración v7, spec 2026-12-15-estadisticas-base §5.4): tareas y
 *  parámetros de la combinación, con tres decimales. Un cambio avisa a la foto de las estadísticas (1.15.0) y rehace el mes
 *  del rendimiento (carga por puntos). */
@RestController
@RequestMapping("/api/valores-dificultad")
public class DificultadController {

    private static final Logger log = LoggerFactory.getLogger(DificultadController.class);

    private final DificultadPuntosDAO dao;
    private final ValoresDificultadService valores;
    private final RendimientoService rendimiento;
    private final EstadisticasService estadisticas;

    public DificultadController(DificultadPuntosDAO dao, ValoresDificultadService valores, RendimientoService rendimiento,
                                EstadisticasService estadisticas) {
        this.dao = dao;
        this.valores = valores;
        this.rendimiento = rendimiento;
        this.estadisticas = estadisticas;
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
     *  y el mes queda por rehacer: lo rehace la tarea de cada hora. La foto de las estadísticas se avisa también después
     *  del guardado: dentro, otra petición podría rehacerla con los valores viejos. */
    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping
    public void actualizarValores(@RequestBody List<ValorDificultad> valores,
                                  @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (!this.valores.guardar(valores, principal.getIdUsu())) return;
        // Ya confirmado: la foto nueva de las estadísticas (1.15.0) verá los valores nuevos.
        estadisticas.invalidar();
        try {
            rendimiento.rehacerMesDesdePeticion(YearMonth.from(rendimiento.hoy()));
        } catch (RuntimeException x) {
            log.warn("No se pudo rehacer el mes tras editar los puntos; lo hará la tarea de cada hora", x);
        }
    }
}
