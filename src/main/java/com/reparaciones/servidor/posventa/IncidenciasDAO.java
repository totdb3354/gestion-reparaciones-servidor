package com.reparaciones.servidor.posventa;

import com.reparaciones.servidor.posventa.VistasIncidencias.CambioVista;
import com.reparaciones.servidor.posventa.VistasIncidencias.Importacion;
import com.reparaciones.servidor.posventa.VistasIncidencias.Mini;
import com.reparaciones.servidor.posventa.VistasIncidencias.NotaVista;
import com.reparaciones.servidor.posventa.VistasIncidencias.NsysVista;
import com.reparaciones.servidor.posventa.VistasIncidencias.Persona;
import com.reparaciones.servidor.posventa.VistasIncidencias.TallerVista;
import com.reparaciones.servidor.posventa.VistasIncidencias.VentaVista;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Lecturas del espejo de incidencias (spec 2026-12-09 §7) y de lo que el ERP sabe del mismo IMEI. Solo SELECT. */
@Repository
public class IncidenciasDAO {

    private static final String COLS_RESUMEN = "ID_INC, NUMERO, CAJA, CREADA, AVISO, CLIENTE, PEDIDO, COMPRA, SKU, MODELO, IMEI,"
            + " IMEI_NUEVO, MOTIVO_TEXTO, ESTADO, ESTADO_DESDE, COMO_LLEGA, ATASCADA, LLEGADA, SOLUCION";
    private static final String COLS_MINI = "ID_INC, NUMERO, MODELO, ESTADO, CREADA, MOTIVO_TEXTO, SOLUCION, ARCHIVO";

    static final String SQL_RESUMENES = "SELECT " + COLS_RESUMEN + " FROM Incidencia WHERE ARCHIVO = 0";
    static final String SQL_MOTIVOS_CLIENTE = "SELECT ID_INC, CLAVE FROM Incidencia_motivo WHERE TIPO = 'CLIENTE' ORDER BY ID_INC, ORDEN";
    static final String SQL_CATALOGO = "SELECT CLAVE, TEXTO FROM Motivo_incidencia ORDER BY ORDEN, CLAVE";
    static final String SQL_PEDIDOS_POR_CLIENTE = "SELECT PLATAFORMA, COUNT(DISTINCT PEDIDO) AS N FROM Pedido_fila"
            + " WHERE PEDIDO IS NOT NULL GROUP BY PLATAFORMA";
    static final String SQL_NSYS = "SELECT ESTADO, LOCATION, GRADE, BATCH FROM Nsys_movil WHERE IMEI_SN = ? ORDER BY CAMBIADO DESC";
    static final String SQL_VENTAS = "SELECT CANAL, PEDIDO, COALESCE(FECHA_COMPRA, FECHA) AS F, PLATAFORMA FROM Pedido_fila"
            + " WHERE IMEI = ? ORDER BY F DESC LIMIT 20";
    static final String SQL_TALLER = "SELECT r.ID_REP, r.FECHA_ASIG, r.FECHA_FIN, t.NOMBRE FROM Reparacion r"
            + " JOIN Tecnico t ON t.ID_TEC = r.ID_TEC WHERE r.IMEI = ? ORDER BY r.FECHA_ASIG DESC LIMIT 20";
    static final String SQL_IMEIS_ABIERTOS = "SELECT ID_INC, NUMERO, ESTADO, IMEI, IMEI_NUEVO FROM Incidencia"
            + " WHERE ARCHIVO = 0 AND ESTADO NOT IN ('enviada','cerrada')";
    static final String SQL_IMPORTACIONES = "SELECT ID_IMP, FICHERO, FECHA_COPIA, INICIO, FIN, RESULTADO, TOTAL, MOTIVO"
            + " FROM Incidencia_importacion ORDER BY ID_IMP DESC LIMIT ?";
    static final String SQL_ULTIMA_OK = "SELECT ID_IMP, FECHA_COPIA, FECHA_DATOS, MODO_PRUEBA, POR_ESTADO, NO_TRADUCIDO"
            + " FROM Incidencia_importacion WHERE RESULTADO = 'OK' ORDER BY ID_IMP DESC LIMIT 1";

