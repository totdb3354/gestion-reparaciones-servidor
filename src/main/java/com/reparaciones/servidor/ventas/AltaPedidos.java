package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.nsys.ImportadorNsys;
import com.reparaciones.servidor.nsys.NsysDAO;
import com.reparaciones.servidor.pedidos.AceptaSku;
import com.reparaciones.servidor.pedidos.Canal;
import com.reparaciones.servidor.pedidos.FilaPedido;
import com.reparaciones.servidor.pedidos.FilasDAO;
import com.reparaciones.servidor.pedidos.SincroSimulador;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/** Ventas · Simulador fase 2, entrega 2: el ERP crea y edita pedidos del «Registro actividad». Cada fila de la hoja que crea el ERP
 *  es una Venta_fila (CREAR: la escribe el volcador); cada móvil es además una Pedido_fila del Simulador (canal y origen SIMULADOR,
 *  PLATAFORMA = cliente), que reserva un móvil desde que existe, y su Venta_linea. Solo se tocan pedidos creados en el ERP, sin
 *  facturar ni cancelar; una línea con el OK (del ERP o de la hoja) no se quita. */
@Service
public class AltaPedidos {

    private static final Logger log = LoggerFactory.getLogger(AltaPedidos.class);

    static final String MSG_CLIENTE = "Falta el cliente";
    static final String MSG_CLIENTE_EXCLUIDO = "Los pedidos de ese cliente llegan solos de su hoja";
    static final String MSG_SIN_LINEAS = "Añade al menos una línea";
    static final String MSG_CANTIDAD = "La cantidad va de 1 a 50";
    static final String MSG_SIN_SKU = "Falta el SKU de una línea";
    static final String MSG_SKU_DESCONOCIDO = "El SKU %s no es un móvil ni un complemento";
    static final String MSG_SKU_MAESTRO = "El maestro no conoce el SKU %s";
    static final String MSG_NO_EXISTE = "No existe ese pedido";
    static final String MSG_CANCELADO = "Ese pedido está cancelado";
    static final String MSG_NO_ERP = "Solo se editan los pedidos creados en el ERP";
    static final String MSG_CON_OK = "Esa línea ya tiene el OK: no se quita";
    static final String MSG_CON_IMEI = "Quita antes el IMEI de la línea";
    static final String MSG_MOVIL_FIJO = "Para cambiar el SKU de un móvil, quítalo y añade otro";
    static final String MSG_COMPLEMENTO_A_MOVIL = "Para cambiar un complemento por un móvil, quítalo y añade el móvil";
    static final String MSG_LINEA_NO_ESTA = "Esa línea ya no está en el pedido: vuelve a cargarlo";
    static final String MSG_LINEA_REPETIDA = "Una línea viene dos veces";
    static final String MSG_SIN_LECTURA = "Aún no se ha leído el Simulador: prueba en un minuto";
    static final String MSG_NUMERO_OCUPADO = "No se pudo dar un número al pedido: prueba otra vez";
    static final String MSG_PEDIDO_CAMBIADO = "El pedido ha cambiado mientras tanto: vuelve a cargarlo";

    static final int MAX_CANTIDAD = 50;
    /** Intentos de crear un pedido si otro se queda a la vez con el mismo número (choque de clave única). */
    static final int INTENTOS_NUMERO = 3;
    /** Números ocupados que se saltan como mucho al buscar uno libre. */
    static final int SALTOS_MAX = 1000;
    static final String ORIGEN_ERP = "ERP";

    private final VentasDAO dao;
    private final FilasDAO filasDao;
    private final NsysDAO nsysDao;
    private final SincroVentas sincro;
    private final AjustesVentas ajustes;
    private final TransactionTemplate transaccion;
    private final Clock clock;

    @Autowired
    public AltaPedidos(VentasDAO dao, FilasDAO filasDao, NsysDAO nsysDao, SincroVentas sincro, AjustesVentas ajustes,
                       PlatformTransactionManager transacciones) {
        this(dao, filasDao, nsysDao, sincro, ajustes, transacciones, Clock.system(ImportadorNsys.MADRID));
    }

