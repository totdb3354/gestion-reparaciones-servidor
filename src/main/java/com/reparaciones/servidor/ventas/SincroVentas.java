package com.reparaciones.servidor.ventas;

import com.fasterxml.jackson.databind.JsonNode;
import com.reparaciones.servidor.pedidos.ClienteSheets;
import com.reparaciones.servidor.pedidos.FilaPedido;
import com.reparaciones.servidor.pedidos.FilasDAO;
import com.reparaciones.servidor.pedidos.LecturaSimulador;
import com.reparaciones.servidor.pedidos.ParticipanteSimulador;
import com.reparaciones.servidor.pedidos.SincroSimulador;
import com.reparaciones.servidor.pedidos.TablaHoja;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;

/** Ventas en la lectura del Simulador (fase 2): antes de planificar, el plan ve en la L y la M lo que quiere el ERP y se apuntan
 *  los cambios hechos en la hoja a valores del ERP («Cambiada en el Simulador»); despues de aplicar, pone al dia Venta_pedido,
 *  Venta_linea y Venta_complemento con lo que trajo la hoja. Con {@link #fase2()} false no hace nada. */
@Component
public class SincroVentas implements ParticipanteSimulador {

    private static final Logger log = LoggerFactory.getLogger(SincroVentas.class);

    static final String ORIGEN_WEB = "WEB";
    static final String ORIGEN_MARKETPLACE = "MARKETPLACE";
    static final String ORIGEN_HOJA = "HOJA";
    /** Columna S (solicitud web): sin cabecera, se lee por posicion. */
    static final int COLUMNA_S = 18;
    /** Los complementos fijos que ofrece el formulario de un pedido del ERP (con su escritura habitual). */
    public static final List<String> COMPLEMENTOS_FIJOS = List.of("GLS24", "GLS72", "12M10", "BoxIphoneSmall");
    private static final Set<String> COMPLEMENTOS = Set.of("GLS24", "GLS72", "12M10", "BOXIPHONESMALL");

    private final AjustesVentas ajustes;
    private final VentasDAO dao;

    private final ClienteSheets sheets;
    private final CerrojoSimulador cerrojo;
    /** Para buscar las marcas del ERP en la lectura (null en pruebas sin hoja: sin marcas). */
    private final HojaEscritura hojaEscritura;
    private final HojaEstructura hojaEstructura;
    /** Para saber si la fila de una marca esta viva o cerrada con IMEI, como en el paso 0 del plan (null en pruebas sin hoja). */
    private final FilasDAO filasDao;

    /** Las marcas del ERP de una pasada de lectura (la de {@code tabla}): se buscan una vez y valen para toda la pasada.
     *  {@code filasDeLapida}: filas de la hoja con la marca de una fila (movil o complemento) de un pedido cancelado con lapida aun
     *  no BORRADA; la lectura no las mira. {@code fallo}: la busqueda fallo; vale tambien para toda la pasada (no se vuelve a pedir). */
    private record MarcasDePasada(TablaHoja tabla, Map<Integer, Integer> marcadas, Set<Integer> filasAmbiguas,
                                  Set<Integer> idFilaAmbiguas, Set<Integer> filasDeLapida, boolean fallo) {
        MarcasDePasada(TablaHoja tabla, Map<Integer, Integer> marcadas, Set<Integer> filasAmbiguas, Set<Integer> idFilaAmbiguas,
                       Set<Integer> filasDeLapida) {
            this(tabla, marcadas, filasAmbiguas, idFilaAmbiguas, filasDeLapida, false);
        }

        static MarcasDePasada vacia(TablaHoja tabla) {
            return new MarcasDePasada(tabla, Map.of(), Set.of(), Set.of(), Set.of(), false);
        }

        static MarcasDePasada fallida(TablaHoja tabla) {
            return new MarcasDePasada(tabla, Map.of(), Set.of(), Set.of(), Set.of(), true);
        }
    }

    /** Sin las marcas la lectura no sabe que fila de la hoja es cada linea del ERP: para (el texto no lleva el id de la hoja). */
    static final String SIN_MARCAS = "No se pudieron buscar las marcas del ERP en el Simulador";

    private volatile MarcasDePasada pasada;
    /** La mayor A numerica (1 a 9 cifras) de la ultima tabla leida; vacio si no tenia ninguna o aun no se leyo. */
    private volatile OptionalInt ultimoMayorOrderId = OptionalInt.empty();