    static final String SQL_FILA = "SELECT " + COLS_RESUMEN + ", FECHA_APROX, RECOGIDA_NUM, SEGUIMIENTO_LLEGADA, LLEGADA_QUIEN,"
            + " LLEGADA_ID_USU, LLEGA_CAJA, LLEGA_COMPLEMENTOS, REPARADOR_ID_TEC, REPARADOR_ID_EXT, REPARADOR_TEXTO,"
            + " SOLUCION_MOTIVO, PRESUPUESTO, ACEPTA, DIAGNOSTICO_TEXTO, VUELTA_TRANSPORTISTA, VUELTA_SEGUIMIENTO, VUELTA_FECHA,"
            + " VUELTA_JUNTO, CIERRE_MOTIVO, DOC_TIPO, DOC_NUM, TELEFONO, EMAIL, DIRECCION, WEB_CASO_ID, WEB_ENVIO,"
            + " EXCEL_ESTADO, EXCEL_TECNICOS, EXCEL_CHECK_IMEI, EXCEL_RECEPCION FROM Incidencia WHERE ID_INC = ?";
    static final String SQL_MOTIVOS = "SELECT TIPO, CLAVE FROM Incidencia_motivo WHERE ID_INC = ? ORDER BY TIPO, ORDEN";
    static final String SQL_TECNICOS = "SELECT ID_TEC, ID_EXT, NOMBRE FROM Incidencia_tecnico WHERE ID_INC = ? ORDER BY ORDEN";
    static final String SQL_NOTAS = "SELECT FECHA, QUIEN, ID_USU, TEXTO FROM Incidencia_nota WHERE ID_INC = ? ORDER BY FECHA, ID_NOTA";
    static final String SQL_HISTORIAL = "SELECT FECHA, QUIEN, ID_USU, CAMPO, ANTES, DESPUES FROM Incidencia_historial"
            + " WHERE ID_INC = ? ORDER BY FECHA, ID_HIST";
    static final String SQL_FOTOS = "SELECT COUNT(*) FROM Incidencia_foto WHERE ID_INC = ?";
    static final String SQL_MINIS_CAJA = "SELECT " + COLS_MINI + " FROM Incidencia WHERE CAJA = ? ORDER BY CREADA DESC";
    static final String SQL_MINIS_CLIENTE = "SELECT " + COLS_MINI + " FROM Incidencia WHERE ARCHIVO = 0"
            + " AND ESTADO NOT IN ('enviada','cerrada') AND LOWER(TRIM(CLIENTE)) = LOWER(TRIM(?)) ORDER BY CREADA DESC";
    static final String SQL_MINIS_IMEI = "SELECT " + COLS_MINI + " FROM Incidencia WHERE IMEI = ? OR IMEI_NUEVO = ? ORDER BY CREADA DESC";
    static final String SQL_MINI_IMEI_NUEVO = "SELECT " + COLS_MINI + ", IMEI FROM Incidencia WHERE IMEI_NUEVO = ?"
            + " ORDER BY CREADA DESC LIMIT 1";

    public record FilaResumen(int id, String numero, String caja, LocalDateTime creada, String aviso, String cliente, String pedido,
            LocalDate compra, String sku, String modelo, String imei, String imeiNuevo, String motivoTexto, String estado,
            LocalDateTime estadoDesde, String comoLlega, boolean atascada, LocalDateTime llegada, String solucion) {}

    public record FilaFicha(FilaResumen resumen, boolean fechaAprox, String recogidaNum, String seguimientoLlegada,
            String llegadaQuien, Integer llegadaIdUsu, boolean llegaCaja, boolean llegaComplementos, Integer reparadorIdTec,
            Integer reparadorIdExt, String reparadorTexto, String solucionMotivo, BigDecimal presupuesto, Boolean acepta,
            String diagnosticoTexto, String vueltaTransportista, String vueltaSeguimiento, LocalDate vueltaFecha,
            String vueltaJunto, String cierreMotivo, String docTipo, String docNum, String telefono, String email,
            String direccion, Integer webCasoId, String webEnvio, String excelEstado, String excelTecnicos,
            String excelCheckImei, String excelRecepcion) {}

    public record FilaTecnico(Integer idTec, Integer idExt, String nombre) {}

    /** Una incidencia anterior cuyo IMEI_NUEVO es el IMEI que se busca; {@code imei} es el suyo, para seguir la cadena. */
    public record Origen(Mini mini, String imei) {}

    public record FilaImei(int idInc, String numero, String estado, String imei, String imeiNuevo) {}

    public record UltimaOk(int id, LocalDate fechaCopia,LocalDateTime fechaDatos, boolean modoPrueba, String porEstado, String noTraducido) {}

    private final JdbcTemplate jdbc;

    public IncidenciasDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<FilaResumen> resumenes() {
        return jdbc.query(SQL_RESUMENES, (rs, n) -> resumen(rs));
    }

