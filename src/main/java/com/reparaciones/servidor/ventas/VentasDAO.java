package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.pedidos.FilasDAO;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Acceso a Venta_pedido, Venta_linea y Venta_complemento (Simulador fase 2). */
@Repository
public class VentasDAO {

    public record Cabecera(String orderId, String cliente, LocalDate fecha, String lineaFact, String formaPago,
                           String origen, String idMarketplace, LocalDate facturadoEn) {}
    public record Complemento(int orden, String sku, Integer cantidad, BigDecimal precio) {}
    public record LineaLeida(int idFila, String sku, int ordenSku, BigDecimal precio, String avisoPrecio) {}
    /** Una cabecera para la vista Simulador (con su espera y su nota). */
    public record PedidoAbierto(int idVenta, String orderId, String cliente, LocalDate fecha, String origen, String idMarketplace,
                                String lineaFact, String formaPago, LocalDate facturadoEn, LocalDateTime enEsperaEn, String nota) {}
    /** Una linea para la vista Simulador: su estado frente a la hoja y lo que solo se enseña. */
    public record LineaAbierta(EstadoLinea estado, String ultimoError, String avisoPrecio, BigDecimal precio) {}
    /** Pedidos con sus lineas y complementos (por ID_VENTA, en el orden de la base). */
    public record Abiertos(List<PedidoAbierto> pedidos, Map<Integer, List<LineaAbierta>> lineas, Map<Integer, List<Complemento>> complementos) {}

    /** Intentos de volcar una linea antes de dejarla en error final (ya no se reintenta sola: espera a una persona). */
    public static final int MAX_INTENTOS = 10;
    /** Espera creciente tras cada fallo de una linea: 20 s, 40 s, 80 s... hasta 30 min. */
    static final int ESPERA_BASE_S = 20;
    static final int ESPERA_MAX_S = 1800;
    /** Anchos de las columnas (migracion-ventas-simulador.sql): lo leido de la hoja se recorta antes de guardarlo. */
    static final int ANCHO_ORDER_ID = 30, ANCHO_CLIENTE = 150, ANCHO_LINEA_FACT = 10, ANCHO_FORMA_PAGO = 40, ANCHO_ORIGEN = 12,
            ANCHO_ID_MARKETPLACE = 60, ANCHO_SKU = 60, ANCHO_L = 60, ANCHO_AVISO = 250;

