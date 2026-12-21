package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.util.Horario;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.stream.Collectors;

/** Indicadores de un ámbito en un periodo (spec §5.6; programa externo indicadores.kpi). */
public final class Indicadores {

    private Indicadores() {}

    public static final Map<String, String> GRUPOS = Map.of(
            "cristal", "Línea de cristal",
            "reparacion", "Reparación (batería, chasis y posventa)");
    /** Orden en que salen los grupos. */
    public static final List<String> ORDEN_GRUPOS = List.of("cristal", "reparacion");

    public record Seleccion(LocalDate desde, LocalDate hasta, Set<LocalDate> dias, LocalTime corte) {
        public static Seleccion de(Calendario.Periodo p) { return new Seleccion(p.desde(), p.hasta(), null, null); }

        public static Seleccion lista(Collection<LocalDate> dias, LocalTime corte) {
            if (dias.isEmpty()) return new Seleccion(Calendario.INICIO, Calendario.INICIO, Set.of(), corte);
            return new Seleccion(Collections.min(dias), Collections.max(dias), Set.copyOf(dias), corte);
        }
    }

    public static Ambito tecnico(Foto f, int idTec) {
        TecnicoEst t = f.tecnicos().get(idTec);
        Papel p = t == null ? Papel.NO_CUENTA : t.papel();
        return new Ambito("tec:" + idTec, f.nombre(idTec), p == Papel.APOYO ? Ambito.Tipo.APOYO : Ambito.Tipo.TECNICO,
                Set.of(idTec), p.grupo());
    }

    /** Un grupo para el ritmo: sin la posventa (programa externo: técnicos del grupo menos excluir_de_ritmo). */
    public static Ambito grupo(Foto f, String grupo) {
        Set<Integer> ids = f.tecnicos().values().stream()
                .filter(t -> grupo.equals(t.papel().grupo()) && t.papel().cuentaEnRitmo())
                .map(TecnicoEst::idTec).collect(Collectors.toUnmodifiableSet());
        return new Ambito("grupo:" + grupo, GRUPOS.get(grupo), Ambito.Tipo.GRUPO, ids, grupo);
    }

    public static Ambito taller() { return new Ambito("TALLER", "Todo el taller", Ambito.Tipo.TALLER, null, null); }

    /** Los eventos del ámbito y la selección, en orden. */
    private static List<Evento> seleccionados(Foto f, Ambito a, Seleccion s) {
        List<Evento> out = new ArrayList<>();
        if (s.desde().isAfter(s.hasta())) return out;
        // Un solo técnico: sus días (el mismo orden que porDia filtrado), sin recorrer los del resto del taller.
        NavigableMap<LocalDate, List<Evento>> dias = a.tecnicos() != null && a.tecnicos().size() == 1
                ? f.deTecnico(a.tecnicos().iterator().next()) : f.porDia();
        for (var en : dias.subMap(s.desde(), true, s.hasta(), true).entrySet()) {
            if (s.dias() != null && !s.dias().contains(en.getKey())) continue;
            for (Evento e : en.getValue()) {
                if (a.tecnicos() != null && !a.tecnicos().contains(e.idTec())) continue;
                if (s.corte() != null && e.cierre().toLocalTime().isAfter(s.corte())) continue;
                out.add(e);
            }
        }
        return out;
    }

    /** Los eventos de horario normal que cuentan en el ritmo (en el taller, sin el apoyo). */
    public static List<Evento> ritmo(Foto f, Ambito a, Seleccion s) {
        boolean taller = a.tipo() == Ambito.Tipo.TALLER;
        return seleccionados(f, a, s).stream()
                .filter(e -> !e.extra() && !(taller && f.papel(e.idTec()) == Papel.APOYO)).toList();
    }