    /** ID_INC → claves de los motivos del cliente, en orden. */
    public Map<Integer, List<String>> motivosCliente() {
        Map<Integer, List<String>> m = new LinkedHashMap<>();
        jdbc.query(SQL_MOTIVOS_CLIENTE, rs -> {
            m.computeIfAbsent(rs.getInt(1), k -> new java.util.ArrayList<>()).add(rs.getString(2));
        });
        return m;
    }

    /** clave → texto, en el orden del catálogo. */
    public Map<String, String> catalogoMotivos() {
        Map<String, String> m = new LinkedHashMap<>();
        jdbc.query(SQL_CATALOGO, rs -> {
            m.put(rs.getString(1), rs.getString(2));
        });
        return m;
    }

    /** Pedidos distintos por plataforma, con la clave normalizada ({@link Nombres#normalizar}); las que coinciden se suman. */
    public Map<String, Integer> pedidosPorCliente() {
        Map<String, Integer> m = new LinkedHashMap<>();
        jdbc.query(SQL_PEDIDOS_POR_CLIENTE, rs -> {
            String clave = Nombres.normalizar(rs.getString(1));
            m.merge(clave, rs.getInt(2), Integer::sum);
        });
        return m;
    }

    public Optional<FilaFicha> fila(int id) {
        return jdbc.query(SQL_FILA, (rs, n) -> ficha(rs), id).stream().findFirst();
    }