    static final String SQL_CABECERA = "INSERT INTO Venta_pedido (ORDER_ID, CLIENTE, FECHA, LINEA_FACT, FORMA_PAGO, ORIGEN, ID_MARKETPLACE, FACTURADO_EN, VISTO_EN)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE CLIENTE = VALUES(CLIENTE), FECHA = VALUES(FECHA),"
            + " LINEA_FACT = VALUES(LINEA_FACT), FORMA_PAGO = VALUES(FORMA_PAGO),"
            + " ORIGEN = IF(ORIGEN = 'ERP', ORIGEN, VALUES(ORIGEN)), ID_MARKETPLACE = VALUES(ID_MARKETPLACE),"
            + " FACTURADO_EN = VALUES(FACTURADO_EN), VISTO_EN = VALUES(VISTO_EN)";
    static final String SQL_ID_VENTA = "SELECT ID_VENTA FROM Venta_pedido WHERE ORDER_ID = ?";
    static final String SQL_BORRAR_COMPLEMENTOS = "DELETE FROM Venta_complemento WHERE ID_VENTA = ?";
    static final String SQL_COMPLEMENTO = "INSERT INTO Venta_complemento (ID_VENTA, ORDEN, SKU, CANTIDAD, PRECIO) VALUES (?, ?, ?, ?, ?)";
    static final String SQL_LINEA = "INSERT INTO Venta_linea (ID_FILA, ID_VENTA, SKU, ORDEN_SKU, L_HOJA, OK_HOJA, PRECIO, AVISO_PRECIO)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE ID_VENTA = VALUES(ID_VENTA), SKU = VALUES(SKU),"
            + " ORDEN_SKU = VALUES(ORDEN_SKU), PRECIO = VALUES(PRECIO), AVISO_PRECIO = VALUES(AVISO_PRECIO)";
    static final String SQL_ADOPTAR = "UPDATE Venta_linea SET L_HOJA = ?, OK_HOJA = ? WHERE ID_FILA = ?";
    static final String SQL_CONFLICTO = "UPDATE Venta_linea SET CONFLICTO_EN = ?, CONFLICTO_HOJA = ?, CONFLICTO_COL = ? WHERE ID_FILA = ? AND CONFLICTO_EN IS NULL";
    // Lo que quiere una persona (L, OK, quitar el IMEI) vuelve a intentarse desde cero, aunque la linea estuviera en error final.
    static final String SQL_QUERER_L = "UPDATE Venta_linea SET L_ERP = ?, INTENTOS = 0, ULTIMO_INTENTO = NULL,"
            + " PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?) WHERE ID_FILA = ?";
    static final String SQL_QUERER_OK = "UPDATE Venta_linea SET OK_ERP = ?, OK_EN = IF(? AND OK_EN IS NULL, ?, OK_EN), OK_USU = IF(?, ?, OK_USU),"
            + " INTENTOS = 0, ULTIMO_INTENTO = NULL, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?) WHERE ID_FILA = ?";
    /** Quitar el IMEI: la L vacia y, si la linea tenia el OK (del ERP o de la hoja), tambien sin OK; nunca queda un OK sin IMEI. */
    static final String SQL_QUITAR_IMEI = "UPDATE Venta_linea SET L_ERP = '', OK_ERP = IF(COALESCE(OK_ERP, OK_HOJA), 0, OK_ERP), INTENTOS = 0,"
            + " ULTIMO_INTENTO = NULL, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?) WHERE ID_FILA = ?";
    static final String SQL_VOLCADA = "UPDATE Venta_linea SET L_HOJA = ?, OK_HOJA = ?, INTENTOS = 0, ULTIMO_ERROR = NULL, ULTIMO_INTENTO = NULL,"
            + " PENDIENTE_DESDE = IF(L_ERP <=> ? AND OK_ERP <=> ?, NULL, PENDIENTE_DESDE) WHERE ID_FILA = ?";
    static final String SQL_FALLO = "UPDATE Venta_linea SET INTENTOS = INTENTOS + 1, ULTIMO_ERROR = ?, ULTIMO_INTENTO = ? WHERE ID_FILA = ?";
    static final String SQL_REINTENTAR = "UPDATE Venta_linea SET INTENTOS = 0, ULTIMO_INTENTO = NULL, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?)"
            + " WHERE ID_FILA = ?";
    // CONFLICTO_HOJA de la columna M guarda el texto crudo de la hoja; '= OK' depende de la collation insensible a mayusculas de MariaDB.
    // PENDIENTE_DESDE va primero: se decide con los valores de antes (la otra columna puede seguir pendiente de volcar).
    static final String SQL_RESOLVER_HOJA = "UPDATE Venta_linea SET PENDIENTE_DESDE = CASE"
            + " WHEN CONFLICTO_COL = 'L' AND OK_ERP IS NOT NULL AND OK_ERP <> OK_HOJA THEN PENDIENTE_DESDE"
            + " WHEN CONFLICTO_COL = 'M' AND L_ERP IS NOT NULL AND NOT (L_ERP <=> L_HOJA) THEN PENDIENTE_DESDE ELSE NULL END,"
            + " L_ERP = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_ERP END,"
            + " OK_ERP = CASE WHEN CONFLICTO_COL = 'M' THEN (CONFLICTO_HOJA = 'OK') ELSE OK_ERP END,"
            + " L_HOJA = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_HOJA END,"
            + " OK_HOJA = CASE WHEN CONFLICTO_COL = 'M' THEN (CONFLICTO_HOJA = 'OK') ELSE OK_HOJA END,"
            + " CONFLICTO_EN = NULL, CONFLICTO_HOJA = NULL, CONFLICTO_COL = NULL, INTENTOS = 0, ULTIMO_ERROR = NULL, ULTIMO_INTENTO = NULL"
            + " WHERE ID_FILA = ?";
    static final String SQL_RESOLVER_ERP = "UPDATE Venta_linea SET L_HOJA = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_HOJA END,"
            + " OK_HOJA = CASE WHEN CONFLICTO_COL = 'M' THEN (CONFLICTO_HOJA = 'OK') ELSE OK_HOJA END,"
            + " CONFLICTO_EN = NULL, CONFLICTO_HOJA = NULL, CONFLICTO_COL = NULL, INTENTOS = 0, ULTIMO_INTENTO = NULL,"
            + " PENDIENTE_DESDE = ? WHERE ID_FILA = ?";
    static final String SQL_ESTADOS = "SELECT l.ID_FILA, l.ID_VENTA, v.ORDER_ID, l.SKU, l.ORDEN_SKU, l.L_HOJA, l.OK_HOJA, l.L_ERP, l.OK_ERP, l.OK_EN,"
            + " l.PENDIENTE_DESDE, l.INTENTOS, l.CONFLICTO_EN, l.CONFLICTO_HOJA, l.CONFLICTO_COL FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA";
    /** Las que toca intentar ya: sin conflicto, sin error final y pasada la espera creciente desde el ultimo fallo. */
    static final String SQL_PENDIENTES = SQL_ESTADOS + " WHERE l.PENDIENTE_DESDE IS NOT NULL AND l.CONFLICTO_EN IS NULL AND l.INTENTOS < " + MAX_INTENTOS
            + " AND (l.ULTIMO_INTENTO IS NULL OR l.ULTIMO_INTENTO <= TIMESTAMPADD(SECOND, -LEAST(" + ESPERA_BASE_S
            + " << LEAST(GREATEST(l.INTENTOS - 1, 0), 7), " + ESPERA_MAX_S + "), ?))"
            + " ORDER BY l.INTENTOS, l.PENDIENTE_DESDE LIMIT ?";
    static final String SQL_CONTAR_PENDIENTES = "SELECT COUNT(*) FROM Venta_linea WHERE PENDIENTE_DESDE IS NOT NULL AND CONFLICTO_EN IS NULL"
            + " AND INTENTOS < " + MAX_INTENTOS;
    static final String SQL_ESPERA = "UPDATE Venta_pedido SET EN_ESPERA_EN = ?, EN_ESPERA_USU = ? WHERE ORDER_ID = ?";
    static final String SQL_NOTA = "UPDATE Venta_pedido SET NOTA = ? WHERE ORDER_ID = ?";
    static final String SQL_ID_VENTA_DE_FILA = "SELECT ID_VENTA FROM Venta_linea WHERE ID_FILA = ?";
    static final String SQL_FILAS_DE = "SELECT l.ID_FILA FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA"
            + " WHERE v.ORDER_ID = ? ORDER BY l.ORDEN_SKU, l.ID_FILA";