    /** Horas de las jornadas de los eventos de ritmo; apunta en {@code dias} los días con jornada. */
    private static double horasOrdinarias(Foto f, List<Evento> ritmo, Seleccion s, Set<LocalDate> dias) {
        double horasO = 0;
        for (Jornadas.DiaJornada d : Jornadas.jornadas(ritmo, f.horarios())) {
            double h = d.horas();
            // Con corte, cada día seleccionado cuenta solo hasta esa hora (para «hoy» y los mismos días de la semana con que se compara).
            if (s.corte() != null) {
                Horario.Franja fr = f.horarios().de(d.idTec(), d.dia()).franjaDe(d.dia().getDayOfWeek());
                h *= fr == null ? 0 : Jornadas.fraccionHasta(fr, s.corte());
            }
            horasO += h;
            dias.add(d.dia());
        }
        return horasO;
    }

    /** Solo los puntos por jornada: lo mismo que {@code kpi(f, a, s).puntosPorJornada()} (mismas sumas en el mismo
     *  orden) sin contar teléfonos ni horas extra. Para el objetivo, que lo pide del resto del grupo de cada técnico. */
    public static Double puntosPorJornada(Foto f, Ambito a, Seleccion s) {
        List<Evento> ritmo = ritmo(f, a, s);
        double pts = 0;
        for (Evento e : ritmo) pts += e.puntos();
        double jor = horasOrdinarias(f, ritmo, s, new HashSet<>()) / Jornadas.HORAS_JORNADA;
        return jor > 0 ? pts / jor : null;
    }

    public static Kpi kpi(Foto f, Ambito a, Seleccion s) {
        List<Evento> sel = seleccionados(f, a, s);
        if (sel.isEmpty()) return Kpi.VACIO;
        boolean taller = a.tipo() == Ambito.Tipo.TALLER;
        // Como indicadores.py: col_rep = "rep" si el ámbito tiene un solo técnico (tt de len 1), si no "rep_tel".
        // Así un grupo de una persona cuenta sus reparaciones, no las del teléfono; el taller (tecnicos null) cuenta por teléfono.
        boolean porTecnico = a.tecnicos() != null && a.tecnicos().size() == 1;
        int cap = sel.size() * 4 / 3 + 1;                      // como mucho un teléfono por evento: sin crecer por el camino
        Set<String> tel = new HashSet<>(cap), total = new HashSet<>(cap), telX = new HashSet<>(), apoyo = new HashSet<>(),
                reps = new HashSet<>(cap);
        Set<LocalDate> diasTrabajo = new HashSet<>(), diasExtra = new HashSet<>();
        double pts = 0, ptsX = 0;
        List<Evento> ritmo = new ArrayList<>();
        for (Evento e : sel) {
            boolean esApoyo = f.papel(e.idTec()) == Papel.APOYO;
            String rep = porTecnico ? e.repTec() : e.repTel();
            total.add(rep);
            diasTrabajo.add(e.dia());
            if (taller && esApoyo) apoyo.add(e.repTel());
            if (e.extra()) {
                telX.add(rep);
                diasExtra.add(e.dia());
                ptsX += e.puntos();
                continue;
            }
            tel.add(rep);
            if (taller && esApoyo) continue;
            ritmo.add(e);
            reps.add(e.repTec());
            pts += e.puntos();
        }
        Set<LocalDate> diasJ = new HashSet<>();
        double horasO = horasOrdinarias(f, ritmo, s, diasJ);
        List<Jornadas.HorasExtra> hx = Jornadas.horasExtra(sel, f.horarios(), f.festivos().keySet());
        double horasX = hx.stream().mapToDouble(Jornadas.HorasExtra::horas).sum();
        int tecX = (int) hx.stream().map(Jornadas.HorasExtra::idTec).distinct().count();
        double jor = horasO / Jornadas.HORAS_JORNADA;
        int imd = reps.size();
        return new Kpi(tel.size(), total.size(), total.size() - tel.size(), telX.size(), apoyo.size(),
                jor, horasO, pts, ptsX, horasX, tecX, diasJ.size(), diasTrabajo.size(), diasExtra.size(),
                jor > 0 ? imd / jor : null,
                imd > 0 ? pts / imd : null,
                jor > 0 ? pts / jor : null,
                horasO > 0 ? pts / horasO : null,
                horasX >= 1 ? ptsX / horasX : null,
                pts + ptsX > 0 ? ptsX / (pts + ptsX) * 100 : null);
    }
}
