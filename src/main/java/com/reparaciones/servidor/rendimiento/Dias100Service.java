package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.estadisticas.Papel;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.util.Jornada;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.text.Collator;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.*;

/** La pestaña «Días al 100 %» del responsable (spec 2026-12-29-progreso-tecnicos §5.2). Hoy no entra en ninguna cuenta: sale mañana,
 *  con el día cerrado. */
@Service
public class Dias100Service {

    /** Los días medidos (§5.2): laborables, con foto, con objetivo y sin ausencia. */
    private static final Set<ResultadoDia> MEDIDOS = EnumSet.of(ResultadoDia.SUMA, ResultadoDia.CORTA, ResultadoDia.TERMINADO);

    private final HistoricoProgreso historico;
    private final RendimientoDAO dao;
    private final TecnicoDAO tecnicoDao;
    private final CalendarioLaboral calendario;
    private final Clock clock;

    @Autowired
    public Dias100Service(HistoricoProgreso historico, RendimientoDAO dao, TecnicoDAO tecnicoDao, CalendarioLaboral calendario) {
        this(historico, dao, tecnicoDao, calendario, Clock.system(Jornada.MADRID));
    }

    Dias100Service(HistoricoProgreso historico, RendimientoDAO dao, TecnicoDAO tecnicoDao, CalendarioLaboral calendario, Clock clock) {
        this.historico = historico;
        this.dao = dao;
        this.tecnicoDao = tecnicoDao;
        this.calendario = calendario;
        this.clock = clock;
    }

    /** @param mes el del calendario; null = el actual
     *  @throws org.springframework.web.server.ResponseStatusException 422 si es futuro o anterior al primer día guardado. */
    public Dias100 vista(YearMonth mes) {
        LocalDate hoy = LocalDate.now(clock.withZone(Jornada.MADRID));
        YearMonth actual = YearMonth.from(hoy);
        YearMonth pedido = mes == null ? actual : mes;
        LocalDate desde = dao.primeraFoto();
        if (pedido.isAfter(actual)) throw regla("Ese mes todavía no ha llegado.");
        if (pedido.isBefore(desde == null ? actual : YearMonth.from(desde))) throw regla("No hay datos de ese mes.");

        Map<Integer, SortedMap<LocalDate, RachaDias.Dia>> dias = historico.todos(hoy.minusDays(1));
        SortedMap<YearMonth, Map<Integer, RendimientoDAO.NivelGuardado>> niveles =
                dao.nivelesEntre(YearMonth.from(Niveles.SUELO), actual);
        Map<Integer, RendimientoDAO.NivelGuardado> nivelesDelMes = niveles.getOrDefault(actual, Map.of());
        Niveles.Parametros p = RendimientoDAO.parametrosDe(nivelesDelMes.values()).orElseGet(dao::parametros);

        Map<Integer, String> papeles = dao.papeles();
        List<Dias100.FilaTecnico> filas = new ArrayList<>();
        for (Tecnico t : tecnicoDao.getAllActivos())
            if (Papel.de(papeles.get(t.getIdTec())).cuentaEnEquipo())
                filas.add(fila(t, dias.getOrDefault(t.getIdTec(), Collections.emptySortedMap()), niveles, actual, pedido));
        filas.sort(Comparator.comparing(Dias100.FilaTecnico::nombre, Collator.getInstance(new Locale("es"))));

        List<LocalDate> festivos = calendario.festivos().stream().filter(d -> YearMonth.from(d).equals(pedido)).sorted().toList();
        return new Dias100(hoy, desde, pedido.toString(), actual.toString(), (int) Math.round(p.minObjetivo()), festivos, filas);
    }

