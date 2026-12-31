package com.reparaciones.servidor.service;

import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Jornada;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Carga las asignaciones abiertas (las tres categorías) y las completadas hoy, tal y como las
 * necesitan {@code GET /reparaciones/carga-tecnicos} (spec 3a §5) y {@code POST /glass/prediccion}
 * (spec 3b §4.1) y los horarios de hoy de los técnicos (1.11.0): compartido para que las dos rutas calculen sobre exactamente los mismos datos.
 */
@Component
public class CargaAsignacionesService {

    private static final Logger log = LoggerFactory.getLogger(CargaAsignacionesService.class);

    private final ReparacionDAO dao;
    private final HorarioDAO horarioDao;
    private final AusenciaDAO ausenciaDao;

    public CargaAsignacionesService(ReparacionDAO dao, HorarioDAO horarioDao, AusenciaDAO ausenciaDao) {
        this.dao = dao;
        this.horarioDao = horarioDao;
        this.ausenciaDao = ausenciaDao;
    }

    /** Abiertas (las tres categorías) + completadas hoy; cerradasHoy vacío si esa consulta falla. inicioHoy: el corte
     *  de las completadas hoy en la zona de la JVM, para saber qué «por cerrar» se marcó hoy (spec 2026-11-16 §2).
     *  horarios: el de hoy de cada técnico con periodos (1.11.0); vacío si esa consulta falla (todos con el del taller).
     *  ausentes: quién no viene hoy (spec §17); vacío si esa consulta falla. salidas: la salida marcada hoy de cada uno
     *  («Sale hoy a las…», 1.20.0); vacío si esa consulta falla. Solo las usa la carga del panel ({@link #horasHoy}); la
     *  glass automática sigue con {@link #horarioDe} (D1). */
    public record Estado(List<ReparacionResumen> abiertas, List<ReparacionResumen> cerradasHoy, LocalDateTime inicioHoy,
                         Map<Integer, Horario> horarios, Set<Integer> ausentes, Map<Integer, Salidas.Marca> salidas) {
        public Horario horarioDe(int idTec) {
            return horarios.getOrDefault(idTec, Horario.TALLER);
        }

        /** La salida marcada hoy si vale (spec 2026-12-28 §4): no es ausente y es posterior a su entrada de hoy. null si no. */
        public Salidas.Marca salidaHoy(int idTec, DayOfWeek dia) {
            Salidas.Marca m = salidas.get(idTec);
            if (m == null || ausentes.contains(idTec)) return null;
            return Salidas.queVale(horarioDe(idTec), dia, m.salida()) == null ? null : m;
        }

        /** Horas de hoy para el panel de carga: con la salida marcada si vale; si no, las de su horario. */
        public double horasHoy(int idTec, DayOfWeek dia) {
            Salidas.Marca m = salidaHoy(idTec, dia);
            return Salidas.horas(horarioDe(idTec), dia, m == null ? null : m.salida());
        }
    }

    public Estado cargar() {
        return cargar(LocalDate.now(Jornada.MADRID));
    }

    /** La de ese día, que tiene que ser hoy: lo abierto es lo de ahora. Con el día fijado por quien llama, todo sale del mismo
     *  aunque llegue la medianoche. */
    public Estado cargar(LocalDate hoy) {
        // Las TRES categorías, como el JavaFX (PendientesSuperTecnicoController: la lista que pasa a
        // calcularDia es reparaciones + glass + pulido). getAsignaciones() sola trae solo las A… (su SQL
        // excluye AG% y AP%), así que el tramo pendiente de un técnico de glass saldría a cero mientras
        // el tramo hecho sí las cuenta (getAsignacionesCompletadasHoy une A% y AG%). El pulido se pasa
        // aunque calcularDia lo descarte (decisión A5): así el calco es literal y no hay que acordarse
        // de por qué faltaba uno.
        List<ReparacionResumen> abiertas = new ArrayList<>(dao.getAsignaciones(null));
        abiertas.addAll(dao.getAsignacionesGlass(null));
        abiertas.addAll(dao.getAsignacionesPulido(null));
        Timestamp corte = inicio(hoy);
        List<ReparacionResumen> cerradasHoy;
        try {
            cerradasHoy = dao.getAsignacionesCompletadasHoy(corte);
        } catch (RuntimeException e) {
            // degradación deliberada: solo lo abierto. Se registra porque es indistinguible de un día sin
            // trabajo cerrado; ReparacionDAO puede lanzar aquí un IllegalStateException si ASIGNACION_SELECT
            // se desincroniza con getAsignacionesCompletadasHoy.
            log.warn("getAsignacionesCompletadasHoy() falló; la carga degrada a solo lo abierto", e);
            cerradasHoy = List.of();
        }
        Map<Integer, Horario> horarios;
        try {
            horarios = horarioDao.vigentes(hoy);
        } catch (RuntimeException e) {
            // degradación deliberada, como la de arriba: con el horario del taller para todos se sigue pudiendo asignar.
            log.warn("HorarioDAO.vigentes() falló; la carga usa el horario del taller para todos", e);
            horarios = Map.of();
        }
        Set<Integer> ausentes;
        try {
            ausentes = ausenciaDao.ausentesEl(hoy);
        } catch (RuntimeException e) {
            // degradación deliberada: sin los días que no viene, el panel y la glass siguen como antes
            log.warn("AusenciaDAO.ausentesEl() falló; la carga sale sin los días que no viene", e);
            ausentes = Set.of();
        }
        Map<Integer, Salidas.Marca> salidas;
        try {
            salidas = ausenciaDao.salidasEl(hoy);
        } catch (RuntimeException e) {
            // degradación deliberada: sin las salidas del día, el panel va con el horario de cada uno
            log.warn("AusenciaDAO.salidasEl() falló; la carga sale con el horario de cada uno", e);
            salidas = Map.of();
        }
        return new Estado(abiertas, cerradasHoy, corte.toLocalDateTime(), horarios, ausentes, salidas);
    }

    /** La de un día ya acabado (spec 2026-12-29-progreso-tecnicos §3.1): lo que seguía abierto a medianoche y los horarios, las
     *  ausencias y las salidas de ese día. Aquí no se degrada: si algo falla, lanza y ese día no se cierra. cerradasHoy va
     *  vacío: solo lo usan la fórmula de antes y el desglose del panel. */
    public Estado cargarCerrado(LocalDate dia) {
        return new Estado(dao.getAsignacionesAbiertasAl(inicio(dia.plusDays(1))), List.of(), inicio(dia).toLocalDateTime(),
                horarioDao.vigentes(dia), ausenciaDao.ausentesEl(dia), ausenciaDao.salidasEl(dia));
    }

    /** Inicio de un día de Madrid, como instante (la base y la JVM del contenedor van en UTC). */
    private static Timestamp inicio(LocalDate dia) {
        return Timestamp.from(dia.atStartOfDay(Jornada.MADRID).toInstant());
    }
}