    AltaPedidos(VentasDAO dao, FilasDAO filasDao, NsysDAO nsysDao, SincroVentas sincro, AjustesVentas ajustes,
                PlatformTransactionManager transacciones, Clock clock) {
        this.dao = dao;
        this.filasDao = filasDao;
        this.nsysDao = nsysDao;
        this.sincro = sincro;
        this.ajustes = ajustes;
        this.transaccion = new TransactionTemplate(transacciones);
        this.transaccion.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        // siempre una transaccion propia: si quien llama tuviera la suya, el choque la dejaria marcada para deshacer y el reintento
        // no valdria
        this.transaccion.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** Una línea validada: SKU sin espacios alrededor, cantidad 1..50 y si es un móvil (si no, un complemento). */
    private record Pedida(String sku, int cantidad, boolean movil) {}

    /** Un pedido del ERP que se puede tocar, ya bloqueado: sus Venta_fila y el estado de sus Venta_linea (por ID_FILA). */
    private record Editable(int idVenta, String orderId, String cliente, List<VentaFila> filas, Map<Integer, EstadoLinea> lineas) {
        Map<Integer, VentaFila> vivas() {
            Map<Integer, VentaFila> r = new LinkedHashMap<>();
            for (VentaFila f : filas) if (viva(f)) r.put(f.idVFila(), f);
            return r;
        }
    }

    // ------------------------------------------------------------------------------------------------------------ crear

    /** Crea el pedido (ORIGEN ERP, fecha de hoy en Madrid), sus Pedido_fila (móviles, POSICION 1..n), sus Venta_linea y sus
     *  Venta_fila en CREAR (móviles primero en el orden del formulario, complementos al final). Order id = el mayor numérico de la
     *  hoja, de Venta_pedido o de los PEDIDO del Simulador en Pedido_fila, más uno, saltando los que ya tenga otro pedido. Cada
     *  intento va en su transacción (READ_COMMITTED): si otro se queda a la vez con el número, se deshace entero y se prueba con
     *  el siguiente (hasta {@link #INTENTOS_NUMERO} veces). Devuelve su ID_VENTA y su orderId. */
    public Creado crear(String cliente, List<LineaPedidoVenta> lineas, Integer idUsu) {
        String c = cliente(cliente);
        List<Pedida> pedidas = validar(lineas);
        LocalDateTime ahora = LocalDateTime.now(clock);
        int[] ultimoProbado = {0};
        for (int intento = 1; ; intento++) {
            try {
                return transaccion.execute(st -> crearCon(c, pedidas, idUsu, ahora, ultimoProbado));
            } catch (DuplicateKeyException e) {
                if (intento >= INTENTOS_NUMERO) {
                    log.warn("Ventas: {} choques seguidos al numerar un pedido del ERP", intento);
                    throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_NUMERO_OCUPADO);
                }
                log.info("Ventas: otro pedido se quedó a la vez con el número; se prueba con el siguiente (intento {})", intento + 1);
            }
        }
    }

    /** El pedido creado: su ID_VENTA (no cambia) y el Order id con el que se creó (el volcador lo puede renumerar). */
    public record Creado(int idVenta, String orderId) {}

    private Creado crearCon(String cliente, List<Pedida> pedidas, Integer idUsu, LocalDateTime ahora, int[] ultimoProbado) {
        int numero = siguienteNumero(ultimoProbado[0] + 1);
        ultimoProbado[0] = numero;
        String orderId = String.valueOf(numero);
        LocalDate hoy = ahora.toLocalDate();
        int idVenta = dao.crearPedidoErp(orderId, cliente, hoy, idUsu, ahora);
        int moviles = anadir(idVenta, orderId, cliente, pedidas, 1, 1, Map.of(), idUsu, ahora);
        log.info("Ventas: pedido del ERP creado (ID_VENTA {}, {} móvil(es), {} fila(s) de complemento)", idVenta, moviles,
                pedidas.stream().filter(p -> !p.movil()).count());
        return new Creado(idVenta, orderId);
    }