    /** TIPO (CLIENTE o ENCONTRADO) → claves en orden. */
    public Map<String, List<String>> motivos(int id) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        jdbc.query(SQL_MOTIVOS, rs -> {
            m.computeIfAbsent(rs.getString(1), k -> new java.util.ArrayList<>()).add(rs.getString(2));
        }, id);
        return m;
    }

    public List<FilaTecnico> tecnicos(int id) {
        return jdbc.query(SQL_TECNICOS, (rs, n) -> new FilaTecnico(entero(rs, "ID_TEC"), entero(rs, "ID_EXT"), rs.getString("NOMBRE")), id);
    }

    public List<NotaVista> notas(int id) {
        return jdbc.query(SQL_NOTAS, (rs, n) -> new NotaVista(fechaHora(rs, "FECHA"),
                new Persona(rs.getString("QUIEN"), entero(rs, "ID_USU")), rs.getString("TEXTO")), id);
    }

    public List<CambioVista> historial(int id) {
        return jdbc.query(SQL_HISTORIAL, (rs, n) -> new CambioVista(fechaHora(rs, "FECHA"),
                new Persona(rs.getString("QUIEN"), entero(rs, "ID_USU")), rs.getString("CAMPO"), rs.getString("ANTES"),
                rs.getString("DESPUES")), id);
    }

    public int fotos(int id) {
        Integer n = jdbc.queryForObject(SQL_FOTOS, Integer.class, id);
        return n == null ? 0 : n;
    }

    public List<Mini> minisPorCaja(String caja) {
        return jdbc.query(SQL_MINIS_CAJA, (rs, n) -> mini(rs), caja);
    }

    public List<Mini> minisAbiertasDeCliente(String cliente) {
        return jdbc.query(SQL_MINIS_CLIENTE, (rs, n) -> mini(rs), cliente);
    }

    /** Por IMEI o por IMEI_NUEVO, con las del archivo. */
    public List<Mini> minisPorImei(String imei) {
        return jdbc.query(SQL_MINIS_IMEI, (rs, n) -> mini(rs), imei, imei);
    }

    public Optional<Origen> miniConImeiNuevo(String imei) {
        return jdbc.query(SQL_MINI_IMEI_NUEVO, (rs, n) -> new Origen(mini(rs), rs.getString("IMEI")), imei).stream().findFirst();
    }

    public List<NsysVista> nsys(String imei) {
        return jdbc.query(SQL_NSYS, (rs, n) -> new NsysVista(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)), imei);
    }

    public List<VentaVista> ventas(String imei) {
        return jdbc.query(SQL_VENTAS, (rs, n) -> new VentaVista(rs.getString("CANAL"), rs.getString("PEDIDO"), fecha(rs, "F"),
                rs.getString("PLATAFORMA")), imei);
    }

    public List<TallerVista> taller(String imei) {
        return jdbc.query(SQL_TALLER, (rs, n) -> new TallerVista(rs.getString("ID_REP"), fechaHora(rs, "FECHA_ASIG"),
                fechaHora(rs, "FECHA_FIN"), rs.getString("NOMBRE")), imei);
    }

    public List<FilaImei> imeisAbiertos() {
        return jdbc.query(SQL_IMEIS_ABIERTOS, (rs, n) -> new FilaImei(rs.getInt("ID_INC"), rs.getString("NUMERO"),
                rs.getString("ESTADO"), rs.getString("IMEI"), rs.getString("IMEI_NUEVO")));
    }

    public List<Importacion> importaciones(int limite) {
        return jdbc.query(SQL_IMPORTACIONES, (rs, n) -> new Importacion(rs.getInt("ID_IMP"), rs.getString("FICHERO"),
                fecha(rs, "FECHA_COPIA"), fechaHora(rs, "INICIO"), fechaHora(rs, "FIN"), rs.getString("RESULTADO"),
                entero(rs, "TOTAL"), rs.getString("MOTIVO")), limite);
    }

    public Optional<UltimaOk> ultimaOk() {
        return jdbc.query(SQL_ULTIMA_OK, (rs, n) -> new UltimaOk(rs.getInt("ID_IMP"), fecha(rs, "FECHA_COPIA"), fechaHora(rs, "FECHA_DATOS"),
                rs.getBoolean("MODO_PRUEBA"), rs.getString("POR_ESTADO"), rs.getString("NO_TRADUCIDO"))).stream().findFirst();
    }

    // ---- mapeo

    private static FilaResumen resumen(ResultSet rs) throws SQLException {
        return new FilaResumen(rs.getInt("ID_INC"), rs.getString("NUMERO"), rs.getString("CAJA"), fechaHora(rs, "CREADA"),
                rs.getString("AVISO"), rs.getString("CLIENTE"), rs.getString("PEDIDO"), fecha(rs, "COMPRA"), rs.getString("SKU"),
                rs.getString("MODELO"), rs.getString("IMEI"), rs.getString("IMEI_NUEVO"), rs.getString("MOTIVO_TEXTO"),
                rs.getString("ESTADO"), fechaHora(rs, "ESTADO_DESDE"), rs.getString("COMO_LLEGA"), rs.getBoolean("ATASCADA"),
                fechaHora(rs, "LLEGADA"), rs.getString("SOLUCION"));
    }

    private static FilaFicha ficha(ResultSet rs) throws SQLException {
        return new FilaFicha(resumen(rs), rs.getBoolean("FECHA_APROX"), rs.getString("RECOGIDA_NUM"),
                rs.getString("SEGUIMIENTO_LLEGADA"), rs.getString("LLEGADA_QUIEN"), entero(rs, "LLEGADA_ID_USU"),
                rs.getBoolean("LLEGA_CAJA"), rs.getBoolean("LLEGA_COMPLEMENTOS"), entero(rs, "REPARADOR_ID_TEC"),
                entero(rs, "REPARADOR_ID_EXT"), rs.getString("REPARADOR_TEXTO"), rs.getString("SOLUCION_MOTIVO"),
                rs.getBigDecimal("PRESUPUESTO"), booleano(rs, "ACEPTA"), rs.getString("DIAGNOSTICO_TEXTO"),
                rs.getString("VUELTA_TRANSPORTISTA"), rs.getString("VUELTA_SEGUIMIENTO"), fecha(rs, "VUELTA_FECHA"),
                rs.getString("VUELTA_JUNTO"), rs.getString("CIERRE_MOTIVO"), rs.getString("DOC_TIPO"), rs.getString("DOC_NUM"),
                rs.getString("TELEFONO"), rs.getString("EMAIL"), rs.getString("DIRECCION"), entero(rs, "WEB_CASO_ID"),
                rs.getString("WEB_ENVIO"), rs.getString("EXCEL_ESTADO"), rs.getString("EXCEL_TECNICOS"),
                rs.getString("EXCEL_CHECK_IMEI"), rs.getString("EXCEL_RECEPCION"));
    }

    private static Mini mini(ResultSet rs) throws SQLException {
        return new Mini(rs.getInt("ID_INC"), rs.getString("NUMERO"), rs.getString("MODELO"), rs.getString("ESTADO"),
                fechaHora(rs, "CREADA"), rs.getString("MOTIVO_TEXTO"), rs.getString("SOLUCION"), rs.getBoolean("ARCHIVO"));
    }

    private static LocalDateTime fechaHora(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toLocalDateTime();
    }

    private static LocalDate fecha(ResultSet rs, String col) throws SQLException {
        Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    private static Integer entero(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static Boolean booleano(ResultSet rs, String col) throws SQLException {
        boolean v = rs.getBoolean(col);
        return rs.wasNull() ? null : v;
    }
}
