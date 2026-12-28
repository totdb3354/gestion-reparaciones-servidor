package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.AvisoNsys;
import com.reparaciones.servidor.nsys.EstadoMovil;
import com.reparaciones.servidor.nsys.Importacion;
import com.reparaciones.servidor.nsys.ImportadorNsys;
import com.reparaciones.servidor.nsys.LoQueVale;
import com.reparaciones.servidor.nsys.MovilNsys;
import com.reparaciones.servidor.nsys.NsysDAO;
import com.reparaciones.servidor.nsys.TallerNsys;
import com.reparaciones.servidor.nsys.TrabajoAbierto;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/** Lo que enseña «Pedidos» como la hoja (spec «Pedidos como la hoja» §3.2 y §7): las filas con el aviso de su IMEI, calculado al
 *  pedirlas con lo ultimo del espejo de NSYS y del taller; los recomendados de una fila y las fuentes de la pildora. */
@Service
public class VistaFilas {

    /** Tope de resultados del buscador. */
    static final int TOPE_BUSQUEDA = 500;
    static final String MOTIVO_ERROR = "Error al leer la fuente; ver el registro del servidor";
    static final String MOTIVO_RECHAZADA = "La lectura de pedidos no está configurada";
    static final String AVISO_DESCARTADOS = "Hay pedidos de ShippyPro sin fecha válida: no se cierra ninguna fila ni se marca ningún envío hasta que se resuelvan";
    static final String AVISO_SIN_ENVIOS = "No se pudieron leer los envíos de ShippyPro: por ahora no se marcan envíos ni etiquetas";
    static final String AVISO_SIN_PENDIENTES = "ShippyPro no trae ningún pedido pendiente y aquí quedan filas abiertas: comprueba en ShippyPro si es verdad";
    static final String AVISO_SALIDA = "No se pudo poner la fecha de salida: «Sale hoy» puede no estar al día";
    static final String AVISO_SIMULADOR = "No se pudo leer el Simulador: sus líneas pueden no estar al día";
    static final String AVISO_SIMULADOR_ALTA = "Un pedido del Simulador no se pudo dar de alta";
    static final String AVISO_SIMULADOR_REPETIDO = "Hay un IMEI repetido en el Simulador: corrígelo en la hoja";
    static final String AVISO_RESERVAS = "No se pudieron hacer las reservas de IMEI: puede haber filas sin móvil reservado";
    /** Lo que la lectura deja en su mensaje y pide hacer algo o es un fallo → el texto fijo de la pildora, en este orden. Lo normal
     *  («N filas reabiertas») no esta, para que la pildora no se quede en ambar. */
    private static final Map<String, String> AVISOS_LECTURA = avisosLectura();
    static final String MOTIVO_NSYS_RECHAZADO = "La última exportación de NSYS no se pudo aceptar";
    static final String MOTIVO_NSYS_ERROR = "No se pudo leer la última exportación de NSYS";
    static final String SHIPPYPRO = "SHIPPYPRO";
    static final String NSYS = "NSYS";
    static final String HISTORICO = "HISTORICO";
    static final String PENDIENTE = "PENDIENTE";
    static final String ENVIADA = "ENVIADA";
    static final String NO_PENDIENTE = "NO_PENDIENTE";
    /** Cuantos dias hacia atras (por FECHA) miran las filas de ShippyPro ya cerradas para saber que IMEI estan ya puestos. */
    static final int DIAS_PUESTOS = 60;

    private final FilasDAO dao;
    private final NsysDAO nsysDao;
    private final TallerNsys taller;
    private final Clock clock;
    private final CalendarioLaboral calendario;
    /** Ventas · Simulador fase 2: con {@link ParticipanteSimulador#fase2()} las filas del Simulador salen editables. */
    private final ParticipanteSimulador participante;

