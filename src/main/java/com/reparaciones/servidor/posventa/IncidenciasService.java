package com.reparaciones.servidor.posventa;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.posventa.IncidenciasDAO.FilaFicha;
import com.reparaciones.servidor.posventa.IncidenciasDAO.FilaResumen;
import com.reparaciones.servidor.posventa.IncidenciasDAO.FilaTecnico;
import com.reparaciones.servidor.posventa.IncidenciasDAO.Origen;
import com.reparaciones.servidor.posventa.VistasIncidencias.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.reparaciones.servidor.posventa.ReglasIncidencia.FINALES;
import static com.reparaciones.servidor.posventa.ReglasIncidencia.ZONA;

/** Lecturas del espejo de incidencias (spec 2026-12-09 §6 y §7): lista, ficha, contador del menú, IMEI con incidencia
 *  abierta e importaciones. Los avisos, «a quién le toca» y la garantía se calculan aquí con las reglas compartidas. */
@Service
public class IncidenciasService {

    private static final long SEGUNDOS_CONTADOR = 60;
    private static final int SALTOS_ORIGEN = 6;
    private static final Logger log = LoggerFactory.getLogger(IncidenciasService.class);

    private final IncidenciasDAO dao;
    private final boolean activo;
    private final Clock clock;
    /** Tolerante: un campo nuevo en el JSON guardado no rompe la lectura. */
    private final ObjectMapper json = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private Contador contadorGuardado;
    private Instant contadorCalculado;

    @Autowired
    public IncidenciasService(IncidenciasDAO dao, @Value("${incidencias.espejo.activo:false}") boolean activo) {
        this(dao, activo, Clock.systemDefaultZone());
    }

    IncidenciasService(IncidenciasDAO dao, boolean activo, Clock clock) {
        this.dao = dao;
        this.activo = activo;
        this.clock = clock;
    }

    LocalDateTime ahora() {
        return LocalDateTime.now(clock.withZone(ZONA));
    }

