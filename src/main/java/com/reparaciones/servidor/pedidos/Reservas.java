package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.EstadoMovil;
import com.reparaciones.servidor.nsys.LoQueVale;
import com.reparaciones.servidor.nsys.MovilNsys;
import com.reparaciones.servidor.nsys.Normalizacion;
import com.reparaciones.servidor.nsys.NsysDAO;
import com.reparaciones.servidor.nsys.TallerNsys;
import com.reparaciones.servidor.nsys.TrabajoAbierto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** La pasada de reservas de IMEI (spec reserva §5), al final de cada vuelta de {@link LecturaFilas}: 1) resuelve las reservas de
 *  las filas que ya tienen IMEI puesto; 2) suelta las que ya no valen; 3) reparte ({@link Reparto}) un telefono a las filas que
 *  esperan y apunta «sin stock» a las que se quedan sin; 4) (1.8.0, con {@code pedidos.reserva.mejorar}) cambia una reserva que
 *  sigue valiendo a un movil libre de un puesto mejor ({@link #MEJOR_PUESTO}). Motivos para soltar (DETALLE de RESERVA_QUITADA): {@link #CANCELADA},
 *  {@link #MARCADA}, {@link #YA_NO_ESTA}, {@link #CON_ETIQUETA}, {@link #SIN_PICAR} (1.5.3: la fila salio con envio y en 2 dias
 *  laborables nadie pico su IMEI; mientras tanto la reserva espera, porque lo que sale es lo que se pica), {@link #NO_ENCONTRADO},
 *  {@link #PUESTO_EN_OTRA}, {@link #NO_DISPONIBLE}, {@link #NO_VENDIBLE} (1.1.0) y {@link #SIMULADOR_APAGADO}. Las devoluciones del bot ({@code bot.Devoluciones})
 *  siguen el criterio de la 0.9.47: devuelven CANCELADA, MARCADA y SIN_PICAR (y RESERVA_SUSTITUIDA y NO_VENDIBLE (1.1.0); esta ultima queda «sin destino» si NSYS ya le da grado F, FD o RMA o se reparo despues del descuento), dejan YA_NO_ESTA «sin destino» (una persona
 *  comprueba si salio) y no tocan el resto. Cada escritura es una transaccion por fila con la fila bloqueada
 *  ({@link FilasDAO}), para no pisar a una persona que ponga el IMEI a la vez. */
@Service
public class Reservas {

    private static final Logger log = LoggerFactory.getLogger(Reservas.class);

    /** Motivos de RESERVA_QUITADA (DETALLE). «Cancelar móvil» (marca CANCELADO), tambien con envio o con la
     *  etiqueta impresa: el movil no sale ({@link Marca#cancelada}). */
    public static final String CANCELADA = "CANCELADA";
    /** Otra marca (ESPERA_STOCK, EN_REVISION, PENDIENTE_COLOR) sin etiqueta impresa: la fila espera, pero no a ese telefono. */
    public static final String MARCADA = "MARCADA";
    /** «Ya no está en ShippyPro»: la fila se cerro sin envio (y sin «Cancelar móvil»). Puede que el movil saliera igualmente. */
    public static final String YA_NO_ESTA = "YA_NO_ESTA";
    /** Con otra marca y con la etiqueta ya impresa: el movil reservado pudo salir con ella; no se devuelve a stock. */
    public static final String CON_ETIQUETA = "CON_ETIQUETA";
    /** Hasta la 1.5.2: la fila se cerro con envio y sin IMEI y se soltaba la reserva al momento, dando por hecho que salio el
     *  reservado. Desde la 1.5.3 ya no se apunta (la reserva espera al picado, ver {@link #SIN_PICAR}); se queda por los apuntes antiguos. */
    public static final String ENVIADA_SIN_IMEI = "ENVIADA_SIN_IMEI";
    /** El movil esta en una de las cajas de revisar ({@link #CAJAS_REVISAR}): una persona no lo encuentra. */
    public static final String NO_ENCONTRADO = "NO_ENCONTRADO";
    /** El movil ya no esta en la empresa o su estado no es STOCK ni «de pedido» (vendido, de baja, caja que no cuenta). */
    public static final String NO_DISPONIBLE = "NO_DISPONIBLE";
    /** 1.1.0: el grado que vale es F, FD o RMA ({@link EstadoMovil#NO_VENDIBLES}) y el movil esta en stock o, con al-bot, «de pedido»
     *  por el propio descuento del bot: ya no se vende. Para el bot es una salida de reserva: si lo desconto, lo devuelve a su caja,
     *  salvo que la regla de devoluciones lo deje «sin destino» (NSYS ya le da grado F, FD o RMA, o se reparo despues del descuento).
     *  04/12: tambien un ID que no va con su pedido (ID solo con ID): la regla de devoluciones lo devuelve a su caja. 30/12: y lo que no
     *  es Ms en un pedido de Ms. */
    public static final String NO_VENDIBLE = "NO_VENDIBLE";
    /** Sin al-bot, el reservado aparece «de pedido» en «Pedidos realizados»: se vendio por otro lado (Simulador) o lo desconto el bot
     *  cuando al-bot estaba encendido (y se apago despues). No se reserva otra vez ni se devuelve solo: una persona lo comprueba. */
    public static final String EN_PEDIDOS_REALIZADOS = "EN_PEDIDOS_REALIZADOS";
    /** Lo que pudo salir con el pedido (con la etiqueta impresa) o ya esta en «Pedidos realizados» sin al-bot: no se vuelve a reservar
     *  en {@link #DIAS_SALIDOS} dias ({@link FilasDAO#reservasQueSalieron}; desde la 1.5.3, sin lo enviado sin IMEI). */
    static final int DIAS_SALIDOS = 30;
    /** Con la lectura del Simulador apagada (vuelta atras), las reservas de sus filas se sueltan: el movil queda libre. Para el bot es
     *  una salida de reserva (0.9.52): si con {@code pedidos.simulador.al-bot} la habia descontado, la devuelve a su caja. No cuenta
     *  en {@link FilasDAO#reservasQueSalieron}: el movil no salio. */
    public static final String SIMULADOR_APAGADO = "SIMULADOR_APAGADO";
    /** El IMEI reservado se tecleo en otra fila. */
    public static final String PUESTO_EN_OTRA = "PUESTO_EN_OTRA";
    /** 1.5.3: la fila salio con envio y en {@link #DIAS_ESPERA_PICADO} dias laborables nadie pico su IMEI (ni a mano ni el libro de
     *  ventas). Lo que sale es lo que se pica, asi que el reservado no salio. Para el bot es una salida de reserva: lo devuelve a su caja. */
    public static final String SIN_PICAR = "SIN_PICAR";
    /** 1.8.0: la reserva cambia a un movil libre de un puesto mejor (paso 4 de la pasada). El de antes no salio: para el bot es una
     *  salida de reserva y lo devuelve a su caja. */
    public static final String MEJOR_PUESTO = "MEJOR_PUESTO";
    /** 1.5.3: dias laborables que una fila enviada sin IMEI espera a que se pique antes de soltar su reserva. */
    static final int DIAS_ESPERA_PICADO = 2;
    /** Las cajas de NSYS donde una persona deja un movil que no encuentra. */
    static final Set<String> CAJAS_REVISAR = Set.of("Pendiente revisar si hay error de inventario",
            "MV Pendiente revisar si hay error de inventario");

    /** Lo que hizo una pasada: filas reservadas, reservas soltadas, filas que esperan sin telefono que cumpla los criterios y (1.8.0)
     *  reservas cambiadas a un puesto mejor. */
    public record Resumen(int reservadas, int soltadas, int sinStock, int mejoradas) {
        public Resumen(int reservadas, int soltadas, int sinStock) {
            this(reservadas, soltadas, sinStock, 0);
        }
    }

    private final FilasDAO dao;
    private final NsysDAO nsysDao;
    private final TallerNsys taller;

    private final boolean simuladorActivo;
    /** Los festivos para el tope de las filas enviadas sin IMEI (1.5.3); null en las pruebas: sin festivos. */
    private final CalendarioLaboral calendario;
    /** 1.8.0: {@code pedidos.reserva.mejorar}: la pasada cambia una reserva a un movil libre de un puesto mejor (paso 4). */
    private final boolean mejorar;

    /** Para las pruebas: con la lectura del Simulador encendida y sin festivos. */
    public Reservas(FilasDAO dao, NsysDAO nsysDao, TallerNsys taller) {
        this(dao, nsysDao, taller, true, null);
    }

    /** Para las pruebas: sin festivos. */
    public Reservas(FilasDAO dao, NsysDAO nsysDao, TallerNsys taller, boolean simuladorActivo) {
        this(dao, nsysDao, taller, simuladorActivo, null);
    }

    /** Para las pruebas: con la mejora de reservas encendida. */
    public Reservas(FilasDAO dao, NsysDAO nsysDao, TallerNsys taller, boolean simuladorActivo, CalendarioLaboral calendario) {
        this(dao, nsysDao, taller, simuladorActivo, calendario, true);
    }

    @Autowired
    public Reservas(FilasDAO dao, NsysDAO nsysDao, TallerNsys taller,
                    @Value("${pedidos.simulador.activo:false}") boolean simuladorActivo, CalendarioLaboral calendario,
                    @Value("${pedidos.reserva.mejorar:true}") boolean mejorar) {
        this.dao = dao;
        this.nsysDao = nsysDao;
        this.taller = taller;
        this.simuladorActivo = simuladorActivo;
        this.calendario = calendario;
        this.mejorar = mejorar;
    }

    public Resumen pasada(LocalDateTime ahora) {
        List<FilaPedido> filas = dao.conReservaOEsperando();
        if (filas.isEmpty()) return new Resumen(0, 0, 0);

        // 1. El IMEI ya esta puesto en una fila con reserva: confirmada o sustituida (sin usuario).
        List<FilaPedido> conReserva = new ArrayList<>();
        List<FilaPedido> sinReserva = new ArrayList<>();
        int resueltas = 0;
        // El IMEI puesto en las resueltas queda ocupado aunque la lectura de «ya puestos» no lo traiga.
        Set<String> resueltos = new HashSet<>();
        for (FilaPedido f : filas) {
            if (f.imeiReservado() == null) sinReserva.add(f);
            else if (conImei(f)) {
                dao.resolverReservaPuesta(f.id(), null, ahora);
                resueltos.add(NsysDAO.claveCruce(f.imei()));
                resueltas++;
            } else conReserva.add(f);
        }

        // «Ya puestos»: el mismo criterio que VistaFilas (filas de ShippyPro con IMEI de los ultimos DIAS_PUESTOS dias).
        Map<String, Set<Integer>> puestos = VistaFilas.puestos(
                dao.shippyProConImeiDesde(ahora.toLocalDate().minusDays(VistaFilas.DIAS_PUESTOS)), nsysDao, dao);
        Function<MovilNsys, LoQueVale.Valor> vale = null;

        // 2. Soltar las reservas que ya no valen.
        int soltadas = 0;
        Set<String> retenidos = new HashSet<>();
        List<FilaPedido> esperando = new ArrayList<>();
        List<Mantenida> mantenidas = new ArrayList<>();
        if (!conReserva.isEmpty()) {
            Map<String, MovilNsys> moviles = new HashMap<>();
            Set<String> imeis = new LinkedHashSet<>();
            for (FilaPedido f : conReserva) imeis.add(f.imeiReservado());
            // De cada IMEI, el lote mas reciente (porImeis los da primero).
            for (MovilNsys m : nsysDao.porImeis(imeis)) moviles.putIfAbsent(NsysDAO.claveCruce(m.imeiSn()), m);
            vale = taller.valedorDeTodos();
            // 04/12: lo que pide cada fila con reserva, para soltar un ID que no toca (o el móvil de un pedido de ID que ya no lo es).
            Set<String> skusReservadas = new LinkedHashSet<>();
            for (FilaPedido f : conReserva) if (f.sku() != null) skusReservadas.add(f.sku());
            AceptaSku aceptaReservadas = new AceptaSku(skusReservadas.isEmpty() ? List.of()
                    : nsysDao.productosPorSkuDeCanal(AceptaSku.conVariantes(skusReservadas)));
            Set<LocalDate> festivos = null; // se leen una sola vez, y solo si hay alguna fila enviada sin IMEI
            for (FilaPedido f : conReserva) {
                String clave = NsysDAO.claveCruce(f.imeiReservado());
                Aceptacion ac = f.canal() == null ? null : aceptaReservadas.para(f.canal(), f.sku());
                // 1.5.3: una fila enviada sin IMEI espera al picado hasta el tope.
                boolean esperaPicado = false;
                if (enviada(f)) {
                    if (festivos == null) festivos = festivos();
                    esperaPicado = ahora.isBefore(limiteDelPicado(baseDelPicado(f), festivos));
                }
                String motivo = !simuladorActivo && delSimulador(f) ? SIMULADOR_APAGADO
                        : motivoParaSoltar(f, moviles.get(clave), vale, puestos.containsKey(clave), dao.reservadosAlBot(),
                        dao.simuladorAlBot(), ac == null ? null : ac.pideId(), esperaPicado, ac != null && ac.pideMs());
                if (motivo == null) {
                    retenidos.add(clave);
                    mantenidas.add(new Mantenida(f, ac));
                    continue;
                }
                dao.soltarReserva(f.id(), f.imeiReservado(), motivo, ahora);
                soltadas++;
                // Pudo salir con la etiqueta o ya esta en «Pedidos realizados»: no se reserva a otro pedido (en esta pasada y, por la
                // lectura del paso 3, en las siguientes). SIN_PICAR no: el reservado no salio y queda libre.
                if (CON_ETIQUETA.equals(motivo) || EN_PEDIDOS_REALIZADOS.equals(motivo)) retenidos.add(clave);
                if (espera(f)) esperando.add(f);
            }
        }
        for (FilaPedido f : sinReserva) if (espera(f)) esperando.add(f);

        // 3. Reservar las que esperan (con canal y SKU que el maestro conoce).
        int reservadas = 0;
        int sinStock = 0;
        Bolsa bolsa = new Bolsa(puestos.keySet(), retenidos, resueltos, ahora);
        if (!esperando.isEmpty()) {
            Set<String> skus = new LinkedHashSet<>();
            for (FilaPedido f : esperando) if (f.sku() != null) skus.add(f.sku());
            AceptaSku acepta = new AceptaSku(skus.isEmpty() ? List.of() : nsysDao.productosPorSkuDeCanal(AceptaSku.conVariantes(skus)));
            Map<Integer, FilaPedido> porId = new HashMap<>();
            List<Reparto.Fila> paraReparto = new ArrayList<>();
            for (FilaPedido f : esperando) {
                Aceptacion ac = acepta.para(f.canal(), f.sku());
                if (ac == null) continue;
                porId.put(f.id(), f);
                paraReparto.add(new Reparto.Fila(f.id(), f.canal(), f.pais(), fechaPedido(f), ac));
            }
            if (!paraReparto.isEmpty()) {
                if (vale == null) vale = taller.valedorDeTodos();
                for (Reparto.Resultado r : Reparto.de(paraReparto, bolsa.stock(), vale, bolsa.trabajos(), bolsa.ocupados())) {
                    if (r.imei() != null) {
                        // 1.8.0: lo que se reserva aqui ya no esta libre para mejorar otra reserva en el paso 4.
                        bolsa.ocupados().add(NsysDAO.claveCruce(r.imei()));
                        if (dao.reservar(r.idFila(), r.imei(), r.porque(), ahora)) reservadas++;
                        continue;
                    }
                    sinStock++;
                    if (porId.get(r.idFila()).sinStockEn() == null) dao.apuntarSinStock(r.idFila(), ahora);
                }
            }
        }

        // 4. 1.8.0: cambiar a un puesto mejor las reservas que siguen valiendo, con lo que sobra del paso 3.
        int mejoradas = mejorar && !mantenidas.isEmpty() ? mejorar(mantenidas, bolsa, vale, ahora) : 0;

        Resumen resumen = new Resumen(reservadas, soltadas, sinStock, mejoradas);
        // Cada 5 minutos: a INFO solo si hizo algo.
        String texto = "Pedidos: reservas de IMEI: {} reservadas, {} soltadas, {} sin stock, {} resueltas al poner el IMEI, {} mejoradas";
        if (reservadas > 0 || soltadas > 0 || resueltas > 0 || mejoradas > 0)
            log.info(texto, reservadas, soltadas, sinStock, resueltas, mejoradas);
        else log.debug(texto, reservadas, soltadas, sinStock, resueltas, mejoradas);
        return resumen;
    }

    /** Una reserva que siguio valiendo en el paso 2, con lo que acepta su pedido (null si la fila no tiene canal o el maestro no conoce su SKU). */
    private record Mantenida(FilaPedido fila, Aceptacion aceptacion) {}

    /** 1.8.0, paso 4: las reservas que siguen valiendo, de filas que esperarian telefono ({@link #espera}) y con un puesto mayor que 1
     *  (el de su apunte RESERVADO: {@link FilasDAO#puestosReservados}), cambian al mejor movil libre de un puesto estrictamente menor
     *  ({@link Reparto} con tope), en el orden de siempre. La bolsa es la del paso 3 sin lo que este reservo. Devuelve cuantas cambio. */
    private int mejorar(List<Mantenida> mantenidas, Bolsa bolsa, Function<MovilNsys, LoQueVale.Valor> vale, LocalDateTime ahora) {
        Map<Integer, String> reservadoPorFila = new LinkedHashMap<>();
        for (Mantenida m : mantenidas)
            if (m.aceptacion() != null && espera(m.fila())) reservadoPorFila.put(m.fila().id(), m.fila().imeiReservado());
        if (reservadoPorFila.isEmpty()) return 0;
        Map<Integer, Integer> puestoDe = dao.puestosReservados(reservadoPorFila);
        Map<Integer, FilaPedido> porId = new HashMap<>();
        List<Reparto.Fila> paraMejorar = new ArrayList<>();
        for (Mantenida m : mantenidas) {
            FilaPedido f = m.fila();
            Integer puesto = reservadoPorFila.containsKey(f.id()) ? puestoDe.get(f.id()) : null;
            if (puesto == null || puesto <= 1) continue;
            porId.put(f.id(), f);
            paraMejorar.add(new Reparto.Fila(f.id(), f.canal(), f.pais(), fechaPedido(f), m.aceptacion(), puesto));
        }
        if (paraMejorar.isEmpty()) return 0;
        int mejoradas = 0;
        for (Reparto.Resultado r : Reparto.de(paraMejorar, bolsa.stock(), vale, bolsa.trabajos(), bolsa.ocupados())) {
            if (r.imei() == null) continue;
            FilaPedido f = porId.get(r.idFila());
            bolsa.ocupados().add(NsysDAO.claveCruce(r.imei()));
            String porque = r.porque() + " (antes puesto " + puestoDe.get(f.id()) + ")";
            if (dao.mejorarReserva(f.id(), f.imeiReservado(), r.imei(), porque, ahora)) mejoradas++;
        }
        return mejoradas;
    }

    private static LocalDate fechaPedido(FilaPedido f) {
        return f.fechaCompra() != null ? f.fechaCompra() : f.fecha();
    }

    /** Lo que se reparte en los pasos 3 y 4: se lee una sola vez y solo si algun paso lo necesita. {@link #ocupados} son las claves de
     *  cruce que no se pueden reservar: puestas en una fila, reservadas que siguen valiendo, resueltas en esta pasada y lo que pudo
     *  salir con un pedido ({@link #DIAS_SALIDOS} dias); los pasos 3 y 4 le añaden lo que reservan. */
    private final class Bolsa {
        private final Set<String> puestos;
        private final Set<String> retenidos;
        private final Set<String> resueltos;
        private final LocalDateTime ahora;
        private Set<String> ocupados;
        private List<MovilNsys> stock;
        private Map<String, List<TrabajoAbierto>> trabajos;

        Bolsa(Set<String> puestos, Set<String> retenidos, Set<String> resueltos, LocalDateTime ahora) {
            this.puestos = puestos;
            this.retenidos = retenidos;
            this.resueltos = resueltos;
            this.ahora = ahora;
        }

        Set<String> ocupados() {
            if (ocupados == null) {
                ocupados = new HashSet<>(puestos);
                ocupados.addAll(retenidos);
                ocupados.addAll(resueltos);
                // Lo que pudo salir con la etiqueta o esta en «Pedidos realizados» sin al-bot: fuera de la bolsa unos dias (revision 0.9.48).
                for (String imei : dao.reservasQueSalieron(ahora.minusDays(DIAS_SALIDOS))) ocupados.add(NsysDAO.claveCruce(imei));
            }
            return ocupados;
        }

        List<MovilNsys> stock() {
            if (stock == null) {
                stock = new ArrayList<>();
                for (MovilNsys m : nsysDao.enEmpresa())
                    if (m.imeiSn() != null && m.imeiSn().strip().length() <= FilasDAO.ANCHO_RESERVADO) stock.add(m);
            }
            return stock;
        }

        Map<String, List<TrabajoAbierto>> trabajos() {
            if (trabajos == null) trabajos = nsysDao.trabajosAbiertos();
            return trabajos;
        }
    }

    /** El motivo para soltar la reserva de una fila sin IMEI, o null si sigue valiendo. {@code movil}: el lote mas reciente del IMEI
     *  reservado (null si no esta en el espejo); {@code puesto}: el IMEI esta puesto en otra fila; {@code alBot}: el bot descuenta
     *  los reservados, asi que «de pedido» puede ser el descuento de esta misma reserva y sigue valiendo. Sin {@code alBot}, un
     *  reservado «de pedido» se suelta como {@link #EN_PEDIDOS_REALIZADOS}. Las reservas del Simulador nunca van al bot: para sus
     *  filas {@code alBot} no cuenta. */
    static String motivoParaSoltar(FilaPedido f, MovilNsys movil, Function<MovilNsys, LoQueVale.Valor> vale, boolean puesto,
                                   boolean alBot) {
        return motivoParaSoltar(f, movil, vale, puesto, alBot, false);
    }

    /** Como {@link #motivoParaSoltar(FilaPedido, MovilNsys, Function, boolean, boolean)}; con {@code simuladorAlBot} (0.9.52) las
     *  reservas del Simulador tambien van al bot y «de pedido» sigue valiendo para ellas. Una linea del Simulador cerrada sin IMEI
     *  se borro de la hoja (asi se cancela alli): se suelta como {@link #CANCELADA}, para que el bot la devuelva a su caja. */
    static String motivoParaSoltar(FilaPedido f, MovilNsys movil, Function<MovilNsys, LoQueVale.Valor> vale, boolean puesto,
                                   boolean alBot, boolean simuladorAlBot) {
        return motivoParaSoltar(f, movil, vale, puesto, alBot, simuladorAlBot, null);
    }

    /** Como la de 6 argumentos; {@code pideId} (04/12): si el pedido pide grado ID, o null si no se sabe (SKU que el maestro no
     *  conoce): entonces no se suelta por el ID. ID solo con ID: se suelta como {@link #NO_VENDIBLE} un ID reservado para un pedido
     *  que no es de ID y el móvil de un pedido de ID que ya no es ID. Una fila enviada sin IMEI se trata como pasado el tope. */
    static String motivoParaSoltar(FilaPedido f, MovilNsys movil, Function<MovilNsys, LoQueVale.Valor> vale, boolean puesto,
                                   boolean alBot, boolean simuladorAlBot, Boolean pideId) {
        return motivoParaSoltar(f, movil, vale, puesto, alBot, simuladorAlBot, pideId, false);
    }

    /** Como la de 7 argumentos; {@code esperaPicado} (1.5.3): la fila salio con envio sin IMEI y aun no ha pasado el tope
     *  ({@link #limiteDelPicado}). Lo que sale es lo que se pica (a mano o con el libro de ventas): una fila enviada sin IMEI solo
     *  suelta la reserva si su reservado esta puesto en otra fila ({@link #PUESTO_EN_OTRA}); pasado el tope, {@link #SIN_PICAR}.
     *  «Cancelar móvil» va antes que todo eso: {@link #CANCELADA}. Con «falta por enviar» la fila no ha salido: es
     *  una venta en curso (como en {@link FilasDAO#SQL_POR_BUSCAR} y las devoluciones del bot) y no se le aplica el tope. */
    static String motivoParaSoltar(FilaPedido f, MovilNsys movil, Function<MovilNsys, LoQueVale.Valor> vale, boolean puesto,
                                   boolean alBot, boolean simuladorAlBot, Boolean pideId, boolean esperaPicado) {
        return motivoParaSoltar(f, movil, vale, puesto, alBot, simuladorAlBot, pideId, esperaPicado, false);
    }

    /** Como la de 8 argumentos; {@code pideMs} (30/12): el pedido es de grado Ms. A un pedido de Ms solo un Ms: lo que tenga reservado
     *  y no lo sea (un n/a de antes de esta regla) se suelta como {@link #NO_VENDIBLE}, para que el bot lo devuelva a su caja. */
    static String motivoParaSoltar(FilaPedido f, MovilNsys movil, Function<MovilNsys, LoQueVale.Valor> vale, boolean puesto,
                                   boolean alBot, boolean simuladorAlBot, Boolean pideId, boolean esperaPicado, boolean pideMs) {
        // «Cancelar móvil» antes que lo demas (con envio, «ya no está»), este o no impresa la etiqueta.
        if (Marca.cancelada(f.marca())) return CANCELADA;
        if (cerradaConEnvio(f)) {
            if (puesto) return PUESTO_EN_OTRA;
            if (f.faltaEnviarEn() != null) return null;
            return esperaPicado ? null : SIN_PICAR;
        }
        if (f.cerradaEn() != null) return delSimulador(f) ? CANCELADA : YA_NO_ESTA;
        if (f.marca() != null) return f.impresaEn() != null ? CON_ETIQUETA : MARCADA;
        if (movil == null) return NO_DISPONIBLE;
        if (CAJAS_REVISAR.contains(Normalizacion.caja(movil.location()))) return NO_ENCONTRADO;
        String grado = grado(movil, vale);
        EstadoMovil estado = movil.estado() == null ? null : movil.estado().conGrado(grado);
        if (estado == EstadoMovil.DE_PEDIDO && !(alBot && (!delSimulador(f) || simuladorAlBot))) return EN_PEDIDOS_REALIZADOS;
        // 1.1.0: F, FD o RMA no se venden; tambien «de pedido» (con al-bot, el descuento del bot no cambia el grado).
        boolean vivo = movil.estado() == EstadoMovil.STOCK || movil.estado() == EstadoMovil.DE_PEDIDO;
        if (vivo && grado != null && EstadoMovil.NO_VENDIBLES.contains(grado.strip().toUpperCase(java.util.Locale.ROOT))) return NO_VENDIBLE;
        // 04/12: ID solo con ID.
        if (vivo && pideId != null && GradoId.es(grado) != pideId) return NO_VENDIBLE;
        // 30/12: a un pedido de Ms solo un Ms.
        if (vivo && pideMs && !GradoMs.es(grado)) return NO_VENDIBLE;
        if (estado != EstadoMovil.STOCK && estado != EstadoMovil.DE_PEDIDO) return NO_DISPONIBLE;
        if (puesto) return PUESTO_EN_OTRA;
        return null;
    }

    private static String grado(MovilNsys m, Function<MovilNsys, LoQueVale.Valor> vale) {
        LoQueVale.Valor v = vale.apply(m);
        return v == null ? null : v.grado();
    }

    private static boolean conImei(FilaPedido f) {
        return f.imei() != null && !f.imei().isBlank();
    }

    private static boolean delSimulador(FilaPedido f) {
        return SincroSimulador.ORIGEN.equals(f.origen());
    }

    /** 1.5.3: cerrada con envio (se llama solo con filas sin IMEI). */
    private static boolean cerradaConEnvio(FilaPedido f) {
        return f.cerradaEn() != null && f.envioFecha() != null;
    }

    /** 1.5.3: la fila salio de verdad y espera al picado con tope: cerrada con envio y sin «falta por enviar». */
    private static boolean enviada(FilaPedido f) {
        return cerradaConEnvio(f) && f.faltaEnviarEn() == null;
    }

    /** 1.5.3: desde cuando cuenta el tope: lo ultimo entre el envio de ShippyPro y el cierre de la fila (el envio puede llegar marcado
     *  dias tarde con su fecha de entonces). */
    static LocalDateTime baseDelPicado(FilaPedido f) {
        return f.cerradaEn().isAfter(f.envioFecha()) ? f.cerradaEn() : f.envioFecha();
    }

    /** 1.5.3: hasta cuando espera al picado una fila enviada sin IMEI: {@link #DIAS_ESPERA_PICADO} dias laborables despues de
     *  {@code base}, a la misma hora (lunes 15:25 → miercoles 15:25; viernes 23:00 → martes 23:00; con un festivo en medio, un dia mas).
     *  Si {@code base} cae en un dia no laborable, cuenta desde el siguiente laborable a las 00:00 (sabado 01:00 → miercoles 00:00):
     *  siempre dos dias laborables enteros y nunca un tope antes que el de un envio anterior. */
    static LocalDateTime limiteDelPicado(LocalDateTime base, Set<LocalDate> festivos) {
        LocalDateTime desde = CalendarioLaboral.esLaborable(base.toLocalDate(), festivos) ? base
                : CalendarioLaboral.primerLaborable(base.toLocalDate(), festivos).atStartOfDay();
        return CalendarioLaboral.sumarLaborables(desde.toLocalDate(), DIAS_ESPERA_PICADO, festivos).atTime(desde.toLocalTime());
    }

    private Set<LocalDate> festivos() {
        return calendario == null ? Set.of() : calendario.festivos();
    }

    /** Puede reservar (spec §2): de ShippyPro (o del Simulador, si su lectura esta encendida), viva, sin marca, sin IMEI y con canal. */
    private boolean espera(FilaPedido f) {
        return ("SHIPPYPRO".equals(f.origen()) || (simuladorActivo && delSimulador(f))) && f.viva() && f.marca() == null && !conImei(f)
                && f.canal() != null;
    }
}