    private static Dias100.FilaTecnico fila(Tecnico t, SortedMap<LocalDate, RachaDias.Dia> dias,
                                            SortedMap<YearMonth, Map<Integer, RendimientoDAO.NivelGuardado>> niveles,
                                            YearMonth actual, YearMonth pedido) {
        int id = t.getIdTec();
        RendimientoDAO.NivelGuardado n = niveles.getOrDefault(actual, Map.of()).get(id);
        RachaDias.Resumen r = RachaDias.de(dias);
        LocalDate ultimoCorte = null;
        Dias100.DiaPct mejorDia = null;
        for (Map.Entry<LocalDate, RachaDias.Dia> e : dias.entrySet()) {
            RachaDias.Dia d = e.getValue();
            if (d.resultado() == ResultadoDia.CORTA) ultimoCorte = e.getKey();
            if (medido(d) && (mejorDia == null || d.pct() >= mejorDia.pct())) mejorDia = new Dias100.DiaPct(e.getKey(), d.pct());
        }
        List<RachaDias.Dia> esteMes = medidos(dias, actual);
        OptionalDouble media = esteMes.stream().mapToInt(RachaDias.Dia::pct).average();
        return new Dias100.FilaTecnico(id, t.getNombre(), n != null && n.objetivo() != null, n == null ? 0 : n.jornadas(),
                tramo(r.actual()), ultimoCorte, tramo(r.mejor()), cuenta(esteMes), cuenta(medidos(dias, actual.minusMonths(1))),
                media.isPresent() ? FotoDia.redondeado(media.getAsDouble()) : null, mejorDia,
                r.tramos().stream().map(Dias100Service::tramo).toList(), meses(id, niveles), diasDe(dias, pedido));
    }

    private static boolean medido(RachaDias.Dia d) {
        return d.pct() != null && MEDIDOS.contains(d.resultado());
    }

    private static List<RachaDias.Dia> medidos(SortedMap<LocalDate, RachaDias.Dia> dias, YearMonth mes) {
        return delMes(dias, mes).values().stream().filter(Dias100Service::medido).toList();
    }

    private static SortedMap<LocalDate, RachaDias.Dia> delMes(SortedMap<LocalDate, RachaDias.Dia> dias, YearMonth mes) {
        return dias.subMap(mes.atDay(1), mes.plusMonths(1).atDay(1));
    }

    private static Dias100.Cuenta cuenta(List<RachaDias.Dia> medidos) {
        return new Dias100.Cuenta((int) medidos.stream().filter(d -> d.resultado() == ResultadoDia.SUMA).count(), medidos.size());
    }

    private static Dias100.Tramo tramo(RachaDias.Tramo t) {
        return t == null ? null : new Dias100.Tramo(t.desde(), t.hasta(), t.dias(), t.corte(), t.pctCorte());
    }

    /** El mejor tramo y el objetivo guardados cada mes. Los meses sin alguno de los dos (pocas jornadas, o filas de antes de guardar el
     *  tramo) no salen. */
    private static List<Dias100.Mes> meses(int idTec, SortedMap<YearMonth, Map<Integer, RendimientoDAO.NivelGuardado>> niveles) {
        List<Dias100.Mes> out = new ArrayList<>();
        niveles.forEach((mes, m) -> {
            RendimientoDAO.NivelGuardado n = m.get(idTec);
            if (n == null || n.objetivo() == null || n.racha() == null || n.rachaDesde() == null || n.rachaHasta() == null) return;
            out.add(new Dias100.Mes(mes.toString(), n.racha(), n.rachaDesde(), n.rachaHasta(), n.objetivo()));
        });
        return out;
    }

    /** Los días del mes desde su primera foto (antes no había nada que medirle) y sin fines de semana, que la web pinta por la fecha. */
    private static List<Dias100.Dia> diasDe(SortedMap<LocalDate, RachaDias.Dia> dias, YearMonth mes) {
        Optional<LocalDate> primera = dias.entrySet().stream().filter(e -> e.getValue().pct() != null).map(Map.Entry::getKey).findFirst();
        if (primera.isEmpty()) return List.of();
        List<Dias100.Dia> out = new ArrayList<>();
        delMes(dias, mes).forEach((dia, d) -> {
            boolean finDeSemana = dia.getDayOfWeek() == DayOfWeek.SATURDAY || dia.getDayOfWeek() == DayOfWeek.SUNDAY;
            if (!dia.isBefore(primera.get()) && !finDeSemana) out.add(new Dias100.Dia(dia, d.resultado(), d.pct()));
        });
        return out;
    }

    private static ResponseStatusException regla(String msg) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, msg);
    }
}