    @Autowired
    public VistaFilas(FilasDAO dao, NsysDAO nsysDao, TallerNsys taller, CalendarioLaboral calendario,
                      ObjectProvider<ParticipanteSimulador> participante) {
        this(dao, nsysDao, taller, Clock.system(ImportadorNsys.MADRID), calendario,
                participante.getIfAvailable(() -> ParticipanteSimulador.NINGUNO));
    }

    VistaFilas(FilasDAO dao, NsysDAO nsysDao, TallerNsys taller, Clock clock) {
        this(dao, nsysDao, taller, clock, null);
    }

    VistaFilas(FilasDAO dao, NsysDAO nsysDao, TallerNsys taller, Clock clock, CalendarioLaboral calendario) {
        this(dao, nsysDao, taller, clock, calendario, ParticipanteSimulador.NINGUNO);
    }

    VistaFilas(FilasDAO dao, NsysDAO nsysDao, TallerNsys taller, Clock clock, CalendarioLaboral calendario,
               ParticipanteSimulador participante) {
        this.dao = dao;
        this.nsysDao = nsysDao;
        this.taller = taller;
        this.clock = clock;
        this.calendario = calendario;
        this.participante = participante;
    }

    /** Sin {@code buscar}: las del periodo (por defecto, el ultimo mes hasta hoy) y las vivas. Con {@code buscar}: las 500 mas
     *  recientes de todo el historico que lo contienen. */
    public ListaFilas filas(LocalDate desde, LocalDate hasta, String buscar) {
        return filas(desde, hasta, buscar, false);
    }

    /** Como {@link #filas(LocalDate, LocalDate, String)}; con {@code simulador} trae solo las lineas del Simulador. */
    public ListaFilas filas(LocalDate desde, LocalDate hasta, String buscar, boolean simulador) {
        String texto = buscar == null ? "" : buscar.strip();
        if (texto.isEmpty()) {
            LocalDate fin = hasta != null ? hasta : LocalDate.now(clock);
            LocalDate inicio = desde != null ? desde : fin.minusMonths(1);
            return new ListaFilas(vistas(simulador ? dao.delPeriodo(inicio, fin, true) : dao.delPeriodo(inicio, fin)), false);
        }
        List<FilaPedido> encontradas = new ArrayList<>(simulador ? dao.buscar(texto, TOPE_BUSQUEDA, true) : dao.buscar(texto, TOPE_BUSQUEDA));
        boolean hayMas = encontradas.size() > TOPE_BUSQUEDA;
        if (hayMas) encontradas.remove(0); // en orden de hoja: la primera es la mas antigua
        return new ListaFilas(vistas(encontradas), hayMas);
    }

    /** La fila releida con su aviso. */
    public Optional<FilaVista> fila(int id) {
        return dao.porId(id).map(f -> vistas(List.of(f)).get(0));
    }

    /** Los candidatos de una fila; {@code Optional.empty()} si la fila no existe, lista vacia si es del historico o su SKU no lo conoce el maestro. */
    public Optional<List<Recomendador.Candidato>> recomendados(int id) {
        Optional<FilaPedido> encontrada = dao.porId(id);
        if (encontrada.isEmpty()) return Optional.empty();
        FilaPedido f = encontrada.get();
        if (HISTORICO.equals(f.origen()) || f.canal() == null) return Optional.of(List.of());
        AceptaSku acepta = new AceptaSku(nsysDao.productosPorSkuDeCanal(AceptaSku.conVariantes(Set.of(texto(f.sku())))));
        Aceptacion ac = acepta.para(f.canal(), f.sku());
        if (ac == null) return Optional.of(List.of());
        String propia = f.imei() == null || f.imei().isBlank() ? null : NsysDAO.claveCruce(f.imei());
        Set<String> yaPuestos = new LinkedHashSet<>();
        for (String clave : puestos(dao.shippyProConImeiDesde(desdePuestos())).keySet())
            if (!clave.equals(propia)) yaPuestos.add(clave);
        // Los reservados para otras filas no se proponen (25/11); el de esta fila sale el primero.
        String reservada = f.imeiReservado() == null || f.imeiReservado().isBlank() ? null : NsysDAO.claveCruce(f.imeiReservado());
        for (Map.Entry<Integer, String> r : dao.reservasVivas().entrySet())
            if (r.getKey() != id) yaPuestos.add(NsysDAO.claveCruce(r.getValue()));
        return Optional.of(Recomendador.de(ac, f.canal(), nsysDao.enEmpresa(), taller.valedorDeTodos(),
                nsysDao.trabajosAbiertos(), yaPuestos, reservada));
    }

