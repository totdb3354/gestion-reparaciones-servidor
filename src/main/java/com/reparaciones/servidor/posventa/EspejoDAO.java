package com.reparaciones.servidor.posventa;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/** Escribe el espejo de incidencias (se sustituye entero en una transacción) y registra cada importación. */
@Repository
public class EspejoDAO {

    public static final String OK = "OK", RECHAZADO = "RECHAZADO", ERROR = "ERROR", EN_CURSO = "EN_CURSO";
    private static final Set<String> RESULTADOS = Set.of(OK, RECHAZADO, ERROR, EN_CURSO);

    static final List<String> SQL_BORRAR = List.of("DELETE FROM Incidencia_motivo", "DELETE FROM Incidencia_tecnico",
            "DELETE FROM Incidencia_nota", "DELETE FROM Incidencia_historial", "DELETE FROM Incidencia_foto",
            "DELETE FROM Incidencia");
    static final String SQL_INSERT_INCIDENCIA = "INSERT INTO Incidencia (ID_INC, NUMERO, CAJA, CREADA, FECHA_APROX, AVISO, CLIENTE,"
            + " PEDIDO, COMPRA, SKU, MODELO, IMEI, IMEI_NUEVO, MOTIVO_TEXTO, ESTADO, ESTADO_DESDE, ATASCADA, ARCHIVO, COMO_LLEGA,"
            + " RECOGIDA_NUM, SEGUIMIENTO_LLEGADA, LLEGADA, LLEGADA_QUIEN, LLEGADA_ID_USU, LLEGA_CAJA, LLEGA_COMPLEMENTOS,"
            + " REPARADOR_ID_TEC, REPARADOR_ID_EXT, REPARADOR_TEXTO, SOLUCION, SOLUCION_MOTIVO, PRESUPUESTO, ACEPTA,"
            + " DIAGNOSTICO_TEXTO, VUELTA_TRANSPORTISTA, VUELTA_SEGUIMIENTO, VUELTA_FECHA, VUELTA_JUNTO, CIERRE_MOTIVO, DOC_TIPO,"
            + " DOC_NUM, TELEFONO, EMAIL, DIRECCION, WEB_CASO_ID, WEB_ENVIO, WEB_CLIENTE_ID, WEB_EMAIL, WEB_TELEFONO,"
            + " WEB_RECOGIDA, WEB_SEGUIMIENTO, EXCEL_ESTADO, EXCEL_TECNICOS, EXCEL_CHECK_IMEI, EXCEL_RECEPCION, VERSION)"
            + " VALUES (" + "?, ".repeat(55) + "?)";
    static final String SQL_INSERT_MOTIVO = "INSERT INTO Incidencia_motivo (ID_INC, TIPO, CLAVE, ORDEN) VALUES (?, ?, ?, ?)";
    static final String SQL_INSERT_TECNICO = "INSERT INTO Incidencia_tecnico (ID_INC, ORDEN, ID_TEC, ID_EXT, NOMBRE) VALUES (?, ?, ?, ?, ?)";
    static final String SQL_INSERT_NOTA = "INSERT INTO Incidencia_nota (ID_INC, FECHA, QUIEN, ID_USU, TEXTO) VALUES (?, ?, ?, ?, ?)";
    static final String SQL_INSERT_HISTORIAL = "INSERT INTO Incidencia_historial (ID_INC, FECHA, QUIEN, ID_USU, CAMPO, ANTES, DESPUES)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?)";
    static final String SQL_INSERT_FOTO = "INSERT IGNORE INTO Incidencia_foto (ID_INC, ARCHIVO, PENDIENTE) VALUES (?, ?, ?)";
    static final String SQL_INSERT_MOTIVO_ANADIDO = "INSERT IGNORE INTO Motivo_incidencia (CLAVE, TEXTO, ORIGEN, ORDEN)"
            + " VALUES (?, ?, 'ANADIDO', 999)";
    static final String SQL_EMPEZAR = "INSERT INTO Incidencia_importacion (FICHERO, ID_DRIVE, FECHA_COPIA, FECHA_DATOS, INICIO, RESULTADO)"
            + " VALUES (?, ?, ?, ?, ?, 'EN_CURSO')";
    static final String SQL_TERMINAR = "UPDATE Incidencia_importacion SET RESULTADO = ?, TOTAL = ?, POR_ESTADO = ?, NO_TRADUCIDO = ?,"
            + " MODO_PRUEBA = ?, MOTIVO = ?, FIN = ? WHERE ID_IMP = ?";
    static final String SQL_TOTAL_ULTIMA = "SELECT TOTAL FROM Incidencia_importacion WHERE RESULTADO = 'OK' ORDER BY ID_IMP DESC LIMIT 1";
    static final String SQL_TECNICOS = "SELECT ID_TEC, NOMBRE FROM Tecnico";
    static final String SQL_EXTERNOS = "SELECT ID_EXT, NOMBRE FROM Reparador_externo";
    static final String SQL_USUARIOS = "SELECT ID_USU, NOMBRE, NOMBRE_USUARIO FROM Usuario";
    static final String SQL_MOTIVOS = "SELECT CLAVE FROM Motivo_incidencia";

