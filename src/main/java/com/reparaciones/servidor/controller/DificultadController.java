package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.model.ValorDificultad;
import com.reparaciones.servidor.rendimiento.IgualacionGlass;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/** Valores de dificultad de las estadísticas por puntos (spec 2026-09-01). */
@RestController
@RequestMapping("/api/valores-dificultad")
public class DificultadController {

    private static final Logger log = LoggerFactory.getLogger(DificultadController.class);

    private final DificultadPuntosDAO dao;
    private final LogDAO logDao;
    private final RendimientoService rendimiento;

    public DificultadController(DificultadPuntosDAO dao, LogDAO logDao, RendimientoService rendimiento) {
        this.dao = dao;
        this.logDao = logDao;
        this.rendimiento = rendimiento;
    }

    // El modal que los muestra es solo del administrador (spec sp7b §4.3).
    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping
    public List<ValorDificultad> getValores() {
        return dao.getAll();
    }

    /** READ COMMITTED como el resto del proyecto que lee y luego actualiza las mismas filas: en REPEATABLE READ, MariaDB da
     *  el error 1020 si la tarea de cada hora cambia una fila entre la lectura y el UPDATE. El mes se rehace después del
     *  commit, fuera de la transacción (no bloquea las filas mientras lee 6 meses ni deja ver datos sin confirmar). */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @PutMapping
    public void actualizarValores(@RequestBody List<ValorDificultad> valores,
                                  @AuthenticationPrincipal UsuarioPrincipal principal) {
        Map<String, Double> actuales = dao.getValores();
        // Validación completa ANTES de escribir nada
        for (ValorDificultad v : valores) {
            if (v.getClave() == null || !actuales.containsKey(v.getClave()))
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Clave desconocida: " + v.getClave());
            if (v.getPuntos() < 0 || v.getPuntos() > 99.99)
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Puntos fuera de rango para " + v.getClave());
        }
        StringBuilder detalle = new StringBuilder();
        for (ValorDificultad v : valores) {
            double antes = actuales.get(v.getClave());
            if (Math.abs(antes - v.getPuntos()) < 0.001) continue;
            // Las que calcula el ERP (medidas por tiempo e igualadas) quedan a mano: si no, el día 1 pisaría el cambio.
            if (IgualacionGlass.calculaElErp(v.getClave())) dao.fijarAMano(v.getClave(), v.getPuntos());
            else dao.actualizar(v.getClave(), v.getPuntos());
            if (detalle.length() > 0) detalle.append(", ");
            detalle.append(v.getClave()).append(": ")
                   .append(formatear(antes)).append(" -> ").append(formatear(v.getPuntos()));
        }
        if (detalle.length() == 0) return;
        logDao.insertar(principal.getIdUsu(), "EDITAR_PUNTOS", detalle.toString());
        YearMonth mes = YearMonth.from(rendimiento.hoy());
        Runnable rehacer = () -> {
            try {
                rendimiento.rehacerMes(mes);
            } catch (RuntimeException x) {
                // los puntos ya están guardados; el mes queda por rehacer y lo rehace la tarea de cada hora
                log.warn("No se pudo rehacer el mes tras editar los puntos; lo hará la tarea de cada hora", x);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { rehacer.run(); }
            });
        else rehacer.run();
    }

    private static String formatear(double v) {
        String s = java.math.BigDecimal.valueOf(v).setScale(3, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
        if (!s.contains(".")) s += ".0";
        return s.replace('.', ',');
    }
}