    static final String SQL_PEDIDOS = "SELECT ID_VENTA, ORDER_ID, CLIENTE, FECHA, ORIGEN, ID_MARKETPLACE, LINEA_FACT, FORMA_PAGO,"
            + " FACTURADO_EN, EN_ESPERA_EN, NOTA FROM Venta_pedido WHERE ";
    static final String SQL_ABIERTOS = "(FACTURADO_EN IS NULL AND (FECHA >= ? OR FECHA IS NULL OR ORIGEN = 'ERP'))";
    static final String SQL_SEGUIDAS = "SELECT l.ID_FILA FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA"
            + " WHERE v.FACTURADO_EN IS NULL AND l.ID_FILA IN (%s)";
    static final String SQL_FACTURADO_DE_FILA = "SELECT v.FACTURADO_EN FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA"
            + " WHERE l.ID_FILA = ?";
    static final String SQL_LINEAS_DE = "SELECT l.ID_FILA, l.ID_VENTA, v.ORDER_ID, l.SKU, l.ORDEN_SKU, l.L_HOJA, l.OK_HOJA, l.L_ERP, l.OK_ERP,"
            + " l.OK_EN, l.PENDIENTE_DESDE, l.INTENTOS, l.CONFLICTO_EN, l.CONFLICTO_HOJA, l.CONFLICTO_COL, l.ULTIMO_ERROR, l.AVISO_PRECIO, l.PRECIO"
            + " FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA WHERE l.ID_VENTA IN (%s) ORDER BY l.ID_VENTA, l.ID_FILA";
    static final String SQL_COMPLEMENTOS_DE = "SELECT ID_VENTA, ORDEN, SKU, CANTIDAD, PRECIO FROM Venta_complemento WHERE ID_VENTA IN (%s)"
            + " ORDER BY ID_VENTA, ORDEN";
    static final String SQL_PENDIENTES_VIEJAS = "SELECT COUNT(*) FROM Venta_linea WHERE PENDIENTE_DESDE IS NOT NULL AND CONFLICTO_EN IS NULL"
            + " AND INTENTOS < " + MAX_INTENTOS + " AND PENDIENTE_DESDE < ?";