    private static String texto(String sku) {
        return sku == null ? "" : sku;
    }

    private LocalDate desdePuestos() {
        return LocalDate.now(clock).minusDays(DIAS_PUESTOS);
    }

    /** El estado de una fila (spec §6 bis): HISTORICO, ENVIADA, NO_PENDIENTE o PENDIENTE. */
    static String estado(FilaPedido f) {
        if (HISTORICO.equals(f.origen())) return HISTORICO;
        if (f.enviada()) return ENVIADA;
        return f.viva() ? PENDIENTE : NO_PENDIENTE;
    }

    /** De las filas de ShippyPro con IMEI, las que dejan «ya puesto» su movil: las pendientes y las no pendientes, y las enviadas
     *  mientras NSYS no da el movil por vendido. Una cancelada ({@link Marca#cancelada}) no:
     *  su IMEI esta libre. IMEI (clave de cruce) -> ids de esas filas. */
    private Map<String, Set<Integer>> puestos(List<FilaPedido> filas) {
        return puestos(filas, nsysDao, dao);
    }

    /** {@link #puestos(List, NsysDAO)} sin las filas de una venta deshecha ({@link FilasDAO#devueltasTrasPonerlas}, 0.9.53): el
     *  cliente devolvio el movil y no se ha vuelto a vender, asi que esa fila ya no lo tiene «puesto». */
    static Map<String, Set<Integer>> puestos(List<FilaPedido> filas, NsysDAO nsysDao, FilasDAO dao) {
        List<Integer> conImei = new ArrayList<>();
        for (FilaPedido f : filas) if (f.imei() != null && !f.imei().isBlank() && !HISTORICO.equals(estado(f))) conImei.add(f.id());
        Set<Integer> devueltas = conImei.isEmpty() ? Set.of() : dao.devueltasTrasPonerlas(conImei);
        if (devueltas.isEmpty()) return puestos(filas, nsysDao);
        return puestos(filas.stream().filter(f -> !devueltas.contains(f.id())).toList(), nsysDao);
    }

    /** {@link #puestos(List)} con el espejo de NSYS dado: tambien lo usa la pasada de reservas ({@link Reservas}), con las filas de
     *  {@link FilasDAO#shippyProConImeiDesde} desde {@link #DIAS_PUESTOS} dias atras. */
    static Map<String, Set<Integer>> puestos(List<FilaPedido> filas, NsysDAO nsysDao) {
        Set<String> deEnviadas = new LinkedHashSet<>();
        for (FilaPedido f : filas)
            if (ENVIADA.equals(estado(f)) && f.imei() != null && !f.imei().isBlank()) deEnviadas.add(f.imei());
        Map<String, MovilNsys> moviles = new HashMap<>();
        if (!deEnviadas.isEmpty())
            for (MovilNsys m : nsysDao.porImeis(deEnviadas)) moviles.putIfAbsent(NsysDAO.claveCruce(m.imeiSn()), m);
        Map<String, Set<Integer>> puestos = new HashMap<>();
        for (FilaPedido f : filas) {
            if (f.imei() == null || f.imei().isBlank()) continue;
            String estado = estado(f);
            if (HISTORICO.equals(estado)) continue;
            // En el Simulador, el IMEI tecleado en la hoja es la venta: ahi la marca no lo deja libre.
            if (!SincroSimulador.ORIGEN.equals(f.origen()) && Marca.cancelada(f.marca())) continue;
            String clave = NsysDAO.claveCruce(f.imei());
            if (ENVIADA.equals(estado)) {
                MovilNsys m = moviles.get(clave);
                if (m != null && m.estado() == EstadoMovil.VENDIDO) continue;
            }
            puestos.computeIfAbsent(clave, k -> new LinkedHashSet<>()).add(f.id());
        }
        return puestos;
    }

