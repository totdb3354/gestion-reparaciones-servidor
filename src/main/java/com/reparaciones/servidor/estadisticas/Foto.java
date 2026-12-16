package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.util.Periodos;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Todo lo calculado para las estadísticas en un momento (spec §6.1): los eventos ya con reparación, puntos y hora
 * extra, por día. Lo que no depende del periodo (ritmo del día, calibración, controles, objetivos) se guarda en
 * {@code memo} la primera vez que se pide.
 */
public record Foto(LocalDateTime calculadoA, Valores valores, Map<Integer, TecnicoEst> tecnicos, Map<LocalDate, String> festivos,
                   Jornadas.Horarios horarios, Calendario calendario, NavigableMap<LocalDate, List<Evento>> porDia,
                   Tareas.Resultado limpieza, List<FilaTrabajo> deNoCuenta, Map<String, Object> memo) {

    public static Foto construir(LocalDateTime ahora, List<FilaTrabajo> filas, List<TecnicoEst> tecnicos,
                                 Map<LocalDate, String> festivos, Map<Integer, Periodos> periodos, Valores v) {
        Map<Integer, TecnicoEst> tec = new LinkedHashMap<>();
        for (TecnicoEst t : tecnicos) tec.put(t.idTec(), t);
        List<FilaTrabajo> validas = new ArrayList<>(), noCuenta = new ArrayList<>();
        for (FilaTrabajo f : filas) {
            TecnicoEst t = tec.get(f.idTec());
            if (t == null || t.papel() == Papel.NO_CUENTA) noCuenta.add(f);
            else validas.add(f);
        }
        Tareas.Resultado r = Tareas.eventos(validas);
        Jornadas.Horarios h = Jornadas.desde(periodos);
        List<Evento> ev = Jornadas.marcar(Puntos.calcular(Reparaciones.asignar(r.eventos(), v.unionDias()), v), h, festivos.keySet());
        TreeMap<LocalDate, List<Evento>> porDia = new TreeMap<>();
        for (Evento e : ev) porDia.computeIfAbsent(e.dia(), k -> new ArrayList<>()).add(e);
        porDia.replaceAll((k, l) -> List.copyOf(l));
        Calendario cal = new Calendario(ahora.toLocalDate(), porDia.keySet());
        return new Foto(ahora, v, Collections.unmodifiableMap(tec), Map.copyOf(festivos), h, cal,
                Collections.unmodifiableNavigableMap(porDia), r, List.copyOf(noCuenta), new ConcurrentHashMap<>());
    }

    public LocalDate hoy() { return calculadoA.toLocalDate(); }

    public Papel papel(int idTec) {
        TecnicoEst t = tecnicos.get(idTec);
        return t == null ? Papel.NO_CUENTA : t.papel();
    }

    public String nombre(int idTec) {
        TecnicoEst t = tecnicos.get(idTec);
        return t == null ? "técnico " + idTec : t.nombre();
    }

    /** Festivos de lunes a viernes entre dos fechas. */
    public List<LocalDate> festivosLaborables(LocalDate desde, LocalDate hasta) {
        return festivos.keySet().stream().filter(d -> !d.isBefore(desde) && !d.isAfter(hasta)
                && d.getDayOfWeek().getValue() <= 5).sorted().toList();
    }

    /** Días de lunes a viernes que no son festivo. */
    public int laborables(LocalDate desde, LocalDate hasta) {
        int n = 0;
        for (LocalDate d = desde; !d.isAfter(hasta); d = d.plusDays(1))
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY && !festivos.containsKey(d)) n++;
        return n;
    }

    /**
     * Devuelve el valor guardado para {@code clave} o lo calcula con {@code calculo}. El cálculo no puede llamar a
     * {@code memo} (ni a nada que lo llame): {@code ConcurrentHashMap.computeIfAbsent} prohíbe las actualizaciones
     * recursivas y mantiene el bloqueo del bin mientras calcula.
     */
    @SuppressWarnings("unchecked")
    public <T> T memo(String clave, Supplier<T> calculo) {
        return (T) memo.computeIfAbsent(clave, k -> calculo.get());
    }
}