    private static final RowMapper<EstadoLinea> ESTADO = VentasDAO::estado;

    private final JdbcTemplate jdbc;

    public VentasDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static EstadoLinea estado(ResultSet rs, int n) throws SQLException {
        return new EstadoLinea(rs.getInt("ID_FILA"), rs.getInt("ID_VENTA"), rs.getString("ORDER_ID"), rs.getString("SKU"),
                rs.getInt("ORDEN_SKU"), rs.getString("L_HOJA"), rs.getBoolean("OK_HOJA"), rs.getString("L_ERP"),
                rs.getObject("OK_ERP") == null ? null : rs.getBoolean("OK_ERP"), dt(rs.getTimestamp("OK_EN")),
                dt(rs.getTimestamp("PENDIENTE_DESDE")), rs.getInt("INTENTOS"), dt(rs.getTimestamp("CONFLICTO_EN")),
                rs.getString("CONFLICTO_HOJA"), rs.getString("CONFLICTO_COL"));
    }

    private static LocalDateTime dt(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }

    private static Timestamp ts(LocalDateTime d) {
        return d == null ? null : Timestamp.valueOf(d);
    }

    /** Recorta al ancho de la columna (null sigue null): una celda larga de la hoja no debe romper la lectura. */
    static String corta(String s, int ancho) {
        return s == null || s.length() <= ancho ? s : s.substring(0, ancho);
    }

    private static Date fecha(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }

    /** Inserta o actualiza la cabecera por ORDER_ID (no toca EN_ESPERA_*, NOTA); devuelve ID_VENTA. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int guardarCabecera(Cabecera c, LocalDateTime ahora) {
        String orderId = corta(c.orderId(), ANCHO_ORDER_ID);
        jdbc.update(SQL_CABECERA, orderId, corta(c.cliente(), ANCHO_CLIENTE), fecha(c.fecha()), corta(c.lineaFact(), ANCHO_LINEA_FACT),
                corta(c.formaPago(), ANCHO_FORMA_PAGO), corta(c.origen(), ANCHO_ORIGEN), corta(c.idMarketplace(), ANCHO_ID_MARKETPLACE),
                fecha(c.facturadoEn()), ts(ahora));
        return jdbc.queryForObject(SQL_ID_VENTA, Integer.class, orderId);
    }

    /** Reescribe los complementos del pedido. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void guardarComplementos(int idVenta, List<Complemento> lista) {
        jdbc.update(SQL_BORRAR_COMPLEMENTOS, idVenta);
        if (lista.isEmpty()) return;
        List<Object[]> lote = new ArrayList<>();
        for (Complemento c : lista) lote.add(new Object[]{idVenta, c.orden(), corta(c.sku(), ANCHO_SKU), c.cantidad(), c.precio()});
        jdbc.batchUpdate(SQL_COMPLEMENTO, lote);
    }

    /** Inserta la linea si no existe (L_HOJA/OK_HOJA = lo leido) o pone al dia SKU, ORDEN_SKU, PRECIO, AVISO_PRECIO. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void guardarLinea(int idVenta, LineaLeida l, String lHoja, boolean okHoja) {
        jdbc.update(SQL_LINEA, l.idFila(), idVenta, corta(l.sku(), ANCHO_SKU), l.ordenSku(), corta(lHoja, ANCHO_L), okHoja, l.precio(),
                corta(l.avisoPrecio(), ANCHO_AVISO));
    }

    /** El ERP adopta lo de la hoja como ultimo visto. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void adoptar(int idFila, String lHoja, boolean okHoja) {
        jdbc.update(SQL_ADOPTAR, corta(lHoja, ANCHO_L), okHoja, idFila);
    }

    /** Apunta un conflicto (si no hay otro abierto). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void conflicto(int idFila, String columna, String valorHoja, LocalDateTime ahora) {
        jdbc.update(SQL_CONFLICTO, ts(ahora), corta(valorHoja, ANCHO_L), columna, idFila);
    }

    public Map<Integer, EstadoLinea> estados(Collection<Integer> idFilas) {
        Map<Integer, EstadoLinea> r = new LinkedHashMap<>();
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idFilas))))
            for (EstadoLinea e : jdbc.query(SQL_ESTADOS + " WHERE l.ID_FILA IN (" + FilasDAO.marcas(tanda.size()) + ")", ESTADO, tanda.toArray()))
                r.put(e.idFila(), e);
        return r;
    }

    public List<EstadoLinea> estadosDePedidos(Collection<String> orderIds) {
        List<EstadoLinea> r = new ArrayList<>();
        for (List<String> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(orderIds))))
            r.addAll(jdbc.query(SQL_ESTADOS + " WHERE v.ORDER_ID IN (" + FilasDAO.marcas(tanda.size()) + ")", ESTADO, tanda.toArray()));
        return r;
    }

    /** Las que toca intentar a {@code ahora}: PENDIENTE_DESDE no nulo, sin conflicto, sin error final ({@link #MAX_INTENTOS}) y pasada
     *  su espera creciente desde el ultimo fallo; las que menos han fallado y mas antiguas primero. */
    public List<EstadoLinea> pendientes(int tope, LocalDateTime ahora) {
        return jdbc.query(SQL_PENDIENTES, ESTADO, ts(ahora), tope);
    }