    /** Las vistas (con su aviso) de unas filas ya leidas, para quien las necesite fuera de Pedidos (1.2.0: el aviso de las reservas en Stock). */
    public List<FilaVista> vistasDe(List<FilaPedido> filas) {
        return vistas(filas);
    }

    private List<FilaVista> vistas(List<FilaPedido> filas) {
        // Una sola carga para todas: las pendientes, las no pendientes y las enviadas con IMEI picado o, sin el, reservado (1.1.0), llevan aviso.
        Set<String> imeis = new LinkedHashSet<>();
        Set<String> skus = new LinkedHashSet<>();
        for (FilaPedido f : filas) {
            String imei = imeiAviso(f);
            if (imei == null) continue;
            imeis.add(imei);
            if (f.sku() != null) skus.add(f.sku());
        }
        Map<String, MovilNsys> moviles = new HashMap<>();
        Map<String, List<TrabajoAbierto>> trabajos = Map.of();
        Function<MovilNsys, LoQueVale.Valor> vale = m -> null;
        Map<String, Set<Integer>> puestos = Map.of();
        AceptaSku acepta = null;
        if (!imeis.isEmpty()) {
            for (MovilNsys m : nsysDao.porImeis(imeis)) moviles.putIfAbsent(NsysDAO.claveCruce(m.imeiSn()), m);
            trabajos = nsysDao.trabajosAbiertos(imeis);
            vale = taller.valedor(imeis);
            // Sobre todas las filas de ShippyPro con ese IMEI, no solo las de la pagina.
            puestos = puestos(dao.shippyProConImei(imeis, desdePuestos()));
            acepta = new AceptaSku(nsysDao.productosPorSkuDeCanal(AceptaSku.conVariantes(skus)));
        }
        Set<LocalDate> festivos = null; // se leen una sola vez, y solo si hay alguna fila web con fecha de salida
        // Fase 2: de las filas del Simulador, solo las que sigue el ERP se editan (una sola consulta para todas).
        Set<Integer> simuladorSeguidas = Set.of();
        if (participante.fase2()) {
            List<Integer> delSimulador = new ArrayList<>();
            for (FilaPedido f : filas) if (SincroSimulador.ORIGEN.equals(f.origen())) delSimulador.add(f.id());
            if (!delSimulador.isEmpty()) simuladorSeguidas = participante.seguidas(delSimulador);
        }
        List<FilaVista> vistas = new ArrayList<>();
        for (FilaPedido f : filas) {
            AvisoImei aviso = null;
            String imeiAviso = imeiAviso(f);
            if (imeiAviso != null) {
                String clave = NsysDAO.claveCruce(imeiAviso);
                MovilNsys m = moviles.get(clave);
                LoQueVale.Valor v = m == null ? null : vale.apply(m);
                Aceptacion ac = f.canal() == null ? null : acepta.para(f.canal(), f.sku());
                // Otra fila (no esta) con el mismo movil picado; la reserva de esta fila no cuenta.
                boolean enOtraFila = puestos.getOrDefault(clave, Set.of()).stream().anyMatch(id -> id != f.id());
                aviso = AvisoImei.de(ac, f.canal(), m, v, trabajos.getOrDefault(clave, List.of()), enOtraFila);
            }
            String estado = estado(f);
            // Validada: una persona dio por bueno el aviso de SKU de ESTE IMEI; con otro IMEI, o si el aviso ya no es de SKU, no vale.
            boolean validada = aviso != null && f.validadaImei() != null && f.validadaImei().equals(f.imei()) && aviso.esDeSku();
            String motivoValidado = validada ? aviso.motivo() : null;
            if (validada) aviso = new AvisoImei(AvisoImei.OK, null, aviso.skuMovil(), aviso.caja(),
                    aviso.detalle() == null ? null : aviso.detalle().validado());
            LocalDate salidaDesde = null;
            if (f.fechaSalida() != null && f.canal() != null && f.canal().esWeb() && !HISTORICO.equals(f.origen())) {
                if (festivos == null) festivos = calendario == null ? Set.of() : calendario.festivos();
                // La fecha del pedido en ShippyPro (FECHA_COMPRA), la misma de la que sale el limite; FECHA (cuando lo vio el ERP)
                // solo si falta.
                LocalDate pedido = f.fechaCompra() != null ? f.fechaCompra() : f.fecha();
                salidaDesde = FechaSalida.desde(f.canal(), pedido, festivos);
            }
            vistas.add(new FilaVista(f.id(), f.fecha(), f.plataforma(), f.sku(), f.imei(), f.pedido(), f.fechaCompra(), estado,
                    !HISTORICO.equals(estado) && (!SincroSimulador.ORIGEN.equals(f.origen()) || simuladorSeguidas.contains(f.id())), f.envioFecha(), f.transportista(), f.seguimiento(),
                    f.impresaEn(), f.tieneEtiqueta(),
                    aviso == null ? null : aviso.nivel(), aviso == null ? null : aviso.motivo(),
                    aviso == null ? null : aviso.skuMovil(), aviso == null ? null : aviso.caja(), canal(f), f.faltaEnviarEn(), f.sincronizadaEn(),
                    f.marca(), f.marcaNota(), f.marcaEn(), f.marcaPor(), f.asociadaEn(), f.asociadaOrigen(),
                    validada ? f.validadaEn() : null, validada ? f.validadaPor() : null, motivoValidado, f.fechaSalida(), f.pais(), salidaDesde,
                    aviso == null ? null : aviso.detalle(), f.imeiReservado(), f.reservadaEn()));
        }
        return vistas;
    }