    private final JdbcTemplate jdbc;

    public EspejoDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void reemplazar(Espejo.Completo e) {
        SQL_BORRAR.forEach(jdbc::update);
        lote(SQL_INSERT_INCIDENCIA, e.incidencias().stream().map(EspejoDAO::fila).toList());
        lote(SQL_INSERT_MOTIVO, e.motivos().stream()
                .map(m -> new Object[]{m.idInc(), m.tipo(), m.clave(), m.orden()}).toList());
        lote(SQL_INSERT_TECNICO, e.tecnicos().stream()
                .map(t -> new Object[]{t.idInc(), t.orden(), t.idTec(), t.idExt(), t.nombre()}).toList());
        lote(SQL_INSERT_NOTA, e.notas().stream()
                .map(n -> new Object[]{n.idInc(), ts(n.fecha()), n.quien(), n.idUsu(), n.texto()}).toList());
        lote(SQL_INSERT_HISTORIAL, e.historial().stream()
                .map(h -> new Object[]{h.idInc(), ts(h.fecha()), h.quien(), h.idUsu(), h.campo(), h.antes(), h.despues()}).toList());
        lote(SQL_INSERT_FOTO, e.fotos().stream().map(f -> new Object[]{f.idInc(), f.archivo(), f.pendiente()}).toList());
        lote(SQL_INSERT_MOTIVO_ANADIDO, e.motivosAnadidos().stream().map(c -> new Object[]{c, c}).toList());
    }

    private void lote(String sql, List<Object[]> filas) {
        if (!filas.isEmpty()) jdbc.batchUpdate(sql, filas);
    }

    private static Timestamp ts(LocalDateTime t) {
        return t == null ? null : Timestamp.valueOf(t);
    }

    private static Date d(LocalDate f) {
        return f == null ? null : Date.valueOf(f);
    }

