package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.util.Jornada;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Map;

/**
 * La foto de las estadísticas en memoria (spec §6.1, opción A): se calcula al pedirla y vale 5 minutos, salvo que algo
 * la invalide antes (valores de puntos, papel de un técnico, horario). Dos peticiones a la vez la calculan una vez.
 */
@Service
public class EstadisticasService {

    private static final Logger log = LoggerFactory.getLogger(EstadisticasService.class);
    static final Duration VIGENCIA = Duration.ofMinutes(5);

    private final EstadisticasDAO dao;
    private final DificultadPuntosDAO valoresDao;
    private final HorarioDAO horarioDao;
    private final Clock clock;
    private volatile Foto foto;
    private volatile boolean invalidada;

    @Autowired
    public EstadisticasService(EstadisticasDAO dao, DificultadPuntosDAO valoresDao, HorarioDAO horarioDao) {
        this(dao, valoresDao, horarioDao, Clock.system(Jornada.MADRID));
    }

    EstadisticasService(EstadisticasDAO dao, DificultadPuntosDAO valoresDao, HorarioDAO horarioDao, Clock clock) {
        this.dao = dao;
        this.valoresDao = valoresDao;
        this.horarioDao = horarioDao;
        this.clock = clock;
    }

    private boolean vale(Foto f) {
        return f != null && !invalidada && Duration.between(f.calculadoA(), LocalDateTime.now(clock)).compareTo(VIGENCIA) < 0;
    }

    public Foto foto() {
        Foto f = foto;
        if (vale(f)) return f;
        synchronized (this) {
            if (vale(foto)) return foto;
            if (foto != null) foto.retirar();          // ya no vale: lo que quede adelantando para ella se salta
            invalidada = false;
            try {
                LocalDateTime ahora = LocalDateTime.now(clock);
                foto = Foto.construir(ahora, dao.trabajos(), dao.tecnicos(), dao.festivos(), horarioDao.todos(),
                        new Valores(valoresDao.getValores()), objetivosDelMes(ahora));
            } catch (RuntimeException | Error e) {
                // Sin esto la vieja volvería a valer hasta sus 5 minutos: la siguiente petición vuelve a intentarlo.
                invalidada = true;
                throw e;
            }
            return foto;
        }
    }

    /** Los objetivos guardados del mes; si no se pueden leer, la foto sale sin ellos (sin colores). */
    private Map<Integer, Referencias.Objetivo> objetivosDelMes(LocalDateTime ahora) {
        try {
            return dao.objetivos(YearMonth.from(ahora));
        } catch (RuntimeException e) {
            log.warn("No se pudieron leer los objetivos del mes: las estadísticas salen sin ellos", e);
            return Map.of();
        }
    }

    /** La próxima petición recalcula. Si llega mientras se calcula, la foto que sale ya se recalculará en la siguiente. */
    public void invalidar() {
        invalidada = true;
        Foto f = foto;
        if (f != null) f.retirar();
    }

    /** Al cerrar el contexto, para los hilos que adelantan las piezas de la foto (y los de la agrupación por teléfono). */
    @PreDestroy
    public void cerrar() { HilosEstadisticas.apagar(); }
}