    /** Las horas del espejo están en hora de Madrid; la API las manda en UTC, como el resto del ERP (la web las pasa a Madrid). */
    static LocalDateTime aUtc(LocalDateTime t) {
        return t == null ? null : t.atZone(ZONA).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static Mini aUtc(Mini m) {
        return new Mini(m.id(), m.numero(), m.modelo(), m.estado(), aUtc(m.creada()), m.motivoTexto(), m.solucion(), m.archivo());
    }

    private static List<Mini> aUtcMinis(List<Mini> l) {
        return l.stream().map(IncidenciasService::aUtc).toList();
    }

    private static Importacion aUtc(Importacion i) {
        return new Importacion(i.id(), i.fichero(), i.fechaCopia(), aUtc(i.inicio()), aUtc(i.fin()), i.resultado(), i.total(), i.motivo());
    }

    public Lista lista() {
        LocalDateTime ahora = ahora();
        Map<Integer, List<String>> motivos = dao.motivosCliente();
        Map<String, Integer> pedidos = dao.pedidosPorCliente();
        List<Resumen> filas = dao.resumenes().stream().map(f -> resumen(f, motivos.getOrDefault(f.id(), List.of()), pedidos, ahora)).toList();
        return new Lista(estadoEspejo(), dao.catalogoMotivos(), filas);
    }

    private Resumen resumen(FilaResumen f, List<String> motivos, Map<String, Integer> pedidos, LocalDateTime ahora) {
        String aviso = ReglasIncidencia.aviso(f.estado(), f.comoLlega(), f.estadoDesde(), f.atascada(), false, ahora).orElse(null);
        long dias = 0;
        if (f.creada() != null)
            dias = ReglasIncidencia.dias(f.creada(), FINALES.contains(f.estado()) && f.estadoDesde() != null ? f.estadoDesde() : ahora);
        int pedidosCliente = f.cliente() == null ? 0 : pedidos.getOrDefault(Nombres.normalizar(f.cliente()), 0);
        long diasEnPaso = f.estadoDesde() == null ? 0 : ReglasIncidencia.dias(f.estadoDesde(), ahora);
        return new Resumen(f.id(), f.numero(), f.caja(), aUtc(f.creada()), f.aviso(), f.cliente(), pedidosCliente, f.pedido(), f.compra(),
                f.sku(), f.modelo(), f.imei(), f.imeiNuevo(), motivos, f.motivoTexto(), f.estado(), aUtc(f.estadoDesde()), f.comoLlega(),
                f.atascada(), f.llegada() != null, f.solucion(), aviso,
                ReglasIncidencia.quienToca(f.estado(), f.comoLlega(), f.atascada()),
                ReglasIncidencia.fueraDeGarantia(f.compra(), f.creada()), dias, diasEnPaso);
    }

    public EstadoEspejo estadoEspejo() {
        LocalDateTime ahora = ahora();
        List<Importacion> ultimas = dao.importaciones(10);
        Optional<IncidenciasDAO.UltimaOk> ok = dao.ultimaOk();
        Importacion ultima = ultimas.isEmpty() ? null : ultimas.get(0);
        LocalDateTime fechaDatos = ok.map(o -> o.fechaDatos() != null ? o.fechaDatos()
                : o.fechaCopia() == null ? null : o.fechaCopia().atStartOfDay()).orElse(null);
        LocalDate hoy = ahora.toLocalDate();
        // un ERROR de hoy no cuenta: la copia de hoy sigue sin aplicarse
        boolean hayDeHoy = ultimas.stream().anyMatch(i -> hoy.equals(i.fechaCopia())
                && ("OK".equals(i.resultado()) || "RECHAZADO".equals(i.resultado())));
        boolean falta = activo && ahora.getHour() >= 9 && !hayDeHoy;
        return new EstadoEspejo(activo, aUtc(fechaDatos), ultima == null ? null : ultima.fichero(),
                ultima == null ? null : ultima.resultado(), ultima == null ? null : ultima.motivo(),
                ultima == null ? null : aUtc(ultima.fin()), falta, ok.map(IncidenciasDAO.UltimaOk::modoPrueba).orElse(false));
    }

    public Optional<Ficha> ficha(int id) {
        Optional<FilaFicha> fila = dao.fila(id);
        if (fila.isEmpty()) return Optional.empty();
        FilaFicha f = fila.get();
        FilaResumen r = f.resumen();
        Map<String, List<String>> motivos = dao.motivos(id);
        Resumen resumen = resumen(r, motivos.getOrDefault("CLIENTE", List.of()), dao.pedidosPorCliente(), ahora());

        List<Mini> mismaCaja = r.caja() == null ? List.of()
                : dao.minisPorCaja(r.caja()).stream().filter(m -> m.id() != id && !m.archivo()).toList();
        List<Mini> otrasAbiertas = r.cliente() == null ? List.of()
                : dao.minisAbiertasDeCliente(r.cliente()).stream().filter(m -> m.id() != id).toList();
        List<Mini> yaVino = r.imei() == null ? List.of()
                : dao.minisPorImei(r.imei()).stream().filter(m -> m.id() != id).toList();

        List<ReparadorVista> tecnicos = dao.tecnicos(id).stream().map(IncidenciasService::reparador).toList();
        ReparadorVista reparador = f.reparadorIdTec() == null && f.reparadorIdExt() == null && f.reparadorTexto() == null ? null
                : reparador(new FilaTecnico(f.reparadorIdTec(), f.reparadorIdExt(), f.reparadorTexto()));
        Persona llegadaQuien = f.llegadaQuien() == null && f.llegadaIdUsu() == null ? null
                : new Persona(f.llegadaQuien(), f.llegadaIdUsu());

        return Optional.of(new Ficha(resumen, f.fechaAprox(), f.recogidaNum(), f.seguimientoLlegada(), aUtc(r.llegada()), llegadaQuien,
                f.llegaCaja(), f.llegaComplementos(), reparador, tecnicos, f.solucionMotivo(), f.presupuesto(), f.acepta(),
                f.diagnosticoTexto(), motivos.getOrDefault("ENCONTRADO", List.of()), f.vueltaTransportista(), f.vueltaSeguimiento(),
                f.vueltaFecha(), f.vueltaJunto(), f.cierreMotivo(), f.docTipo(), f.docNum(), f.telefono(), f.email(), f.direccion(),
                f.webCasoId(), f.webEnvio(), f.excelEstado(), f.excelTecnicos(), f.excelCheckImei(), f.excelRecepcion(),
                dao.fotos(id),
                dao.notas(id).stream().map(n -> new NotaVista(aUtc(n.fecha()), n.quien(), n.texto())).toList(),
                dao.historial(id).stream().map(c -> new CambioVista(aUtc(c.fecha()), c.quien(), c.campo(), c.antes(), c.despues())).toList(),
                aUtcMinis(mismaCaja), aUtcMinis(otrasAbiertas), aUtcMinis(yaVino), aUtcMinis(origen(id, r.imei())), erp(r)));
    }

    private static ReparadorVista reparador(FilaTecnico t) {
        String tipo = t.idTec() != null ? "ERP" : t.idExt() != null ? "EXTERNO" : "TEXTO";
        return new ReparadorVista(t.nombre(), tipo, t.idTec(), t.idExt());
    }

    /** Hasta seis saltos hacia atrás: la incidencia cuyo IMEI_NUEVO es el IMEI de esta, y así. Para si repite un id. */
    private List<Mini> origen(int id, String imei) {
        List<Mini> cadena = new ArrayList<>();
        Set<Integer> vistos = new HashSet<>();
        vistos.add(id);
        String actual = imei;
        for (int i = 0; i < SALTOS_ORIGEN && actual != null; i++) {
            Optional<Origen> o = dao.miniConImeiNuevo(actual);
            if (o.isEmpty() || !vistos.add(o.get().mini().id())) break;
            cadena.add(o.get().mini());
            actual = o.get().imei();
        }
        return cadena;
    }

    private ErpImei erp(FilaResumen r) {
        return new ErpImei(r.imei() == null ? List.of() : dao.nsys(r.imei()),
                r.imeiNuevo() == null ? List.of() : dao.nsys(r.imeiNuevo()),
                r.imei() == null ? List.of() : dao.ventas(r.imei()),
                r.imei() == null ? List.of() : dao.taller(r.imei()));
    }

    /** Cuántas incidencias avisan; lo sondean todas las pestañas, así que se guarda un minuto. */
    public synchronized Contador contador() {
        Instant instante = clock.instant();
        if (contadorGuardado == null || Duration.between(contadorCalculado, instante).getSeconds() >= SEGUNDOS_CONTADOR) {
            LocalDateTime t = ahora();
            long n = dao.resumenes().stream()
                    .filter(f -> ReglasIncidencia.aviso(f.estado(), f.comoLlega(), f.estadoDesde(), f.atascada(), false, t).isPresent())
                    .count();
            contadorGuardado = new Contador((int) n);
            contadorCalculado = instante;
        }
        return contadorGuardado;
    }

    public List<ImeiAbierto> imeisAbiertos() {
        List<ImeiAbierto> r = new ArrayList<>();
        for (IncidenciasDAO.FilaImei f : dao.imeisAbiertos()) {
            if (FINALES.contains(f.estado())) continue;
            if (f.imei() != null) r.add(new ImeiAbierto(f.imei(), f.idInc(), f.numero(), f.estado()));
            if (f.imeiNuevo() != null) r.add(new ImeiAbierto(f.imeiNuevo(), f.idInc(), f.numero(), f.estado()));
        }
        return r;
    }

    /** Diagnóstico de la última importación aplicada. Un JSON guardado que no se lee no tumba el panel: esa parte sale vacía. */
    public Importaciones importaciones() {
        List<Importacion> ultimas = dao.importaciones(10);
        Map<String, Integer> porEstado = new LinkedHashMap<>();
        List<NoTraducidoVista> noTraducido = List.of();
        Optional<IncidenciasDAO.UltimaOk> ok = dao.ultimaOk();
        if (ok.isPresent()) {
            int idImp = ok.get().id();
            porEstado = leerParte(idImp, "POR_ESTADO", ok.get().porEstado(),
                    new TypeReference<LinkedHashMap<String, Integer>>() {}, new LinkedHashMap<>());
            noTraducido = leerParte(idImp, "NO_TRADUCIDO", ok.get().noTraducido(),
                    new TypeReference<List<NoTraducidoVista>>() {}, List.of());
        }
        return new Importaciones(ultimas.stream().map(IncidenciasService::aUtc).toList(), porEstado, noTraducido);
    }

    private <T> T leerParte(int idImp, String columna, String texto, TypeReference<T> tipo, T vacio) {
        if (texto == null) return vacio;
        try {
            return json.readValue(texto, tipo);
        } catch (JsonProcessingException e) {
            log.warn("Importación {}: {} no se puede leer, se muestra vacío", idImp, columna, e);
            return vacio;
        }
    }
}