    /** Lineas en la cola de volcado (esperando o no), sin las de conflicto ni las de error final. */
    public int contarPendientes() {
        Integer n = jdbc.queryForObject(SQL_CONTAR_PENDIENTES, Integer.class);
        return n == null ? 0 : n;
    }

    /** Lo que quiere el ERP; marca pendiente (PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ahora)). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quererL(int idFila, String l, LocalDateTime ahora) {
        jdbc.update(SQL_QUERER_L, corta(l, ANCHO_L), ts(ahora), idFila);
    }

    /** Se quito el IMEI de la fila: la L vacia y, si tenia el OK, tambien sin OK (van juntas a la hoja). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quitarImei(int idFila, LocalDateTime ahora) {
        jdbc.update(SQL_QUITAR_IMEI, ts(ahora), idFila);
    }

    /** Una persona pide volver a escribir una linea en error final: vuelve a la cola desde cero. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reintentar(int idFila, LocalDateTime ahora) {
        jdbc.update(SQL_REINTENTAR, ts(ahora), idFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quererOk(int idFila, boolean ok, Integer idUsu, LocalDateTime ahora) {
        jdbc.update(SQL_QUERER_OK, ok, ok, ts(ahora), ok, idUsu, ts(ahora), idFila);
    }

    /** Volcado hecho: L_HOJA/OK_HOJA = lo escrito. Quita el pendiente solo si L_ERP/OK_ERP siguen como se vieron al empezar la
     *  pasada ({@code lErpVisto}/{@code okErpVisto}); si logistica cambio algo durante el volcado, sigue pendiente. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void volcada(int idFila, String l, boolean ok, String lErpVisto, Boolean okErpVisto) {
        jdbc.update(SQL_VOLCADA, l, ok, lErpVisto, okErpVisto, idFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void fallo(int idFila, String error, LocalDateTime ahora) {
        jdbc.update(SQL_FALLO, corta(error, 200), ts(ahora), idFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resolver(int idFila, boolean quedarseHoja, LocalDateTime ahora) {
        if (quedarseHoja) jdbc.update(SQL_RESOLVER_HOJA, idFila);
        else jdbc.update(SQL_RESOLVER_ERP, ts(ahora), idFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void espera(String orderId, boolean enEspera, Integer idUsu, LocalDateTime ahora) {
        jdbc.update(SQL_ESPERA, enEspera ? ts(ahora) : null, enEspera ? idUsu : null, orderId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void notaPedido(String orderId, String nota) {
        jdbc.update(SQL_NOTA, nota, orderId);
    }

    public Optional<Integer> idVentaDeFila(int idFila) {
        return jdbc.queryForList(SQL_ID_VENTA_DE_FILA, Integer.class, idFila).stream().findFirst();
    }

    public List<Integer> filasDe(String orderId) {
        return jdbc.queryForList(SQL_FILAS_DE, Integer.class, orderId);
    }

    /** De esas filas, las que tienen linea en un pedido sin facturar (las que el ERP sigue y deja editar). Sin ids, sin consulta. */
    public Set<Integer> seguidas(Collection<Integer> idFilas) {
        Set<Integer> r = new LinkedHashSet<>();
        if (idFilas == null || idFilas.isEmpty()) return r;
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idFilas))))
            r.addAll(jdbc.queryForList(String.format(SQL_SEGUIDAS, FilasDAO.marcas(tanda.size())), Integer.class, tanda.toArray()));
        return r;
    }

    /** Si el pedido de la linea de esa fila esta facturado (solo la cabecera); false si la fila no tiene linea. */
    public boolean facturadoDeFila(int idFila) {
        List<Date> f = jdbc.queryForList(SQL_FACTURADO_DE_FILA, Date.class, idFila);
        return !f.isEmpty() && f.get(0) != null;
    }

    public boolean existePedido(String orderId) {
        return !jdbc.queryForList(SQL_ID_VENTA, Integer.class, orderId).isEmpty();
    }

    /** Vista Simulador: los pedidos sin facturar con FECHA desde hace {@code dias} dias y todos los del ERP sin facturar; con
     *  {@code conCerrados}, tambien los facturados desde hace {@code dias} dias. Con sus lineas y complementos. */
    public Abiertos abiertos(int dias, boolean conCerrados, LocalDate hoy) {
        Date desde = fecha(hoy.minusDays(dias));
        if (conCerrados) return cargar(SQL_PEDIDOS + SQL_ABIERTOS + " OR FACTURADO_EN >= ?", desde, desde);
        return cargar(SQL_PEDIDOS + SQL_ABIERTOS, desde);
    }

    /** Un pedido (facturado o no) con sus lineas y complementos; sin pedidos si no existe. */
    public Abiertos pedido(String orderId) {
        return cargar(SQL_PEDIDOS + "ORDER_ID = ?", orderId);
    }

    /** Lineas pendientes de volcar (sin conflicto) desde antes de {@code limite}. */
    public int pendientesViejas(LocalDateTime limite) {
        Integer n = jdbc.queryForObject(SQL_PENDIENTES_VIEJAS, Integer.class, ts(limite));
        return n == null ? 0 : n;
    }

    private record ComplementoDe(int idVenta, Complemento complemento) {}

    private Abiertos cargar(String sql, Object... args) {
        List<PedidoAbierto> pedidos = jdbc.query(sql, VentasDAO::pedidoAbierto, args);
        if (pedidos.isEmpty()) return new Abiertos(List.of(), Map.of(), Map.of());
        List<Integer> ids = pedidos.stream().map(PedidoAbierto::idVenta).toList();
        Map<Integer, List<LineaAbierta>> lineas = new LinkedHashMap<>();
        Map<Integer, List<Complemento>> complementos = new LinkedHashMap<>();
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(ids))) {
            String marcas = FilasDAO.marcas(tanda.size());
            for (LineaAbierta l : jdbc.query(String.format(SQL_LINEAS_DE, marcas), (rs, n) -> new LineaAbierta(estado(rs, n),
                    rs.getString("ULTIMO_ERROR"), rs.getString("AVISO_PRECIO"), rs.getBigDecimal("PRECIO")), tanda.toArray()))
                lineas.computeIfAbsent(l.estado().idVenta(), k -> new ArrayList<>()).add(l);
            for (ComplementoDe c : jdbc.query(String.format(SQL_COMPLEMENTOS_DE, marcas), (rs, n) -> new ComplementoDe(rs.getInt("ID_VENTA"),
                    new Complemento(rs.getInt("ORDEN"), rs.getString("SKU"), rs.getObject("CANTIDAD") == null ? null : rs.getInt("CANTIDAD"),
                            rs.getBigDecimal("PRECIO"))), tanda.toArray()))
                complementos.computeIfAbsent(c.idVenta(), k -> new ArrayList<>()).add(c.complemento());
        }
        return new Abiertos(pedidos, lineas, complementos);
    }

    private static PedidoAbierto pedidoAbierto(ResultSet rs, int n) throws SQLException {
        Date f = rs.getDate("FECHA"), fact = rs.getDate("FACTURADO_EN");
        return new PedidoAbierto(rs.getInt("ID_VENTA"), rs.getString("ORDER_ID"), rs.getString("CLIENTE"), f == null ? null : f.toLocalDate(),
                rs.getString("ORIGEN"), rs.getString("ID_MARKETPLACE"), rs.getString("LINEA_FACT"), rs.getString("FORMA_PAGO"),
                fact == null ? null : fact.toLocalDate(), dt(rs.getTimestamp("EN_ESPERA_EN")), rs.getString("NOTA"));
    }
}
