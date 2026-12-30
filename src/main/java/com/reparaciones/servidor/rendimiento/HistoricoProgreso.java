package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.administracion.Ausencias;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.util.Periodos;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.function.Predicate;

/** Los días ya cerrados de cada técnico con su resultado (spec 2026-12-29-progreso-tecnicos §4): las fotos leídas con las ausencias,
 *  los festivos y los horarios de ahora. Lo usan la vista del técnico y la del responsable, para que la racha sea la misma. */
@Service
public class HistoricoProgreso {

    /** Quien no tiene periodos va con el horario del taller. */
    private static final Periodos SIN_PERIODOS = new Periodos(List.of());

    private final RendimientoDAO dao;
    private final AusenciaDAO ausenciaDao;
    private final HorarioDAO horarioDao;
    private final CalendarioLaboral calendario;

    public HistoricoProgreso(RendimientoDAO dao, AusenciaDAO ausenciaDao, HorarioDAO horarioDao, CalendarioLaboral calendario) {
        this.dao = dao;
        this.ausenciaDao = ausenciaDao;
        this.horarioDao = horarioDao;
        this.calendario = calendario;
    }

    /** Por técnico con alguna foto, todos los días desde la primera foto del taller hasta {@code hasta} (incluido), en orden. Un día
     *  sin foto sale igual, con su motivo. Vacío si aún no hay ninguna foto. Los días de cada técnico son una copia: quien los pide
     *  puede añadirles hoy. */
    public Map<Integer, SortedMap<LocalDate, RachaDias.Dia>> todos(LocalDate hasta) {
        LocalDate primera = dao.primeraFoto();
        if (primera == null || hasta.isBefore(primera)) return Map.of();
        Map<Integer, Map<LocalDate, FotoDia>> fotos = new HashMap<>();
        for (FotoDia f : dao.fotos(primera, hasta)) fotos.computeIfAbsent(f.idTec(), k -> new HashMap<>()).put(f.fecha(), f);
        Map<Integer, Set<LocalDate>> ausencias = ausenciaDao.entre(primera, hasta);
        Map<Integer, Periodos> horarios = horarioDao.todos();
        Set<LocalDate> festivos = calendario.festivos();
        Map<Integer, SortedMap<LocalDate, RachaDias.Dia>> out = new HashMap<>();
        fotos.forEach((id, suyas) -> {
            // sin festivos: van aparte, para que el motivo sea «festivo» y no «no laborable»
            Predicate<LocalDate> conFranja = Ausencias.laborable(horarios.getOrDefault(id, SIN_PERIODOS), Set.of());
            Set<LocalDate> noVino = ausencias.getOrDefault(id, Set.of());
            SortedMap<LocalDate, RachaDias.Dia> dias = new TreeMap<>();
            for (LocalDate d = primera; !d.isAfter(hasta); d = d.plusDays(1)) {
                FotoDia f = suyas.get(d);
                var s = new ResultadoDia.Situacion(festivos.contains(d), conFranja.test(d), noVino.contains(d));
                dias.put(d, new RachaDias.Dia(ResultadoDia.de(s, f), f == null ? null : f.pct()));
            }
            out.put(id, dias);
        });
        return out;
    }

    /** ¿Ese día es laborable para él? De lunes a viernes, no festivo, con franja en su horario y sin ausencia. */
    public boolean laborable(int idTec, LocalDate dia) {
        return Ausencias.laborable(horarioDao.periodos(idTec), calendario.festivos()).test(dia)
                && ausenciaDao.deTecnico(idTec, dia, dia).isEmpty();
    }
}
