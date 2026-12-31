package com.reparaciones.servidor.service;

import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.avisos.AvisosTaller;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.model.CargaTecnicosRespuesta;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.rendimiento.Asignacion;
import com.reparaciones.servidor.rendimiento.CargaPuntos;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.util.Jornada;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToDoubleFunction;

/** La carga del panel, calculada en un solo sitio para el panel, la barra del técnico y el cierre del día (spec
 *  2026-12-29-progreso-tecnicos §5.1): así las tres cifras son siempre la misma. */
@Service
public class CargaPanelService {

    private static final Logger log = LoggerFactory.getLogger(CargaPanelService.class);

    /** Los datos de un día para todos los técnicos activos. puntos: null si la carga en puntos falló. Las horas del día de
     *  cada uno, con su salida marcada, salen de {@code estado.horasHoy(idTec, dia.getDayOfWeek())}. */
    public record Carga(LocalDate dia, CargaAsignacionesService.Estado estado, List<Tecnico> tecnicos,
                        RendimientoService.CargaHoy puntos) {}

    /** Lo más que se comparte una carga, contado desde que empezó a calcularse. */
    static final long VIDA_MS = 10_000;

    /** Un cálculo compartido, en marcha o acabado. desde: cuándo empezó, en ms del reloj. */
    private record Calculo(LocalDate dia, long desde, CompletableFuture<Carga> resultado) {}

    /** El que se comparte ahora. Se apunta al empezar, nunca al acabar: uno que se olvida a medias ya no puede volver. */
    private final AtomicReference<Calculo> compartido = new AtomicReference<>();

    private final CargaAsignacionesService asignaciones;
    private final TecnicoDAO tecnicoDao;
    private final RendimientoService rendimiento;
    private final Clock clock;

    @Autowired
    public CargaPanelService(CargaAsignacionesService asignaciones, TecnicoDAO tecnicoDao, RendimientoService rendimiento,
                             AvisosTaller avisos) {
        this(asignaciones, tecnicoDao, rendimiento, avisos, Clock.system(Jornada.MADRID));
    }

    /** Con el reloj dado, para las pruebas. */
    public CargaPanelService(CargaAsignacionesService asignaciones, TecnicoDAO tecnicoDao, RendimientoService rendimiento,
                             AvisosTaller avisos, Clock clock) {
        this.asignaciones = asignaciones;
        this.tecnicoDao = tecnicoDao;
        this.rendimiento = rendimiento;
        this.clock = clock;
        avisos.antesDeAvisar(this::olvidar);
    }

    private LocalDate hoy() {
        return LocalDate.now(clock.withZone(Jornada.MADRID));
    }

    /** La de hoy, recién calculada. No lanza si fallan los puntos: van a null, como siempre en el panel. */
    public Carga deHoy() {
        LocalDate dia = hoy();
        CargaAsignacionesService.Estado estado = asignaciones.cargar(dia);
        List<Tecnico> tecnicos = tecnicoDao.getAllActivos();
        RendimientoService.CargaHoy puntos = null;
        try {
            // con el día ya fijado: con el reloj de rendimiento, un cálculo a medianoche mezclaría dos días
            puntos = rendimiento.cargaDe(dia, abiertas(estado), tecnicos, horas(estado, dia.getDayOfWeek()));
        } catch (RuntimeException e) {
            // degradación deliberada: con la fórmula de antes se sigue pudiendo asignar (spec 2026-12-17 §11.4)
            log.warn("La carga en puntos falló; se usa la de antes", e);
        }
        return new Carga(dia, estado, tecnicos, puntos);
    }

    /** La de hoy, compartida: vale hasta la siguiente escritura del taller y 10 s como mucho. Quien llega con un cálculo en
     *  marcha lo espera; quien llega después de {@link #olvidar()} no, porque ese empezó antes de la escritura. Una que falla
     *  o sale sin puntos no se guarda. Es la misma para todos: no se modifica. */
    public Carga compartida() {
        while (true) {
            Calculo c = compartido.get();
            if (c != null && vale(c)) return esperar(c);
            Calculo nuevo = new Calculo(hoy(), clock.millis(), new CompletableFuture<>());
            if (compartido.compareAndSet(c, nuevo)) return calcular(nuevo);
        }
    }

    private boolean vale(Calculo c) {
        long edad = clock.millis() - c.desde();
        return edad >= 0 && edad < VIDA_MS && c.dia().equals(hoy());
    }

    private Carga calcular(Calculo c) {
        try {
            Carga carga = deHoy();
            if (carga.puntos() == null) compartido.compareAndSet(c, null);
            c.resultado().complete(carga);
            return carga;
        } catch (Throwable e) {
            // también un Error: si no, quien espera se quedaría esperando
            compartido.compareAndSet(c, null);
            c.resultado().completeExceptionally(e);
            throw e;
        }
    }