    /** Con su propio cerrojo (pruebas). */
    public SincroVentas(AjustesVentas ajustes, VentasDAO dao, ClienteSheets sheets) {
        this(ajustes, dao, sheets, new CerrojoSimulador());
    }

    /** Sin hoja para las marcas (pruebas): {@link #filasMarcadas} y {@link #filasAmbiguas} vacias. */
    public SincroVentas(AjustesVentas ajustes, VentasDAO dao, ClienteSheets sheets, CerrojoSimulador cerrojo) {
        this(ajustes, dao, sheets, cerrojo, null, null, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SincroVentas(AjustesVentas ajustes, VentasDAO dao, ClienteSheets sheets, CerrojoSimulador cerrojo,
                        HojaEscritura hojaEscritura, HojaEstructura hojaEstructura, FilasDAO filasDao) {
        this.ajustes = ajustes;
        this.dao = dao;
        this.sheets = sheets;
        this.cerrojo = cerrojo;
        this.hojaEscritura = hojaEscritura;
        this.hojaEstructura = hojaEstructura;
        this.filasDao = filasDao;
    }

    @Override public boolean fase2() { return ajustes.escribir(); }

    /** Con la fase 2, la lectura entera con el cerrojo del {@link Volcador}: nunca a medias de una pasada suya. */
    @Override public <T> T enExclusiva(java.util.function.Supplier<T> lectura) {
        return fase2() ? cerrojo.con(lectura) : lectura.get();
    }

    @Override public List<String> excluidos() { return ajustes.excluidos(); }

    /** Las filas con linea en un pedido sin facturar; sin fase 2, ninguna. */
    @Override public Set<Integer> seguidas(Collection<Integer> idsFila) { return fase2() ? dao.seguidas(idsFila) : Set.of(); }

    /** I-4: respetar las filas del ERP no depende del interruptor de escribir: con el apagado, mientras quede alguna fila del ERP
     *  viva (no BORRADA), la lectura sigue respetando sus marcas y sus protegidas. Apagado desde el principio (sin filas del ERP),
     *  nada cambia. Si falla la base, falla. */
    @Override public boolean respetaFilasDelErp() {
        return fase2() || dao.hayFilasDelErpVivas();
    }

    /** Fila de la hoja → ID_FILA de las marcas unicas de filas de movil. Una fila con dos marcas no esta (es ambigua). Si la
     *  busqueda falla, lanza IllegalStateException: la lectura para esa pasada. */
    @Override public Map<Integer, Integer> filasMarcadas(TablaHoja tabla) {
        if (!respetaFilasDelErp()) return Map.of();
        return marcasDe(tabla).marcadas();
    }

    @Override public Set<Integer> filasAmbiguas(TablaHoja tabla) {
        if (!respetaFilasDelErp()) return Set.of();
        return marcasDe(tabla).filasAmbiguas();
    }

    /** Las filas de la hoja de un pedido cancelado con lapida aun no BORRADA (moviles y complementos): la lectura no las mira. */
    @Override public Set<Integer> filasIgnoradas(TablaHoja tabla) {
        if (!respetaFilasDelErp()) return Set.of();
        return marcasDe(tabla).filasDeLapida();
    }

    /** Las filas de pedidos con lapida de la pasada de {@code tabla} si ya se buscaron sus marcas sin fallo; si no, ninguna. */
    private Set<Integer> filasDeLapidaDe(TablaHoja tabla) {
        MarcasDePasada m = pasada;
        return m != null && m.tabla() == tabla && !m.fallo() ? m.filasDeLapida() : Set.of();
    }

    /** Las por crear y las de una marca repetida (de las marcas de la pasada en curso: se pide despues de {@link #filasMarcadas}).
     *  Si falla la base, falla: sin ellas la lectura no planifica. */
    @Override public Set<Integer> protegidas() {
        if (!respetaFilasDelErp()) return Set.of();
        Set<Integer> r = new LinkedHashSet<>(dao.filasPorCrear());
        MarcasDePasada m = pasada;
        if (m != null) r.addAll(m.idFilaAmbiguas());
        return r;
    }

    /** Los pedidos del ERP sin ninguna fila en la hoja todavia: la lectura los deja en espera (C-1). Si falla la base, falla. */
    @Override public Set<String> pedidosPorEscribir() {
        if (!respetaFilasDelErp()) return Set.of();
        return dao.pedidosErpPorEscribir();
    }

    /** La mayor A numerica leida en la ultima pasada (para numerar pedidos nuevos sin chocar con la hoja). */
    public OptionalInt ultimoMayorOrderId() {
        return ultimoMayorOrderId;
    }

    /** Las marcas de la pasada de {@code tabla}: la primera vez se buscan (idPestana y marcas, una peticion cada una) y se cruzan
     *  con las filas de movil; despues se reutilizan. Si la busqueda falla, lanza IllegalStateException (tambien en las siguientes
     *  llamadas de la misma pasada, sin volver a pedir): la lectura para, como el volcador. */
    private MarcasDePasada marcasDe(TablaHoja tabla) {
        MarcasDePasada m = pasada;
        if (m == null || m.tabla() != tabla) {
            try {
                m = buscarMarcas(tabla);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Ventas: no se pudieron buscar las marcas del ERP en el Simulador: {}", e.getClass().getSimpleName());
                m = MarcasDePasada.fallida(tabla);
            } catch (IOException | RuntimeException e) {
                log.warn("Ventas: no se pudieron buscar las marcas del ERP en el Simulador: {}", e.getClass().getSimpleName());
                m = MarcasDePasada.fallida(tabla);
            }
            pasada = m;
        }
        if (m.fallo()) throw new IllegalStateException(SIN_MARCAS);
        return m;
    }

    private MarcasDePasada buscarMarcas(TablaHoja tabla) throws IOException, InterruptedException {
        if (hojaEscritura == null || hojaEstructura == null) return MarcasDePasada.vacia(tabla);
        int idPestana = hojaEscritura.idPestana(ajustes.hoja(), ajustes.pestana());
        Marcas marcas = hojaEstructura.marcas(ajustes.hoja(), idPestana);
        if (marcas.vacia()) return MarcasDePasada.vacia(tabla);
        Set<Integer> ids = new LinkedHashSet<>(marcas.filas().keySet());
        ids.addAll(marcas.ambiguas().keySet());
        Map<Integer, Integer> idFila = dao.idFilaDeVFila(ids);
        // La marca de una fila ya BORRADA solo puede venir de una copia hecha a mano: la fila de la hoja se salta como una ambigua
        // (ni se empareja ni entra como nueva, que reservaria un movil). Su ID_FILA ya esta cerrada: no hace falta protegerla.
        Set<Integer> borradas = dao.vfilasBorradas(ids);
        // Las de un pedido cancelado con lapida aun no BORRADA (moviles y complementos): siguen en la hoja con la A del numero que
        // solto, que ya puede ser de un pedido de un script; la lectura no las mira en ningun paso hasta que el volcador las borre.
        Set<Integer> deLapida = dao.vfilasDeLapida(ids);
        Set<Integer> filasDeLapida = new HashSet<>();
        for (var e : marcas.filas().entrySet()) if (deLapida.contains(e.getKey())) filasDeLapida.add(e.getValue());
        for (var e : marcas.ambiguas().entrySet()) if (deLapida.contains(e.getKey())) filasDeLapida.addAll(e.getValue());
        // Una fila con mas de una marca (de dos ID_VFILA) tampoco se sabe de quien es: ambigua, y sus filas del ERP protegidas.
        Map<Integer, List<Integer>> vfilasPorFila = new HashMap<>();
        for (var e : marcas.filas().entrySet()) vfilasPorFila.computeIfAbsent(e.getValue(), k -> new ArrayList<>()).add(e.getKey());
        Map<Integer, Integer> marcadas = new HashMap<>();
        Set<Integer> filasAmbiguas = new HashSet<>();
        Set<Integer> idFilaAmbiguas = new HashSet<>();
        Set<Integer> filasDeBorradas = new HashSet<>();
        for (var e : vfilasPorFila.entrySet()) {
            if (e.getValue().stream().anyMatch(borradas::contains)) {
                filasAmbiguas.add(e.getKey());
                filasDeBorradas.add(e.getKey());
                // las otras marcas de la misma fila (si las hay) siguen protegidas, como en una fila con dos marcas
                for (Integer v : e.getValue()) if (!borradas.contains(v) && idFila.get(v) != null) idFilaAmbiguas.add(idFila.get(v));
                continue;
            }
            if (e.getValue().size() > 1) {
                filasAmbiguas.add(e.getKey());
                for (Integer v : e.getValue()) if (idFila.get(v) != null) idFilaAmbiguas.add(idFila.get(v));
                continue;
            }
            Integer id = idFila.get(e.getValue().get(0));
            if (id != null) marcadas.put(e.getKey(), id);
        }
        for (var e : marcas.ambiguas().entrySet()) {
            filasAmbiguas.addAll(e.getValue());
            Integer id = idFila.get(e.getKey());
            if (id != null) idFilaAmbiguas.add(id);
        }
        // una fila ambigua por una marca repetida no cuenta como marcada aunque lleve tambien una marca unica, y la fila del ERP de
        // esa marca unica queda protegida (no se sabe cual de las filas de la hoja es la suya)
        for (Integer fila : filasAmbiguas) {
            Integer id = marcadas.remove(fila);
            if (id != null) idFilaAmbiguas.add(id);
        }
        int repetidas = (int) filasAmbiguas.stream().filter(f -> !filasDeBorradas.contains(f)).count();
        if (repetidas > 0)
            log.warn("Ventas: {} fila(s) del Simulador con una marca del ERP repetida; no se tocan", repetidas);
        if (!filasDeBorradas.isEmpty())
            log.warn("Ventas: {} fila(s) del Simulador con la marca de una fila ya borrada (¿copiada?); no se tocan", filasDeBorradas.size());
        if (!filasDeLapida.isEmpty())
            log.debug("Ventas: {} fila(s) del Simulador de un pedido cancelado con lápida; la lectura no las mira", filasDeLapida.size());
        return new MarcasDePasada(tabla, Map.copyOf(marcadas), Set.copyOf(filasAmbiguas), Set.copyOf(idFilaAmbiguas),
                Set.copyOf(filasDeLapida));
    }

    /** La mayor A de la tabla con solo cifras (1 a 9; sin contar los espacios alrededor). */
    private static OptionalInt mayorOrderId(TablaHoja tabla) {
        OptionalInt r = OptionalInt.empty();
        for (TablaHoja.Fila f : tabla.filas()) {
            String a = TablaHoja.texto(tabla.celda(f, "Order id"));
            if (a == null) continue;
            a = a.strip();
            if (!a.matches("[0-9]{1,9}")) continue;
            int n = Integer.parseInt(a);
            if (r.isEmpty() || n > r.getAsInt()) r = OptionalInt.of(n);
        }
        return r;
    }

    private SincroSimulador.FiltroClientes filtro() {
        return SincroSimulador.FiltroClientes.todosMenos(ajustes.excluidos());
    }

    static boolean esComplemento(String sku) {
        if (sku == null) return false;
        String s = sku.strip().toUpperCase(Locale.ROOT);
        return COMPLEMENTOS.contains(s) || s.startsWith("GLS");
    }

    private static String clave(String orderId, String sku, int ordenSku) {
        return orderId.strip() + "#" + sku.strip().toUpperCase(Locale.ROOT) + "#" + ordenSku;
    }

    private static boolean conPedido(String orderId) {
        return orderId != null && !orderId.isBlank();
    }

    /** Fila de la hoja → huella {@code orderId#SKU#ordenSku}, contando en orden de fila todas las lineas del mismo pedido y SKU
     *  (tambien las anuladas en M). */
    private static Map<Integer, String> huellas(List<SincroSimulador.Linea> lineas) {
        List<SincroSimulador.Linea> enOrden = new ArrayList<>(lineas);
        enOrden.sort(Comparator.comparingInt(SincroSimulador.Linea::fila));
        Map<String, Integer> cuenta = new HashMap<>();
        Map<Integer, String> r = new HashMap<>();
        for (SincroSimulador.Linea l : enOrden) {
            if (!conPedido(l.orderId()) || l.sku() == null || l.sku().isBlank()) continue;
            int orden = cuenta.merge(l.orderId().strip() + "#" + l.sku().strip().toUpperCase(Locale.ROOT), 1, Integer::sum);
            r.put(l.fila(), clave(l.orderId(), l.sku(), orden));
        }
        return r;
    }

    private boolean trabajable(SincroSimulador.Linea l, SincroSimulador.FiltroClientes filtro) {
        return conPedido(l.orderId()) && filtro.incluye(l.cliente()) && SincroSimulador.esMovil(l.sku());
    }

    /** Pedidos «cortados» por la ventana de lectura: si la primera fila leida no es la 2, el pedido de esa fila puede seguir
     *  por encima y solo se ve en parte (su huella contaria mal). Con la hoja entera no hay ninguno. */
    private static Set<String> pedidosCortados(TablaHoja tabla) {
        Set<String> r = new HashSet<>();
        if (tabla.filas().isEmpty()) return r;
        int primera = tabla.filas().stream().mapToInt(TablaHoja.Fila::numero).min().getAsInt();
        if (primera <= 2) return r;
        for (TablaHoja.Fila f : tabla.filas()) {
            if (f.numero() != primera) continue;
            String o = TablaHoja.texto(tabla.celda(f, "Order id"));
            if (conPedido(o)) r.add(o.strip());
        }
        return r;
    }

    @Override
    public List<SincroSimulador.Linea> antesDePlanificar(List<SincroSimulador.Linea> lineas, TablaHoja tabla, LocalDateTime ahora) {
        if (!fase2()) return lineas;
        SincroSimulador.FiltroClientes filtro = filtro();
        Set<String> pedidos = new LinkedHashSet<>();
        for (SincroSimulador.Linea l : lineas) if (trabajable(l, filtro)) pedidos.add(l.orderId().strip());
        if (pedidos.isEmpty()) return lineas;
        Set<String> cortados = pedidosCortados(tabla);
        // un pedido del ERP sin filas en la hoja espera como uno cortado (C-1): su numero en la hoja no es suyo todavia
        cortados.addAll(dao.pedidosErpPorEscribir());
        pedidos.removeAll(cortados);
        if (pedidos.isEmpty()) return lineas;
        Map<String, EstadoLinea> porHuella = new HashMap<>();
        Map<Integer, EstadoLinea> porId = new HashMap<>();
        Set<String> repetidas = new HashSet<>();
        List<EstadoLinea> estados = dao.estadosDePedidos(pedidos);
        // Las lineas quitadas (BORRAR o BORRADA) no van a las huellas: la hoja ya no las cuenta (o dejara de contarlas) y un movil
        // anadido despues lleva su mismo orden por SKU. Por la marca si (una BORRAR sigue en la hoja y se empareja por ella).
        Set<Integer> quitadas = estados.isEmpty() ? Set.of() : dao.idFilasQuitadas(estados.stream().map(EstadoLinea::idFila).toList());
        for (EstadoLinea e : estados) {
            porId.put(e.idFila(), e);
            if (e.orderId() == null || e.sku() == null || quitadas.contains(e.idFila())) continue;
            String h = clave(e.orderId(), e.sku(), e.ordenSku());
            if (porHuella.putIfAbsent(h, e) != null) repetidas.add(h);
        }
        if (!repetidas.isEmpty()) {
            repetidas.forEach(porHuella::remove);
            log.warn("Ventas: {} huella(s) repetida(s) en el Simulador; se ignoran", repetidas.size());
        }
        // Como el plan: una linea con marca del ERP es la de su ID_FILA (si es de su pedido); una con marca ambigua no se compara;
        // las demas, por huella, sin las filas que ya tienen su linea por la marca. Misma busqueda de marcas que el resto de la pasada.
        // Las de un pedido con lapida no se comparan; si cuentan para el orden por SKU, que es la posicion en la hoja tal como esta
        // (la misma que cuenta el volcador con PlanVolcado: si no, escribiria en la fila equivocada mientras sigan en la hoja).
        Map<Integer, String> huellas = huellas(lineas);
        MarcasDePasada marcas = marcasDe(tabla);
        List<SincroSimulador.Linea> miradas = marcas.filasDeLapida().isEmpty() ? lineas
                : lineas.stream().filter(l -> !marcas.filasDeLapida().contains(l.fila())).toList();
        Map<Integer, EstadoLinea> porMarca = porMarca(miradas, filtro, marcas, porId);
        Set<Integer> conLineaPorMarca = new HashSet<>();
        for (EstadoLinea e : porMarca.values()) conLineaPorMarca.add(e.idFila());
        // por huella nunca a una fila protegida (por crear o de una marca doble): el plan no la empareja por huella
        Set<Integer> protegidas = new HashSet<>(marcas.idFilaAmbiguas());
        if (!porHuella.isEmpty()) protegidas.addAll(dao.filasPorCrear());
        List<SincroSimulador.Linea> r = new ArrayList<>(lineas.size());
        for (SincroSimulador.Linea l : lineas) {
            EstadoLinea e = null;
            if (trabajable(l, filtro) && !cortados.contains(l.orderId().strip()) && !marcas.filasAmbiguas().contains(l.fila())
                    && !marcas.filasDeLapida().contains(l.fila())) {
                e = porMarca.get(l.fila());
                if (e == null) {
                    e = porHuella.get(huellas.get(l.fila()));
                    if (e != null && (conLineaPorMarca.contains(e.idFila()) || protegidas.contains(e.idFila()))) e = null;
                }
            }
            if (e == null) {
                r.add(l);
                continue;
            }
            ComparadorHoja.Decision d = ComparadorHoja.decidir(e, new ComparadorHoja.Vista(l.imeiOTexto(), l.m()));
            if (d.conflicto() != null) dao.conflicto(e.idFila(), d.conflicto(), d.conflictoHoja(), ahora);
            String m = d.mPlan() == null || d.mPlan().isEmpty() ? null : d.mPlan();
            r.add(new SincroSimulador.Linea(l.fila(), l.orderId(), l.fecha(), l.cliente(), l.sku(), d.lPlan(), m));
        }
        return r;
    }

    /** Fila de la hoja → estado de la linea de su marca, con el mismo criterio que el paso 0 del plan: la fila del ERP es del mismo
     *  pedido y esta viva o cerrada con IMEI; si dos filas de la hoja marcan la misma, solo la primera en el orden de la hoja. */
    private Map<Integer, EstadoLinea> porMarca(List<SincroSimulador.Linea> lineas, SincroSimulador.FiltroClientes filtro,
                                               MarcasDePasada marcas, Map<Integer, EstadoLinea> porId) {
        Map<Integer, EstadoLinea> r = new HashMap<>();
        if (marcas.marcadas().isEmpty() || filasDao == null) return r;
        List<SincroSimulador.Linea> candidatas = new ArrayList<>();
        Set<Integer> ids = new LinkedHashSet<>();
        for (SincroSimulador.Linea l : lineas) {
            Integer id = marcas.marcadas().get(l.fila());
            EstadoLinea e = id == null ? null : porId.get(id);
            if (e == null || !trabajable(l, filtro) || l.anuladaEnM() || e.orderId() == null
                    || !e.orderId().strip().equals(l.orderId().strip())) continue;
            candidatas.add(l);
            ids.add(id);
        }
        if (candidatas.isEmpty()) return r;
        Map<Integer, FilaPedido> filas = new HashMap<>();
        for (FilaPedido f : filasDao.porIds(ids)) filas.put(f.id(), f);
        candidatas.sort(Comparator.comparingInt(SincroSimulador.Linea::fila));
        Set<Integer> usadas = new HashSet<>();
        for (SincroSimulador.Linea l : candidatas) {
            int id = marcas.marcadas().get(l.fila());
            FilaPedido f = filas.get(id);
            if (!SincroSimulador.emparejablePorMarca(f) || f.pedido() == null || !f.pedido().strip().equals(l.orderId().strip())) continue;
            if (!usadas.add(id)) continue;
            r.put(l.fila(), porId.get(id));
        }
        return r;
    }

    /** Una fila de la hoja tal como vino. */
    private record Leida(TablaHoja.Fila fila, String orderId, String cliente, String sku) {}

    @Override
    public void despuesDeAplicar(List<SincroSimulador.Linea> lineas, Map<Integer, Integer> filaAId, TablaHoja tabla,
                                 LocalDateTime ahora) {
        if (!fase2()) return;
        ultimoMayorOrderId = mayorOrderId(tabla);
        SincroSimulador.FiltroClientes filtro = filtro();
        List<TablaHoja.Fila> filas = new ArrayList<>(tabla.filas());
        filas.sort(Comparator.comparingInt(TablaHoja.Fila::numero));
        Map<String, List<Leida>> porPedido = new LinkedHashMap<>();
        // Las filas de un pedido del ERP cancelado con lapida (moviles y complementos, aun en la hoja hasta que el volcador las borre)
        // no son del pedido que hoy tiene ese numero: ni le dan la cabecera ni sus complementos. Si cuentan para el orden por SKU, que
        // es la posicion en la hoja tal como esta (la misma que cuenta el volcador para encontrar la fila por huella).
        Set<Integer> deLapida = filasDeLapidaDe(tabla);
        // el orden por SKU se cuenta como en antesDePlanificar: todas las filas del pedido, sea cual sea el cliente
        Map<String, Integer> cuenta = new HashMap<>();
        Map<Integer, Integer> ordenSku = new HashMap<>();
        for (TablaHoja.Fila f : filas) {
            String orderId = TablaHoja.texto(tabla.celda(f, "Order id"));
            String sku = TablaHoja.texto(tabla.celda(f, "SKU"));
            if (conPedido(orderId) && sku != null)
                ordenSku.put(f.numero(), cuenta.merge(orderId.strip() + "#" + sku.strip().toUpperCase(Locale.ROOT), 1, Integer::sum));
        }
        // I-A: una fila de movil con marca del ERP que el plan no ha emparejado (p. ej. la de un pedido cancelado que soltó su
        // número, aún en la hoja hasta que el volcador la borre) no es del pedido que hoy tiene ese número: no le da la cabecera
        MarcasDePasada marcas = pasada;
        Map<Integer, Integer> marcadas = marcas != null && marcas.tabla() == tabla && !marcas.fallo() ? marcas.marcadas() : Map.of();
        for (TablaHoja.Fila f : filas) {
            String orderId = TablaHoja.texto(tabla.celda(f, "Order id"));
            String cliente = TablaHoja.texto(tabla.celda(f, "Cliente"));
            if (!conPedido(orderId) || !filtro.incluye(cliente) || deLapida.contains(f.numero())) continue;
            if (marcadas.containsKey(f.numero()) && !filaAId.containsKey(f.numero())) continue;
            porPedido.computeIfAbsent(orderId.strip(), k -> new ArrayList<>())
                    .add(new Leida(f, orderId.strip(), cliente, TablaHoja.texto(tabla.celda(f, "SKU"))));
        }
        porPedido.keySet().removeAll(pedidosCortados(tabla));
        // C-1: un pedido del ERP sin filas en la hoja todavia no se pone al dia con lo que la hoja tenga con su numero (seria de
        // otro: un script que escribio el mismo); ni su cabecera ni sus lineas
        if (!porPedido.isEmpty()) porPedido.keySet().removeAll(dao.pedidosErpPorEscribir());
        // solo los pedidos que sigue el ERP: con alguna linea movil mapeada a una fila de Pedidos
        porPedido.values().removeIf(ls -> ls.stream().noneMatch(
                l -> l.sku() != null && SincroSimulador.esMovil(l.sku()) && filaAId.containsKey(l.fila().numero())));
        if (porPedido.isEmpty()) return;
        Map<Integer, String> notas = notasDeTarifa(tabla);
        Map<Integer, EstadoLinea> antes = new HashMap<>();
        for (EstadoLinea e : dao.estadosDePedidos(porPedido.keySet())) antes.put(e.idFila(), e);

        // Pedido a pedido: uno que falla (un valor raro de la hoja) no frena a los de detras; al final se avisa.
        int fallidos = 0;
        for (var p : porPedido.entrySet()) {
            try {
                guardarPedido(p.getKey(), p.getValue(), filaAId, tabla, notas, antes, ordenSku, ahora);
            } catch (RuntimeException e) {
                fallidos++;
                log.warn("Ventas: no se pudo poner al dia un pedido del Simulador ({})", e.getClass().getSimpleName());
            }
        }
        if (fallidos > 0) throw new IllegalStateException(fallidos + " pedido(s) del Simulador sin poner al dia");
    }

    private void guardarPedido(String orderId, List<Leida> filasPedido, Map<Integer, Integer> filaAId, TablaHoja tabla,
                               Map<Integer, String> notas, Map<Integer, EstadoLinea> antes, Map<Integer, Integer> ordenSku,
                               LocalDateTime ahora) {
        int idVenta = dao.guardarCabecera(cabecera(orderId, filasPedido, tabla), ahora);
        List<VentasDAO.Complemento> complementos = new ArrayList<>();
        for (Leida l : filasPedido) {
            if (l.sku() == null) continue;
            TablaHoja.Fila f = l.fila();
            if (esComplemento(l.sku())) {
                complementos.add(new VentasDAO.Complemento(f.numero(), l.sku(), entero(tabla.celda(f, "Cantidad")),
                        importe(tabla.celda(f, "Precio"))));
                continue;
            }
            if (!SincroSimulador.esMovil(l.sku())) continue;
            Integer idFila = filaAId.get(f.numero());
            if (idFila == null) continue;
            String lLeida = texto(tabla.celda(f, "IMEI"));
            String mLeida = texto(tabla.celda(f, LecturaSimulador.COLUMNA_M));
            boolean ok = ComparadorHoja.esOk(mLeida);
            dao.guardarLinea(idVenta, new VentasDAO.LineaLeida(idFila, l.sku(), ordenSku.get(f.numero()),
                    importe(tabla.celda(f, "Precio")), notas.get(f.numero())), lLeida, ok);
            EstadoLinea e = antes.get(idFila);
            if (e != null && ComparadorHoja.decidir(e, new ComparadorHoja.Vista(lLeida, mLeida)).adoptar())
                dao.adoptar(idFila, lLeida, ok);
        }
        dao.guardarComplementos(idVenta, complementos);
    }

    /** Las notas de la columna G de la ventana leida que avisan de tarifa (las pone el script de la hoja), por fila. Si falla la
     *  lectura se sigue sin avisos: no debe romper la lectura del Simulador. */
    private Map<Integer, String> notasDeTarifa(TablaHoja tabla) {
        Map<Integer, String> r = new HashMap<>();
        if (tabla.filas().isEmpty()) return r;
        int desde = tabla.filas().stream().mapToInt(TablaHoja.Fila::numero).min().getAsInt();
        int hasta = tabla.filas().stream().mapToInt(TablaHoja.Fila::numero).max().getAsInt();
        try {
            for (var n : sheets.notas(ajustes.hoja(), ajustes.pestana(), "G", desde, hasta).entrySet()) {
                String nota = n.getValue() == null ? "" : n.getValue().strip();
                if (!nota.toLowerCase(Locale.ROOT).contains("tarifa")) continue;
                r.put(n.getKey(), nota.length() > 250 ? nota.substring(0, 250) : nota);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("Ventas: no se pudieron leer las notas del Simulador: {}", e.getClass().getSimpleName());
        } catch (IOException | RuntimeException e) {
            log.warn("Ventas: no se pudieron leer las notas del Simulador: {}", e.getClass().getSimpleName());
        }
        return r;
    }

    private VentasDAO.Cabecera cabecera(String orderId, List<Leida> filas, TablaHoja t) {
        TablaHoja.Fila primera = filas.get(0).fila();
        String cliente = filas.get(0).cliente();
        LocalDateTime fecha = TablaHoja.fecha(t.celda(primera, "Fecha"));
        LocalDateTime factura = TablaHoja.fecha(t.celda(primera, "Fecha factura"));
        String n = TablaHoja.texto(t.celda(primera, "IMPORTE ADEUDADO"));
        String idMarketplace = n != null && !n.matches("-?[0-9.,]+") ? n : null;
        return new VentasDAO.Cabecera(orderId, cliente, fecha == null ? null : fecha.toLocalDate(),
                TablaHoja.texto(t.celda(primera, "Linea facturación")), TablaHoja.texto(t.celda(primera, "Forma de pago")),
                origen(cliente, filas), idMarketplace, factura == null ? null : factura.toLocalDate());
    }

    private String origen(String cliente, List<Leida> filas) {
        for (Leida l : filas) {
            List<JsonNode> celdas = l.fila().celdas();
            String s = celdas.size() > COLUMNA_S ? TablaHoja.texto(celdas.get(COLUMNA_S)) : null;
            if (s != null && s.toUpperCase(Locale.ROOT).startsWith("WEB")) return ORIGEN_WEB;
        }
        String mk = ajustes.marketplace();
        if (cliente != null && !mk.isBlank() && cliente.strip().equalsIgnoreCase(mk.strip())) return ORIGEN_MARKETPLACE;
        return ORIGEN_HOJA;
    }

    private static String texto(JsonNode v) {
        String s = TablaHoja.texto(v);
        return s == null ? "" : s;
    }

    /** Un numero de la hoja (celda numerica o texto «280», «280,50»); null si esta vacia o no es un numero. */
    static BigDecimal importe(JsonNode v) {
        if (v == null || v.isNull() || v.isMissingNode()) return null;
        if (v.isNumber()) return v.decimalValue();
        String s = v.asText().strip().replace("€", "").strip();
        if (s.isEmpty()) return null;
        if (s.contains(",")) s = s.replace(".", "").replace(',', '.');
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static Integer entero(JsonNode v) {
        BigDecimal b = importe(v);
        if (b == null) return null;
        try {
            return b.intValueExact();
        } catch (ArithmeticException e) {
            return null;
        }
    }

    /** Poner el IMEI lo quiere en la L. Quitarlo deja la L vacia y quita tambien el OK: la hoja nunca queda con OK y sin IMEI. */
    @Override
    public void imeiPuesto(int idFila, String imei, Integer idUsu, LocalDateTime ahora) {
        if (!fase2()) return;
        if (imei == null || imei.isBlank()) dao.quitarImei(idFila, ahora);
        else dao.quererL(idFila, imei, ahora);
    }
}