    /** Los 56 valores, en el orden de las columnas de Incidencia. */
    static Object[] fila(Espejo.Incidencia i) {
        return new Object[]{i.idInc(), i.numero(), i.caja(), ts(i.creada()), i.fechaAprox(), i.aviso(), i.cliente(), i.pedido(),
                d(i.compra()), i.sku(), i.modelo(), i.imei(), i.imeiNuevo(), i.motivoTexto(), i.estado(), ts(i.estadoDesde()),
                i.atascada(), i.archivo(), i.comoLlega(), i.recogidaNum(), i.seguimientoLlegada(), ts(i.llegada()),
                i.llegadaQuien(), i.llegadaIdUsu(), i.llegaCaja(), i.llegaComplementos(), i.reparadorIdTec(), i.reparadorIdExt(),
                i.reparadorTexto(), i.solucion(), i.solucionMotivo(), i.presupuesto(), i.acepta(), i.diagnosticoTexto(),
                i.vueltaTransportista(), i.vueltaSeguimiento(), d(i.vueltaFecha()), i.vueltaJunto(), i.cierreMotivo(), i.docTipo(),
                i.docNum(), i.telefono(), i.email(), i.direccion(), i.webCasoId(), i.webEnvio(), i.webClienteId(), i.webEmail(),
                i.webTelefono(), i.webRecogida(), i.webSeguimiento(), i.excelEstado(), i.excelTecnicos(), i.excelCheckImei(),
                i.excelRecepcion(), i.version()};
    }

    public int empezar(String fichero, String idDrive, LocalDate fechaCopia, LocalDateTime fechaDatos, LocalDateTime inicio) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(SQL_EMPEZAR, Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, fichero);
            ps.setString(2, idDrive);
            ps.setObject(3, d(fechaCopia));
            ps.setObject(4, ts(fechaDatos));
            ps.setObject(5, ts(inicio));
            return ps;
        }, kh);
        return kh.getKey().intValue();
    }

    public void terminar(int idImp, String resultado, Integer total, String porEstadoJson, String noTraducidoJson,
            boolean modoPrueba, String motivo, LocalDateTime fin) {
        jdbc.update(SQL_TERMINAR, resultado, total, porEstadoJson, noTraducidoJson, modoPrueba, motivo, ts(fin), idImp);
    }

    /** La fecha de copia más reciente entre las importaciones con alguno de estos resultados. Los valores son las constantes de
     *  la clase (se validan), así que van en el texto, ordenados para que sea determinista. */
    public Optional<LocalDate> ultimaFechaCopia(Set<String> resultados) {
        for (String r : resultados)
            if (!RESULTADOS.contains(r)) throw new IllegalArgumentException("Resultado desconocido: " + r);
        String lista = String.join(",", new TreeSet<>(resultados).stream().map(r -> "'" + r + "'").toList());
        Date f = jdbc.queryForObject("SELECT MAX(FECHA_COPIA) FROM Incidencia_importacion WHERE RESULTADO IN (" + lista + ")",
                Date.class);
        return Optional.ofNullable(f).map(Date::toLocalDate);
    }

    public Optional<Integer> totalUltimaAplicada() {
        return jdbc.query(SQL_TOTAL_ULTIMA, (rs, n) -> rs.getInt(1)).stream().findFirst();
    }

    public Emparejador emparejador(Set<String> firmas) {
        Map<Integer, String> tecnicos = new HashMap<>();
        for (Object[] r : jdbc.query(SQL_TECNICOS, (rs, n) -> new Object[]{rs.getInt(1), rs.getString(2)}))
            tecnicos.put((Integer) r[0], (String) r[1]);
        Map<Integer, String> externos = new HashMap<>();
        for (Object[] r : jdbc.query(SQL_EXTERNOS, (rs, n) -> new Object[]{rs.getInt(1), rs.getString(2)}))
            externos.put((Integer) r[0], (String) r[1]);
        Map<Integer, List<String>> usuarios = new HashMap<>();
        for (Object[] r : jdbc.query(SQL_USUARIOS, (rs, n) -> new Object[]{rs.getInt(1), rs.getString(2), rs.getString(3)})) {
            List<String> nombres = new ArrayList<>();
            if (r[1] != null) nombres.add((String) r[1]);
            if (r[2] != null) nombres.add((String) r[2]);
            usuarios.put((Integer) r[0], nombres);
        }
        return new Emparejador(tecnicos, externos, usuarios, firmas);
    }

    public Set<String> motivosConocidos() {
        return Set.copyOf(jdbc.queryForList(SQL_MOTIVOS, String.class));
    }
}
