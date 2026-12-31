package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.service.CargaPanelService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** El cierre de cada día (spec 2026-12-29-progreso-tecnicos §3.1): la foto de los días que falten hasta ayer. Lo llama la tarea de cada hora antes que nada. */
@Service
public class CierreDias {

    private static final Logger log = LoggerFactory.getLogger(CierreDias.class);

    /** Si el servidor estuvo parado más tiempo, los días anteriores se quedan sin foto: ni suman ni rompen. */
    static final int MAX_DIAS = 7;

    private final RendimientoDAO dao;
    private final CargaPanelService cargas;
    private final RendimientoService rendimiento;

    public CierreDias(RendimientoDAO dao, CargaPanelService cargas, RendimientoService rendimiento) {
        this.dao = dao;
        this.cargas = cargas;
        this.rendimiento = rendimiento;
    }

    /** Cierra los días que falten, del más antiguo al más nuevo. No lanza: si algo falla, queda un warn y se reintenta a la hora. */
    public void cerrarPendientes() {
        LocalDate dia = null;
        try {
            LocalDate ayer = rendimiento.hoy().minusDays(1);
            LocalDate cerradoHasta = dao.cerradoHasta();
            if (cerradoHasta == null) {
                log.warn("Progreso: falta el parámetro PROGRESO_CERRADO_HASTA (¿sin la migración?); no se cierra ningún día");
                return;
            }
            dia = cerradoHasta.plusDays(1);
            LocalDate primero = ayer.minusDays(MAX_DIAS - 1);
            if (dia.isBefore(primero)) {
                log.warn("Progreso: los días del {} al {} se quedan sin foto (solo se cierran los {} últimos)", dia,
                        primero.minusDays(1), MAX_DIAS);
                dia = primero;
            }
            // si uno falla no se sigue: el parámetro pasaría de largo y ese día se quedaría sin foto
            for (; !dia.isAfter(ayer); dia = dia.plusDays(1)) cerrar(dia);
        } catch (RuntimeException e) {
            if (dia == null) log.warn("Progreso: no se pudo leer hasta qué día está cerrado; se reintenta en una hora", e);
            else log.warn("Progreso: no se pudo cerrar el día {}; se reintenta en una hora", dia, e);
        }
    }

    /** La foto de un día: los técnicos activos del grupo Taller con horas ese día, también los ausentes con lo que hicieran. Las
     *  filas y el parámetro van en la misma transacción ({@link RendimientoDAO#cerrarDia}). */
    private void cerrar(LocalDate dia) {
        CargaPanelService.Carga carga = cargas.deDiaCerrado(dia);
        RendimientoService.CargaHoy puntos = carga.puntos();
        Set<Integer> taller = rendimiento.equipo();
        List<FotoDia> fotos = new ArrayList<>();
        for (Tecnico t : carga.tecnicos()) {
            int id = t.getIdTec();
            double horas = carga.estado().horasHoy(id, dia.getDayOfWeek());
            if (horas <= 0 || !taller.contains(id)) continue;
            CargaPuntos.Fila f = puntos.total().get(id);
            fotos.add(new FotoDia(id, dia, FotoDia.redondeado(f.pctHecho()), FotoDia.redondeado(f.pctPendiente()),
                    puntos.objetivoDia().containsKey(id), horas, f.hecho(), f.cien()));
        }
        dao.cerrarDia(dia, fotos);
        log.info("Progreso: día {} cerrado con {} técnicos", dia, fotos.size());
    }
}