    /** El canal de la fila: el guardado en las de ShippyPro; en el historico (sin canal en la base) se deduce de la plataforma. */
    static String canal(FilaPedido f) {
        Canal c = HISTORICO.equals(f.origen()) ? Canal.deHistorico(f.plataforma()) : f.canal();
        return c == null ? null : c.name();
    }

    /** El IMEI del que se calcula el aviso (1.1.0): el picado; sin el, el reservado. Null si la fila no lleva aviso: solo las de
     *  ShippyPro pendientes, no pendientes y enviadas (en una impresa el aviso solo informa, 0.9.46.2; la web no la cuenta en «no
     *  cuadran» ni deja validarla). */
    static String imeiAviso(FilaPedido f) {
        String estado = estado(f);
        if (!PENDIENTE.equals(estado) && !NO_PENDIENTE.equals(estado) && !ENVIADA.equals(estado)) return null;
        if (f.imei() != null && !f.imei().isBlank()) return f.imei();
        return f.imeiReservado() == null || f.imeiReservado().isBlank() ? null : f.imeiReservado();
    }

    /** ShippyPro y NSYS, en este orden. Un ERROR enseña un motivo fijo: su texto puede llevar datos internos. */
    public List<FuenteVista> fuentes() {
        LocalDateTime ahora = LocalDateTime.now(clock);
        Optional<LecturaGuardada> buena = dao.ultimaLectura(Set.of(LecturaFilas.OK));
        Optional<LecturaGuardada> ultima = dao.ultimaLectura(Set.of(LecturaFilas.OK, LecturaFilas.ERROR, LecturaFilas.RECHAZADA));
        LocalDateTime cuando = buena.map(LecturaGuardada::fin).orElse(null);
        // Motivos fijos y en lenguaje de usuario: el mensaje guardado puede nombrar ajustes o llevar datos internos.
        String motivo = ultima.map(l -> switch (l.resultado()) {
            case LecturaFilas.ERROR -> MOTIVO_ERROR;
            case LecturaFilas.RECHAZADA -> MOTIVO_RECHAZADA;
            default -> null;
        }).orElse(null);
        FuenteVista shippyPro = new FuenteVista(SHIPPYPRO, cuando, ultima.map(LecturaGuardada::resultado).orElse(null),
                buena.map(LecturaGuardada::filas).orElse(0), buena.map(LecturaGuardada::skuDesconocidos).orElse(null), motivo,
                AvisoNsys.nivel(cuando, ahora), avisoDeLectura(ultima));
        return List.of(shippyPro, nsys(ahora));
    }

