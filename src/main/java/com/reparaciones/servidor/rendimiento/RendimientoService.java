package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.estadisticas.*;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.service.CargaTecnicos;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Jornada;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;
import java.util.stream.Collectors;

/**
 * Carga por puntos, nivel y objetivo de cada técnico (spec 2026-12-17-carga-por-puntos §4-§8, §10, §11.3). Une el motor v7
 * (paquete estadisticas) con la base. El nivel y el objetivo se guardan por mes (Objetivo_mes); lo demás se calcula al pedirlo.
 */
@Service
public class RendimientoService {

    private static final Logger log = LoggerFactory.getLogger(RendimientoService.class);

    /** Quién firma en el Log lo que hace el ERP solo. */
    public static final String ACTOR = "ERP";
    /** Días de filas que lee la carga de hoy (para lo hecho en asignaciones abiertas de días anteriores). */
    public static final int DIAS_CARGA = 14;
    public static final int MIN_CASOS_ESTIMACION = 30;
    static final double HORAS_JORNADA = 8.0;

    private final RendimientoDAO dao;
    private final DificultadPuntosDAO puntosDao;
    private final HorarioDAO horarioDao;
    private final CalendarioLaboral calendario;
    private final TecnicoDAO tecnicoDao;
    private final LogDAO logDao;
    private final AusenciaDAO ausenciaDao;
    /** La foto de las estadísticas de la 1.15.0 lee la misma tabla de puntos: cada cambio de la tabla desde aquí la avisa. */
    private final EstadisticasService estadisticas;
    private final Clock clock;

    private record Cache(LocalDate dia, long gen, VistaTecnicos vista) {}

    private volatile Cache cache;
    private final AtomicLong gen = new AtomicLong();
    /** Un rehacerMes falló o se dejó para luego: la tarea de cada hora rehace el mes (spec §4 y §7). */
    private final AtomicBoolean rehacerPendiente = new AtomicBoolean();
    /** Último día en que se anotó en el Log que la calibración falló (una anotación al día, aunque se reintente cada hora). */
    private volatile LocalDate falloCalibracionAnotado;
    /** Un solo rehacerMes a la vez (una sola JVM): si se solapan, el que calculó con datos más viejos podría escribir el último y
     *  dejar Objetivo_mes desfasado. Este servicio no es {@code @Transactional}: la transacción de {@code guardarNiveles} se
     *  confirma dentro de {@code rehacerMes}, así que el cerrojo la envuelve entera. Reentrante (la tarea de cada hora lo llama). */
    final ReentrantLock rehacerLock = new ReentrantLock();
    /** Lo más que una petición espera al cerrojo de rehacerMes ({@link #rehacerMesDesdePeticion}): si otro rehacer (la tarea
     *  de cada hora, otra petición) sigue dentro, el mes queda para la tarea de cada hora (spec 2026-12-23-objetivo-por-racha
     *  §5: el límite de 15 s por petición no se sube). Los tests lo bajan. */
    long esperaPeticionMs = 3000;

    @Autowired
    public RendimientoService(RendimientoDAO dao, DificultadPuntosDAO puntosDao, HorarioDAO horarioDao,
                              CalendarioLaboral calendario, TecnicoDAO tecnicoDao, LogDAO logDao, AusenciaDAO ausenciaDao,
                              EstadisticasService estadisticas) {
        this(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, ausenciaDao, estadisticas, Clock.system(Jornada.MADRID));
    }

    RendimientoService(RendimientoDAO dao, DificultadPuntosDAO puntosDao, HorarioDAO horarioDao, CalendarioLaboral calendario,
                       TecnicoDAO tecnicoDao, LogDAO logDao, AusenciaDAO ausenciaDao, EstadisticasService estadisticas,
                       Clock clock) {
        this.dao = dao;
        this.puntosDao = puntosDao;
        this.horarioDao = horarioDao;
        this.calendario = calendario;
        this.tecnicoDao = tecnicoDao;
        this.logDao = logDao;
        this.ausenciaDao = ausenciaDao;
        this.estadisticas = estadisticas;
        this.clock = clock;
    }

    public LocalDate hoy() {
        return LocalDate.now(clock.withZone(Jornada.MADRID));
    }

    public Valores valores() {
        return new Valores(puntosDao.getValores());
    }

    Jornadas.Horarios horarios() {
        return Jornadas.desde(horarioDao.todos());
    }

    public record Datos(List<Evento> eventos, Set<String> imeisConCliente) {}

    /** Eventos con reparación, puntos y hora extra de los cierres entre dos días (incluidos). */
    public Datos datos(LocalDate desde, LocalDate hasta, Valores v, Jornadas.Horarios h, Set<LocalDate> festivos) {
        List<RendimientoDAO.Fila> filas = dao.filas(desde, hasta);
        Set<String> conCliente = new HashSet<>();
        List<FilaTrabajo> ft = new ArrayList<>(filas.size());
        for (RendimientoDAO.Fila f : filas) {
            ft.add(f.fila());
            if (f.conCliente() && f.fila().imei() != null) conCliente.add(f.fila().imei().strip());
        }
        List<Evento> ev = Tareas.eventos(ft).eventos();
        ev = Reparaciones.asignar(ev, v.unionDias());
        ev = Puntos.calcular(ev, v);
        ev = Jornadas.marcar(ev, h, festivos);
        return new Datos(ev, conCliente);
    }

    /** Días que no viene cada técnico entre dos días (incluidos), spec §17. */
    DiasAusente ausencias(LocalDate desde, LocalDate hasta) {
        return DiasAusente.de(ausenciaDao.entre(desde, hasta));
    }

    /** El grupo (Taller o Apoyo) de cada técnico activo con el rol Técnico (en el orden de TecnicoDAO). */
    Map<Integer, Papel> papeles() {
        Map<Integer, String> guardados = dao.papeles();
        Map<Integer, Papel> out = new LinkedHashMap<>();
        for (Tecnico t : tecnicoDao.getAllActivos())
            out.put(t.getIdTec(), Papel.de(guardados.get(t.getIdTec())));
        return out;
    }

    /** Lo medido en el año de un mes: ritmo de cada técnico (nivel) y sus días con jornada (racha y semana). */
    record Medidas(Map<Integer, Niveles.Ritmo> ritmos, Map<Integer, List<Rachas.Dia>> dias) {}

    /** La serie de días del último rehacer, para la vista previa (spec 2026-12-23-objetivo-por-racha §5); se pierde al
     *  reiniciar y la vista previa la rehace leyendo el año. Un par inmutable (mes, serie) que se cambia entero. */
    private final AtomicReference<Map.Entry<YearMonth, Map<Integer, List<Rachas.Dia>>>> serie = new AtomicReference<>();

    /** Ritmo y días con jornada de cada técnico en el año del mes ({@link Niveles#desde}, con suelo), con la tabla vigente y
     *  sin los días que no viene. */
    Medidas medidas(YearMonth mes) {
        LocalDate desde = Niveles.desde(mes), hasta = Niveles.hasta(mes);
        if (hasta.isBefore(desde)) return new Medidas(Map.of(), Map.of());
        Valores v = valores();
        Jornadas.Horarios h = horarios();
        Set<LocalDate> fest = calendario.festivos();
        List<Evento> ev = datos(desde.minusDays(v.unionDias()), hasta, v, h, fest).eventos();
        DiasAusente aus = ausencias(desde, hasta);
        return new Medidas(Niveles.ritmo(ev, h, fest, desde, hasta, aus), inmutable(Rachas.dias(ev, h, desde, hasta, aus)));
    }

    private static Map<Integer, List<Rachas.Dia>> inmutable(Map<Integer, List<Rachas.Dia>> m) {
        Map<Integer, List<Rachas.Dia>> out = new HashMap<>();
        m.forEach((id, l) -> out.put(id, List.copyOf(l)));
        return Map.copyOf(out);
    }