    /** El primer número libre desde max(hoja, Venta_pedido, Pedido_fila del Simulador) + 1 (y nunca por debajo de {@code minimo}). */
    private int siguienteNumero(int minimo) {
        OptionalInt hoja = sincro.ultimoMayorOrderId();
        if (hoja.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_SIN_LECTURA);
        int base = Math.max(hoja.getAsInt(), Math.max(dao.mayorOrderIdNumerico().orElse(0), dao.mayorPedidoSimuladorNumerico().orElse(0)));
        int n = Math.max(base + 1, minimo);
        for (int i = 0; i < SALTOS_MAX; i++, n++) {
            String s = String.valueOf(n);
            // ID_VENTA 0 no existe: cualquier Pedido_fila del Simulador con ese PEDIDO lo ocupa
            if (dao.idVentaDe(s).isEmpty() && !dao.pedidoSimuladorDeOtro(s, 0)) return n;
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_NUMERO_OCUPADO);
    }

    // ------------------------------------------------------------------------------------------------------------ editar

    /** Aplica la lista deseada a un pedido del ERP sin facturar: las que no vienen se quitan (solo sin OK), las nuevas se crean
     *  detrás de las que hay (ORDEN y POSICION siguientes, nunca reutilizadas), los complementos con SKU o cantidad distintos se
     *  cambian. Un móvil existente con SKU o cantidad distintos → 400. Una ya quitada (BORRAR) que venga se ignora. Todo se
     *  comprueba antes de escribir nada. Si deja sin líneas un pedido nunca escrito en la hoja, se cancela y suelta su número
     *  (Important-2). Devuelve su ID_VENTA (para leer la vista aunque cambie de número). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int editar(String orderId, List<LineaPedidoVenta> lineas, Integer idUsu) {
        if (lineas == null || lineas.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_SIN_LINEAS);
        LocalDateTime ahora = LocalDateTime.now(clock);
        Editable p = editable(orderId);
        Map<Integer, VentaFila> vivas = p.vivas();
        // Minor-4: una ya quitada (BORRAR) que la web devuelve (la vista enseña las atascadas con porBorrar) se ignora: sigue quitada
        Set<Integer> porBorrar = new HashSet<>();
        for (VentaFila f : p.filas()) if (f.estado() == VentaFila.EstadoFila.BORRAR) porBorrar.add(f.idVFila());
        Set<Integer> vienen = new HashSet<>();
        List<LineaPedidoVenta> nuevas = new ArrayList<>();
        Map<Integer, Pedida> cambios = new LinkedHashMap<>();
        for (LineaPedidoVenta l : lineas) {
            if (l == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_SIN_SKU);
            if (l.idVFila() == null) {
                nuevas.add(l);
                continue;
            }
            if (porBorrar.contains(l.idVFila())) continue;
            VentaFila f = vivas.get(l.idVFila());
            if (f == null) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_LINEA_NO_ESTA);
            if (!vienen.add(f.idVFila())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_LINEA_REPETIDA);
            String sku = l.sku() == null ? null : l.sku().strip();
            if (f.esMovil()) {
                if (sku == null || !sku.equalsIgnoreCase(f.sku().strip()) || !Objects.equals(l.cantidad(), f.cantidad()))
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_MOVIL_FIJO);
                continue;
            }
            Pedida d = validar(l);
            // como se guarda (recortado), sin distinguir mayusculas: no se pide a la hoja un cambio que no cambia nada
            if (VentasDAO.corta(d.sku(), VentasDAO.ANCHO_SKU).equalsIgnoreCase(f.sku()) && d.cantidad() == f.cantidad()) continue;
            if (d.movil()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_COMPLEMENTO_A_MOVIL);
            cambios.put(f.idVFila(), d);
        }
        List<Pedida> anadidas = nuevas.isEmpty() ? List.of() : validar(nuevas);
        List<VentaFila> quitar = new ArrayList<>();
        Set<Integer> picados = null;
        for (VentaFila f : vivas.values()) {
            if (vienen.contains(f.idVFila())) continue;
            if (picados == null && f.esMovil()) picados = conImeiPicado(p.orderId());
            exigirSinOk(f, p.lineas(), picados);
            quitar.add(f);
        }

        for (VentaFila f : quitar) quitarFila(f, ahora);
        for (var c : cambios.entrySet()) dao.quererCambiar(c.getKey(), c.getValue().sku(), c.getValue().cantidad(), ahora);
        int moviles = 0;
        if (!anadidas.isEmpty()) {
            int orden = p.filas().stream().mapToInt(VentaFila::orden).max().orElse(0) + 1;
            int posicion = mayorPosicion(p.orderId()) + 1;
            // el orden por SKU que contara la hoja: los moviles de ese SKU que siguen en el pedido (sin los quitados) y despues los
            // nuevos; las huellas de la lectura no cuentan las lineas quitadas (SincroVentas)
            Set<Integer> quitadas = new HashSet<>();
            for (VentaFila f : quitar) quitadas.add(f.idVFila());
            Map<String, Integer> ordenSku = new HashMap<>();
            for (VentaFila f : vivas.values())
                if (f.esMovil() && !quitadas.contains(f.idVFila())) ordenSku.merge(clave(f.sku()), 1, Integer::sum);
            moviles = anadir(p.idVenta(), p.orderId(), p.cliente(), anadidas, orden, posicion, ordenSku, idUsu, ahora);
        }
        log.info("Ventas: pedido del ERP editado (ID_VENTA {}: {} quitada(s), {} cambiada(s), {} móvil(es) y {} complemento(s) nuevos)",
                p.idVenta(), quitar.size(), cambios.size(), moviles, anadidas.size() - moviles);
        if (anadidas.isEmpty()) {
            Set<Integer> quitadas = new HashSet<>();
            for (VentaFila f : quitar) quitadas.add(f.idVFila());
            soltarSiQuedaVacio(p, quitadas, ahora);
        }
        return p.idVenta();
    }

    // ------------------------------------------------------------------------------------------------------------ quitar y cancelar

    /** Quita una línea sin OK ni IMEI picado (409 si lo tiene: «Quita antes el IMEI de la línea»): la deja en BORRAR (CREAR o
     *  EN_HOJA). Cuando el volcador la da por borrada, la Pedido_fila del móvil se cierra conservando el IMEI que tenga (solo
     *  CERRADA_EN; con el control de arriba, normalmente ninguno) y la pasada de reservas suelta su reserva (Reservas: una fila
     *  del Simulador cerrada sin IMEI se suelta como CANCELADA). Una ya quitada no hace nada, salvo si su borrado quedó en
     *  conflicto o en error final: se vuelve a pedir desde cero (con los mismos controles). Quitar la última de un pedido nunca escrito
     *  en la hoja lo cancela y suelta su número (Important-2). Devuelve su ID_VENTA (para leer la vista aunque cambie de número). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int quitar(String orderId, int idVFila, Integer idUsu) {
        LocalDateTime ahora = LocalDateTime.now(clock);
        Editable p = editable(orderId);
        VentaFila f = p.filas().stream().filter(x -> x.idVFila() == idVFila).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_LINEA_NO_ESTA));
        // una ya quitada no hace nada, salvo si su borrado en la hoja quedó en conflicto o en error final: se vuelve a pedir
        if (!viva(f) && !borradoAtascado(f)) return p.idVenta();
        exigirSinOk(f, p.lineas(), f.esMovil() ? conImeiPicado(p.orderId()) : Set.of());
        if (sinMarcaAtascada(f)) {
            // Minor-6: no se encuentra su marca y queda una fila sin marca de su pedido y su SKU (de otro): quitarla otra vez la da
            // por borrada si su marca sigue sin aparecer
            dao.quererBorrarSinMarca(f.idVFila(), ahora);
            log.info("Ventas: línea {} quitada otra vez sin encontrarse su marca (ID_VENTA {})", idVFila, p.idVenta());
            return p.idVenta();
        }
        quitarFila(f, ahora);
        log.info("Ventas: línea {} quitada del pedido del ERP (ID_VENTA {})", idVFila, p.idVenta());
        soltarSiQuedaVacio(p, Set.of(idVFila), ahora);
        return p.idVenta();
    }

    /** Quita todas las líneas sin OK ni IMEI picado; si no queda ninguna, el pedido se cancela (dao.cancelar). Con alguna con el OK
     *  o el IMEI, el pedido sigue con ellas. Devuelve cuántas se quedan por eso: 0 = pedido cancelado. Cancelado sin haber llegado
     *  a la hoja, suelta su número en la misma transacción (Important-2: lápida en el pedido y sus filas). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int cancelar(String orderId, Integer idUsu) {
        LocalDateTime ahora = LocalDateTime.now(clock);
        Editable p = editable(orderId);
        int quitadas = 0, quedan = 0;
        Set<Integer> picados = conImeiPicado(p.orderId());
        for (VentaFila f : p.vivas().values()) {
            if (conOk(f, p.lineas()) || conImei(f, p.lineas(), picados)) {
                quedan++;
                continue;
            }
            quitarFila(f, ahora);
            quitadas++;
        }
        if (quedan == 0) {
            dao.cancelar(p.idVenta(), ahora);
            if (nuncaEscrito(p.filas())) liberarNumero(p);
        }
        log.info("Ventas: cancelar el pedido del ERP (ID_VENTA {}): {} línea(s) quitada(s), {} con el OK{}", p.idVenta(), quitadas,
                quedan, quedan == 0 ? "; cancelado" : "; no se cancela");
        return quedan;
    }

    // ------------------------------------------------------------------------------------------------------------ comun

    /** El pedido, bloqueado (FOR UPDATE) y comprobado: existe (404), no esta cancelado (409), es del ERP (409) y sin facturar (409).
     *  Se bloquea el ID_VENTA del numero pedido y se comprueba que el pedido leido sea ese mismo (si se renumero entre medias, 409). */
    private Editable editable(String orderId) {
        if (orderId == null || orderId.isBlank()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NO_EXISTE);
        Optional<Integer> id = dao.idVentaDe(orderId);
        if (id.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NO_EXISTE);
        dao.bloquearPedido(id.get());
        VentasDAO.Abiertos a = dao.pedido(orderId);
        if (a.pedidos().isEmpty() || a.pedidos().get(0).idVenta() != id.get())
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_PEDIDO_CAMBIADO);
        VentasDAO.PedidoAbierto p = a.pedidos().get(0);
        if (p.cancelado()) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CANCELADO);
        if (!ORIGEN_ERP.equals(p.origen())) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_NO_ERP);
        if (p.facturadoEn() != null) throw new ResponseStatusException(HttpStatus.CONFLICT, VentasSimuladorController.MSG_FACTURADO);
        Map<Integer, EstadoLinea> lineas = new HashMap<>();
        for (VentasDAO.LineaAbierta l : a.lineas().getOrDefault(p.idVenta(), List.of())) lineas.put(l.estado().idFila(), l.estado());
        return new Editable(p.idVenta(), p.orderId(), p.cliente(), dao.filasDeVenta(p.idVenta()), lineas);
    }

    /** Ninguna fila del pedido ha llegado a la hoja (ni EN_HOJA ni con el SKU de la hoja apuntado): como
     *  {@link VentasDAO#pedidosErpPorEscribir}. */
    private static boolean nuncaEscrito(List<VentaFila> filas) {
        return filas.stream().noneMatch(f -> f.estado() == VentaFila.EstadoFila.EN_HOJA || f.skuHoja() != null);
    }

    /** Important-2: un pedido nunca escrito que se queda sin ninguna línea viva ({@code quitadas} eran las últimas) se cancela y
     *  suelta su número, como al cancelarlo: si no, el número seguiría siendo suyo sin retener ya al pedido de un script con él. */
    private void soltarSiQuedaVacio(Editable p, Set<Integer> quitadas, LocalDateTime ahora) {
        if (!nuncaEscrito(p.filas())) return;
        for (VentaFila f : p.filas()) if (viva(f) && !quitadas.contains(f.idVFila())) return;
        dao.cancelar(p.idVenta(), ahora);
        liberarNumero(p);
    }

    /** Suelta el número de un pedido cancelado sin llegar a la hoja (lápida en el pedido y sus filas), en la misma transacción. */
    private void liberarNumero(Editable p) {
        String lapida = dao.liberarNumero(p.idVenta(), p.orderId());
        log.info("Ventas: pedido del ERP cancelado sin llegar al Simulador (ID_VENTA {}): {}", p.idVenta(),
                lapida != null ? "su número queda libre" : "no se pudo soltar su número");
    }

    /** Escrita o por escribir en la hoja (no quitada). */
    private static boolean viva(VentaFila f) {
        return f.estado() == VentaFila.EstadoFila.CREAR || f.estado() == VentaFila.EstadoFila.EN_HOJA;
    }

    /** Quitada, pero su borrado en la hoja está en conflicto o agotó los intentos: no sigue sola. */
    private static boolean borradoAtascado(VentaFila f) {
        return f.estado() == VentaFila.EstadoFila.BORRAR && (f.conflictoEn() != null || f.intentos() >= VentasDAO.MAX_INTENTOS);
    }

    /** Quitada y en error final porque no se encuentra su marca en la hoja (sin conflicto). */
    private static boolean sinMarcaAtascada(VentaFila f) {
        return f.estado() == VentaFila.EstadoFila.BORRAR && f.conflictoEn() == null && f.intentos() >= VentasDAO.MAX_INTENTOS
                && Volcador.MSG_MARCA_PERDIDA.equals(f.ultimoError());
    }

    /** Un móvil con el OK pedido en el ERP o puesto en la hoja; un complemento nunca lo tiene. */
    private static boolean conOk(VentaFila f, Map<Integer, EstadoLinea> lineas) {
        if (!f.esMovil()) return false;
        EstadoLinea e = lineas.get(f.idFila());
        return e != null && (Boolean.TRUE.equals(e.okErp()) || e.okHoja());
    }

    /** Un móvil con IMEI: picado en su Pedido_fila ({@code picados}, por ID_FILA) o puesto en su Venta_linea (L del ERP o de la hoja).
     *  La L lleva un IMEI o una nota («Llega 29», «rev»): solo cuenta un IMEI ({@link SincroSimulador#esImei}); una nota no bloquea. */
    private static boolean conImei(VentaFila f, Map<Integer, EstadoLinea> lineas, Set<Integer> picados) {
        if (!f.esMovil()) return false;
        if (picados != null && picados.contains(f.idFila())) return true;
        EstadoLinea e = lineas.get(f.idFila());
        return e != null && (SincroSimulador.esImei(e.lErp()) || SincroSimulador.esImei(e.lHoja()));
    }

    private static void exigirSinOk(VentaFila f, Map<Integer, EstadoLinea> lineas, Set<Integer> picados) {
        if (conOk(f, lineas)) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CON_OK);
        if (conImei(f, lineas, picados)) throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_CON_IMEI);
    }

    /** Los ID_FILA de las Pedido_fila del Simulador del pedido (vivas o cerradas) con un IMEI picado. */
    private Set<Integer> conImeiPicado(String orderId) {
        Set<Integer> r = new HashSet<>();
        for (FilaPedido f : filasDao.deSimulador(List.of(orderId)))
            if (f.canal() == Canal.SIMULADOR && orderId.equals(f.pedido()) && f.imei() != null && !f.imei().isBlank()) r.add(f.id());
        return r;
    }

    /** Siempre BORRAR, tambien una por crear (el volcador la puede estar escribiendo en ese momento): el volcador la quita de la hoja
     *  si esta, o la da por borrada si no, y solo entonces cierra la Pedido_fila del movil ({@link VentasDAO#borrada}). Mientras, la
     *  Pedido_fila sigue viva y la lectura empareja la fila por su marca: no entra otra (que reservaria otro movil). */
    private void quitarFila(VentaFila f, LocalDateTime ahora) {
        dao.quererBorrar(f.idVFila(), ahora);
    }

    /** Crea las filas de {@code pedidas}: primero los móviles (en su orden; uno por unidad: Pedido_fila desde {@code posicion},
     *  Venta_fila con cantidad 1 y Venta_linea con el orden por SKU siguiente a {@code ordenSku}), después los complementos (una
     *  Venta_fila con su cantidad); ORDEN desde {@code orden}. Devuelve cuántos móviles creó. */
    private int anadir(int idVenta, String orderId, String cliente, List<Pedida> pedidas, int orden, int posicion,
                       Map<String, Integer> ordenSku, Integer idUsu, LocalDateTime ahora) {
        LocalDate hoy = ahora.toLocalDate();
        List<String> moviles = new ArrayList<>();
        for (Pedida p : pedidas) if (p.movil()) for (int i = 0; i < p.cantidad(); i++) moviles.add(p.sku());
        if (!moviles.isEmpty()) {
            List<FilaPedido> nuevas = new ArrayList<>();
            for (int i = 0; i < moviles.size(); i++) nuevas.add(filaSimulador(orderId, cliente, moviles.get(i), posicion + i, hoy));
            filasDao.insertar(nuevas);
            Map<Integer, Integer> idPorPosicion = new HashMap<>();
            for (FilaPedido f : filasDao.deSimulador(List.of(orderId)))
                if (f.canal() == Canal.SIMULADOR && orderId.equals(f.pedido()) && f.posicion() != null) idPorPosicion.put(f.posicion(), f.id());
            Map<String, Integer> cuenta = new HashMap<>(ordenSku);
            for (int i = 0; i < moviles.size(); i++) {
                Integer idFila = idPorPosicion.get(posicion + i);
                if (idFila == null) throw new IllegalStateException("No se releyó una fila nueva del pedido " + idVenta);
                String sku = moviles.get(i);
                dao.crearFila(idVenta, idFila, sku, 1, orden++, idUsu, ahora);
                dao.guardarLinea(idVenta, new VentasDAO.LineaLeida(idFila, sku, cuenta.merge(clave(sku), 1, Integer::sum), null, null),
                        null, false);
            }
        }
        for (Pedida p : pedidas) if (!p.movil()) dao.crearFila(idVenta, null, p.sku(), p.cantidad(), orden++, idUsu, ahora);
        return moviles.size();
    }

    /** Una Pedido_fila nueva del Simulador como las que da de alta la lectura (SincroSimulador.nueva): sin IMEI ni marca. */
    private static FilaPedido filaSimulador(String orderId, String cliente, String sku, int posicion, LocalDate hoy) {
        return new FilaPedido(0, hoy, cliente, sku, null, orderId, hoy, SincroSimulador.ORIGEN, Canal.SIMULADOR, posicion,
                null, null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** La mayor POSICION de las Pedido_fila del Simulador del pedido, vivas o cerradas (0 si no tiene). */
    private int mayorPosicion(String orderId) {
        int r = 0;
        for (FilaPedido f : filasDao.deSimulador(List.of(orderId)))
            if (f.canal() == Canal.SIMULADOR && orderId.equals(f.pedido()) && f.posicion() != null) r = Math.max(r, f.posicion());
        return r;
    }

    /** Clave del orden por SKU, como la huella de la lectura (SincroVentas): sin espacios alrededor y en mayúsculas. */
    private static String clave(String sku) {
        return sku.strip().toUpperCase(Locale.ROOT);
    }

    private String cliente(String cliente) {
        String c = cliente == null ? "" : cliente.strip();
        if (c.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CLIENTE);
        if (!SincroSimulador.FiltroClientes.todosMenos(ajustes.excluidos()).incluye(c))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CLIENTE_EXCLUIDO);
        return c;
    }

    /** Las líneas nuevas: al menos una; cada una con SKU, cantidad 1..50 y móvil (que conozca el maestro) o complemento. */
    private List<Pedida> validar(List<LineaPedidoVenta> lineas) {
        if (lineas == null || lineas.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_SIN_LINEAS);
        List<Pedida> r = new ArrayList<>();
        Set<String> moviles = new LinkedHashSet<>();
        for (LineaPedidoVenta l : lineas) {
            if (l == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_SIN_SKU);
            Pedida p = validar(l);
            r.add(p);
            if (p.movil()) moviles.add(p.sku());
        }
        if (!moviles.isEmpty()) {
            AceptaSku acepta = new AceptaSku(nsysDao.productosPorSkuDeCanal(AceptaSku.conVariantes(moviles)));
            for (String sku : moviles)
                if (acepta.para(Canal.SIMULADOR, sku) == null)
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, String.format(MSG_SKU_MAESTRO, sku));
        }
        return r;
    }

    /** Una línea sin mirar el maestro. */
    private static Pedida validar(LineaPedidoVenta l) {
        String sku = l.sku() == null ? "" : l.sku().strip();
        if (sku.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_SIN_SKU);
        if (l.cantidad() == null || l.cantidad() < 1 || l.cantidad() > MAX_CANTIDAD)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MSG_CANTIDAD);
        if (SincroSimulador.esMovil(sku)) return new Pedida(sku, l.cantidad(), true);
        if (SincroVentas.esComplemento(sku)) return new Pedida(sku, l.cantidad(), false);
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, String.format(MSG_SKU_DESCONOCIDO, sku));
    }
}