    private static Map<String, String> avisosLectura() {
        Map<String, String> avisos = new LinkedHashMap<>();
        avisos.put(LecturaFilas.AVISO_DESCARTADOS, AVISO_DESCARTADOS);
        avisos.put(LecturaFilas.AVISO_SIN_ENVIOS, AVISO_SIN_ENVIOS);
        avisos.put(LecturaFilas.AVISO_SIN_PENDIENTES, AVISO_SIN_PENDIENTES);
        avisos.put(LecturaFilas.AVISO_RESERVAS, AVISO_RESERVAS);
        avisos.put(LecturaFilas.AVISO_SALIDA, AVISO_SALIDA);
        avisos.put(LecturaSimulador.AVISO, AVISO_SIMULADOR);
        avisos.put(LecturaSimulador.AVISO_ALTA, AVISO_SIMULADOR_ALTA);
        avisos.put(LecturaSimulador.AVISO_IMEI_REPETIDO, AVISO_SIMULADOR_REPETIDO);
        return avisos;
    }

    /** Los textos fijos ({@link #AVISOS_LECTURA}) de lo que fallo o hay que mirar aunque la ultima lectura fuera buena, separados por
     *  «; », o null si no hay ninguno; el mensaje guardado lleva numeros de pedido y no sale. Con ERROR o RECHAZADA ya habla el motivo. */
    private static String avisoDeLectura(Optional<LecturaGuardada> ultima) {
        if (ultima.isEmpty() || !LecturaFilas.OK.equals(ultima.get().resultado()) || ultima.get().mensaje() == null) return null;
        String m = ultima.get().mensaje();
        List<String> avisos = new ArrayList<>();
        AVISOS_LECTURA.forEach((guardado, texto) -> { if (m.contains(guardado)) avisos.add(texto); });
        return avisos.isEmpty() ? null : String.join("; ", avisos);
    }

    /** NSYS con la regla de {@code StockTelefonosController.estado()}: la ultima buena y el fallo posterior, si lo hay; aqui con motivos fijos. */
    private FuenteVista nsys(LocalDateTime ahora) {
        Optional<Importacion> ok = nsysDao.ultimaImportacion(ImportadorNsys.ACTUAL, Set.of(ImportadorNsys.OK));
        Optional<Importacion> fallo = nsysDao.ultimaImportacion(ImportadorNsys.ACTUAL,
                Set.of(ImportadorNsys.RECHAZADO, ImportadorNsys.ERROR));
        LocalDateTime ultima = ok.map(Importacion::fechaExportacion).orElse(null);
        boolean falloReciente = fallo.isPresent() && (ultima == null || fallo.get().fechaExportacion().isAfter(ultima));
        String resultado = falloReciente ? fallo.get().resultado() : ok.map(Importacion::resultado).orElse(null);
        String motivo = !falloReciente ? null
                : ImportadorNsys.ERROR.equals(fallo.get().resultado()) ? MOTIVO_NSYS_ERROR : MOTIVO_NSYS_RECHAZADO;
        return new FuenteVista(NSYS, ultima, resultado, ok.map(Importacion::filas).orElse(0), null, motivo,
                AvisoNsys.nivel(ultima, ahora), null);
    }
}
