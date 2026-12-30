package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Papel;
import com.reparaciones.servidor.service.CargaPanelService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.*;

/** Lo que ve cada técnico de su día (spec 2026-12-29-progreso-tecnicos §5.1): el «% hecho» del panel de carga, con su mismo cálculo y su
 *  mismo redondeo, y su racha. Nunca puntos ni la cifra del objetivo. */
@Service
public class MiProgresoService {

    /** Días anteriores a hoy que lleva el detalle. */
    static final int DIAS_ANTERIORES = 9;

    private final CargaPanelService panel;
    private final HistoricoProgreso historico;
    private final RendimientoDAO dao;

    /** El histórico leído con una carga. Tras cada escritura preguntan todos los técnicos a la vez: se lee una vez por carga
     *  compartida y vale lo mismo que ella. */
    private record Cerrados(CargaPanelService.Carga carga, Map<Integer, SortedMap<LocalDate, RachaDias.Dia>> dias) {}

    private Cerrados cerrados;

    public MiProgresoService(CargaPanelService panel, HistoricoProgreso historico, RendimientoDAO dao) {
        this.panel = panel;
        this.historico = historico;
        this.dao = dao;
    }

    /** @throws org.springframework.web.server.ResponseStatusException 503 si la carga en puntos no se puede calcular. */
    public MiProgreso de(int idTec) {
        CargaPanelService.Carga c = panel.compartida();
        LocalDate hoy = c.dia();
        boolean activo = c.tecnicos().stream().anyMatch(t -> t.getIdTec() == idTec);
        if (!activo || !Papel.de(dao.papeles().get(idTec)).cuentaEnEquipo()) return MiProgreso.oculto(hoy);
        if (c.puntos() == null)   // sin la fórmula antigua: daría un salto en la barra sin motivo
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "No se puede calcular tu progreso ahora.");

        CargaPuntos.Fila f = c.puntos().total().get(idTec);
        boolean mide = f != null && !c.estado().ausentes().contains(idTec) && c.estado().horasHoy(idTec, hoy.getDayOfWeek()) > 0;
        boolean conObjetivo = c.puntos().objetivoDia().containsKey(idTec);
        Integer pct = mide ? FotoDia.redondeado(f.pctHecho()) : null;
        boolean terminado = mide && !f.tareas().isEmpty() && pct < 100 && FotoDia.redondeado(f.pctPendiente()) == 0;

        SortedMap<LocalDate, RachaDias.Dia> suyos = cerrados(c).getOrDefault(idTec, Collections.emptySortedMap());
        RachaDias.Resumen r = RachaDias.de(suyos);
        // hoy solo puede sumar: hasta que acabe el día no rompe nada (§4)
        boolean suma = mide && conObjetivo && pct >= 100 && historico.laborable(idTec, hoy);
        int racha = r.diasActual() + (suma ? 1 : 0);
        return new MiProgreso(hoy, true, mide, pct, terminado, conObjetivo, racha, Math.max(r.diasMejor(), racha),
                suma && racha > r.diasMejor(), anteriores(suyos, hoy));
    }

    private synchronized Map<Integer, SortedMap<LocalDate, RachaDias.Dia>> cerrados(CargaPanelService.Carga c) {
        Cerrados x = cerrados;
        if (x == null || x.carga() != c) {
            x = new Cerrados(c, historico.todos(c.dia().minusDays(1)));
            cerrados = x;
        }
        return x.dias();
    }

    /** Los nueve días anteriores a hoy, del más antiguo al más nuevo. Uno que el histórico no tiene es neutro. */
    private static List<MiProgreso.Dia> anteriores(SortedMap<LocalDate, RachaDias.Dia> suyos, LocalDate hoy) {
        List<MiProgreso.Dia> out = new ArrayList<>();
        for (int i = DIAS_ANTERIORES; i >= 1; i--) {
            LocalDate d = hoy.minusDays(i);
            RachaDias.Dia x = suyos.get(d);
            out.add(new MiProgreso.Dia(d, x == null ? MiProgreso.Resultado.NEUTRO : resultado(x.resultado())));
        }
        return out;
    }

    private static MiProgreso.Resultado resultado(ResultadoDia r) {
        return switch (r) {
            case SUMA -> MiProgreso.Resultado.SUMA;
            case CORTA -> MiProgreso.Resultado.CORTA;
            default -> MiProgreso.Resultado.NEUTRO;
        };
    }
}
