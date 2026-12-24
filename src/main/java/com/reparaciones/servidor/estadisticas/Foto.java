package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.util.Periodos;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Todo lo calculado para las estadísticas en un momento (spec §6.1): los eventos ya con reparación, puntos y hora
 * extra, por día y, para no recorrer todo el taller por cada persona, por técnico y día. Lo que no depende del periodo (ritmo del día, calibración, controles) se guarda en
 * {@code memo} la primera vez que se pide. Los objetivos del mes vienen ya hechos en el componente {@code objetivos} (leídos de Objetivo_mes). {@code retirada}: ya hay otra (o la invalidaron); lo que se esté adelantando
 * para esta en otros hilos se salta.
 */
public record Foto(LocalDateTime calculadoA, Valores valores, Map<Integer, TecnicoEst> tecnicos, Map<LocalDate, String> festivos,
                   Jornadas.Horarios horarios, Calendario calendario, NavigableMap<LocalDate, List<Evento>> porDia,
                   Map<Integer, NavigableMap<LocalDate, List<Evento>>> porTecnico,
                   Tareas.Resultado limpieza, Map<String, Object> memo,
                   AtomicBoolean retirada, Map<Integer, Referencias.Objetivo> objetivos) {

    private static final NavigableMap<LocalDate, List<Evento>> SIN_EVENTOS = Collections.emptyNavigableMap();
    /** Lo que cada hilo está calculando en {@link #memo} (para no esperarse a sí mismo). */
    private static final ThreadLocal<Set<CompletableFuture<Object>>> CALCULANDO = ThreadLocal.withInitial(HashSet::new);

    public static Foto construir(LocalDateTime ahora, List<FilaTrabajo> filas, List<TecnicoEst> tecnicos,
                                 Map<LocalDate, String> festivos, Map<Integer, Periodos> periodos, Valores v) {
        return construir(ahora, filas, tecnicos, festivos, periodos, v, Map.of());
    }

    public static Foto construir(LocalDateTime ahora, List<FilaTrabajo> filas, List<TecnicoEst> tecnicos,
                                 Map<LocalDate, String> festivos, Map<Integer, Periodos> periodos, Valores v,
                                 Map<Integer, Referencias.Objetivo> objetivos) {
        Map<Integer, TecnicoEst> tec = new LinkedHashMap<>();
        for (TecnicoEst t : tecnicos) tec.put(t.idTec(), t);
        List<FilaTrabajo> validas = new ArrayList<>(filas.size());
        for (FilaTrabajo f : filas) {
            if (!tec.containsKey(f.idTec())) continue;      // un técnico que no está en Tecnico (hoy no puede pasar)
            validas.add(f);
        }
        Tareas.Resultado r = Tareas.eventos(validas);
        Jornadas.Horarios h = Jornadas.desde(periodos);
        List<Evento> ev = Jornadas.marcar(Puntos.calcular(Reparaciones.asignar(r.eventos(), v.unionDias()), v), h, festivos.keySet());
        TreeMap<LocalDate, List<Evento>> porDia = new TreeMap<>();
        // Los mismos eventos por técnico y día, en el mismo orden que en porDia (para los indicadores de una persona).
        Map<Integer, TreeMap<LocalDate, List<Evento>>> porTec = new HashMap<>();
        for (Evento e : ev) {
            porDia.computeIfAbsent(e.dia(), k -> new ArrayList<>()).add(e);
            porTec.computeIfAbsent(e.idTec(), k -> new TreeMap<>()).computeIfAbsent(e.dia(), k -> new ArrayList<>()).add(e);
        }
        porDia.replaceAll((k, l) -> List.copyOf(l));
        Map<Integer, NavigableMap<LocalDate, List<Evento>>> porTecnico = new HashMap<>();
        porTec.forEach((id, m) -> {
            m.replaceAll((k, l) -> List.copyOf(l));
            porTecnico.put(id, Collections.unmodifiableNavigableMap(m));
        });
        Calendario cal = new Calendario(ahora.toLocalDate(), porDia.keySet());
        return new Foto(ahora, v, Collections.unmodifiableMap(tec), Map.copyOf(festivos), h, cal,
                Collections.unmodifiableNavigableMap(porDia), Collections.unmodifiableMap(porTecnico), r,
                new ConcurrentHashMap<>(), new AtomicBoolean(), Map.copyOf(objetivos));
    }

    /** Una copia con otros objetivos guardados y una memoria vacía (la de esta foto no se comparte). */
    public Foto conObjetivos(Map<Integer, Referencias.Objetivo> otros) {
        return new Foto(calculadoA, valores, tecnicos, festivos, horarios, calendario, porDia, porTecnico, limpieza,
                new ConcurrentHashMap<>(), new AtomicBoolean(), Map.copyOf(otros));
    }

    /** Ya no es la foto que se sirve. Solo sirve para que no se adelante trabajo para ella; lo que se pida se calcula igual. */
    public void retirar() { retirada.set(true); }

    public boolean vigente() { return !retirada.get(); }

    /** Los eventos de un técnico por día (vacío si no tiene). */
    public NavigableMap<LocalDate, List<Evento>> deTecnico(int idTec) {
        return porTecnico.getOrDefault(idTec, SIN_EVENTOS);
    }

    public LocalDate hoy() { return calculadoA.toLocalDate(); }

    /** Su grupo; Apoyo si no lo conoce (nunca cuenta en el equipo). */
    public Papel papel(int idTec) {
        TecnicoEst t = tecnicos.get(idTec);
        return t == null ? Papel.APOYO : t.papel();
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
     * Devuelve el valor guardado para {@code clave} o lo calcula con {@code calculo}. Se calcula fuera del bloqueo del
     * mapa: dos hilos que piden la misma clave la calculan una vez (el segundo espera) y los que piden claves distintas
     * no se esperan. Si falla, no se guarda y el error llega a quien espera. El cálculo no puede pedir su propia clave
     * (ni directamente ni a través de otro cálculo en el mismo hilo): en vez de esperarse a sí mismo para siempre, lanza
     * {@link IllegalStateException}.
     */
    @SuppressWarnings("unchecked")
    public <T> T memo(String clave, Supplier<T> calculo) {
        CompletableFuture<Object> nuevo = new CompletableFuture<>();
        Object hecho = memo.putIfAbsent(clave, nuevo);
        Set<CompletableFuture<Object>> mios = CALCULANDO.get();
        if (hecho != null) {
            if (mios.contains(hecho))
                throw new IllegalStateException("El cálculo de «" + clave + "» pide su propia clave en la memoria de la foto: "
                        + "se quedaría esperándose a sí mismo");
            return (T) esperar((CompletableFuture<Object>) hecho);
        }
        mios.add(nuevo);
        try {
            T valor = calculo.get();
            nuevo.complete(valor);
            return valor;
        } catch (RuntimeException | Error e) {
            memo.remove(clave, nuevo);
            nuevo.completeExceptionally(e);
            throw e;
        } finally {
            mios.remove(nuevo);
        }
    }

    /** El resultado de un cálculo de otro hilo, con su error tal cual si falló. */
    private static <T> T esperar(CompletableFuture<T> c) {
        try {
            return c.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException r) throw r;
            if (e.getCause() instanceof Error r) throw r;
            throw e;
        }
    }
}