    /** Nivel, racha, mejor semana y objetivo de un mes (spec 2026-12-23-objetivo-por-racha §2-§5) con lo que hay hoy en la
     *  base (tabla de puntos y papeles), leyendo el último año. Los parámetros (pesos, jornadas de la racha y del equipo) son
     *  los del mes si ya se calculó con la regla por racha, y si no los vigentes: un cambio en Objetivos entra el día 1
     *  siguiente, no en el siguiente rehacer (§6). Guarda la serie de días en memoria para
     *  la vista previa de Objetivos y avisa a las estadísticas, que leen el objetivo guardado. Si falla, el mes queda por
     *  rehacer ({@link #apuntarRehacer()}) y la excepción sigue hacia quien llamó. */
    public List<Niveles.Nivel> rehacerMes(YearMonth mes) {
        rehacerLock.lock();
        try {
            long t0 = System.nanoTime();
            Medidas m = medidas(mes);
            Optional<Niveles.Parametros> delMes = dao.parametrosDelMes(mes);
            Niveles.Parametros p = delMes.orElseGet(dao::parametros);
            List<Niveles.Nivel> niveles = Niveles.calcular(m.ritmos(), m.dias(), papeles(), p);
            dao.guardarNiveles(mes, niveles, m.ritmos(), p);
            serie.set(Map.entry(mes, m.dias()));   // después de guardar: la vista previa no mezcla una serie nueva con filas viejas
            invalidar();
            estadisticas.invalidar();
            log.info("Rendimiento: mes {} rehecho en {} ms ({} técnicos, {} días leídos; parámetros {} {})", mes,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0), niveles.size(), diasLeidos(m.dias()),
                    delMes.isPresent() ? "del mes" : "vigentes", p);
            return niveles;
        } catch (RuntimeException e) {
            apuntarRehacer();
            throw e;
        } finally {
            rehacerLock.unlock();
        }
    }

    /** {@link #rehacerMes} para las peticiones (puntos, días que no viene, grupo): espera el cerrojo como mucho
     *  {@link #esperaPeticionMs}. Si otro rehacer sigue dentro, no espera más: el mes queda por rehacer
     *  ({@link #apuntarRehacer()}), lo rehace la siguiente tarea de cada hora, y devuelve false. Si el rehacer falla, como
     *  rehacerMes: el mes queda por rehacer y la excepción sigue hacia quien llamó. La tarea de cada hora sí espera. */
    public boolean rehacerMesDesdePeticion(YearMonth mes) {
        boolean dentro;
        try {
            dentro = rehacerLock.tryLock(esperaPeticionMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            dentro = false;
        }
        if (!dentro) {
            log.info("Rendimiento: otro rehacer del mes {} sigue en marcha; lo rehace la tarea de cada hora", mes);
            apuntarRehacer();
            return false;
        }
        try {
            rehacerMes(mes);   // reentrante: ya tiene el cerrojo
            return true;
        } finally {
            rehacerLock.unlock();
        }
    }

    private static int diasLeidos(Map<Integer, List<Rachas.Dia>> dias) {
        int n = 0;
        for (List<Rachas.Dia> l : dias.values()) n += l.size();
        return n;
    }

    /** El mes en curso queda por rehacer: lo rehace la siguiente tarea de cada hora. Vale para un rehacerMes que falla o que
     *  no se hace en el momento. También invalida la vista, que ya no cuadra con lo guardado (días que no viene, grupo o
     *  tabla). Vive en memoria: si el servidor se reinicia se pierde, y el día 1 se rehace todo igual. */
    public void apuntarRehacer() {
        rehacerPendiente.set(true);
        invalidar();
    }

    /** Calibración del mes por días mezclados (spec 2026-12-22-calibracion-dias-mezclados §3-§4): días de los técnicos del
     *  grupo Taller, activos o no, en la ventana de la tabla (6 meses, desde el suelo; el nivel lee un año). Guarda la
     *  medida de la batería (sin cambiar su valor) y de cada fila calibrable, y el valor del ERP de las que se aplican o están
     *  a mano (§4). Con pocos días o pocas baterías no escribe nada. Va siempre al Log. No toca el cerrojo de rehacerMes: el rehacer va después. */
    public CalibracionDias.Resultado calibrar(YearMonth mes) {
        LocalDate desde = Niveles.desdeTabla(mes), hasta = Niveles.hasta(mes);
        Valores v = valores();
        Jornadas.Horarios h = horarios();
        Set<LocalDate> fest = calendario.festivos();
        List<Evento> ev = hasta.isBefore(desde) ? List.of() : datos(desde.minusDays(v.unionDias()), hasta, v, h, fest).eventos();
        List<DificultadPuntosDAO.FilaPuntos> antes = puntosDao.getFilas();
        Map<String, DificultadPuntosDAO.FilaPuntos> filas = new HashMap<>();
        for (DificultadPuntosDAO.FilaPuntos f : antes) filas.put(f.clave(), f);
        DificultadPuntosDAO.FilaPuntos bat = filas.get("bateria");
        CalibracionDias.Resultado r = CalibracionDias.medir(ev, h, fest, tallerConInactivos(), ausencias(desde, hasta), desde,
                hasta, mes, bat == null ? 1.0 : bat.puntos());
        Map<String, CalibracionDias.Accion> acciones = new LinkedHashMap<>();
        if (r.calibra()) {
            CalibracionDias.Medida mb = r.medidas().get("bateria");
            if (bat != null) puntosDao.guardarMedida("bateria", null, null, mb.minutos(), mb.casos());
            for (String clave : CalibracionDias.CALIBRABLES) {
                DificultadPuntosDAO.FilaPuntos f = filas.get(clave);
                CalibracionDias.Medida m = r.medidas().get(clave);
                if (f == null || m == null) continue;
                puntosDao.guardarMedida(clave, m.medido(), m.margen(), m.minutos(), m.casos());
                CalibracionDias.Accion a = CalibracionDias.decidir(m, f.aMano(), f.puntosErp() == null ? f.puntos() : f.puntosErp());
                acciones.put(clave, a);
                if (a == CalibracionDias.Accion.APLICAR || a == CalibracionDias.Accion.A_MANO) puntosDao.guardarErp(clave, m.medido());
            }
        }
        logDao.insertarIntento(ACTOR, "CALIBRACION_PUNTOS", detalleCalibracion(r, acciones, antes));
        return r;
    }

    /** Qué hizo la calibración (§4): días usados, minutos de una batería y, de cada fila, el antes y el después si cambia o
     *  por qué no (pocas, margen, a mano, igual). Sin calibrar, el motivo. */
    static String detalleCalibracion(CalibracionDias.Resultado r, Map<String, CalibracionDias.Accion> acciones,
                                     List<DificultadPuntosDAO.FilaPuntos> antes) {
        if (!r.calibra()) return "Calibración por días mezclados: " + r.motivo() + ". Se quedan los valores de antes";
        Map<String, DificultadPuntosDAO.FilaPuntos> previas = new HashMap<>();
        for (DificultadPuntosDAO.FilaPuntos f : antes) previas.put(f.clave(), f);
        List<String> partes = new ArrayList<>();
        acciones.forEach((clave, a) -> partes.add(switch (a) {
            case APLICAR -> clave + " " + Formato.num(previas.get(clave).puntos()) + " → " + Formato.num(r.medidas().get(clave).medido());
            case POCAS -> clave + ": pocas";
            case MARGEN -> clave + ": margen";
            case A_MANO -> clave + ": a mano";
            case IGUAL -> clave + ": igual";
        }));
        return String.format(new Locale("es"), "Calibración por días mezclados: %d días de %d técnicos, batería %.1f min. ", r.dias(),
                r.tecnicos(), r.minutosBateria()) + (partes.isEmpty() ? "Sin filas que calibrar" : String.join("; ", partes));
    }

    /** Técnicos del grupo Taller, activos o no (§3.1): uno que se fue sigue aportando sus días a la calibración. */
    Set<Integer> tallerConInactivos() {
        return dao.papeles().entrySet().stream().filter(e -> Papel.de(e.getValue()).cuentaEnEquipo()).map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    /** Técnicos activos del grupo Taller (el apoyo no entra en la calibración ni en la igualación). */
    Set<Integer> equipo() {
        return papeles().entrySet().stream().filter(e -> e.getValue().cuentaEnEquipo()).map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    /** Igualación del día 1 (spec §10.3). Ventana: la de la tabla (6 meses, desde el suelo; el nivel lee un año). Equipo:
     *  los técnicos activos del grupo Taller. Tabla: la vigente, con glass, marco y láser en su v7 (G se mide en v7; en los
     *  días de reparación casi no pesan). Con factor, guarda el valor del ERP de las tres (sin tocar las puestas a mano). La
     *  medida se guarda siempre y va al Log con antes y después. */
    public IgualacionGlass.Medida igualarGlass(YearMonth mes) {
        LocalDate desde = Niveles.desdeTabla(mes), hasta = Niveles.hasta(mes);
        Map<String, Double> m = new HashMap<>(puntosDao.getValores());
        Map<String, Double> v7 = Valores.v7().mapa();
        for (String c : IgualacionGlass.CLAVES) m.put(c, v7.get(c));
        Valores v = new Valores(m);
        Jornadas.Horarios h = horarios();
        Set<LocalDate> fest = calendario.festivos();
        List<Evento> ev = hasta.isBefore(desde) ? List.of() : datos(desde.minusDays(v.unionDias()), hasta, v, h, fest).eventos();
        IgualacionGlass.Medida med = IgualacionGlass.medir(ev, h, equipo(), ausencias(desde, hasta), desde, hasta);
        List<DificultadPuntosDAO.FilaPuntos> antes = puntosDao.getFilas();
        if (med.factor() != null) IgualacionGlass.valores(med.factor()).forEach(puntosDao::guardarIgualado);
        dao.guardarIgualacion(mes, med);
        logDao.insertarIntento(ACTOR, "IGUALACION_GLASS", detalleIgualacion(med, antes, puntosDao.getFilas()));
        return med;
    }

    /** Qué hizo la igualación (spec §10.3): R, G y el factor, y las claves cuyo valor vigente cambia con el antes y el después.
     *  Las puestas a mano no cambian: salen con lo que calcula el ERP. Sin factor (pocos días), lo dice y no toca nada. */
    static String detalleIgualacion(IgualacionGlass.Medida med, List<DificultadPuntosDAO.FilaPuntos> antes,
                                    List<DificultadPuntosDAO.FilaPuntos> despues) {
        if (med.factor() == null)
            return "Igualación de glass: pocos días para igualar (" + med.diasG() + " de glass y " + med.diasR()
                    + " de reparación; hacen falta " + IgualacionGlass.MIN_DIAS + " de cada). Se quedan los valores de antes";
        Map<String, DificultadPuntosDAO.FilaPuntos> previas = new HashMap<>(), nuevas = new HashMap<>();
        for (DificultadPuntosDAO.FilaPuntos f : antes) previas.put(f.clave(), f);
        for (DificultadPuntosDAO.FilaPuntos f : despues) nuevas.put(f.clave(), f);
        List<String> cambios = new ArrayList<>();
        for (String c : IgualacionGlass.CLAVES) {
            DificultadPuntosDAO.FilaPuntos a = previas.get(c), d = nuevas.get(c);
            if (a == null || d == null) continue;
            if (d.aMano())
                cambios.add(c + " " + Formato.num(d.puntos()) + " (a mano; el ERP calcula "
                        + Formato.num(d.puntosErp() == null ? d.puntos() : d.puntosErp()) + ")");
            else if (Math.abs(a.puntos() - d.puntos()) >= 0.0005)
                cambios.add(c + " " + Formato.num(a.puntos()) + " → " + Formato.num(d.puntos()));
        }
        return String.format(new Locale("es"),
                "Igualación de glass: día de glass %.1f → día de reparación %.1f (factor %.2f; %d y %d días). ",
                med.g(), med.r(), med.factor(), med.diasG(), med.diasR())
                + (cambios.isEmpty() ? "Sin cambios en los valores" : String.join("; ", cambios));
    }

    /** R y G de un rango para el script de comparación (spec §14.3): con v7, todo en v7; sin ella, con la tabla vigente
     *  (ya igualada), para ver si la igualación junta las dos escalas. Mismo cálculo que la igualación del día 1. */
    public VistasRendimiento.EscalaGlass escalaGlass(LocalDate desde, LocalDate hasta, boolean v7) {
        if (hasta.isBefore(desde) || desde.plusDays(399).isBefore(hasta)) throw regla("Rango de 1 a 400 días.");
        Valores v = v7 ? Valores.v7() : valores();
        Jornadas.Horarios h = horarios();
        List<Evento> ev = datos(desde.minusDays(v.unionDias()), hasta, v, h, calendario.festivos()).eventos();
        IgualacionGlass.Medida m = IgualacionGlass.medir(ev, h, equipo(), ausencias(desde, hasta), desde, hasta);
        return new VistasRendimiento.EscalaGlass(m.r(), m.g(), m.diasR(), m.diasG(), m.factor());
    }

    /** Estimación de la noche (spec §10.2): media real de los últimos 6 meses (nunca antes del suelo), hasta ayer. */
    public void recalcularEstimacion() {
        LocalDate hoy = hoy(), hasta = hoy.minusDays(1);
        LocalDate desde = hoy.minusMonths(Niveles.MESES_TABLA);
        if (desde.isBefore(Niveles.SUELO)) desde = Niveles.SUELO;
        Valores v = valores();
        List<Evento> ev = datos(desde.minusDays(v.unionDias()), hasta, v, horarios(), calendario.festivos()).eventos();
        Map<TipoAsignacion, Estimaciones.Media> medias = Estimaciones.medias(dao.asignacionesCerradas(desde, hasta), ev);
        for (TipoAsignacion t : TipoAsignacion.values()) {
            Estimaciones.Media m = medias.get(t);
            if (m != null && m.casos() >= MIN_CASOS_ESTIMACION)
                dao.guardarEstimacionErp(t, Math.round(m.media() * 100) / 100.0, m.casos());
            else dao.guardarEstimacionErp(t, null, m == null ? 0 : m.casos());
        }
        invalidar();
    }

    /** Cada hora (TareaRendimiento), en este orden (spec 2026-12-22-calibracion-dias-mezclados §7): calibración (una vez al
     *  mes: Parametro CALIBRACION_MES, que se apunta al terminar), igualación de glass (una vez al mes y solo con el mes ya
     *  calibrado, para medir con la tabla nueva), aviso a la foto de las estadísticas y rehacer el mes si la tabla pudo cambiar,
     *  y estimación del día si falta. También rehace el mes si no hay niveles, quedó por rehacer ({@link #apuntarRehacer()}) o
     *  sus niveles son de la regla de antes de la racha (sin REGLA = 'RACHA') o no tienen sus parámetros guardados (§6).
     *  Si la calibración falla, ni se apunta ni se iguala: las dos se reintentan en una hora. Nunca lanza. */
    public void tareaHoraria() {
        YearMonth mes = YearMonth.from(hoy());
        boolean hayNiveles;
        try {
            hayNiveles = dao.hayNiveles(mes);
        } catch (RuntimeException e) {
            log.warn("Rendimiento: no se pudo leer si hay niveles del mes; se reintenta en una hora", e);
            return;
        }
        boolean cambioTabla = false, calibrado = false;
        try {
            calibrado = dao.calibracionIntentada(mes);
            if (!calibrado) {
                cambioTabla = true;                 // pase lo que pase, puede haber escrito algo (autocommit)
                calibrar(mes);
                dao.apuntarCalibracion(mes);
                calibrado = true;
            }
        } catch (RuntimeException e) {
            log.warn("Rendimiento: la calibración falló; se reintenta en una hora", e);
            anotarFalloCalibracion(e);
        }
        if (calibrado) {
            try {
                if (!dao.hayIgualacion(mes)) {
                    cambioTabla = true;
                    igualarGlass(mes);
                }
            } catch (RuntimeException e) {
                log.warn("Rendimiento: la igualación de glass falló; se reintenta en una hora", e);
            }
        }
        if (cambioTabla) estadisticas.invalidar();   // ya escrito (o a medias): la foto nueva verá lo que haya
        boolean pendiente = rehacerPendiente.getAndSet(false);
        if (!hayNiveles || cambioTabla || pendiente || !conRacha(mes)) {
            try {
                rehacerMes(mes);   // si falla, vuelve a quedar por rehacer
            } catch (RuntimeException e) {
                log.warn("Rendimiento: el nivel del mes falló; se reintenta en una hora", e);
            }
        }
        try {
            LocalDate ultima = dao.estimacionCalculadaEl();
            if (ultima == null || ultima.isBefore(hoy())) recalcularEstimacion();
        } catch (RuntimeException e) {
            log.warn("Rendimiento: la estimación falló; se reintenta en una hora", e);
        }
    }

    /** Los niveles del mes ya son de la regla por racha y tienen sus parámetros fijados (spec 2026-12-23-objetivo-por-racha
     *  §5 y §6: al desplegar se rehace el mes en curso). Si no se puede leer, se rehace: mejor rehacer de más que dejar el mes
     *  con la regla vieja. */
    private boolean conRacha(YearMonth mes) {
        try {
            return dao.hayNivelesConRacha(mes);
        } catch (RuntimeException e) {
            log.warn("Rendimiento: no se pudo leer si los niveles del mes son de la regla por racha; se rehace el mes", e);
            return false;
        }
    }

    /** Una fila en el Log por día cuando la calibración falla (la igualación de glass espera). Nunca lanza. */
    private void anotarFalloCalibracion(RuntimeException e) {
        LocalDate hoy = hoy();
        if (hoy.equals(falloCalibracionAnotado)) return;
        try {
            String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            if (m.length() > 150) m = m.substring(0, 150);
            logDao.insertarIntento(ACTOR, "CALIBRACION_PUNTOS", "Calibración por días mezclados: falló: " + m
                    + "; se reintenta cada hora y la igualación de glass espera");
            falloCalibracionAnotado = hoy;
        } catch (RuntimeException ex) {
            log.warn("Rendimiento: no se pudo anotar en el Log el fallo de la calibración", ex);
        }
    }

    public record CargaHoy(Map<Integer, CargaPuntos.Fila> total, Map<Integer, CargaPuntos.Fila> pedidos,
                           Map<Integer, RendimientoDAO.NivelGuardado> niveles, Map<Integer, Double> objetivoDia) {}

    /** La carga de hoy en los dos alcances (spec §5.3, §6 y §7). El 100 % de cada uno es su objetivo del mes
     *  (a escala de sus horas de hoy); sin objetivo, su nivel, o la mediana del taller si no tiene fila. */
    public CargaHoy cargaDeHoy(List<Asignacion> abiertas, List<Tecnico> tecnicos, ToDoubleFunction<Integer> horasHoy) {
        return cargaDe(hoy(), abiertas, tecnicos, horasHoy);
    }

    /** La misma cuenta para un día cualquiera: los eventos hasta ese día y los niveles del mes de ese día. abiertas son las que
     *  seguían abiertas al acabarlo (spec 2026-12-29-progreso-tecnicos §3.1). */
    public CargaHoy cargaDe(LocalDate hoy, List<Asignacion> abiertas, List<Tecnico> tecnicos,
                            ToDoubleFunction<Integer> horasHoy) {
        Valores v = valores();
        Datos d = datos(hoy.minusDays(DIAS_CARGA), hoy, v, horarios(), calendario.festivos());
        Map<TipoAsignacion, Double> est = dao.estimacionVigente();
        Set<Integer> activos = tecnicos.stream().map(Tecnico::getIdTec).collect(Collectors.toSet());
        Map<Integer, RendimientoDAO.NivelGuardado> niv = new LinkedHashMap<>(dao.niveles(YearMonth.from(hoy)));
        niv.keySet().retainAll(activos);   // los inactivos salen de la mediana desde el siguiente cálculo (spec §7)
        double minEquipo = RendimientoDAO.parametrosDe(niv.values()).orElseGet(dao::parametros).minEquipo();   // el del mes
        Double med = Niveles.medianaTaller(niv.values().stream().filter(n -> !n.usaMediana())
                .map(n -> new Niveles.Propio(Papel.de(n.papel()), n.nivel(), n.jornadas())).toList(), minEquipo);
        double mediana = med == null ? 0 : med;
        Map<Integer, Double> cien = new LinkedHashMap<>();
        Map<Integer, Double> objDia = new HashMap<>();
        for (Tecnico t : tecnicos) {
            int id = t.getIdTec();
            double horas = horasHoy.applyAsDouble(id);
            RendimientoDAO.NivelGuardado n = niv.get(id);
            if (n == null && mediana <= 0)
                throw new IllegalStateException("Sin niveles del mes ni mediana: no se puede calcular la carga en puntos");
            boolean conObjetivo = n != null && n.objetivo() != null;
            // el 100 % es su objetivo del mes; sin objetivo (apoyo, pocas jornadas, mediana, sin fila) su nivel o la mediana
            double base = conObjetivo ? n.objetivo() : (n == null ? mediana : n.nivel());
            cien.put(id, base * horas / HORAS_JORNADA);
            if (conObjetivo) objDia.put(id, n.objetivo() * horas / HORAS_JORNADA);
        }
        Set<String> conCliente = new HashSet<>(d.imeisConCliente());
        for (Asignacion a : abiertas) if (a.conCliente()) conCliente.add(a.imei());
        return new CargaHoy(CargaPuntos.calcular(hoy, d.eventos(), abiertas, est, cien, null),
                CargaPuntos.calcular(hoy, d.eventos(), abiertas, est, cien, conCliente::contains), niv, objDia);
    }

    /** Una asignación abierta del listado de siempre, con su fecha en hora de Madrid. */
    public static Asignacion asignacion(ReparacionResumen r) {
        LocalDateTime asig = r.getFechaAsig() == null ? LocalDateTime.MIN
                : Jornada.aMadrid(Timestamp.valueOf(r.getFechaAsig())).toLocalDateTime();
        return new Asignacion(r.getIdRep(), r.getIdTec(), r.getImei() == null ? "" : r.getImei().strip(), asig, null,
                TipoAsignacion.de(r.getIdRep(), r.isEsChasis()), CargaTecnicos.enEsperaDePieza(r),
                r.getCliente() != null && !r.getCliente().isEmpty());
    }

    /** Pestaña «Técnicos» (spec §12.2): se guarda hasta medianoche o hasta {@link #invalidar()}. */
    public VistaTecnicos vistaTecnicos() {
        LocalDate hoy = hoy();
        Cache c = cache;
        if (c != null && hoy.equals(c.dia()) && c.gen() == gen.get()) return c.vista();
        long genInicial = gen.get();
        LocalDate ayer = hoy.minusDays(1);
        LocalDate iniMes = hoy.withDayOfMonth(1), iniMesAnt = iniMes.minusMonths(1);
        LocalDate iniSem = hoy.with(DayOfWeek.MONDAY), iniSemAnt = iniSem.minusWeeks(1);
        Valores v = valores();
        Jornadas.Horarios h = horarios();
        Set<LocalDate> fest = calendario.festivos();
        LocalDate desde = (iniMesAnt.isBefore(iniSemAnt) ? iniMesAnt : iniSemAnt).minusDays(v.unionDias());
        List<Evento> ev = datos(desde, ayer, v, h, fest).eventos();
        DiasAusente aus = ausencias(iniMesAnt.isBefore(iniSemAnt) ? iniMesAnt : iniSemAnt, ayer);
        Map<Integer, Niveles.Ritmo> mes = iniMes.isAfter(ayer) ? Map.of() : Niveles.ritmo(ev, h, fest, iniMes, ayer, aus);
        Map<Integer, Niveles.Ritmo> mesAnt = Niveles.ritmo(ev, h, fest, iniMesAnt, iniMes.minusDays(1), aus);
        Map<Integer, Niveles.Ritmo> sem = iniSem.isAfter(ayer) ? Map.of() : Niveles.ritmo(ev, h, fest, iniSem, ayer, aus);
        Map<Integer, Niveles.Ritmo> semAnt = Niveles.ritmo(ev, h, fest, iniSemAnt, iniSem.minusDays(1), aus);
        Map<Integer, RendimientoDAO.NivelGuardado> niv = dao.niveles(YearMonth.from(hoy));
        Map<Integer, Papel> pap = papeles();
        Map<Integer, Horario> vigentes = horarioDao.vigentes(hoy);
        // los parámetros con los que se calculó el mes (spec §6): explican el objetivo guardado; sin ellos, los vigentes
        Niveles.Parametros delMes = RendimientoDAO.parametrosDe(niv.values()).orElse(null);
        Niveles.Parametros p = delMes != null ? delMes : dao.parametros();
        List<Tecnico> tecnicos = tecnicoDao.getAllActivos();
        // apoyo: también los inactivos, porque su trabajo pasado sigue fuera de la línea «Taller»
        Set<Integer> apoyo = dao.papeles().entrySet().stream().filter(e -> Papel.de(e.getValue()) == Papel.APOYO)
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        Predicate<Evento> delEquipo = e -> !apoyo.contains(e.idTec());
        java.text.Collator orden = java.text.Collator.getInstance(new Locale("es"));
        List<VistaTecnicos.FilaTecnico> filas = new ArrayList<>();
        List<VistaTecnicos.FilaApoyo> filasApoyo = new ArrayList<>();
        for (Tecnico t : tecnicos) {
            int id = t.getIdTec();
            if (pap.get(id) == Papel.APOYO) {
                Predicate<Evento> suyo = e -> e.idTec() == id;
                filasApoyo.add(new VistaTecnicos.FilaApoyo(id, t.getNombre(),
                        puntos(ev, suyo, iniMes, ayer), telefonos(ev, suyo, iniMes, ayer).size(),
                        puntos(ev, suyo, iniMesAnt, iniMes.minusDays(1)), telefonos(ev, suyo, iniMesAnt, iniMes.minusDays(1)).size(),
                        puntos(ev, suyo, iniSem, ayer), telefonos(ev, suyo, iniSem, ayer).size(),
                        puntos(ev, suyo, iniSemAnt, iniSem.minusDays(1)), telefonos(ev, suyo, iniSemAnt, iniSem.minusDays(1)).size()));
                continue;
            }
            RendimientoDAO.NivelGuardado n = niv.get(id);
            filas.add(new VistaTecnicos.FilaTecnico(id, t.getNombre(), n == null ? 0 : n.nivel(),
                    n == null ? 0 : n.jornadas(), n == null || n.usaMediana(), n == null ? null : n.objetivo(),
                    porJornada(mes, id), porJornada(mesAnt, id), porJornada(sem, id), porJornada(semAnt, id),
                    mes.containsKey(id) ? mes.get(id).horasExtra() : 0,
                    vigentes.getOrDefault(id, Horario.TALLER).propio(),
                    n == null ? null : n.mediaGrupo(), n == null ? null : n.mejorGrupo(),
                    porCategoria(ev, id, iniMes, ayer, aus),
                    n == null ? null : n.racha(), n == null ? null : n.rachaDesde(), n == null ? null : n.rachaHasta(),
                    n == null ? null : n.rachaDias(), n == null ? null : n.semana(), n == null ? null : n.semanaDesde(),
                    n == null ? null : n.semanaDias()));
        }
        filas.sort(Comparator.comparing(VistaTecnicos.FilaTecnico::nombre, orden));
        filasApoyo.sort(Comparator.comparing(VistaTecnicos.FilaApoyo::nombre, orden));
        // la cabecera del equipo (spec 2026-12-23-objetivo-por-racha §8) es la del cálculo guardado: igual en todas sus filas
        Optional<RendimientoDAO.NivelGuardado> delEquipoGuardado = niv.values().stream()
                .filter(n -> n.mediaGrupo() != null).findFirst();
        Double media = delEquipoGuardado.map(RendimientoDAO.NivelGuardado::mediaGrupo).orElse(null);
        Double mejor = delEquipoGuardado.map(RendimientoDAO.NivelGuardado::mejorGrupo).orElse(null);
        Double referencia = delEquipoGuardado.map(RendimientoDAO.NivelGuardado::referencia).orElse(null);
        Integer idMejor = delEquipoGuardado.map(RendimientoDAO.NivelGuardado::idMejor).orElse(null);
        RendimientoDAO.NivelGuardado nMejor = idMejor == null ? null : niv.get(idMejor);
        Double semanaMejor = nMejor == null ? null : nMejor.semana();
        List<Evento> evEquipo = ev.stream().filter(delEquipo).toList();
        VistaTecnicos.Taller taller = new VistaTecnicos.Taller(
                porDiaLaborable(evEquipo, iniMes, ayer, fest), porDiaLaborable(evEquipo, iniMesAnt, iniMes.minusDays(1), fest),
                porDiaLaborable(evEquipo, iniSem, ayer, fest), porDiaLaborable(evEquipo, iniSemAnt, iniSem.minusDays(1), fest));
        Set<String> telHorario = telefonos(ev, delEquipo.and(e -> !e.extra()), iniMes, ayer);
        Set<String> telExtra = new HashSet<>(telefonos(ev, delEquipo.and(Evento::extra), iniMes, ayer));
        telExtra.removeAll(telHorario);
        Predicate<Evento> deApoyo = e -> apoyo.contains(e.idTec());
        VistaTecnicos.Produccion produccion = new VistaTecnicos.Produccion(
                puntos(ev, delEquipo.and(e -> !e.extra()), iniMes, ayer), telHorario.size(),
                puntos(ev, delEquipo.and(Evento::extra), iniMes, ayer), telExtra.size(),
                puntos(ev, deApoyo, iniMes, ayer), telefonos(ev, deApoyo, iniMes, ayer).size());
        VistaTecnicos out = new VistaTecnicos(ayer, taller, produccion, media, mejor, semanaMejor, referencia, idMejor,
                delMes == null ? null : objetivos(delMes), filas, equipo(filas, p.minEquipo()), filasApoyo);
        if (gen.get() == genInicial) cache = new Cache(hoy, genInicial, out);   // si se invalidó mientras se construía, no se guarda
        return out;
    }

    /** Quienes cuentan para el equipo (spec §8): nivel propio y minEquipo jornadas o más. */
    static List<VistaTecnicos.FilaTecnico> cuentanEnEquipo(List<VistaTecnicos.FilaTecnico> filas, double minEquipo) {
        return filas.stream().filter(f -> !f.usaMediana() && f.jornadas() >= minEquipo).toList();
    }

    /** La fila «Media del grupo»: la media de cada columna entre quienes cuentan para el equipo (null si nadie); la racha, la
     *  media de sus rachas (spec 2026-12-23-objetivo-por-racha §8). */
    static VistaTecnicos.Equipo equipo(List<VistaTecnicos.FilaTecnico> todas, double minEquipo) {
        List<VistaTecnicos.FilaTecnico> filas = cuentanEnEquipo(todas, minEquipo);
        return new VistaTecnicos.Equipo(
                media(filas.stream().map(f -> (Double) f.nivel()).toList()),
                media(filas.stream().map(VistaTecnicos.FilaTecnico::racha).toList()),
                media(filas.stream().map(VistaTecnicos.FilaTecnico::objetivo).toList()),
                media(filas.stream().map(VistaTecnicos.FilaTecnico::esteMes).toList()),
                media(filas.stream().map(VistaTecnicos.FilaTecnico::mesAnterior).toList()),
                media(filas.stream().map(VistaTecnicos.FilaTecnico::estaSemana).toList()),
                media(filas.stream().map(VistaTecnicos.FilaTecnico::semanaAnterior).toList()),
                filas.stream().mapToDouble(VistaTecnicos.FilaTecnico::horasExtraMes).average().orElse(0));
    }

    static Double media(List<Double> valores) {
        var ok = valores.stream().filter(Objects::nonNull).mapToDouble(Double::doubleValue).toArray();
        return ok.length == 0 ? null : Arrays.stream(ok).average().orElseThrow();
    }

    /** Puntos de todo el taller (sin horas extra) entre los días laborables del periodo; null si no hay ninguno. */
    static Double porDiaLaborable(List<Evento> ev, LocalDate desde, LocalDate hasta, Set<LocalDate> festivos) {
        if (hasta.isBefore(desde)) return null;
        int dias = 0;
        for (LocalDate d = desde; !d.isAfter(hasta); d = d.plusDays(1))
            if (d.getDayOfWeek().getValue() <= 5 && !festivos.contains(d)) dias++;
        if (dias == 0) return null;
        double suma = 0;
        for (Evento e : ev) if (!e.extra() && !e.dia().isBefore(desde) && !e.dia().isAfter(hasta)) suma += e.puntos();
        return suma / dias;
    }

    /** Puntos de los eventos que pasan el filtro entre dos días (incluidos); 0 si el periodo está vacío. */
    static double puntos(List<Evento> ev, Predicate<Evento> filtro, LocalDate desde, LocalDate hasta) {
        double s = 0;
        for (Evento e : ev) if (filtro.test(e) && !e.dia().isBefore(desde) && !e.dia().isAfter(hasta)) s += e.puntos();
        return s;
    }

    /** Teléfonos (reparaciones distintas: técnico + reparación) de los eventos que pasan el filtro entre dos días. */
    static Set<String> telefonos(List<Evento> ev, Predicate<Evento> filtro, LocalDate desde, LocalDate hasta) {
        Set<String> out = new HashSet<>();
        for (Evento e : ev)
            if (filtro.test(e) && !e.dia().isBefore(desde) && !e.dia().isAfter(hasta))
                out.add(e.idTec() + "|" + (e.repTec() != null ? e.repTec() : e.imei() + "|" + e.dia()));
        return out;
    }

    /** Puntos en horario de un técnico por categoría, con cuántas tareas dieron puntos; sin los días que no viene (spec §17),
     *  como «Este mes». Una tarea que vale 0 (la tapa con un chasis) no suma ni cuenta (spec 2026-12-23-objetivo-por-racha §8). */
    static List<VistaTecnicos.PorCategoria> porCategoria(List<Evento> ev, int idTec, LocalDate desde, LocalDate hasta,
                                                         DiasAusente aus) {
        Map<String, double[]> suma = new HashMap<>();
        for (Evento e : ev)
            if (e.idTec() == idTec && !e.extra() && e.puntos() > 0 && !e.dia().isBefore(desde) && !e.dia().isAfter(hasta)
                    && !aus.en(idTec, e.dia())) {
                double[] a = suma.computeIfAbsent(e.tarea().categoria(), k -> new double[2]);
                a[0] += e.puntos();
                a[1]++;
            }
        return suma.entrySet().stream()
                .sorted(Comparator.comparingDouble((Map.Entry<String, double[]> x) -> x.getValue()[0]).reversed())
                .map(x -> new VistaTecnicos.PorCategoria(x.getKey(), Math.round(x.getValue()[0] * 100) / 100.0,
                        (int) x.getValue()[1])).toList();
    }

    /** Ritmo de cada técnico en un rango (para comparar con el programa externo, spec §14.3): los activos y quien tenga trabajo
     *  en el periodo aunque ya no esté (spec §7: lo que hicieron sigue contando). Con v7, los valores de la migración y no la
     *  tabla vigente: el programa externo usa los v7. De 1 a 400 días, los dos extremos incluidos. */
    public List<VistasRendimiento.RitmoTecnico> ritmo(LocalDate desde, LocalDate hasta, boolean v7) {
        if (hasta.isBefore(desde) || desde.plusDays(399).isBefore(hasta)) throw regla("Rango de 1 a 400 días.");
        Valores v = v7 ? Valores.v7() : valores();
        Jornadas.Horarios h = horarios();
        Set<LocalDate> fest = calendario.festivos();
        Map<Integer, Niveles.Ritmo> r = Niveles.ritmo(datos(desde.minusDays(v.unionDias()), hasta, v, h, fest).eventos(), h, fest,
                desde, hasta, ausencias(desde, hasta));
        Map<Integer, String> papeles = dao.papeles();
        Map<Integer, String> nombres = new LinkedHashMap<>();
        Set<Integer> activos = new HashSet<>();
        for (Tecnico t : tecnicoDao.getAllActivos()) { nombres.put(t.getIdTec(), t.getNombre()); activos.add(t.getIdTec()); }
        for (Tecnico t : tecnicoDao.getAll()) nombres.putIfAbsent(t.getIdTec(), t.getNombre());
        List<VistasRendimiento.RitmoTecnico> out = new ArrayList<>();
        Set<Integer> ids = new TreeSet<>(activos);
        ids.addAll(r.keySet());
        for (int id : ids) {
            Niveles.Ritmo x = r.getOrDefault(id, new Niveles.Ritmo(0, 0, 0, 0));
            out.add(new VistasRendimiento.RitmoTecnico(id, nombres.getOrDefault(id, "Técnico " + id),
                    Papel.de(papeles.get(id)).name(), x.puntos(), x.jornadas(), x.puntosExtra(), x.horasExtra()));
        }
        return out;
    }

    private static Double porJornada(Map<Integer, Niveles.Ritmo> m, int id) {
        Niveles.Ritmo r = m.get(id);
        return r == null ? null : r.porJornada();
    }

    private static ResponseStatusException regla(String msg) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, msg);
    }

    private static void validarRango(String clave, Double puntos) {
        if (puntos != null && (puntos < 0 || puntos > 99.999)) throw regla("Puntos fuera de rango para " + clave);
    }

    public VistasRendimiento.TablaPuntos tablaPuntos() {
        Map<String, DificultadPuntosDAO.FilaPuntos> filas = new HashMap<>();
        for (DificultadPuntosDAO.FilaPuntos f : puntosDao.getFilas()) filas.put(f.clave(), f);
        IgualacionGlass.Medida ig = dao.ultimaIgualacion();
        List<VistasRendimiento.FilaPuntosVista> tareas = new ArrayList<>();
        TextosPuntos.TAREAS.forEach((clave, t) -> {
            DificultadPuntosDAO.FilaPuntos f = filas.get(clave);
            if (f == null) return;
            tareas.add(new VistasRendimiento.FilaPuntosVista(clave, t.nombre(), f.puntos(), f.puntosErp(), f.aMano(),
                    IgualacionGlass.calculaElErp(clave), t.principal(), f.minutos(), f.casos(), t.reconoce(),
                    textoMedido(clave, f, ig)));
        });
        List<VistasRendimiento.Regla> reglas = new ArrayList<>();
        TextosPuntos.REGLAS.forEach((clave, r) -> {
            DificultadPuntosDAO.FilaPuntos f = filas.get(clave);
            if (f != null) reglas.add(new VistasRendimiento.Regla(clave, r[0], f.puntos(), r[1]));
        });
        List<VistasRendimiento.CambioVista> registro = dao.registro(30).stream()
                .map(c -> new VistasRendimiento.CambioVista(c.fecha(), c.usuario(), c.accion(), c.detalle())).toList();
        return new VistasRendimiento.TablaPuntos(tareas, reglas, registro);
    }

    /** La columna «Medido» de glass, marco y láser (spec §10.3); null en las demás claves. */
    static String textoIgualado(String clave, IgualacionGlass.Medida ig) {
        if (!IgualacionGlass.CLAVES.contains(clave)) return null;
        if (ig == null) return "se iguala el día 1 con la línea de reparación";
        if (ig.factor() == null)
            return "igualado: pocos días (" + ig.diasG() + " de glass y " + ig.diasR() + " de reparación; hacen falta "
                    + IgualacionGlass.MIN_DIAS + " de cada)";
        return String.format(new Locale("es"), "igualado: día de glass %.1f → día de reparación %.1f (factor %.2f; %d y %d días)",
                ig.g(), ig.r(), ig.factor(), ig.diasG(), ig.diasR());
    }

    static final String ANTES_DE_CALIBRAR = "se mide el día 1 con los días de trabajo";

    /** La columna «Medido» de cada fila (spec 2026-12-22-calibracion-dias-mezclados §8). Glass, marco y láser, lo de la
     *  igualación; la batería, la referencia; las calibrables, su última medida y qué se hizo con ella; las demás, «a mano».
     *  «aplicado el dd/MM» = el valor del ERP es el medido (fecha de la última medida). */
    static String textoMedido(String clave, DificultadPuntosDAO.FilaPuntos f, IgualacionGlass.Medida ig) {
        if (IgualacionGlass.CLAVES.contains(clave)) return textoIgualado(clave, ig);
        Locale es = new Locale("es");
        if (clave.equals("bateria")) {
            if (f.minutos() == null || f.casos() == null || f.puntos() <= 0) return ANTES_DE_CALIBRAR;
            return String.format(es, "referencia · 1 punto = %.1f min · %s casos", f.minutos() / f.puntos(), miles(f.casos()));
        }
        if (!CalibracionDias.CALIBRABLES.contains(clave)) return "a mano";
        if (f.casos() == null) return ANTES_DE_CALIBRAR;
        if (f.medido() == null) return "pocos casos (" + f.casos() + "; hacen falta " + CalibracionDias.MIN_CASOS + ")";
        String medido = String.format(es, "medido %.2f", f.medido());
        String margen = "±" + Math.round(f.margen() == null ? 0 : f.margen()) + " %";
        if (f.margen() == null || f.margen() > CalibracionDias.MAX_MARGEN)
            return medido + " · " + margen + " · " + miles(f.casos()) + " casos · poco preciso, no se aplica";
        if (f.aMano()) return medido + " · " + margen + " · manda el valor a mano";
        boolean aplicado = f.puntosErp() != null && Math.abs(f.puntosErp() - f.medido()) < 0.0005 && f.calculadoAt() != null;
        return medido + (f.minutos() == null ? "" : " · " + String.format(es, "%.1f min", f.minutos())) + " · " + margen + " · " + miles(f.casos())
                + " casos · " + (aplicado ? "aplicado el " + f.calculadoAt().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM"))
                : "igual");
    }

    /** 3175 → «3.175». */
    static String miles(int n) {
        String s = Integer.toString(n);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (i > 0 && (s.length() - i) % 3 == 0) out.append('.');
            out.append(s.charAt(i));
        }
        return out.toString();
    }

    public void cambiarPuntos(List<VistasRendimiento.CambioValor> cambios, int idUsu) {
        Map<String, DificultadPuntosDAO.FilaPuntos> filas = new HashMap<>();
        for (DificultadPuntosDAO.FilaPuntos f : puntosDao.getFilas()) filas.put(f.clave(), f);
        for (VistasRendimiento.CambioValor c : cambios) {
            if (c.clave() == null || !filas.containsKey(c.clave())) throw regla("Clave desconocida: " + c.clave());
            validarRango(c.clave(), c.puntos());
            if (c.puntos() == null && !IgualacionGlass.calculaElErp(c.clave()))
                throw regla(c.clave() + " solo se cambia a mano: no tiene valor del ERP al que volver.");
        }
        StringBuilder det = new StringBuilder();
        boolean escrito = false;
        try {
            for (VistasRendimiento.CambioValor c : cambios) {
                DificultadPuntosDAO.FilaPuntos f = filas.get(c.clave());
                boolean medible = IgualacionGlass.calculaElErp(c.clave());
                String antes = Formato.num(f.puntos()) + (f.aMano() ? " (a mano)" : "");
                if (c.puntos() == null) {
                    if (!f.aMano()) continue;
                    puntosDao.quitarAMano(c.clave());
                    escrito = true;
                    double vuelta = f.puntosErp() == null ? f.puntos() : f.puntosErp();
                    anotar(det, c.clave(), antes, Formato.num(vuelta) + " (ERP)");
                } else if (medible) {
                    if (f.aMano() && Math.abs(f.puntos() - c.puntos()) < 0.0005) continue;
                    puntosDao.fijarAMano(c.clave(), c.puntos());
                    escrito = true;
                    anotar(det, c.clave(), antes, Formato.num(c.puntos()) + " (a mano)");
                } else {
                    if (Math.abs(f.puntos() - c.puntos()) < 0.0005) continue;
                    puntosDao.actualizar(c.clave(), c.puntos());
                    escrito = true;
                    anotar(det, c.clave(), antes, Formato.num(c.puntos()));
                }
            }
        } catch (RuntimeException e) {
            if (escrito) apuntarRehacer();   // lo escrito se queda (cada UPDATE se confirma solo): la tarea de cada hora rehace el mes
            throw e;
        } finally {
            if (escrito) estadisticas.invalidar();   // la foto de la 1.15.0 lee la misma tabla: verá lo que haya
        }
        if (det.length() == 0) return;
        logDao.insertar(idUsu, "PUNTOS_FILA", det.toString());
        // si otro rehacer sigue dentro, o si falla, los valores quedan guardados y el mes queda por rehacer (tarea de cada hora)
        rehacerMesDesdePeticion(YearMonth.from(hoy()));
    }

    private static void anotar(StringBuilder det, String clave, String antes, String despues) {
        if (det.length() > 0) det.append(", ");
        det.append(clave).append(": ").append(antes).append(" -> ").append(despues);
    }

    static final Map<TipoAsignacion, String> NOMBRE_TIPO = Map.of(TipoAsignacion.NORMAL, "Reparación normal",
            TipoAsignacion.CHASIS, "Reparación con chasis", TipoAsignacion.GLASS, "Glass", TipoAsignacion.PULIDO, "Pulido");

    public List<VistasRendimiento.FilaEstimacionVista> estimacionVista() {
        return dao.estimacion().stream().map(f -> new VistasRendimiento.FilaEstimacionVista(f.tipo().name(),
                NOMBRE_TIPO.get(f.tipo()), f.puntos(), f.puntosErp(), f.aMano(), f.casos())).toList();
    }

    public void cambiarEstimacion(List<VistasRendimiento.CambioValor> cambios, int idUsu) {
        Map<TipoAsignacion, RendimientoDAO.FilaEstimacion> filas = new EnumMap<>(TipoAsignacion.class);
        for (RendimientoDAO.FilaEstimacion f : dao.estimacion()) filas.put(f.tipo(), f);
        for (VistasRendimiento.CambioValor c : cambios) {
            try {
                if (!filas.containsKey(TipoAsignacion.valueOf(c.clave()))) throw new IllegalArgumentException();
            } catch (RuntimeException e) {
                throw regla("Clave desconocida: " + c.clave());
            }
            validarRango(c.clave(), c.puntos());
        }
        StringBuilder det = new StringBuilder();
        for (VistasRendimiento.CambioValor c : cambios) {
            TipoAsignacion t = TipoAsignacion.valueOf(c.clave());
            RendimientoDAO.FilaEstimacion f = filas.get(t);
            String antes = Formato.num(f.puntos()) + (f.aMano() ? " (a mano)" : "");
            if (c.puntos() == null) {
                if (!f.aMano()) continue;
                dao.quitarEstimacionAMano(t);
                anotar(det, c.clave(), antes, Formato.num(f.puntosErp() == null ? f.puntos() : f.puntosErp()) + " (ERP)");
            } else {
                if (f.aMano() && Math.abs(f.puntos() - c.puntos()) < 0.0005) continue;
                dao.fijarEstimacion(t, c.puntos());
                anotar(det, c.clave(), antes, Formato.num(c.puntos()) + " (a mano)");
            }
        }
        if (det.length() == 0) return;
        logDao.insertar(idUsu, "ESTIMACION_CARGA", det.toString());
        invalidar();
    }

    public VistasRendimiento.Objetivos objetivos() {
        return objetivos(dao.parametros());
    }

    private static VistasRendimiento.Objetivos objetivos(Niveles.Parametros p) {
        return new VistasRendimiento.Objetivos(p.pesoMedia(), p.pesoMejor(), p.minEquipo(), p.minObjetivo());
    }

    /** Límites de la pestaña Objetivos (spec 2026-12-23-objetivo-por-racha §6): con los dos pesos juntos en 100 o más, el
     *  objetivo dejaría de crecer con la racha (§4). */
    private static Niveles.Parametros validar(VistasRendimiento.Objetivos o) {
        if (o.pesoMedia() < 0 || o.pesoMedia() > 100 || o.pesoMejor() < 0 || o.pesoMejor() > 100)
            throw regla("Los pesos van de 0 a 100.");
        if (Math.round(o.pesoMedia()) + Math.round(o.pesoMejor()) >= 100)
            throw regla("Los dos pesos juntos tienen que sumar menos de 100.");
        if (o.minObjetivo() < 5 || o.minObjetivo() > 120) throw regla("Las jornadas de la racha van de 5 a 120.");
        if (o.minEquipo() < 1 || o.minEquipo() > 250)
            throw regla("Las jornadas mínimas para contar en el equipo van de 1 a 250.");
        return new Niveles.Parametros(Math.round(o.pesoMedia()), Math.round(o.pesoMejor()), Math.round(o.minEquipo()),
                Math.round(o.minObjetivo()));
    }

    public void cambiarObjetivos(VistasRendimiento.Objetivos o, int idUsu) {
        Niveles.Parametros nuevo = validar(o), antes = dao.parametros();
        StringBuilder det = new StringBuilder();
        String[] nombres = {"peso media", "peso referencia", "mínimo equipo", "jornadas de la racha"};
        double[] a = {antes.pesoMedia(), antes.pesoMejor(), antes.minEquipo(), antes.minObjetivo()};
        double[] d = {nuevo.pesoMedia(), nuevo.pesoMejor(), nuevo.minEquipo(), nuevo.minObjetivo()};
        for (int i = 0; i < 4; i++)
            if (a[i] != d[i]) anotar(det, nombres[i], String.valueOf((int) a[i]), String.valueOf((int) d[i]));
        if (det.length() == 0) return;
        dao.guardarParametros(nuevo);
        logDao.insertar(idUsu, "OBJETIVOS_RENDIMIENTO", det.toString());
        // no rehace el mes: los objetivos guardados, y los parámetros con que se rehace el mes, no cambian hasta el día 1
        // (spec §6). La vista sí se recalcula ya: si el mes aún no tiene sus parámetros guardados, usa los vigentes
        invalidar();
    }

    /** Vista previa de Objetivos (spec 2026-12-23-objetivo-por-racha §5-§6): nivel y jornadas del año guardados del mes y la
     *  serie de días del último rehacer, para recalcular la racha con otras jornadas sin leer el año. Sin serie del mes
     *  (servidor reiniciado o mes nuevo sin rehacer), la rehace leyendo el año y la deja en memoria. Los inactivos no entran. */
    public List<VistasRendimiento.PreviaObjetivo> previaObjetivos(VistasRendimiento.Objetivos o) {
        Niveles.Parametros p = validar(o);
        YearMonth mes = YearMonth.from(hoy());
        List<Tecnico> activos = tecnicoDao.getAllActivos();
        Set<Integer> idsActivos = activos.stream().map(Tecnico::getIdTec).collect(Collectors.toSet());
        Map<Integer, RendimientoDAO.NivelGuardado> niv = new LinkedHashMap<>(dao.niveles(mes));
        niv.keySet().retainAll(idsActivos);
        Map<Integer, List<Rachas.Dia>> dias = serieDe(mes);
        Map<Integer, Niveles.Ritmo> ritmos = new HashMap<>();
        Map<Integer, Papel> papeles = new LinkedHashMap<>();
        niv.forEach((id, n) -> {
            ritmos.put(id, new Niveles.Ritmo(n.puntos(), n.jornadas(), 0, 0));
            papeles.put(id, Papel.de(n.papel()));
        });
        Map<Integer, Niveles.Nivel> nuevos = new HashMap<>();
        for (Niveles.Nivel n : Niveles.calcular(ritmos, dias, papeles, p)) nuevos.put(n.idTec(), n);
        List<VistasRendimiento.PreviaObjetivo> out = new ArrayList<>();
        for (Tecnico t : activos) {
            RendimientoDAO.NivelGuardado n = niv.get(t.getIdTec());
            if (n == null) continue;
            Niveles.Nivel x = nuevos.get(t.getIdTec());
            out.add(new VistasRendimiento.PreviaObjetivo(t.getIdTec(), t.getNombre(), n.papel(), x.nivel(), x.usaMediana(),
                    x.racha() == null ? null : x.racha().media(), x.semana() == null ? null : x.semana().media(),
                    n.objetivo(), x.objetivo()));
        }
        return out;
    }

    /** La serie de días del mes: la del último rehacer o, si no está, leída del año y guardada para la siguiente, salvo que
     *  un rehacer haya dejado otra mientras tanto (la suya es más nueva: no se pisa). */
    private Map<Integer, List<Rachas.Dia>> serieDe(YearMonth mes) {
        var s = serie.get();
        if (s != null && s.getKey().equals(mes)) return s.getValue();
        long t0 = System.nanoTime();
        Map<Integer, List<Rachas.Dia>> dias = medidas(mes).dias();
        log.info("Rendimiento: serie del mes {} leída en {} ms", mes, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
        serie.compareAndSet(s, Map.entry(mes, dias));
        return dias;
    }

    private static final Map<String, Tarea> TAREA_DE_CLAVE = Map.ofEntries(
            Map.entry("bateria", Tarea.BATERIA), Map.entry("chasis", Tarea.CHASIS), Map.entry("pantalla", Tarea.PANTALLA),
            Map.entry("camara", Tarea.CAMARA), Map.entry("tapa", Tarea.TAPA), Map.entry("puerto_carga", Tarea.PUERTO_CARGA),
            Map.entry("face_id", Tarea.FACE_ID), Map.entry("digitalizador", Tarea.DIGITALIZADOR), Map.entry("otro", Tarea.OTRO),
            Map.entry("pulido", Tarea.PULIDO), Map.entry("glass", Tarea.GLASS), Map.entry("marco", Tarea.MARCO),
            Map.entry("laser", Tarea.LASER), Map.entry("abrir", Tarea.ABRIR), Map.entry("cerrar", Tarea.CERRAR));

    /** La calculadora de la pestaña «Puntos por fila»: las claves como un teléfono de un técnico, con la tabla vigente. */
    public VistasRendimiento.Calculo calcular(List<String> claves) {
        Valores v = valores();
        LocalDateTime cuando = hoy().atTime(10, 0);
        List<Evento> ev = new ArrayList<>();
        for (String clave : claves) {
            Tarea t = TAREA_DE_CLAVE.get(clave);
            if (t == null) throw regla("Clave desconocida: " + clave);
            char clase = (t == Tarea.GLASS || t == Tarea.MARCO || t == Tarea.LASER) ? 'G' : t == Tarea.PULIDO ? 'P' : 'R';
            ev.add(new Evento(0, "000000000000000", cuando, t, t == Tarea.OTRO ? "otro" : null, clave, clase, null, null, null,
                    false, 0));
        }
        List<Evento> conPuntos = Puntos.calcular(Reparaciones.asignar(ev, v.unionDias()), v);
        List<VistasRendimiento.LineaCalculo> lineas = new ArrayList<>();
        double total = 0;
        for (int i = 0; i < claves.size(); i++) {
            String clave = claves.get(i);
            Tarea t = TAREA_DE_CLAVE.get(clave);
            double base = (t == Tarea.ABRIR || t == Tarea.CERRAR) ? v.de(clave) : t.valorBase(v);
            double pts = conPuntos.get(i).puntos();
            total += pts;
            lineas.add(new VistasRendimiento.LineaCalculo(clave, TextosPuntos.TAREAS.get(clave).nombre(), base, pts));
        }
        return new VistasRendimiento.Calculo(lineas, total);
    }

    public void invalidar() {
        gen.incrementAndGet();
    }

    /** Cifras con coma y sin ceros de más («1,2», «0,625»), como el Log de los valores. */
    static final class Formato {
        private Formato() {}

        static String num(double v) {
            String s = java.math.BigDecimal.valueOf(v).setScale(3, java.math.RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString();
            if (!s.contains(".")) s += ".0";
            return s.replace('.', ',');
        }
    }
}
