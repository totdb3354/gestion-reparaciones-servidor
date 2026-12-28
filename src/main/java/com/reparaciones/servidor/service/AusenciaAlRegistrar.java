package com.reparaciones.servidor.service;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.util.Jornada;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Si un técnico registra trabajo en un día marcado como que no viene, la marca se quita en la misma transacción y va al Log
 *  (spec 2026-12-17-carga-por-puntos §17). Solo la de hoy: lo que se registra desde el formulario es de ahora. */
@Service
public class AusenciaAlRegistrar {

    private static final Logger log = LoggerFactory.getLogger(AusenciaAlRegistrar.class);
    private static final DateTimeFormatter DM = DateTimeFormatter.ofPattern("dd/MM"), HM = DateTimeFormatter.ofPattern("H:mm");

    private final AusenciaDAO dao;
    private final LogDAO logDao;
    private final Clock clock;

    @Autowired
    public AusenciaAlRegistrar(AusenciaDAO dao, LogDAO logDao) { this(dao, logDao, Clock.system(Jornada.MADRID)); }

    AusenciaAlRegistrar(AusenciaDAO dao, LogDAO logDao, Clock clock) { this.dao = dao; this.logDao = logDao; this.clock = clock; }

    @Transactional
    public void alRegistrar(int idTec) {
        LocalDateTime ahora = LocalDateTime.now(clock.withZone(Jornada.MADRID));
        if (!dao.quitarUno(idTec, ahora.toLocalDate())) return;
        try {
            logDao.insertarIntento(RendimientoService.ACTOR, "AUSENCIA", "quitó que " + dao.nombre(idTec) + " no viene el "
                    + ahora.format(DM) + ": ha registrado una reparación a las " + ahora.format(HM));
        } catch (RuntimeException e) {
            log.warn("Días que no viene: no se pudo apuntar en el Log que se quitó la marca de hoy", e);
        }
    }
}