    private static Carga esperar(Calculo c) {
        try {
            return c.resultado().join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException causa) throw causa;
            throw e;
        }
    }

    /** La de un día ya acabado, con lo que seguía abierto a medianoche. Si los puntos no se pueden calcular, lanza. */
    public Carga deDiaCerrado(LocalDate dia) {
        CargaAsignacionesService.Estado estado = asignaciones.cargarCerrado(dia);
        List<Tecnico> tecnicos = tecnicoDao.getAllActivos();
        return new Carga(dia, estado, tecnicos,
                rendimiento.cargaDe(dia, abiertas(estado), tecnicos, horas(estado, dia.getDayOfWeek())));
    }

    /** Olvida la compartida. Se llama en cada escritura del taller, antes del aviso en directo. */
    public void olvidar() {
        compartido.set(null);
    }

    private static List<Asignacion> abiertas(CargaAsignacionesService.Estado estado) {
        return estado.abiertas().stream().map(RendimientoService::asignacion).toList();
    }

    private static ToDoubleFunction<Integer> horas(CargaAsignacionesService.Estado estado, DayOfWeek dia) {
        return id -> estado.horasHoy(id, dia);
    }

    /** La respuesta de {@code GET /api/reparaciones/carga-tecnicos}. */
    public CargaTecnicosRespuesta respuesta(Carga c, boolean verPuntos) {
        return new CargaTecnicosRespuesta(filas(c, true, verPuntos), filas(c, false, verPuntos));
    }

    /** Una fila por técnico ACTIVO, con ceros para quien no tenga asignaciones, cada una con sus horas de hoy (1.11.0). El
     *  desglose por tipo de asignación (lo pendiente de la burbuja) sale siempre de las asignaciones; lo hecho hoy por pieza
     *  o tarea, de la carga en puntos (null si falló, spec 2026-12-28-salida-del-dia §8.2); los % salen de los puntos si los
     *  hay. */
    private static List<CargaTecnicosRespuesta.FilaCarga> filas(Carga c, boolean soloPedidos, boolean verPuntos) {
        CargaAsignacionesService.Estado estado = c.estado();
        DayOfWeek dia = c.dia().getDayOfWeek();
        RendimientoService.CargaHoy puntos = c.puntos();
        Map<Integer, CargaPuntos.Fila> enPuntos = puntos == null ? null : soloPedidos ? puntos.pedidos() : puntos.total();
        Map<Integer, CargaTecnicos.DiaTecnico> mapa = CargaTecnicos.calcularDia(estado.abiertas(), estado.cerradasHoy(),
                horas(estado, dia), soloPedidos, estado.inicioHoy());
        CargaTecnicos.Desglose vacio = new CargaTecnicos.Desglose(0, 0, 0, 0, 0, 0);
        return c.tecnicos().stream()
                .map(t -> {
                    var horario = estado.horarioDe(t.getIdTec());
                    double horas = estado.horasHoy(t.getIdTec(), dia);
                    Salidas.Marca salida = estado.salidaHoy(t.getIdTec(), dia);
                    CargaTecnicos.DiaTecnico dt = mapa.getOrDefault(t.getIdTec(),
                            new CargaTecnicos.DiaTecnico(0, 0, vacio, vacio, horas <= 0));
                    CargaPuntos.Fila p = enPuntos == null ? null : enPuntos.get(t.getIdTec());
                    double pctHecho = p == null ? dt.pctHecho() : p.pctHecho();
                    double pctPendiente = p == null ? dt.pctPendiente() : p.pctPendiente();
                    boolean ausente = estado.ausentes().contains(t.getIdTec());
                    boolean conPuntos = verPuntos && p != null && !ausente;
                    var nivel = conPuntos ? puntos.niveles().get(t.getIdTec()) : null;
                    return new CargaTecnicosRespuesta.FilaCarga(
                            t.getIdTec(), t.getNombre(), ausente ? 0 : pctHecho, ausente ? 0 : pctPendiente,
                            dto(dt.hecho()), dto(dt.pendiente()), dt.sinJornada(), horas, horario.propio(),
                            conPuntos ? p.hecho() : null, conPuntos ? p.pendiente() : null, conPuntos ? p.cien() : null,
                            conPuntos ? puntos.objetivoDia().get(t.getIdTec()) : null,
                            conPuntos ? (nivel == null || nivel.usaMediana()) : null, ausente,
                            salida == null ? null : salida.salida().format(Salidas.HM),
                            salida == null ? null : salida.por(),
                            // para todos los roles: son recuentos, no puntos (D9); null si la carga en puntos falló (D12)
                            p == null ? null : p.tareas());
                })
                .toList();
    }

    private static CargaTecnicosRespuesta.DesgloseDto dto(CargaTecnicos.Desglose d) {
        return new CargaTecnicosRespuesta.DesgloseDto(
                d.normales(), d.chasis(), d.porCerrar(), d.glass(), d.enEsperaPieza());
    }
}
