package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.model.ValorDificultad;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Valores de dificultad de las estadísticas (valoración v7, spec 2026-12-15-estadisticas-base §5.4): tareas y
 *  parámetros de la combinación, con tres decimales. */
@RestController
@RequestMapping("/api/valores-dificultad")
public class DificultadController {

    private final DificultadPuntosDAO dao;
    private final LogDAO logDao;
    private final EstadisticasService estadisticas;

    public DificultadController(DificultadPuntosDAO dao, LogDAO logDao, EstadisticasService estadisticas) {
        this.dao = dao;
        this.logDao = logDao;
        this.estadisticas = estadisticas;
    }

    // El modal que los muestra es solo del administrador (spec sp7b §4.3).
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public List<ValorDificultad> getValores() {
        return dao.getAll();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @PutMapping
    public void actualizarValores(@RequestBody List<ValorDificultad> valores,
                                  @AuthenticationPrincipal UsuarioPrincipal principal) {
        Map<String, Double> actuales = dao.getValores();
        // Validación completa ANTES de escribir nada. Los valores se guardan con tres decimales (DECIMAL(5,3)):
        // se redondean aquí para que la comparación y el registro usen lo que de verdad queda en la base.
        Map<String, BigDecimal> nuevos = new LinkedHashMap<>();
        for (ValorDificultad v : valores) {
            if (v.getClave() == null || !actuales.containsKey(v.getClave()))
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Clave desconocida: " + v.getClave());
            if (Double.isNaN(v.getPuntos()) || v.getPuntos() < 0 || v.getPuntos() > 99.99)
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Puntos fuera de rango para " + v.getClave());
            nuevos.put(v.getClave(), tresDecimales(v.getPuntos()));
        }
        Map<String, Double> cambios = new LinkedHashMap<>();
        StringBuilder detalle = new StringBuilder();
        nuevos.forEach((clave, nuevo) -> {
            BigDecimal antes = tresDecimales(actuales.get(clave));
            if (antes.compareTo(nuevo) == 0) return;
            cambios.put(clave, nuevo.doubleValue());
            if (detalle.length() > 0) detalle.append(", ");
            detalle.append(clave).append(": ").append(formatear(antes)).append(" -> ").append(formatear(nuevo));
        });
        if (cambios.isEmpty()) return;
        dao.actualizarVarios(cambios);          // transacción propia, ya confirmada al volver
        // Justo después de confirmar (la foto nueva ya verá los valores nuevos) y antes del registro: si el registro
        // falla, los valores ya están cambiados y la foto tiene que enterarse igual.
        estadisticas.invalidar();
        logDao.insertar(principal.getIdUsu(), "EDITAR_PUNTOS", detalle.toString());
    }

    private static BigDecimal tresDecimales(double v) {
        return BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP);
    }

    private static String formatear(BigDecimal v) {
        String s = v.stripTrailingZeros().toPlainString();
        if (!s.contains(".")) s += ".0";
        return s.replace('.', ',');
    }
}
