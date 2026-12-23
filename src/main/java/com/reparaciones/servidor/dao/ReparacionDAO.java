package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.security.PropiedadAsignacion;
import com.reparaciones.servidor.service.CambioTipo;
import com.reparaciones.servidor.service.TipoTrabajo;
import com.reparaciones.servidor.model.*;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Repository
public class ReparacionDAO {

    private final JdbcTemplate jdbc;
    private final BorradorDAO  borradorDao;
    private final MovimientoDAO movimientoDao;

    private static final DateTimeFormatter FMT_ID = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** Spec 0.9.8 §4: al cerrar un trabajo se guarda el cliente que tiene su teléfono en ese momento. */
    private static final String CLIENTE_DEL_IMEI   = "(SELECT tc.ID_CLI FROM Telefono tc WHERE tc.IMEI = ?)";
    private static final String CLIENTE_DE_LA_FILA = "(SELECT tc.ID_CLI FROM Telefono tc WHERE tc.IMEI = Reparacion.IMEI)";

    /** Spec 0.9.8 §2: el cliente de un trabajo abierto es el de su teléfono; el de uno cerrado, el guardado al cerrarlo.
     *  Con IS NOT NULL a propósito: getAsignacionesCompletadasHoy reescribe "r.FECHA_FIN IS NULL" en ASIGNACION_SELECT. */
    private static final String JOIN_CLIENTES =
            " LEFT JOIN Cliente cli ON cli.ID_CLI = CASE WHEN r.FECHA_FIN IS NOT NULL THEN r.ID_CLI ELSE tel.ID_CLI END" +
            " LEFT JOIN Cliente cliTel ON cliTel.ID_CLI = tel.ID_CLI";
    private static final String COLUMNAS_CLIENTE = " cli.NOMBRE AS CLIENTE, cliTel.NOMBRE AS CLIENTE_TELEFONO";

    private static final RowMapper<Reparacion> REP_MAPPER = (rs, row) -> {
        Timestamp fin = rs.getTimestamp("FECHA_FIN");
        return new Reparacion(
                rs.getString("ID_REP"),
                rs.getTimestamp("FECHA_ASIG").toLocalDateTime(),
                fin != null ? fin.toLocalDateTime() : null,
                rs.getString("IMEI"),
                rs.getInt("ID_TEC"),
                rs.getTimestamp("UPDATED_AT").toLocalDateTime()
        );
    };

    private static final String HISTORIAL_SELECT =
            "SELECT r.ID_REP, r.IMEI, t.NOMBRE AS NOMBRE_TEC," +
            " r.FECHA_ASIG, r.FECHA_FIN," +
            " c.TIPO AS TIPO_COM, rc.OBSERVACIONES," +
            " COALESCE(rc.ES_INCIDENCIA, 0) AS ES_INCIDENCIA," +
            " COALESCE(rc.ES_RESUELTO, 0) AS ES_RESUELTO," +
            " COALESCE(rc.ES_REUTILIZADO, 0) AS ES_REUTILIZADO," +
            " rc.INCIDENCIA, r.ID_REP_ANTERIOR, r.ID_TEC," +
            " 0 AS ES_SOLICITUD, NULL AS DESC_SOL," +
            " NULL AS ESTADO_SOL, NULL AS TIPO_SOL, 0 AS STOCK_SOL, 0 AS EN_CAMINO_SOL, NULL AS TIPOS_SOL," +
            " r.UPDATED_AT, tel.MODELO, NULL AS COMENTARIO_ASIGNACION," +
            " tel.OBSERVACION AS OBSERVACION_TELEFONO," +
            " tel.UPDATED_AT AS TELEFONO_UPDATED_AT," +
            " ta.NOMBRE AS NOMBRE_TEC_ASIGNA," +
            " (SELECT COUNT(*) FROM Reparacion r2" +
            "  WHERE r2.IMEI = r.IMEI AND r2.ID_REP LIKE 'A%'" +
            "  AND r2.FECHA_FIN IS NULL) AS TIENE_ASIGNACIONES," +
            COLUMNAS_CLIENTE +
            " FROM Reparacion r" +
            " JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
            " LEFT JOIN Tecnico ta ON r.ID_TEC_ASIGNA = ta.ID_TEC" +
            " LEFT JOIN Reparacion_componente rc ON r.ID_REP = rc.ID_REP" +
            " LEFT JOIN Componente c ON rc.ID_COM = c.ID_COM" +
            " LEFT JOIN Telefono tel ON r.IMEI = tel.IMEI" +
            JOIN_CLIENTES +
            " WHERE r.ID_REP LIKE 'R%'";

    /** De qué solicitud hablan ESTADO_SOL, TIPO_SOL y STOCK_SOL: una pendiente manda sobre una gestionada, y una rechazada
     *  solo sale si no hay otra (no tapa a la pieza que ya llegó). El ID_RC desempata para que las tres elijan la misma. */
    private static final String ORDEN_SOLICITUD =
            "  ORDER BY CASE rc2.ESTADO_SOLICITUD WHEN 'PENDIENTE' THEN 0 WHEN 'GESTIONADA' THEN 1 ELSE 2 END, rc2.ID_RC";

    private static final String ASIGNACION_SELECT =
            "SELECT r.ID_REP, r.IMEI, t.NOMBRE AS NOMBRE_TEC," +
            " r.FECHA_ASIG, r.FECHA_FIN," +
            " NULL AS TIPO_COM, NULL AS OBSERVACIONES," +
            " (CASE WHEN r.ID_REP_ANTERIOR IS NOT NULL THEN 1 ELSE 0 END) AS ES_INCIDENCIA, 0 AS ES_RESUELTO, 0 AS ES_REUTILIZADO, NULL AS INCIDENCIA," +
            " r.ID_REP_ANTERIOR, r.ID_TEC," +
            " COUNT(rc.ID_RC) AS ES_SOLICITUD, NULL AS DESC_SOL," +
            " (SELECT rc2.ESTADO_SOLICITUD FROM Reparacion_componente rc2" +
            "  WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1" +
            ORDEN_SOLICITUD + " LIMIT 1) AS ESTADO_SOL," +
            " (SELECT c2.TIPO FROM Reparacion_componente rc2" +
            "  JOIN Componente c2 ON rc2.ID_COM = c2.ID_COM" +
            "  WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1" +
            ORDEN_SOLICITUD + " LIMIT 1) AS TIPO_SOL," +
            " (SELECT COALESCE(master2.STOCK, c2.STOCK)" +
            "  FROM Reparacion_componente rc2" +
            "  JOIN Componente c2 ON rc2.ID_COM = c2.ID_COM" +
            "  LEFT JOIN Componente master2 ON c2.ID_COM_MASTER = master2.ID_COM" +
            "  WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1" +
            ORDEN_SOLICITUD + " LIMIT 1) AS STOCK_SOL," +
            " (SELECT CASE WHEN COUNT(*) > 0 THEN 1 ELSE 0 END FROM Compra_componente cc" +
            "  WHERE cc.ESTADO = 'en_camino' AND cc.ID_COM IN (" +
            "   SELECT rc2.ID_COM FROM Reparacion_componente rc2" +
            "   WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1 AND rc2.ESTADO_SOLICITUD != 'RECHAZADA')) AS EN_CAMINO_SOL," +
            " (SELECT GROUP_CONCAT(c2.TIPO ORDER BY c2.TIPO SEPARATOR ', ')" +
            "  FROM Reparacion_componente rc2 JOIN Componente c2 ON rc2.ID_COM = c2.ID_COM" +
            "  WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1 AND rc2.ESTADO_SOLICITUD != 'RECHAZADA') AS TIPOS_SOL," +
            " r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION," +
            " tel.OBSERVACION AS OBSERVACION_TELEFONO, tel.UPDATED_AT AS TELEFONO_UPDATED_AT, r.URGENTE, r.ES_CHASIS, r.POR_CERRAR, r.POR_CERRAR_AT," +
            // Entrega a glass, derivada de la AG abierta más antigua del mismo IMEI (spec 2026-08-28 §4)
            " (SELECT COUNT(*) FROM Reparacion g" +
            "  WHERE g.IMEI = r.IMEI AND g.ID_REP LIKE 'AG%' AND g.FECHA_FIN IS NULL) AS GLASS_ABIERTAS," +
            " (SELECT g.ENTREGADO_AT FROM Reparacion g" +
            "  WHERE g.IMEI = r.IMEI AND g.ID_REP LIKE 'AG%' AND g.FECHA_FIN IS NULL" +
            "  ORDER BY g.FECHA_ASIG ASC LIMIT 1) AS GLASS_ENTREGADO_AT," +
            " (SELECT tg.NOMBRE FROM Reparacion g LEFT JOIN Tecnico tg ON g.ENTREGADO_POR = tg.ID_TEC" +
            "  WHERE g.IMEI = r.IMEI AND g.ID_REP LIKE 'AG%' AND g.FECHA_FIN IS NULL" +
            "  ORDER BY g.FECHA_ASIG ASC LIMIT 1) AS GLASS_ENTREGADO_POR_NOMBRE," +
            " (SELECT g.ENTREGADO_POR FROM Reparacion g" +
            "  WHERE g.IMEI = r.IMEI AND g.ID_REP LIKE 'AG%' AND g.FECHA_FIN IS NULL" +
            "  ORDER BY g.FECHA_ASIG ASC LIMIT 1) AS GLASS_ENTREGADO_POR," +
            " (SELECT tg.NOMBRE FROM Reparacion g JOIN Tecnico tg ON g.ID_TEC = tg.ID_TEC" +
            "  WHERE g.IMEI = r.IMEI AND g.ID_REP LIKE 'AG%' AND g.FECHA_FIN IS NULL" +
            "  ORDER BY g.FECHA_ASIG ASC LIMIT 1) AS GLASS_TECNICO_NOMBRE," +
            " ta.NOMBRE AS NOMBRE_TEC_ASIGNA," +
            COLUMNAS_CLIENTE +
            " FROM Reparacion r" +
            " JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
            " LEFT JOIN Tecnico ta ON r.ID_TEC_ASIGNA = ta.ID_TEC" +
            " LEFT JOIN Reparacion_componente rc ON r.ID_REP = rc.ID_REP AND rc.ES_SOLICITUD = 1 AND rc.ESTADO_SOLICITUD != 'RECHAZADA'" +
            " LEFT JOIN Telefono tel ON r.IMEI = tel.IMEI" +
            JOIN_CLIENTES +
            " WHERE r.ID_REP LIKE 'A%' AND r.ID_REP NOT LIKE 'AP%' AND r.ID_REP NOT LIKE 'AG%' AND r.FECHA_FIN IS NULL";

    private static final RowMapper<ReparacionResumen> RESUMEN_MAPPER = (rs, row) -> {
        Timestamp fin = rs.getTimestamp("FECHA_FIN");
        ReparacionResumen rr = new ReparacionResumen(
                rs.getString("ID_REP"),
                rs.getString("IMEI"),
                rs.getString("NOMBRE_TEC"),
                rs.getTimestamp("FECHA_ASIG").toLocalDateTime(),
                fin != null ? fin.toLocalDateTime() : null,
                rs.getString("TIPO_COM"),
                rs.getString("OBSERVACIONES"),
                rs.getBoolean("ES_INCIDENCIA"),
                rs.getBoolean("ES_RESUELTO"),
                rs.getString("INCIDENCIA"),
                rs.getString("ID_REP_ANTERIOR"),
                rs.getInt("ID_TEC"),
                rs.getInt("ES_SOLICITUD"),
                rs.getString("DESC_SOL"),
                rs.getString("ESTADO_SOL"),
                rs.getString("TIPO_SOL"),
                rs.getInt("STOCK_SOL"),
                rs.getBoolean("EN_CAMINO_SOL"),
                rs.getString("TIPOS_SOL"),
                rs.getTimestamp("UPDATED_AT").toLocalDateTime(),
                rs.getString("MODELO")
        );
        rr.setComentarioAsignacion(rs.getString("COMENTARIO_ASIGNACION"));
        rr.setEsReutilizado(rs.getBoolean("ES_REUTILIZADO"));
        rr.setObservacionTelefono(rs.getString("OBSERVACION_TELEFONO"));
        java.sql.Timestamp tuAt = rs.getTimestamp("TELEFONO_UPDATED_AT");
        rr.setTelefonoUpdatedAt(tuAt != null ? tuAt.toLocalDateTime() : null);
        try { rr.setUrgente(rs.getBoolean("URGENTE")); } catch (Exception ignored) {}
        try { rr.setEsChasis(rs.getBoolean("ES_CHASIS")); } catch (Exception ignored) {}
        try { rr.setPorCerrar(rs.getBoolean("POR_CERRAR")); } catch (Exception ignored) {}
        try { Timestamp pc = rs.getTimestamp("POR_CERRAR_AT"); rr.setPorCerrarAt(pc != null ? pc.toLocalDateTime() : null); } catch (Exception ignored) {}
        try { rr.setTieneAsignaciones(rs.getInt("TIENE_ASIGNACIONES") > 0); } catch (Exception ignored) {}
        try { rr.setNombreTecnicoAsigna(rs.getString("NOMBRE_TEC_ASIGNA")); } catch (Exception ignored) {}
        // Entrega a glass: AG lleva las reales, A las derivadas; el resto de queries no las traen.
        try { Timestamp e = rs.getTimestamp("ENTREGADO_AT"); rr.setEntregadoAt(e != null ? e.toLocalDateTime() : null); } catch (Exception ignored) {}
        try { rr.setEntregadoPorNombre(rs.getString("ENTREGADO_POR_NOMBRE")); } catch (Exception ignored) {}
        try { rr.setGlassAbierta(rs.getInt("GLASS_ABIERTAS") > 0); } catch (Exception ignored) {}
        try { Timestamp ge = rs.getTimestamp("GLASS_ENTREGADO_AT"); rr.setGlassEntregadoAt(ge != null ? ge.toLocalDateTime() : null); } catch (Exception ignored) {}
        try { rr.setGlassEntregadoPorNombre(rs.getString("GLASS_ENTREGADO_POR_NOMBRE")); } catch (Exception ignored) {}
        try { rr.setGlassTecnicoNombre(rs.getString("GLASS_TECNICO_NOMBRE")); } catch (Exception ignored) {}
        try { rr.setEntregadoPor((Integer) rs.getObject("ENTREGADO_POR")); } catch (Exception ignored) {}
        try { rr.setGlassEntregadoPor((Integer) rs.getObject("GLASS_ENTREGADO_POR")); } catch (Exception ignored) {}
        try { rr.setNormalAbierta(rs.getInt("NORMAL_ABIERTAS") > 0); } catch (Exception ignored) {}
        try { rr.setNormalTecnicoNombre(rs.getString("NORMAL_TECNICO_NOMBRE")); } catch (Exception ignored) {}
        rr.setCliente(rs.getString("CLIENTE"));
        rr.setClienteTelefono(rs.getString("CLIENTE_TELEFONO"));
        return rr;
    };

    public ReparacionDAO(JdbcTemplate jdbc, BorradorDAO borradorDao, MovimientoDAO movimientoDao) {
        this.jdbc        = jdbc;
        this.borradorDao = borradorDao;
        this.movimientoDao = movimientoDao;
    }

    // ── Lectura ───────────────────────────────────────────────────────────────

    public List<Reparacion> getByImei(String imei) {
        return jdbc.query(
                "SELECT ID_REP, FECHA_ASIG, FECHA_FIN, IMEI, ID_TEC, UPDATED_AT" +
                " FROM Reparacion WHERE IMEI = ? ORDER BY ID_REP",
                REP_MAPPER, imei);
    }

    private static final String ORDER_HISTORIAL =
            " ORDER BY r.FECHA_ASIG DESC, CAST(SUBSTRING_INDEX(r.ID_REP,'_',-1) AS UNSIGNED) DESC";

    public List<ReparacionResumen> getHistorial(Integer idTecFilter) {
        if (idTecFilter != null) {
            return jdbc.query(HISTORIAL_SELECT + " AND r.ID_TEC = ?" + ORDER_HISTORIAL,
                    RESUMEN_MAPPER, idTecFilter);
        }
        return jdbc.query(HISTORIAL_SELECT + ORDER_HISTORIAL, RESUMEN_MAPPER);
    }

    public List<ReparacionResumen> getAsignaciones(Integer idTecFilter) {
        String sql = ASIGNACION_SELECT;
        String groupBy = " GROUP BY r.ID_REP, r.IMEI, t.NOMBRE, r.FECHA_ASIG, r.FECHA_FIN," +
                         " r.ID_REP_ANTERIOR, r.ID_TEC, r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION, tel.OBSERVACION, tel.UPDATED_AT, r.URGENTE, r.ES_CHASIS, r.POR_CERRAR, r.POR_CERRAR_AT, ta.NOMBRE, cli.NOMBRE, cliTel.NOMBRE ORDER BY r.FECHA_ASIG ASC";
        if (idTecFilter != null) {
            return jdbc.query(sql + " AND r.ID_TEC = ?" + groupBy, RESUMEN_MAPPER, idTecFilter);
        }
        return jdbc.query(sql + groupBy, RESUMEN_MAPPER);
    }

    /** Asignaciones (A/AG) COMPLETADAS desde el corte dado (inicio de hoy en Madrid):
     *  la unidad de "hecho hoy" de la carga por capacidad — conservan ES_CHASIS,
     *  POR_CERRAR y cliente, cosa que las filas R% no hacen. Incluye tanto reparación (A%)
     *  como glass (AG%), ya que un técnico solo-glass debe poder cerrar su "hecho hoy". */
    public List<ReparacionResumen> getAsignacionesCompletadasHoy(java.sql.Timestamp cutoff) {
        String sql = ASIGNACION_SELECT.replace("r.FECHA_FIN IS NULL", "r.FECHA_FIN >= ?");
        if (!sql.contains("r.FECHA_FIN >= ?"))
            throw new IllegalStateException("ASIGNACION_SELECT cambió: revisar getAsignacionesCompletadasHoy");
        String groupBy = " GROUP BY r.ID_REP, r.IMEI, t.NOMBRE, r.FECHA_ASIG, r.FECHA_FIN," +
                         " r.ID_REP_ANTERIOR, r.ID_TEC, r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION, tel.OBSERVACION, tel.UPDATED_AT, r.URGENTE, r.ES_CHASIS, r.POR_CERRAR, r.POR_CERRAR_AT, ta.NOMBRE, cli.NOMBRE, cliTel.NOMBRE" +
                         " ORDER BY r.FECHA_FIN ASC";
        List<ReparacionResumen> result = new ArrayList<>(jdbc.query(sql + groupBy, RESUMEN_MAPPER, cutoff));

        String sqlGlass = GLASS_ASIGNACION_SELECT.replace("r.FECHA_FIN IS NULL", "r.FECHA_FIN >= ?");
        if (!sqlGlass.contains("r.FECHA_FIN >= ?"))
            throw new IllegalStateException("GLASS_ASIGNACION_SELECT cambió: revisar getAsignacionesCompletadasHoy");
        String groupByGlass = " GROUP BY r.ID_REP, r.IMEI, t.NOMBRE, r.FECHA_ASIG, r.FECHA_FIN," +
                         " r.ID_REP_ANTERIOR, r.ID_TEC, r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION, tel.OBSERVACION, tel.UPDATED_AT, r.URGENTE, r.ES_CHASIS, r.ENTREGADO_AT, r.ENTREGADO_POR, ta.NOMBRE, cli.NOMBRE, cliTel.NOMBRE" +
                         " ORDER BY r.FECHA_FIN ASC";
        result.addAll(jdbc.query(sqlGlass + groupByGlass, RESUMEN_MAPPER, cutoff));

        return result;
    }

    public Optional<ReparacionResumen> getAsignacionById(String idRep) {
        String sql = ASIGNACION_SELECT + " AND r.ID_REP = ?" +
                " GROUP BY r.ID_REP, r.IMEI, t.NOMBRE, r.FECHA_ASIG, r.FECHA_FIN," +
                " r.ID_REP_ANTERIOR, r.ID_TEC, r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION, tel.OBSERVACION, tel.UPDATED_AT, r.URGENTE, r.ES_CHASIS, r.POR_CERRAR, r.POR_CERRAR_AT, ta.NOMBRE, cli.NOMBRE, cliTel.NOMBRE";
        List<ReparacionResumen> result = jdbc.query(sql, RESUMEN_MAPPER, idRep);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    /** Trabajos cerrados de un IMEI, de cualquier tipo, con su cliente guardado, del más reciente al más antiguo
     *  (spec 0.9.8 añadido §3.1). La descripción: tipo de pieza en R/G, «Pulido» en P, «Asignación» en las A…
     *  Subconsulta y no JOIN: una asignación cerrada puede tener varias filas de pieza (solicitudes resueltas) y saldría repetida. */
    public List<TrabajoCerrado> getCerradosPorImei(String imei) {
        return jdbc.query(
                "SELECT r.ID_REP, r.FECHA_FIN, r.ID_CLI, cli.NOMBRE AS CLIENTE," +
                " CASE WHEN r.ID_REP LIKE 'P%' THEN 'Pulido' WHEN r.ID_REP LIKE 'A%' THEN 'Asignación'" +
                " ELSE (SELECT c.TIPO FROM Reparacion_componente rc JOIN Componente c ON c.ID_COM = rc.ID_COM" +
                " WHERE rc.ID_REP = r.ID_REP AND rc.ES_SOLICITUD = 0 ORDER BY rc.ID_RC LIMIT 1) END AS DESCRIPCION" +
                " FROM Reparacion r" +
                " LEFT JOIN Cliente cli ON cli.ID_CLI = r.ID_CLI" +
                " WHERE r.IMEI = ? AND r.FECHA_FIN IS NOT NULL" +
                " ORDER BY r.FECHA_FIN DESC, r.ID_REP DESC",
                (rs, n) -> new TrabajoCerrado(rs.getString("ID_REP"), rs.getTimestamp("FECHA_FIN").toLocalDateTime(),
                        rs.getString("DESCRIPCION"), (Integer) rs.getObject("ID_CLI"), rs.getString("CLIENTE")),
                imei);
    }

    /** Cliente guardado de cada trabajo (null = sin cliente), para el registro de «Corregir cliente». */
    public Map<String, Integer> getClienteGuardado(List<String> idReps) {
        String marcas = String.join(",", Collections.nCopies(idReps.size(), "?"));
        Map<String, Integer> out = new HashMap<>();
        jdbc.query("SELECT ID_REP, ID_CLI FROM Reparacion WHERE ID_REP IN (" + marcas + ")",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> out.put(rs.getString("ID_REP"), (Integer) rs.getObject("ID_CLI")),
                idReps.toArray());
        return out;
    }

    public boolean existeCliente(int idCli) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM Cliente WHERE ID_CLI = ?", Integer.class, idCli);
        return n != null && n > 0;
    }

    public record DetalleEdicion(String imei, int idTec, int idCom,
                                  boolean esReutilizado, @Schema(nullable = true) String observacion, int cantidad,
                                  LocalDateTime updatedAt) {}

    public DetalleEdicion getDetalleEdicion(String idRep) {
        return jdbc.queryForObject(
                "SELECT r.IMEI, r.ID_TEC, rc.ID_COM, rc.ES_REUTILIZADO, rc.OBSERVACIONES, rc.CANTIDAD, rc.UPDATED_AT" +
                " FROM Reparacion r JOIN Reparacion_componente rc ON r.ID_REP = rc.ID_REP" +
                " WHERE r.ID_REP = ?",
                (rs, row) -> new DetalleEdicion(
                        rs.getString("IMEI"),
                        rs.getInt("ID_TEC"),
                        rs.getInt("ID_COM"),
                        rs.getBoolean("ES_REUTILIZADO"),
                        rs.getString("OBSERVACIONES"),
                        rs.getInt("CANTIDAD"),
                        rs.getTimestamp("UPDATED_AT").toLocalDateTime()),
                idRep);
    }

    public String getReferenciadora(String idRep) {
        List<String> result = jdbc.query(
                "SELECT ID_REP FROM Reparacion WHERE ID_REP_ANTERIOR = ?",
                (rs, row) -> rs.getString(1), idRep);
        return result.isEmpty() ? null : result.get(0);
    }

    /** IMEI del dispositivo de una reparación/asignación/pulido por su ID_REP, o {@code null} si no existe.
     *  Reparaciones y pulidos comparten la tabla {@code Reparacion}. Usado para enriquecer logs. */
    public String getImeiByIdRep(String idRep) {
        List<String> result = jdbc.query(
                "SELECT IMEI FROM Reparacion WHERE ID_REP = ?",
                (rs, row) -> rs.getString(1), idRep);
        return result.isEmpty() ? null : result.get(0);
    }

    /** IMEI de una reparación, o vacío si no existe, leído FUERA de la transacción del que llama (la suspende y va por otra
     *  conexión, en autocommit): sin candados y sin fijar su foto de REPEATABLE READ. GuardadoReparacion lo usa al editar o
     *  borrar para coger el candado del móvil antes que el de la fila de la R… (bloquearReparacion), en el mismo orden que
     *  las altas (0.9.21, SKU del taller). Hay que llamarlo por el proxy de Spring (desde otro bean), nunca con this. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED, readOnly = true)
    public Optional<String> imeiDe(String idRep) {
        return jdbc.query("SELECT IMEI FROM Reparacion WHERE ID_REP = ?", (rs, row) -> rs.getString(1), idRep)
                .stream().findFirst();
    }

    /** Bloquea la fila de una reparación (FOR UPDATE, hasta el final de la transacción del que llama) y devuelve su IMEI, o
     *  vacío si no existe. GuardadoReparacion la pide después del candado del móvil (con el IMEI de imeiDe) y comprueba que
     *  sigue siendo el mismo; una lectura bloqueante no fija la foto de REPEATABLE READ (0.9.21, SKU del taller). */
    public Optional<String> bloquearReparacion(String idRep) {
        return jdbc.query("SELECT IMEI FROM Reparacion WHERE ID_REP = ? FOR UPDATE", (rs, row) -> rs.getString(1), idRep)
                .stream().findFirst();
    }

    /** ID_TEC de una fila de Reparacion (asignación abierta o cerrada), o {@code null} si no existe.
     *  Lo usa PropiedadAsignacion para saber de quién es la asignación antes de escribir. */
    public Integer getIdTecDeAsignacion(String idAsignacion) {
        List<Integer> result = jdbc.query(
                "SELECT ID_TEC FROM Reparacion WHERE ID_REP = ?",
                (rs, row) -> rs.getInt(1), idAsignacion);
        return result.isEmpty() ? null : result.get(0);
    }

    /** Marca «Pantalla rota» de una asignación de glass y a quién se carga (spec 2026-12-21-captura-taller). */
    @Deprecated // se quita en la Task 2 (spec 2026-12-23: la marca vive en Pantalla_rota; estas columnas ya no existen)
    public record MarcaPantallaRota(@Schema(nullable = true) PantallaRota pantallaRota,
                                    @Schema(nullable = true) Integer idTecCargado) {}

    /** Pone (o quita, con null) la marca en una asignación de glass y fija a quién se carga: GLASS → el técnico de la
     *  asignación; ABRIR → quien firmó la entrega (NULL si no hay). No mueve UPDATED_AT. Devuelve las filas tocadas
     *  (0 si el id no es una AG… existente). */
    @Deprecated // se quita en la Task 2 (spec 2026-12-23: la marca vive en Pantalla_rota; estas columnas ya no existen)
    public int marcarPantallaRota(String idAg, PantallaRota marca) {
        String valor = marca == null ? null : marca.name();
        return jdbc.update(
                "UPDATE Reparacion SET PANTALLA_ROTA = ?," +
                " PANTALLA_ROTA_TEC = CASE ? WHEN 'GLASS' THEN ID_TEC WHEN 'ABRIR' THEN ENTREGADO_POR ELSE NULL END," +
                " UPDATED_AT = UPDATED_AT WHERE ID_REP = ? AND ID_REP LIKE 'AG%'",
                valor, valor, idAg);
    }

    /** La marca de una asignación de glass; vacío si el id no es una AG… existente. */
    @Deprecated // se quita en la Task 2 (spec 2026-12-23: la marca vive en Pantalla_rota; estas columnas ya no existen)
    public Optional<MarcaPantallaRota> getPantallaRota(String idAg) {
        List<MarcaPantallaRota> r = jdbc.query(
                "SELECT PANTALLA_ROTA, PANTALLA_ROTA_TEC FROM Reparacion WHERE ID_REP = ? AND ID_REP LIKE 'AG%'",
                (rs, row) -> {
                    String v = rs.getString("PANTALLA_ROTA");
                    int tec = rs.getInt("PANTALLA_ROTA_TEC");
                    return new MarcaPantallaRota(v == null ? null : PantallaRota.valueOf(v), rs.wasNull() ? null : tec);
                },
                idAg);
        return r.stream().findFirst();
    }

    /** La asignación de glass de una fila G…: la del mismo IMEI y técnico que empezó antes de que la G se terminara
     *  ({@code ag.FECHA_ASIG <= g.FECHA_FIN}) y con la primera FECHA_FIN igual o posterior a la de la G (las G se guardan antes
     *  que el cierre de su AG, o a la vez); si no hay ninguna cerrada así, la que sigue abierta. La cota de FECHA_ASIG evita
     *  que una G sin AG propia (añadida desde la edición, guardada antes de una reasignación, o antigua) se enganche a una
     *  AG posterior del mismo técnico e IMEI. Vacío si la G no existe o no se encuentra (no editable). */
    @Deprecated // se quita en la Task 2 (spec 2026-12-23: la marca vive en Pantalla_rota; estas columnas ya no existen)
    public Optional<String> getAsignacionGlassDe(String idRepG) {
        List<String> r = jdbc.query(
                "SELECT ag.ID_REP FROM Reparacion g" +
                " JOIN Reparacion ag ON ag.IMEI = g.IMEI AND ag.ID_TEC = g.ID_TEC AND ag.ID_REP LIKE 'AG%'" +
                " WHERE g.ID_REP = ? AND g.ID_REP LIKE 'G%'" +
                " AND ag.FECHA_ASIG <= g.FECHA_FIN" +
                " AND (ag.FECHA_FIN IS NULL OR ag.FECHA_FIN >= g.FECHA_FIN)" +
                " ORDER BY ag.FECHA_FIN IS NULL, ag.FECHA_FIN ASC, ag.ID_REP ASC LIMIT 1",
                (rs, row) -> rs.getString(1), idRepG);
        return r.stream().findFirst();
    }

    /** Los de estos componentes que son pantalla: los de código ({@code Componente.TIPO}) que empieza por «lcd», sin mirar
     *  mayúsculas (lo mismo que las estadísticas llaman «Pantalla», {@code Tareas.dePieza}). Cierra la marca «Pantalla rota». */
    public Set<Integer> idComsDePantalla(Collection<Integer> idComs) {
        if (idComs.isEmpty()) return Set.of();
        String marcas = String.join(",", Collections.nCopies(idComs.size(), "?"));
        return new HashSet<>(jdbc.query(
                "SELECT ID_COM FROM Componente WHERE LOWER(TIPO) LIKE 'lcd%' AND ID_COM IN (" + marcas + ")",
                (rs, row) -> rs.getInt(1), idComs.toArray()));
    }

    public Set<Integer> getIdComsYaReparados(String imei, String idRepExcluir) {
        // Categoría derivada de la reparación en edición: G% para glass, R% para el resto
        // (antes estaba cableado a R% y las ediciones de glass no marcaban "ya reparado").
        String like = (idRepExcluir != null && idRepExcluir.startsWith("G")) ? "G%" : "R%";
        List<Integer> list = jdbc.query(
                "SELECT DISTINCT rc.ID_COM FROM Reparacion r" +
                " JOIN Reparacion_componente rc ON r.ID_REP = rc.ID_REP" +
                " WHERE r.IMEI = ? AND r.ID_REP LIKE ? AND r.ID_REP != ?" +
                " AND rc.ID_COM IS NOT NULL",
                (rs, row) -> rs.getInt(1), imei, like, idRepExcluir);
        return new HashSet<>(list);
    }

    /** Descripciones de las acciones "otro" ya guardadas del IMEI en la categoría (R/G),
     *  excluyendo una reparación (la que se edita). Se precargan bloqueadas al editar.
     *  Con {@code desde} solo cuentan las guardadas desde esa fecha (FECHA_FIN >= desde). */
    public List<String> getAccionesOtro(String imei, String categoria, String excluir, LocalDateTime desde) {
        String like = "G".equals(categoria) ? "G%" : "R%";
        String sql = "SELECT rc.OBSERVACIONES FROM Reparacion r" +
                " JOIN Reparacion_componente rc ON r.ID_REP = rc.ID_REP" +
                " JOIN Componente c ON rc.ID_COM = c.ID_COM" +
                " WHERE r.IMEI = ? AND r.ID_REP LIKE ? AND r.ID_REP != ?" +
                " AND c.TIPO LIKE 'otro%' AND rc.OBSERVACIONES IS NOT NULL" +
                (desde != null ? " AND r.FECHA_FIN >= ?" : "") +
                " ORDER BY r.FECHA_FIN";
        String ex = excluir != null ? excluir : "";
        return desde != null
                ? jdbc.query(sql, (rs, row) -> rs.getString(1), imei, like, ex, Timestamp.valueOf(desde))
                : jdbc.query(sql, (rs, row) -> rs.getString(1), imei, like, ex);
    }

    /** Incidencia abierta del IMEI por categoría ("G" = glass, resto = reparación);
     *  las incidencias de glass y reparación son independientes. */
    public String getIncidenciaActivaPorImei(String imei, String categoria) {
        String like = "G".equals(categoria) ? "G%" : "R%";
        List<String> result = jdbc.query(
                "SELECT r.ID_REP FROM Reparacion r" +
                " JOIN Reparacion_componente rc ON r.ID_REP = rc.ID_REP" +
                " WHERE r.IMEI = ? AND r.ID_REP LIKE ?" +
                " AND rc.ES_INCIDENCIA = 1 AND rc.ES_RESUELTO = 0 LIMIT 1",
                (rs, row) -> rs.getString(1), imei, like);
        return result.isEmpty() ? null : result.get(0);
    }

    /** ¿El IMEI ya está asignado al técnico en esa categoría? La validación es por
     *  categoría: el mismo IMEI puede asignarse al mismo técnico una vez en cada
     *  categoría (reparación + glass + pulido), pero no dos veces en la misma.
     *  @param categoria "R" = reparación (A, no AP/AG), "G" = glass (AG), "P" = pulido (AP). */
    public boolean existeAsignacionParaTecnico(String imei, int idTec, String categoria) {
        String filtro = switch (categoria) {
            case "G" -> " AND ID_REP LIKE 'AG%'";
            case "P" -> " AND ID_REP LIKE 'AP%'";
            default  -> " AND ID_REP LIKE 'A%' AND ID_REP NOT LIKE 'AP%' AND ID_REP NOT LIKE 'AG%'";
        };
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Reparacion WHERE IMEI = ? AND ID_TEC = ?" +
                filtro + " AND FECHA_FIN IS NULL",
                Integer.class, imei, idTec);
        return count != null && count > 0;
    }

    /** Asignación activa mínima para el aviso de asignación cruzada. */
    public record AsignacionActiva(String idRep, String nombreTecnico, int idTec) {}

    /** Asignaciones activas de un IMEI en las 3 categorías (A=rep, AG=glass, AP=pulido);
     *  la categoría la deriva el cliente del prefijo de idRep. */
    public List<AsignacionActiva> getAsignacionesActivasPorImei(String imei) {
        return jdbc.query(
                "SELECT r.ID_REP, t.NOMBRE, r.ID_TEC FROM Reparacion r" +
                " JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
                " WHERE r.IMEI = ? AND r.ID_REP LIKE 'A%' AND r.FECHA_FIN IS NULL",
                (rs, row) -> new AsignacionActiva(rs.getString("ID_REP"), rs.getString("NOMBRE"), rs.getInt("ID_TEC")),
                imei);
    }

    // ── Escritura ─────────────────────────────────────────────────────────────

    @Transactional
    public String insertarAsignacion(String imei, int idTec, String comentario, boolean urgente, boolean esChasis, Integer idTecAsigna, int idUsu) {
        ensureTelefono(imei);
        boolean urgenteFinal = urgente || tieneAbiertaUrgente(imei);
        String idRep = nextId("A");
        jdbc.update("INSERT INTO Reparacion (ID_REP, IMEI, ID_TEC, FECHA_ASIG, COMENTARIO_ASIGNACION, ID_TEC_ASIGNA, URGENTE, ES_CHASIS) VALUES (?,?,?,NOW(),?,?,?,?)",
                idRep, imei, idTec, (comentario != null && !comentario.isBlank()) ? comentario : null, idTecAsigna, urgenteFinal, esChasis);
        resetRevisionAlAsignar(imei, idUsu);
        if (urgenteFinal) propagarUrgente(imei, true);
        return idRep;
    }

    /** Alta de asignación de glass (prefijo AG). Espejo de {@link #insertarAsignacion}. */
    @Transactional
    public String insertarAsignacionGlass(String imei, int idTec, String comentario, boolean urgente, Integer idTecAsigna, int idUsu) {
        ensureTelefono(imei);
        boolean urgenteFinal = urgente || tieneAbiertaUrgente(imei);
        String idRep = nextId("AG");
        jdbc.update("INSERT INTO Reparacion (ID_REP, IMEI, ID_TEC, FECHA_ASIG, COMENTARIO_ASIGNACION, ID_TEC_ASIGNA, URGENTE) VALUES (?,?,?,NOW(),?,?,?)",
                idRep, imei, idTec, (comentario != null && !comentario.isBlank()) ? comentario : null, idTecAsigna, urgenteFinal);
        resetRevisionAlAsignar(imei, idUsu);
        if (urgenteFinal) propagarUrgente(imei, true);
        return idRep;
    }

    /** «Corregir cliente» (spec 0.9.8 añadido §3.2): todo o nada. Si alguno no existe, no es del IMEI o no está cerrado,
     *  409 sin cambiar nada. UPDATED_AT se conserva: es el dato derivado del cierre, no una edición. */
    @Transactional
    public void corregirCliente(String imei, List<String> idReps, Integer idCli) {
        String marcas = String.join(",", Collections.nCopies(idReps.size(), "?"));
        List<Object> filtro = new ArrayList<>();
        filtro.add(imei);
        filtro.addAll(idReps);
        Integer cerrados = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Reparacion WHERE IMEI = ? AND FECHA_FIN IS NOT NULL AND ID_REP IN (" + marcas + ") FOR UPDATE",
                Integer.class, filtro.toArray());
        if (cerrados == null || cerrados != idReps.size()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Algún trabajo ya no está cerrado o no es de este teléfono");
        }
        List<Object> params = new ArrayList<>();
        params.add(idCli);
        params.addAll(filtro);
        jdbc.update("UPDATE Reparacion SET ID_CLI = ?, UPDATED_AT = UPDATED_AT"
                + " WHERE IMEI = ? AND FECHA_FIN IS NOT NULL AND ID_REP IN (" + marcas + ")", params.toArray());
    }

    @Transactional
    public List<String> insertarCompleta(List<FilaReparacion> filas, String imei, int idTec,
                                         String idRepAnterior, String idAsignacion) {
        return insertarCompleta(filas, imei, idTec, idRepAnterior, idAsignacion, null);
    }

    /**
     * Variante con categoría explícita ("G"/"R"). Con asignación manda su prefijo (AG→G);
     * sin asignación (p.ej. altas desde la edición de un glass) decide {@code categoria}.
     * Devuelve las reparaciones creadas (R… o G…), una por fila con uso real y en el orden de las filas: el SKU del taller las aplica (0.9.21).
     */
    @Transactional
    public List<String> insertarCompleta(List<FilaReparacion> filas, String imei, int idTec,
                                  String idRepAnterior, String idAsignacion, String categoria) {
        if (idAsignacion != null) {
            // Bloquear la fila para que un DELETE concurrente (eliminarAsignacion) espere
            // IMEI: el ID de una asignación se reutiliza tras un cambio de tipo o un borrado (1.7.0)
            Integer existe = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM Reparacion WHERE ID_REP = ? AND ID_TEC = ? AND IMEI = ? AND FECHA_FIN IS NULL FOR UPDATE",
                    Integer.class, idAsignacion, idTec, imei);
            if (existe == null || existe == 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "La asignación ya fue eliminada, completada o reasignada a otro técnico");
            }
        }
        ensureTelefono(imei);
        Integer idTecAsigna = null;
        if (idAsignacion != null) {
            idTecAsigna = jdbc.queryForObject(
                    "SELECT ID_TEC_ASIGNA FROM Reparacion WHERE ID_REP = ?", Integer.class, idAsignacion);
        }
        boolean creoReparacion = false;
        Set<Integer> idComsUsados = new java.util.HashSet<>();
        Object[] entrega = entregaHeredable(idAsignacion);
        List<String> creadas = new ArrayList<>();
        for (FilaReparacion fila : filas) {
            if (!fila.esSolicitud) {
                String idRep = nextId(idAsignacion == null && "G".equals(categoria)
                        ? "G" : resultPrefix(idAsignacion));
                jdbc.update(
                        "INSERT INTO Reparacion (ID_REP, IMEI, ID_TEC, ID_REP_ANTERIOR, FECHA_ASIG, FECHA_FIN, ID_TEC_ASIGNA, ENTREGADO_AT, ENTREGADO_POR, ID_CLI)" +
                        " VALUES (?,?,?,?,NOW(),NOW(),?,?,?," + CLIENTE_DEL_IMEI + ")",
                        idRep, imei, idTec, idRepAnterior, idTecAsigna, entrega[0], entrega[1], imei);
                jdbc.update(
                        "INSERT INTO Reparacion_componente" +
                        " (ID_REP, ID_COM, ES_REUTILIZADO, OBSERVACIONES, ES_SOLICITUD, CANTIDAD)" +
                        " VALUES (?,?,?,?,0,?)",
                        idRep, fila.idCom, fila.reutilizado, fila.observacion, fila.cantidad);
                if (!fila.reutilizado) {
                    int masterIdCom = resolveToMasterId(fila.idCom);
                    int rows = jdbc.update(
                            "UPDATE Componente SET STOCK = STOCK - ? WHERE ID_COM = ? AND STOCK >= ?",
                            fila.cantidad, masterIdCom, fila.cantidad);
                    if (rows == 0)
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "Stock insuficiente para el componente ID " + fila.idCom);
                }
                creoReparacion = true;
                creadas.add(idRep);
                idComsUsados.add(fila.idCom);
                marcarChasisSiProcede(idAsignacion, fila.idCom);
            } else if (idAsignacion != null) {
                jdbc.update(
                        "INSERT INTO Reparacion_componente" +
                        " (ID_REP, ID_COM, ES_SOLICITUD, DESCRIPCION_SOLICITUD, ESTADO_SOLICITUD, CANTIDAD)" +
                        " VALUES (?,?,1,?,'PENDIENTE',?)",
                        idAsignacion, fila.idCom, fila.descripcionSolicitud, fila.cantidad);
                marcarChasisSiProcede(idAsignacion, fila.idCom);
            }
        }
        if (idAsignacion != null) {
            // Resolver las solicitudes PENDIENTE cuya pieza se ha reparado en esta entrega.
            // Solo tiene sentido si se insertó al menos una reparación nueva en esta llamada.
            if (creoReparacion && !idComsUsados.isEmpty()) {
                StringBuilder inClause = new StringBuilder();
                for (Integer idCom : idComsUsados) {
                    if (inClause.length() > 0) inClause.append(',');
                    inClause.append(idCom);
                }
                jdbc.update(
                        "UPDATE Reparacion_componente SET ES_SOLICITUD = 0" +
                        " WHERE ID_REP = ? AND ES_SOLICITUD = 1 AND ESTADO_SOLICITUD = 'PENDIENTE'" +
                        " AND ID_COM IN (" + inClause + ")",
                        idAsignacion);
            }
            // Comprobar si queda alguna solicitud bloqueante y cerrar la asignación si no.
            // Esto debe ejecutar siempre (incluso con lista vacía: todas las filas ya se
            // guardaron individualmente y el técnico pulsa "Terminar asignación").
            Integer bloqueantes = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM Reparacion_componente" +
                    " WHERE ID_REP = ? AND ES_SOLICITUD = 1 AND ESTADO_SOLICITUD = 'PENDIENTE'",
                    Integer.class, idAsignacion);
            if (bloqueantes != null && bloqueantes == 0) {
                jdbc.update("UPDATE Reparacion SET FECHA_FIN = NOW(), ID_CLI = " + CLIENTE_DE_LA_FILA + " WHERE ID_REP = ?", idAsignacion);
                List<String> prevs = jdbc.query(
                        "SELECT ID_REP_ANTERIOR FROM Reparacion" +
                        " WHERE ID_REP = ? AND ID_REP_ANTERIOR IS NOT NULL",
                        (rs, row) -> rs.getString(1), idAsignacion);
                if (!prevs.isEmpty()) {
                    jdbc.update(
                            "UPDATE Reparacion_componente SET ES_RESUELTO = 1" +
                            " WHERE ID_REP = ? AND ES_INCIDENCIA = 1 AND ES_RESUELTO = 0",
                            prevs.get(0));
                }
            }
        }
        return creadas;
    }

    @Transactional
    public String guardarFilaIndividual(List<FilaReparacion> filas, String imei, int idTec,
                                        String idRepAnterior, String idAsignacion) {
        // IMEI: el ID de una asignación se reutiliza tras un cambio de tipo o un borrado (1.7.0)
        Integer existe = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Reparacion WHERE ID_REP = ? AND ID_TEC = ? AND IMEI = ? AND FECHA_FIN IS NULL FOR UPDATE",
                Integer.class, idAsignacion, idTec, imei);
        if (existe == null || existe == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La asignación ya fue eliminada, completada o reasignada a otro técnico");
        }
        ensureTelefono(imei);
        Integer idTecAsigna = jdbc.queryForObject(
                "SELECT ID_TEC_ASIGNA FROM Reparacion WHERE ID_REP = ?", Integer.class, idAsignacion);
        String idRepCreado = null;
        Set<Integer> idComsUsados = new java.util.HashSet<>();
        Object[] entrega = entregaHeredable(idAsignacion);
        for (FilaReparacion fila : filas) {
            if (!fila.esSolicitud) {
                String idRep = nextId(resultPrefix(idAsignacion));
                jdbc.update(
                        "INSERT INTO Reparacion (ID_REP, IMEI, ID_TEC, ID_REP_ANTERIOR, FECHA_ASIG, FECHA_FIN, ID_TEC_ASIGNA, ENTREGADO_AT, ENTREGADO_POR, ID_CLI)" +
                        " VALUES (?,?,?,?,NOW(),NOW(),?,?,?," + CLIENTE_DEL_IMEI + ")",
                        idRep, imei, idTec, idRepAnterior, idTecAsigna, entrega[0], entrega[1], imei);
                jdbc.update(
                        "INSERT INTO Reparacion_componente" +
                        " (ID_REP, ID_COM, ES_REUTILIZADO, OBSERVACIONES, ES_SOLICITUD, CANTIDAD)" +
                        " VALUES (?,?,?,?,0,?)",
                        idRep, fila.idCom, fila.reutilizado, fila.observacion, fila.cantidad);
                if (!fila.reutilizado) {
                    int masterIdCom = resolveToMasterId(fila.idCom);
                    int rows = jdbc.update(
                            "UPDATE Componente SET STOCK = STOCK - ? WHERE ID_COM = ? AND STOCK >= ?",
                            fila.cantidad, masterIdCom, fila.cantidad);
                    if (rows == 0)
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "Stock insuficiente para el componente ID " + fila.idCom);
                }
                idRepCreado = idRep;
                idComsUsados.add(fila.idCom);
                marcarChasisSiProcede(idAsignacion, fila.idCom);
            } else {
                jdbc.update(
                        "INSERT INTO Reparacion_componente" +
                        " (ID_REP, ID_COM, ES_SOLICITUD, DESCRIPCION_SOLICITUD, ESTADO_SOLICITUD, CANTIDAD)" +
                        " VALUES (?,?,1,?,'PENDIENTE',?)",
                        idAsignacion, fila.idCom, fila.descripcionSolicitud, fila.cantidad);
                marcarChasisSiProcede(idAsignacion, fila.idCom);
            }
        }
        if (idRepCreado == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "guardarFilaIndividual requiere al menos una fila con uso real");
        }
        if (!idComsUsados.isEmpty()) {
            StringBuilder inClause = new StringBuilder();
            for (Integer idCom : idComsUsados) {
                if (inClause.length() > 0) inClause.append(',');
                inClause.append(idCom);
            }
            jdbc.update(
                    "UPDATE Reparacion_componente SET ES_SOLICITUD = 0" +
                    " WHERE ID_REP = ? AND ES_SOLICITUD = 1 AND ESTADO_SOLICITUD = 'PENDIENTE'" +
                    " AND ID_COM IN (" + inClause + ")",
                    idAsignacion);
        }
        return idRepCreado;
    }

    @Transactional
    public void actualizarAsignacion(String idRep, int idTec, String comentarioAsignacion,
                                     LocalDateTime updatedAt, Integer idTecAsigna) {
        Integer idTecActual = jdbc.queryForObject(
                "SELECT ID_TEC FROM Reparacion WHERE ID_REP = ?", Integer.class, idRep);
        int filas = jdbc.update(
                "UPDATE Reparacion SET ID_TEC = ?, COMENTARIO_ASIGNACION = ? WHERE ID_REP = ? AND UPDATED_AT = ?",
                idTec, comentarioAsignacion, idRep,
                Timestamp.valueOf(updatedAt.truncatedTo(ChronoUnit.SECONDS)));
        if (filas == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dato modificado por otro usuario");
        }
        if (idTecActual != null && idTecActual != idTec) {
            jdbc.update("UPDATE Reparacion SET ID_TEC_ASIGNA = ? WHERE ID_REP = ?", idTecAsigna, idRep);
            borradorDao.eliminar(idRep);   // reasignada a otro técnico: el borrador del técnico anterior ya no aplica
        }
    }

    // ── 1.7.0: cambiar el tipo de una asignación abierta (reparación ↔ glass) ─────────────────────────────────────

    /** Lo que el controlador necesita para el log. */
    public record CambioTipoHecho(String idNuevo, String imei, int idTec, boolean esChasis) {}

    /** La asignación abierta, leída con la fila bloqueada (package-private: lo construye el test). */
    record AsignacionParaCambio(String idRep, String imei, int idTec, Integer idTecAsigna, String idRepAnterior,
                                LocalDateTime fechaAsig, String comentario, boolean urgente, boolean esChasis,
                                boolean porCerrar, boolean entregada, LocalDateTime updatedAt) {}

    static final String SQL_ASIG_PARA_CAMBIO =
            "SELECT ID_REP, IMEI, ID_TEC, ID_TEC_ASIGNA, ID_REP_ANTERIOR, FECHA_ASIG, COMENTARIO_ASIGNACION, URGENTE, ES_CHASIS," +
            " POR_CERRAR, (ENTREGADO_AT IS NOT NULL OR ID_REP_ABRIR IS NOT NULL) AS ENTREGADA, UPDATED_AT" +
            " FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NULL FOR UPDATE";
    static final String SQL_SOLICITUDES_VIVAS =
            "SELECT COUNT(*) FROM Reparacion_componente WHERE ID_REP = ? AND ES_SOLICITUD = 1 AND ESTADO_SOLICITUD <> 'RECHAZADA'" +
            " FOR UPDATE";
    static final String SQL_GLASS_ABIERTAS_IMEI =
            "SELECT COUNT(*) FROM Reparacion WHERE IMEI = ? AND ID_REP LIKE 'AG%' AND FECHA_FIN IS NULL FOR UPDATE";
    static final String SQL_REPARACIONES_ABIERTAS_IMEI =
            "SELECT COUNT(*) FROM Reparacion WHERE IMEI = ? AND ID_REP LIKE 'A%' AND ID_REP NOT LIKE 'AG%'" +
            " AND ID_REP NOT LIKE 'AP%' AND FECHA_FIN IS NULL FOR UPDATE";
    static final String SQL_INSERTAR_CAMBIO =
            "INSERT INTO Reparacion (ID_REP, IMEI, ID_TEC, ID_TEC_ASIGNA, FECHA_ASIG, COMENTARIO_ASIGNACION, URGENTE, ES_CHASIS)" +
            " VALUES (?,?,?,?,?,?,?,?)";

    private static final RowMapper<AsignacionParaCambio> PARA_CAMBIO_MAPPER = (rs, i) -> new AsignacionParaCambio(
            rs.getString("ID_REP"), rs.getString("IMEI"), rs.getInt("ID_TEC"), (Integer) rs.getObject("ID_TEC_ASIGNA"),
            rs.getString("ID_REP_ANTERIOR"), rs.getTimestamp("FECHA_ASIG").toLocalDateTime(),
            rs.getString("COMENTARIO_ASIGNACION"), rs.getBoolean("URGENTE"), rs.getBoolean("ES_CHASIS"),
            rs.getBoolean("POR_CERRAR"), rs.getBoolean("ENTREGADA"), rs.getTimestamp("UPDATED_AT").toLocalDateTime());

    /**
     * Spec 2026-12-14-cambiar-tipo-asignacion. El tipo va en el prefijo del ID, así que no se renombra la clave (las claves
     * ajenas no tienen ON UPDATE CASCADE): con la fila bloqueada se crea la del otro tipo con los mismos datos (fecha
     * original incluida, y ES_CHASIS tal cual: en una glass no cuenta y vuelve si pasa otra vez a reparación), se le pasan
     * el borrador y las filas de Reparacion_componente (solo quedan rechazadas o servidas: las vivas bloquean) y se borra
     * la vieja. No toca el teléfono ni la urgencia: no es una asignación nueva.
     * Todas las lecturas bloquean (FOR UPDATE, también los dos COUNT): sin lecturas consistentes la transacción no abre
     * foto, y sin foto MariaDB 11.6+ no puede dar el error 1020 (innodb_snapshot_isolation) en los UPDATE posteriores;
     * de paso cierra la carrera del recuento del otro tipo. Se queda en REPEATABLE READ: READ COMMITTED se descartó
     * porque quitaría los bloqueos de hueco de los que depende nextId.
     */
    @Transactional
    public CambioTipoHecho cambiarTipoAsignacion(String idRep, TipoTrabajo destino, LocalDateTime updatedAt) {
        List<AsignacionParaCambio> filas = jdbc.query(SQL_ASIG_PARA_CAMBIO, PARA_CAMBIO_MAPPER, idRep);
        TipoTrabajo origen = TipoTrabajo.desde(idRep);
        if (filas.isEmpty() || !idRep.startsWith("A") || origen == TipoTrabajo.PULIDO) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep);
        }
        AsignacionParaCambio a = filas.get(0);
        if (origen == destino) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    destino == TipoTrabajo.GLASS ? "Ya es glass" : "Ya es reparación");
        }
        if (updatedAt == null
                || !a.updatedAt().truncatedTo(ChronoUnit.SECONDS).equals(updatedAt.truncatedTo(ChronoUnit.SECONDS))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dato modificado por otro usuario");
        }
        Integer solicitudes = jdbc.queryForObject(SQL_SOLICITUDES_VIVAS, Integer.class, idRep);
        Integer otras = jdbc.queryForObject(
                destino == TipoTrabajo.GLASS ? SQL_GLASS_ABIERTAS_IMEI : SQL_REPARACIONES_ABIERTAS_IMEI, Integer.class, a.imei());
        String motivo = CambioTipo.motivo(new CambioTipo.Estado(origen, a.porCerrar(),
                solicitudes == null ? 0 : solicitudes, a.entregada(), a.idRepAnterior(), otras != null && otras > 0));
        if (motivo != null) throw new ResponseStatusException(HttpStatus.CONFLICT, motivo);

        String idNuevo = nextId(CambioTipo.prefijo(destino));
        jdbc.update(SQL_INSERTAR_CAMBIO, idNuevo, a.imei(), a.idTec(), a.idTecAsigna(), Timestamp.valueOf(a.fechaAsig()),
                a.comentario(), a.urgente(), a.esChasis());
        jdbc.update("UPDATE Reparacion_borrador SET ID_REP = ? WHERE ID_REP = ?", idNuevo, idRep);
        jdbc.update("UPDATE Reparacion_componente SET ID_REP = ? WHERE ID_REP = ?", idNuevo, idRep);
        jdbc.update("DELETE FROM Reparacion WHERE ID_REP = ?", idRep);
        return new CambioTipoHecho(idNuevo, a.imei(), a.idTec(), a.esChasis());
    }

    /** ¿Tiene el IMEI alguna asignación abierta marcada urgente? */
    boolean tieneAbiertaUrgente(String imei) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Reparacion WHERE IMEI = ? AND FECHA_FIN IS NULL AND URGENTE = TRUE",
                Integer.class, imei);
        return n != null && n > 0;
    }

    /** Fija URGENTE en TODAS las asignaciones abiertas del IMEI (invariante: un estado por teléfono). */
    int propagarUrgente(String imei, boolean urgente) {
        return jdbc.update(
                "UPDATE Reparacion SET URGENTE = ?, UPDATED_AT = UPDATED_AT WHERE IMEI = ? AND FECHA_FIN IS NULL",
                urgente, imei);
    }

    /** Marca URGENTE en la asignación dada y propaga el mismo estado a todas las demás
     *  asignaciones abiertas del mismo IMEI (invariante: un estado de urgencia por
     *  teléfono, no por fila). */
    @Transactional
    public void actualizarUrgente(String idRep, boolean urgente) {
        String imei = getImeiByIdRep(idRep);
        if (imei == null) return;   // id inexistente: no-op (hoy, 0 filas actualizadas)
        propagarUrgente(imei, urgente);
    }

    public void actualizarChasis(String idRep, boolean esChasis) {
        jdbc.update("UPDATE Reparacion SET ES_CHASIS = ?, UPDATED_AT = UPDATED_AT WHERE ID_REP = ?", esChasis, idRep);
    }

    public void actualizarPorCerrar(String idRep, boolean porCerrar) {
        jdbc.update("UPDATE Reparacion SET POR_CERRAR = ?, POR_CERRAR_AT = CASE WHEN ? THEN NOW() END," +
                " UPDATED_AT = UPDATED_AT WHERE ID_REP = ?", porCerrar, porCerrar, idRep);
    }

    /** Asignación de glass abierta de un IMEI (id + dueño actual), la más antigua primero. */
    public record GlassAbierta(String idRep, String nombreTecnico) {}

    /** AG abiertas del IMEI: destinatarias de la entrega (spec entrega-glass §2). */
    public List<GlassAbierta> getGlassAbiertas(String imei) {
        return jdbc.query(
                "SELECT r.ID_REP, t.NOMBRE FROM Reparacion r JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
                " WHERE r.IMEI = ? AND r.ID_REP LIKE 'AG%' AND r.FECHA_FIN IS NULL ORDER BY r.FECHA_ASIG ASC",
                (rs, i) -> new GlassAbierta(rs.getString("ID_REP"), rs.getString("NOMBRE")),
                imei);
    }

    /** Sella la entrega (ahora, por idTecEntrega) en TODAS las AG abiertas del IMEI. Volver a entregar sobrescribe. */
    public void entregarGlass(String imei, int idTecEntrega) {
        jdbc.update(
                "UPDATE Reparacion SET ENTREGADO_AT = NOW(), ENTREGADO_POR = ?, UPDATED_AT = UPDATED_AT" +
                " WHERE IMEI = ? AND ID_REP LIKE 'AG%' AND FECHA_FIN IS NULL",
                idTecEntrega, imei);
    }

    /** Deshace la entrega en TODAS las AG abiertas del IMEI (también olvida el «Abrir» que creó, spec 2026-10-13). */
    public void deshacerEntregaGlass(String imei) {
        jdbc.update(
                "UPDATE Reparacion SET ENTREGADO_AT = NULL, ENTREGADO_POR = NULL, ID_REP_ABRIR = NULL, UPDATED_AT = UPDATED_AT" +
                " WHERE IMEI = ? AND ID_REP LIKE 'AG%' AND FECHA_FIN IS NULL",
                imei);
    }

    // ── «Abrir» automático al entregar a glass (spec 2026-10-13) ─────────────

    /** Reparación normal abierta a la que se apunta el «Abrir» automático. */
    public record NormalAbierta(String idRep, int idTec, String nombreTecnico, LocalDateTime fechaAsig, String idRepAnterior) {}

    /** Componente del grupo «otro» (uno por modelo). */
    public record ComponenteOtro(int idCom, String tipo) {}

    private static final String NORMAL_ABIERTA_SELECT =
            "SELECT r.ID_REP, r.ID_TEC, t.NOMBRE, r.FECHA_ASIG, r.ID_REP_ANTERIOR FROM Reparacion r" +
            " JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
            " WHERE r.ID_REP LIKE 'A%' AND r.ID_REP NOT LIKE 'AG%' AND r.ID_REP NOT LIKE 'AP%' AND r.FECHA_FIN IS NULL";

    private static final RowMapper<NormalAbierta> NORMAL_ABIERTA_MAPPER = (rs, row) -> new NormalAbierta(
            rs.getString("ID_REP"), rs.getInt("ID_TEC"), rs.getString("NOMBRE"),
            rs.getTimestamp("FECHA_ASIG").toLocalDateTime(), rs.getString("ID_REP_ANTERIOR"));

    /** La reparación normal abierta {@code idRep} (la del que pulsa «Entregar»). */
    public Optional<NormalAbierta> getNormalAbierta(String idRep) {
        return jdbc.query(NORMAL_ABIERTA_SELECT + " AND r.ID_REP = ?", NORMAL_ABIERTA_MAPPER, idRep).stream().findFirst();
    }

    /** La reparación normal abierta más antigua del IMEI (la de la píldora «Rep: …»): a ella va el «Abrir» de una llegada. */
    public Optional<NormalAbierta> getNormalAbiertaMasAntigua(String imei) {
        return jdbc.query(NORMAL_ABIERTA_SELECT + " AND r.IMEI = ? ORDER BY r.FECHA_ASIG ASC, r.ID_REP ASC LIMIT 1", NORMAL_ABIERTA_MAPPER, imei)
                .stream().findFirst();
    }

    /** Código de modelo del teléfono; {@code null} si no existe o no tiene. */
    public String getModeloTelefono(String imei) {
        List<String> modelos = jdbc.query("SELECT MODELO FROM Telefono WHERE IMEI = ?", (rs, row) -> rs.getString(1), imei);
        return modelos.isEmpty() ? null : modelos.get(0);
    }

    /** Componentes del grupo «otro», sin mirar ACTIVO (igual que el formulario). */
    public List<ComponenteOtro> getComponentesOtro() {
        return jdbc.query("SELECT ID_COM, TIPO FROM Componente WHERE TIPO LIKE 'otro%'",
                (rs, row) -> new ComponenteOtro(rs.getInt("ID_COM"), rs.getString("TIPO")));
    }

    /** ¿El técnico ya apuntó a mano una apertura («abr…»/«abi…») en el IMEI desde que se le asignó la normal? (spec §2.3)
     *  Solo cuentan las escritas a mano: se excluyen los «Abrir» automáticos de entregas anteriores (los que
     *  apuntan las AG por {@code ID_REP_ABRIR}), para que cada bajada a glass tenga el suyo. */
    public boolean tieneAperturaManual(String imei, int idTec, LocalDateTime desde) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Reparacion r" +
                " JOIN Reparacion_componente rc ON rc.ID_REP = r.ID_REP" +
                " JOIN Componente c ON c.ID_COM = rc.ID_COM" +
                " WHERE r.IMEI = ? AND r.ID_REP LIKE 'R%' AND r.ID_TEC = ? AND r.FECHA_FIN >= ?" +
                " AND c.TIPO LIKE 'otro%'" +
                " AND (LOWER(TRIM(rc.OBSERVACIONES)) LIKE 'abr%' OR LOWER(TRIM(rc.OBSERVACIONES)) LIKE 'abi%')" +
                " AND r.ID_REP NOT IN (SELECT g.ID_REP_ABRIR FROM Reparacion g WHERE g.ID_REP_ABRIR IS NOT NULL)",
                Integer.class, imei, idTec, Timestamp.valueOf(desde));
        return n != null && n > 0;
    }

    /** Apunta en las AG abiertas del IMEI el «Abrir» que creó su entrega, para que deshacer borre justo ese. */
    public void marcarAbrir(String imei, String idRepAbrir) {
        jdbc.update(
                "UPDATE Reparacion SET ID_REP_ABRIR = ?, UPDATED_AT = UPDATED_AT" +
                " WHERE IMEI = ? AND ID_REP LIKE 'AG%' AND FECHA_FIN IS NULL",
                idRepAbrir, imei);
    }

    /** «Abrir» creados por la entrega de las AG abiertas del IMEI que siguen existiendo (uno borrado a mano no sale). */
    public List<String> getAbrirDeEntrega(String imei) {
        return jdbc.query(
                "SELECT DISTINCT g.ID_REP_ABRIR FROM Reparacion g JOIN Reparacion r ON r.ID_REP = g.ID_REP_ABRIR" +
                " WHERE g.IMEI = ? AND g.ID_REP LIKE 'AG%' AND g.FECHA_FIN IS NULL",
                (rs, row) -> rs.getString(1), imei);
    }

    /** Entrega sellada en una AG (o {ts, id} nulos si no es AG o no hay entrega): la hereda la G al completar. */
    private Object[] entregaHeredable(String idAsignacion) {
        if (idAsignacion == null || !idAsignacion.startsWith("AG")) return new Object[] {null, null};
        java.util.Map<String, Object> e = jdbc.queryForMap(
                "SELECT ENTREGADO_AT, ENTREGADO_POR FROM Reparacion WHERE ID_REP = ?", idAsignacion);
        return new Object[] {e.get("ENTREGADO_AT"), e.get("ENTREGADO_POR")};
    }

    /** Marca URGENTE=true en TODAS las asignaciones abiertas (pulido incluido) de los
     *  teléfonos que cualifican: alguna rep/glass pendiente no urgente, con cliente,
     *  cuya FECHA_ASIG es anterior al cutoff (inicio de hoy en Madrid). Devuelve nº de filas. */
    public int marcarUrgentesClienteVencidas(java.sql.Timestamp cutoffUtc) {
        return jdbc.update(
            "UPDATE Reparacion r JOIN (" +
            "  SELECT DISTINCT r2.IMEI FROM Reparacion r2" +
            "  JOIN Telefono t ON t.IMEI = r2.IMEI" +
            "  WHERE r2.ID_REP LIKE 'A%' AND r2.ID_REP NOT LIKE 'AP%'" +
            "    AND r2.FECHA_FIN IS NULL AND t.ID_CLI IS NOT NULL" +
            "    AND r2.URGENTE = FALSE AND r2.FECHA_ASIG < ?" +
            ") q ON q.IMEI = r.IMEI " +
            "SET r.URGENTE = TRUE, r.UPDATED_AT = r.UPDATED_AT " +
            "WHERE r.FECHA_FIN IS NULL AND r.URGENTE = FALSE",
            cutoffUtc);
    }

    @Transactional
    public void actualizarTecnico(String idRep, int idTec, LocalDateTime updatedAt) {
        Integer idTecActual = jdbc.queryForObject(
                "SELECT ID_TEC FROM Reparacion WHERE ID_REP = ?", Integer.class, idRep);
        // UPDATE atómico: el WHERE con UPDATED_AT evita la ventana SELECT→UPDATE del patrón TOCTOU
        int filas = jdbc.update(
                "UPDATE Reparacion SET ID_TEC = ? WHERE ID_REP = ? AND UPDATED_AT = ?",
                idTec, idRep,
                Timestamp.valueOf(updatedAt.truncatedTo(ChronoUnit.SECONDS)));
        if (filas == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dato modificado por otro usuario");
        }
        if (idTecActual != null && idTecActual != idTec) {
            borradorDao.eliminar(idRep);   // reasignada a otro técnico: el borrador del técnico anterior ya no aplica
        }
    }

    @Transactional
    public void editarReparacion(String idRep, int idComNuevo, boolean esReutilizadoNuevo,
                                  String observacionNueva, int nNuevas, LocalDateTime updatedAt) {
        record RcRow(int idCom, boolean esReutilizado, int cantidad, LocalDateTime updatedAt) {}
        RcRow vieja = jdbc.queryForObject(
                "SELECT ID_COM, ES_REUTILIZADO, CANTIDAD, UPDATED_AT" +
                " FROM Reparacion_componente WHERE ID_REP = ? FOR UPDATE",
                (rs, row) -> new RcRow(rs.getInt("ID_COM"),
                        rs.getBoolean("ES_REUTILIZADO"), rs.getInt("CANTIDAD"),
                        rs.getTimestamp("UPDATED_AT").toLocalDateTime()),
                idRep);
        if (vieja == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Reparación no encontrada: " + idRep);
        }
        if (!updatedAt.truncatedTo(ChronoUnit.SECONDS)
                .equals(vieja.updatedAt().truncatedTo(ChronoUnit.SECONDS))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dato modificado por otro usuario");
        }
        if (!vieja.esReutilizado()) {
            int oldMasterIdCom = resolveToMasterId(vieja.idCom());
            jdbc.update("UPDATE Componente SET STOCK = STOCK + ? WHERE ID_COM = ?",
                    vieja.cantidad(), oldMasterIdCom);
        }
        jdbc.update(
                "UPDATE Reparacion_componente SET ID_COM=?, ES_REUTILIZADO=?, OBSERVACIONES=?, CANTIDAD=?" +
                " WHERE ID_REP=?",
                idComNuevo, esReutilizadoNuevo, observacionNueva, nNuevas, idRep);
        if (!esReutilizadoNuevo) {
            int newMasterIdCom = resolveToMasterId(idComNuevo);
            jdbc.update("UPDATE Componente SET STOCK = STOCK - ? WHERE ID_COM = ?",
                    nNuevas, newMasterIdCom);
        }
    }

    @Transactional
    public void marcarIncidenciaYAsignar(String idRep, String comentario, String imei, int idTec, Integer idTecAsigna, int idUsu) {
        jdbc.update(
                "UPDATE Reparacion_componente SET ES_INCIDENCIA = 1, INCIDENCIA = ? WHERE ID_REP = ?",
                comentario, idRep);
        ensureTelefono(imei);
        // Reincidencia de glass -> se reasigna como glass (AG); reparación -> A.
        String idAsig = nextId(idRep.startsWith("G") ? "AG" : "A");
        jdbc.update("INSERT INTO Reparacion (ID_REP, IMEI, ID_TEC, ID_REP_ANTERIOR, FECHA_ASIG, COMENTARIO_ASIGNACION, ID_TEC_ASIGNA) VALUES (?,?,?,?,NOW(),?,?)",
                idAsig, imei, idTec, idRep, comentario, idTecAsigna);
        resetRevisionAlAsignar(imei, idUsu);
        // Sin checkbox de urgente: hereda en silencio si el teléfono ya lo estaba
        // (la propagación incluye esta fila recién creada).
        if (tieneAbiertaUrgente(imei)) propagarUrgente(imei, true);
    }

    /**
     * Quita las incidencias sin resolver del IMEI en esa categoría y las asignaciones abiertas que vienen de ellas. Las
     * asignaciones normales del mismo IMEI no se tocan. Las incidencias se leen antes de desmarcarlas: después no habría
     * forma de saber de cuáles venía cada asignación. READ COMMITTED: esa lectura no fija una foto que choque (error 1020
     * de MariaDB 11.6+) con el cierre de un técnico al que quitarIncidencia haya esperado; aquí no se usa nextId.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void borrarIncidenciaPorImei(String imei, String categoria) {
        String likeRep = "G".equals(categoria) ? "G%" : "R%";
        List<String> incidencias = jdbc.query(
                "SELECT DISTINCT r.ID_REP FROM Reparacion r" +
                " JOIN Reparacion_componente rc ON rc.ID_REP = r.ID_REP" +
                " WHERE r.IMEI = ? AND r.ID_REP LIKE ?" +
                " AND rc.ES_INCIDENCIA = 1 AND rc.ES_RESUELTO = 0",
                (rs, row) -> rs.getString(1), imei, likeRep);
        for (String idRep : incidencias) quitarIncidencia(jdbc, idRep);
    }

    /**
     * Borra las asignaciones abiertas que vienen de la incidencia de {@code idRep} y la desmarca si sigue sin resolver.
     * Lo comparten el borrado por IMEI y ReparacionComponenteDAO.borrarIncidencia, que abren la transacción. Primero la
     * asignación y después la incidencia, el mismo orden que insertarCompleta: al revés, las dos podrían esperarse.
     */
    static void quitarIncidencia(JdbcTemplate jdbc, String idRep) {
        List<String> asigs = jdbc.query(
                "SELECT ID_REP FROM Reparacion WHERE ID_REP_ANTERIOR = ? AND ID_REP LIKE 'A%' AND FECHA_FIN IS NULL",
                (rs, row) -> rs.getString(1), idRep);
        for (String idAsig : asigs) {
            // FOR UPDATE: si insertarCompleta tiene la fila bloqueada, esperamos.
            // Tras el lock re-chequeamos FECHA_FIN: si el técnico ya cerró la A*, la saltamos.
            Integer abierta = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NULL FOR UPDATE",
                    Integer.class, idAsig);
            if (abierta == null || abierta == 0) continue;
            jdbc.update("DELETE FROM Reparacion_componente WHERE ID_REP = ?", idAsig);
            jdbc.update("DELETE FROM Reparacion WHERE ID_REP = ?", idAsig);
        }
        // Si el técnico la cerró mientras tanto, la incidencia ya está resuelta y se queda en el historial.
        jdbc.update(
                "UPDATE Reparacion_componente SET ES_INCIDENCIA = 0, INCIDENCIA = NULL" +
                " WHERE ID_REP = ? AND ES_INCIDENCIA = 1 AND ES_RESUELTO = 0",
                idRep);
    }

    @Transactional
    public void eliminarAsignacion(String idAsig) {
        List<String> imeis = jdbc.query(
                "SELECT IMEI FROM Reparacion WHERE ID_REP = ?", (rs, row) -> rs.getString(1), idAsig);
        if (imeis.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idAsig);
        }
        jdbc.update("DELETE FROM Reparacion_componente WHERE ID_REP = ?", idAsig);
        jdbc.update("DELETE FROM Reparacion WHERE ID_REP = ?", idAsig);
        deleteIfLastReparacion(imeis.get(0));
    }

    @Transactional
    public void eliminar(String idRep) {
        record RcRow(int idCom, boolean esReutilizado, int cantidad) {}
        List<RcRow> rows = jdbc.query(
                "SELECT ID_COM, ES_REUTILIZADO, CANTIDAD FROM Reparacion_componente WHERE ID_REP = ?",
                (rs, row) -> new RcRow(rs.getInt("ID_COM"),
                        rs.getBoolean("ES_REUTILIZADO"), rs.getInt("CANTIDAD")),
                idRep);
        List<String> imeis = jdbc.query(
                "SELECT IMEI FROM Reparacion WHERE ID_REP = ?", (rs, row) -> rs.getString(1), idRep);
        if (imeis.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idRep);
        }
        String imei = imeis.get(0);

        // Si esta R* resolvía una incidencia y no quedan otras que la resuelvan, revertir
        List<String> prevs = jdbc.query(
                "SELECT ID_REP_ANTERIOR FROM Reparacion WHERE ID_REP = ? AND ID_REP_ANTERIOR IS NOT NULL",
                (rs, row) -> rs.getString(1), idRep);
        if (!prevs.isEmpty()) {
            String idRepOrig = prevs.get(0);
            String mismoPrefijo = idRep.startsWith("G") ? "G%" : "R%";
            Integer restantes = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM Reparacion WHERE ID_REP_ANTERIOR = ? AND ID_REP LIKE ? AND ID_REP != ?",
                    Integer.class, idRepOrig, mismoPrefijo, idRep);
            if (restantes != null && restantes == 0) {
                jdbc.update(
                        "UPDATE Reparacion_componente SET ES_RESUELTO = 0" +
                        " WHERE ID_REP = ? AND ES_INCIDENCIA = 1",
                        idRepOrig);
                // Reabrir la A* si existe cerrada
                jdbc.update(
                        "UPDATE Reparacion SET FECHA_FIN = NULL, ID_CLI = NULL" +
                        " WHERE ID_REP_ANTERIOR = ? AND ID_REP LIKE 'A%' AND FECHA_FIN IS NOT NULL",
                        idRepOrig);
                // Reconciliar urgencia: la fila reabierta conserva su URGENTE congelado;
                // si alguna asignación abierta del teléfono (incluida esta) es urgente,
                // propagar a todas (invariante: un solo estado de urgencia por teléfono).
                if (tieneAbiertaUrgente(imei)) propagarUrgente(imei, true);
            }
        }

        // Las filas de una asignación (A…, AG…, AP…) son solicitudes y nunca gastaron stock: lo gasta la R…/G…/P… que se guarda
        // desde ella, y «agotar» lo descuenta como corrección. Borrarla no devuelve nada, como eliminarAsignacion (0.9.22.2).
        boolean gastoStock = !idRep.startsWith("A");
        for (RcRow rc : rows) {
            if (gastoStock && !rc.esReutilizado() && rc.idCom() > 0) {
                int masterIdCom = resolveToMasterId(rc.idCom());
                jdbc.update("UPDATE Componente SET STOCK = STOCK + ? WHERE ID_COM = ?",
                        rc.cantidad(), masterIdCom);
            }
        }
        jdbc.update("DELETE FROM Reparacion_componente WHERE ID_REP = ?", idRep);
        jdbc.update("DELETE FROM Reparacion WHERE ID_REP = ?", idRep);
        deleteIfLastReparacion(imei);
    }

    @Transactional
    public void agotarComponente(String idAsignacion, int idCom, int cantidad, String descripcion) {
        Integer existe = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NULL FOR UPDATE",
                Integer.class, idAsignacion);
        if (existe == null || existe == 0)
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "La asignación ya fue cerrada o no existe");
        int masterIdCom = resolveToMasterId(idCom);
        int rows = jdbc.update(
                "UPDATE Componente SET STOCK = STOCK - ? WHERE ID_COM = ? AND STOCK >= ?",
                cantidad, masterIdCom, cantidad);
        if (rows == 0) {
            Integer stock = jdbc.queryForObject(
                    "SELECT STOCK FROM Componente WHERE ID_COM = ?", Integer.class, masterIdCom);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Stock insuficiente para descontar (stock actual: " + stock + ", a descontar: " + cantidad + ")");
        }
        jdbc.update(
                "INSERT INTO Reparacion_componente" +
                " (ID_REP, ID_COM, ES_SOLICITUD, DESCRIPCION_SOLICITUD, ESTADO_SOLICITUD, CANTIDAD)" +
                " VALUES (?,?,1,?,'PENDIENTE',1)",
                idAsignacion, idCom, descripcion);
        marcarChasisSiProcede(idAsignacion, idCom);
    }

    // ── pulido ────────────────────────────────────────────────────────────────

    private static final String ASIGNACION_PULIDO_SELECT =
            "SELECT r.ID_REP, r.IMEI, t.NOMBRE AS NOMBRE_TEC," +
            " r.FECHA_ASIG, r.FECHA_FIN," +
            " NULL AS TIPO_COM, NULL AS OBSERVACIONES," +
            " 0 AS ES_INCIDENCIA, 0 AS ES_RESUELTO, 0 AS ES_REUTILIZADO, NULL AS INCIDENCIA," +
            " r.ID_REP_ANTERIOR, r.ID_TEC," +
            " 0 AS ES_SOLICITUD, NULL AS DESC_SOL," +
            " NULL AS ESTADO_SOL, NULL AS TIPO_SOL, 0 AS STOCK_SOL, 0 AS EN_CAMINO_SOL, NULL AS TIPOS_SOL," +
            " r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION," +
            " tel.OBSERVACION AS OBSERVACION_TELEFONO, tel.UPDATED_AT AS TELEFONO_UPDATED_AT, r.URGENTE," +
            " ta.NOMBRE AS NOMBRE_TEC_ASIGNA," +
            COLUMNAS_CLIENTE +
            " FROM Reparacion r" +
            " JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
            " LEFT JOIN Tecnico ta ON r.ID_TEC_ASIGNA = ta.ID_TEC" +
            " LEFT JOIN Telefono tel ON r.IMEI = tel.IMEI" +
            JOIN_CLIENTES +
            " WHERE r.ID_REP LIKE 'AP%' AND r.FECHA_FIN IS NULL";

    private static final String HISTORIAL_PULIDO_SELECT =
            "SELECT r.ID_REP, r.IMEI, t.NOMBRE AS NOMBRE_TEC," +
            " r.FECHA_ASIG, r.FECHA_FIN," +
            " NULL AS TIPO_COM, NULL AS OBSERVACIONES," +
            " 0 AS ES_INCIDENCIA, 0 AS ES_RESUELTO, 0 AS ES_REUTILIZADO, NULL AS INCIDENCIA," +
            " r.ID_REP_ANTERIOR, r.ID_TEC," +
            " 0 AS ES_SOLICITUD, NULL AS DESC_SOL," +
            " NULL AS ESTADO_SOL, NULL AS TIPO_SOL, 0 AS STOCK_SOL, 0 AS EN_CAMINO_SOL, NULL AS TIPOS_SOL," +
            " r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION," +
            " tel.OBSERVACION AS OBSERVACION_TELEFONO, tel.UPDATED_AT AS TELEFONO_UPDATED_AT," +
            " ta.NOMBRE AS NOMBRE_TEC_ASIGNA," +
            COLUMNAS_CLIENTE +
            " FROM Reparacion r" +
            " JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
            " LEFT JOIN Tecnico ta ON r.ID_TEC_ASIGNA = ta.ID_TEC" +
            " LEFT JOIN Telefono tel ON r.IMEI = tel.IMEI" +
            JOIN_CLIENTES +
            " WHERE r.ID_REP LIKE 'P%'";

    // ── glass ─────────────────────────────────────────────────────────────────
    // Glass ≈ reparación: mismas columnas y JOINs que reparación (consume pieza,
    // solicitudes, incidencias), solo cambia el espacio de IDs (AG/G).

    private static final String GLASS_ASIGNACION_SELECT =
            "SELECT r.ID_REP, r.IMEI, t.NOMBRE AS NOMBRE_TEC," +
            " r.FECHA_ASIG, r.FECHA_FIN," +
            " NULL AS TIPO_COM, NULL AS OBSERVACIONES," +
            " (CASE WHEN r.ID_REP_ANTERIOR IS NOT NULL THEN 1 ELSE 0 END) AS ES_INCIDENCIA, 0 AS ES_RESUELTO, 0 AS ES_REUTILIZADO, NULL AS INCIDENCIA," +
            " r.ID_REP_ANTERIOR, r.ID_TEC," +
            " COUNT(rc.ID_RC) AS ES_SOLICITUD, NULL AS DESC_SOL," +
            " (SELECT rc2.ESTADO_SOLICITUD FROM Reparacion_componente rc2" +
            "  WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1" +
            ORDEN_SOLICITUD + " LIMIT 1) AS ESTADO_SOL," +
            " (SELECT c2.TIPO FROM Reparacion_componente rc2" +
            "  JOIN Componente c2 ON rc2.ID_COM = c2.ID_COM" +
            "  WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1" +
            ORDEN_SOLICITUD + " LIMIT 1) AS TIPO_SOL," +
            " (SELECT COALESCE(master2.STOCK, c2.STOCK)" +
            "  FROM Reparacion_componente rc2" +
            "  JOIN Componente c2 ON rc2.ID_COM = c2.ID_COM" +
            "  LEFT JOIN Componente master2 ON c2.ID_COM_MASTER = master2.ID_COM" +
            "  WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1" +
            ORDEN_SOLICITUD + " LIMIT 1) AS STOCK_SOL," +
            " (SELECT CASE WHEN COUNT(*) > 0 THEN 1 ELSE 0 END FROM Compra_componente cc" +
            "  WHERE cc.ESTADO = 'en_camino' AND cc.ID_COM IN (" +
            "   SELECT rc2.ID_COM FROM Reparacion_componente rc2" +
            "   WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1 AND rc2.ESTADO_SOLICITUD != 'RECHAZADA')) AS EN_CAMINO_SOL," +
            " (SELECT GROUP_CONCAT(c2.TIPO ORDER BY c2.TIPO SEPARATOR ', ')" +
            "  FROM Reparacion_componente rc2 JOIN Componente c2 ON rc2.ID_COM = c2.ID_COM" +
            "  WHERE rc2.ID_REP = r.ID_REP AND rc2.ES_SOLICITUD = 1 AND rc2.ESTADO_SOLICITUD != 'RECHAZADA') AS TIPOS_SOL," +
            " r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION," +
            " tel.OBSERVACION AS OBSERVACION_TELEFONO, tel.UPDATED_AT AS TELEFONO_UPDATED_AT, r.URGENTE, r.ES_CHASIS," +
            " r.ENTREGADO_AT," +
            " r.ENTREGADO_POR," +
            " (SELECT te.NOMBRE FROM Tecnico te WHERE te.ID_TEC = r.ENTREGADO_POR) AS ENTREGADO_POR_NOMBRE," +
            // Sin teléfono no hay glass: ¿hay una reparación normal abierta arriba que deba entregarlo? (Task 12)
            " (SELECT COUNT(*) FROM Reparacion n" +
            "  WHERE n.IMEI = r.IMEI AND n.ID_REP LIKE 'A%' AND n.ID_REP NOT LIKE 'AG%' AND n.ID_REP NOT LIKE 'AP%' AND n.FECHA_FIN IS NULL) AS NORMAL_ABIERTAS," +
            " (SELECT tn.NOMBRE FROM Reparacion n JOIN Tecnico tn ON n.ID_TEC = tn.ID_TEC" +
            "  WHERE n.IMEI = r.IMEI AND n.ID_REP LIKE 'A%' AND n.ID_REP NOT LIKE 'AG%' AND n.ID_REP NOT LIKE 'AP%' AND n.FECHA_FIN IS NULL" +
            "  ORDER BY n.FECHA_ASIG ASC, n.ID_REP ASC LIMIT 1) AS NORMAL_TECNICO_NOMBRE," +
            " ta.NOMBRE AS NOMBRE_TEC_ASIGNA," +
            COLUMNAS_CLIENTE +
            " FROM Reparacion r" +
            " JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
            " LEFT JOIN Tecnico ta ON r.ID_TEC_ASIGNA = ta.ID_TEC" +
            " LEFT JOIN Reparacion_componente rc ON r.ID_REP = rc.ID_REP AND rc.ES_SOLICITUD = 1 AND rc.ESTADO_SOLICITUD != 'RECHAZADA'" +
            " LEFT JOIN Telefono tel ON r.IMEI = tel.IMEI" +
            JOIN_CLIENTES +
            " WHERE r.ID_REP LIKE 'AG%' AND r.FECHA_FIN IS NULL";

    private static final String GLASS_HISTORIAL_SELECT =
            "SELECT r.ID_REP, r.IMEI, t.NOMBRE AS NOMBRE_TEC," +
            " r.FECHA_ASIG, r.FECHA_FIN," +
            " c.TIPO AS TIPO_COM, rc.OBSERVACIONES," +
            " COALESCE(rc.ES_INCIDENCIA, 0) AS ES_INCIDENCIA," +
            " COALESCE(rc.ES_RESUELTO, 0) AS ES_RESUELTO," +
            " COALESCE(rc.ES_REUTILIZADO, 0) AS ES_REUTILIZADO," +
            " rc.INCIDENCIA, r.ID_REP_ANTERIOR, r.ID_TEC," +
            " 0 AS ES_SOLICITUD, NULL AS DESC_SOL," +
            " NULL AS ESTADO_SOL, NULL AS TIPO_SOL, 0 AS STOCK_SOL, 0 AS EN_CAMINO_SOL, NULL AS TIPOS_SOL," +
            " r.UPDATED_AT, tel.MODELO, NULL AS COMENTARIO_ASIGNACION," +
            " tel.OBSERVACION AS OBSERVACION_TELEFONO," +
            " tel.UPDATED_AT AS TELEFONO_UPDATED_AT," +
            " r.ENTREGADO_AT," +
            " (SELECT te.NOMBRE FROM Tecnico te WHERE te.ID_TEC = r.ENTREGADO_POR) AS ENTREGADO_POR_NOMBRE," +
            " ta.NOMBRE AS NOMBRE_TEC_ASIGNA," +
            " (SELECT COUNT(*) FROM Reparacion r2" +
            "  WHERE r2.IMEI = r.IMEI AND r2.ID_REP LIKE 'A%'" +
            "  AND r2.FECHA_FIN IS NULL) AS TIENE_ASIGNACIONES," +
            COLUMNAS_CLIENTE +
            " FROM Reparacion r" +
            " JOIN Tecnico t ON r.ID_TEC = t.ID_TEC" +
            " LEFT JOIN Tecnico ta ON r.ID_TEC_ASIGNA = ta.ID_TEC" +
            " LEFT JOIN Reparacion_componente rc ON r.ID_REP = rc.ID_REP" +
            " LEFT JOIN Componente c ON rc.ID_COM = c.ID_COM" +
            " LEFT JOIN Telefono tel ON r.IMEI = tel.IMEI" +
            JOIN_CLIENTES +
            " WHERE r.ID_REP LIKE 'G%'";

    public List<ReparacionResumen> getAsignacionesGlass(Integer idTecFilter) {
        String groupBy = " GROUP BY r.ID_REP, r.IMEI, t.NOMBRE, r.FECHA_ASIG, r.FECHA_FIN," +
                " r.ID_REP_ANTERIOR, r.ID_TEC, r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION," +
                " tel.OBSERVACION, tel.UPDATED_AT, r.URGENTE, r.ES_CHASIS, r.ENTREGADO_AT, r.ENTREGADO_POR, ta.NOMBRE, cli.NOMBRE, cliTel.NOMBRE ORDER BY r.FECHA_ASIG ASC";
        if (idTecFilter != null)
            return jdbc.query(GLASS_ASIGNACION_SELECT + " AND r.ID_TEC = ?" + groupBy, RESUMEN_MAPPER, idTecFilter);
        return jdbc.query(GLASS_ASIGNACION_SELECT + groupBy, RESUMEN_MAPPER);
    }

    public List<ReparacionResumen> getHistorialGlass(Integer idTecFilter) {
        if (idTecFilter != null)
            return jdbc.query(GLASS_HISTORIAL_SELECT + " AND r.ID_TEC = ?" + ORDER_HISTORIAL, RESUMEN_MAPPER, idTecFilter);
        return jdbc.query(GLASS_HISTORIAL_SELECT + ORDER_HISTORIAL, RESUMEN_MAPPER);
    }

    public List<ReparacionResumen> getAsignacionesGlassPorImei(String imei) {
        String groupBy = " GROUP BY r.ID_REP, r.IMEI, t.NOMBRE, r.FECHA_ASIG, r.FECHA_FIN," +
                " r.ID_REP_ANTERIOR, r.ID_TEC, r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION," +
                " tel.OBSERVACION, tel.UPDATED_AT, r.URGENTE, r.ES_CHASIS, r.ENTREGADO_AT, r.ENTREGADO_POR, ta.NOMBRE, cli.NOMBRE, cliTel.NOMBRE ORDER BY r.FECHA_ASIG ASC";
        return jdbc.query(GLASS_ASIGNACION_SELECT + " AND r.IMEI = ?" + groupBy, RESUMEN_MAPPER, imei);
    }

    public List<ReparacionResumen> getHistorialGlassPorImei(String imei) {
        return jdbc.query(GLASS_HISTORIAL_SELECT + " AND r.IMEI = ?" + ORDER_HISTORIAL, RESUMEN_MAPPER, imei);
    }

    public List<ReparacionResumen> getAsignacionesPulido(Integer idTecFilter) {
        String order = " ORDER BY r.FECHA_ASIG ASC";
        if (idTecFilter != null) {
            return jdbc.query(ASIGNACION_PULIDO_SELECT + " AND r.ID_TEC = ?" + order, RESUMEN_MAPPER, idTecFilter);
        }
        return jdbc.query(ASIGNACION_PULIDO_SELECT + order, RESUMEN_MAPPER);
    }

    /**
     * Asignaciones abiertas por tipo (A%, AG%, AP% con FECHA_FIN nula), de un técnico o de todos
     * (idTec nulo). Un solo SELECT: lo consume el badge de Pendientes de la web cada 60 s.
     */
    public ContadoresPendientes contarPendientes(Integer idTec) {
        String sql = "SELECT" +
                " COALESCE(SUM(CASE WHEN ID_REP LIKE 'AG%' THEN 1 ELSE 0 END), 0) AS GLASS," +
                " COALESCE(SUM(CASE WHEN ID_REP LIKE 'AP%' THEN 1 ELSE 0 END), 0) AS PUL," +
                " COALESCE(SUM(CASE WHEN ID_REP NOT LIKE 'AG%' AND ID_REP NOT LIKE 'AP%' THEN 1 ELSE 0 END), 0) AS REP" +
                " FROM Reparacion WHERE ID_REP LIKE 'A%' AND FECHA_FIN IS NULL" +
                (idTec != null ? " AND ID_TEC = ?" : "");
        RowMapper<ContadoresPendientes> mapper = (rs, i) ->
                new ContadoresPendientes(rs.getInt("REP"), rs.getInt("GLASS"), rs.getInt("PUL"));
        return idTec != null ? jdbc.queryForObject(sql, mapper, idTec) : jdbc.queryForObject(sql, mapper);
    }

    public List<ReparacionResumen> getHistorialPulido(Integer idTecFilter) {
        String order = " ORDER BY r.FECHA_ASIG DESC";
        if (idTecFilter != null) {
            return jdbc.query(HISTORIAL_PULIDO_SELECT + " AND r.ID_TEC = ?" + order, RESUMEN_MAPPER, idTecFilter);
        }
        return jdbc.query(HISTORIAL_PULIDO_SELECT + order, RESUMEN_MAPPER);
    }

    @Transactional
    public String insertarAsignacionPulido(String imei, int idTec, String comentario, Integer idTecAsigna, int idUsu) {
        ensureTelefono(imei);
        String idRep = nextId("AP");
        jdbc.update(
                "INSERT INTO Reparacion (ID_REP, IMEI, ID_TEC, FECHA_ASIG, COMENTARIO_ASIGNACION, ID_TEC_ASIGNA) VALUES (?,?,?,NOW(),?,?)",
                idRep, imei, idTec, (comentario != null && !comentario.isBlank()) ? comentario : null, idTecAsigna);
        resetRevisionAlAsignar(imei, idUsu);
        // Pulido no tiene checkbox de urgente: hereda en silencio si el teléfono ya lo estaba
        // (la propagación incluye esta fila recién creada, que nació con URGENTE = 0).
        if (tieneAbiertaUrgente(imei)) propagarUrgente(imei, true);
        return idRep;
    }

    /** Cierra un pulido. Devuelve el ID_TEC de quien lo hizo (para quitar su marca de «no viene», spec
     *  2026-12-17-carga-por-puntos §17). */
    @Transactional
    public int completarPulido(String idAP) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT IMEI, ID_TEC, COMENTARIO_ASIGNACION, ID_TEC_ASIGNA FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NULL FOR UPDATE", idAP);
        if (rows.isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Pulido ya completado o no existe");
        Map<String, Object> row = rows.get(0);
        String idP = nextId("P");
        jdbc.update(
                "INSERT INTO Reparacion (ID_REP, IMEI, ID_TEC, ID_REP_ANTERIOR, FECHA_ASIG, FECHA_FIN, COMENTARIO_ASIGNACION, ID_TEC_ASIGNA, ID_CLI)" +
                " VALUES (?,?,?,?,NOW(),NOW(),?,?," + CLIENTE_DEL_IMEI + ")",
                idP, row.get("IMEI"), row.get("ID_TEC"), idAP, row.get("COMENTARIO_ASIGNACION"), row.get("ID_TEC_ASIGNA"), row.get("IMEI"));
        jdbc.update("UPDATE Reparacion SET FECHA_FIN = NOW(), ID_CLI = " + CLIENTE_DE_LA_FILA + " WHERE ID_REP = ?", idAP);
        return ((Number) row.get("ID_TEC")).intValue();
    }

    /** Todo o nada: con las filas bloqueadas se comprueba el lote entero antes de cerrar el primero. Solo pulidos (AP…) y
     *  solo los del técnico que llama, como el resto de escrituras del trabajo propio. Devuelve los técnicos, en orden y sin
     *  repetir (la carga por puntos avisa a sus ausencias). */
    @Transactional
    public Set<Integer> completarPulidoLote(List<String> ids, int idTec) {
        for (String idAP : ids) {
            if (idAP == null || !idAP.startsWith("AP"))
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "No es una asignación de pulido: " + idAP);
            List<Integer> dueno = jdbc.query(
                    "SELECT ID_TEC FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NULL FOR UPDATE",
                    (rs, row) -> rs.getInt(1), idAP);
            if (dueno.isEmpty())
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Pulido ya completado o no existe");
            if (dueno.get(0) != idTec)
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, PropiedadAsignacion.MSG_NO_ES_TUYA);
        }
        Set<Integer> tecs = new LinkedHashSet<>();
        for (String idAP : ids) tecs.add(completarPulido(idAP));
        return tecs;
    }

    public void eliminarAsignacionPulido(String idAP) {
        jdbc.update("DELETE FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NULL", idAP);
    }

    @Transactional
    public void eliminarPulido(String idP) {
        List<String> imeis = jdbc.query(
                "SELECT IMEI FROM Reparacion WHERE ID_REP = ? AND FECHA_FIN IS NOT NULL",
                (rs, row) -> rs.getString(1), idP);
        if (imeis.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Recurso no encontrado: " + idP);
        }
        jdbc.update("DELETE FROM Reparacion WHERE ID_REP = ?", idP);
        deleteIfLastReparacion(imeis.get(0));
    }

    @Transactional
    public void actualizarAsignacionPulido(String idAP, int idTec, String comentario, LocalDateTime updatedAt,
                                           Integer idTecAsigna) {
        Integer idTecActual = jdbc.queryForObject(
                "SELECT ID_TEC FROM Reparacion WHERE ID_REP = ?", Integer.class, idAP);
        int filas = jdbc.update(
                "UPDATE Reparacion SET ID_TEC = ?, COMENTARIO_ASIGNACION = ? WHERE ID_REP = ? AND UPDATED_AT = ?",
                idTec, comentario, idAP, Timestamp.valueOf(updatedAt.truncatedTo(ChronoUnit.SECONDS)));
        if (filas == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "Dato modificado por otro usuario");
        // Reasignación a otro técnico: "asignado por" pasa a ser el SuperTécnico que reasigna.
        if (idTecAsigna != null && idTecActual != null && idTecActual != idTec) {
            jdbc.update("UPDATE Reparacion SET ID_TEC_ASIGNA = ? WHERE ID_REP = ?", idTecAsigna, idAP);
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private int resolveToMasterId(int idCom) {
        Integer master = jdbc.queryForObject(
                "SELECT COALESCE(ID_COM_MASTER, ID_COM) FROM Componente WHERE ID_COM = ?",
                Integer.class, idCom);
        return master != null ? master : idCom;
    }

    /**
     * Autodetección de chasis (spec web-formulario §5.4): marca ES_CHASIS = TRUE en la asignación si el SKU
     * del componente de la fila (no el de su master) empieza por "cha". Nunca lo quita: el toggle manual
     * sigue igual. Sin asignación no hace nada. No toca UPDATED_AT (mismo patrón que actualizarChasis).
     */
    private void marcarChasisSiProcede(String idAsignacion, int idCom) {
        if (idAsignacion == null) return;
        jdbc.update(
                "UPDATE Reparacion SET ES_CHASIS = TRUE, UPDATED_AT = UPDATED_AT" +
                " WHERE ID_REP = ? AND ES_CHASIS = FALSE" +
                " AND EXISTS (SELECT 1 FROM Componente c WHERE c.ID_COM = ? AND LOWER(c.TIPO) LIKE 'cha%')",
                idAsignacion, idCom);
    }

    /** Prefijo de la fila terminada según el de la asignación: AG->G, resto->R. */
    private static String resultPrefix(String idAsignacion) {
        return (idAsignacion != null && idAsignacion.startsWith("AG")) ? "G" : "R";
    }

    private String nextId(String prefijo) {
        String hoy  = LocalDate.now(ZoneId.of("Europe/Madrid")).format(FMT_ID);
        String like = prefijo + hoy + "_%";
        // FOR UPDATE serializa lecturas concurrentes dentro de la transacción del caller:
        // dos threads leen el mismo MAX sin esto → mismo ID → PK violation
        Integer n = jdbc.queryForObject(
                "SELECT COALESCE(MAX(CAST(SUBSTRING_INDEX(ID_REP,'_',-1) AS UNSIGNED)),0)+1" +
                " FROM Reparacion WHERE ID_REP LIKE ? FOR UPDATE",
                Integer.class, like);
        int siguiente = n != null ? n : 1;
        if ("R".equals(prefijo)) {
            // 0.9.21 (SKU del taller): una R… borrada deja su historia en Taller_cambio y Taller_aviso con su ID_REP; si
            // el ID se repitiera, el taller confundiría la nueva con la borrada. Sin bloquear: esas filas ya están confirmadas.
            Integer t = jdbc.queryForObject(
                    "SELECT COALESCE(MAX(CAST(SUBSTRING_INDEX(ID_REP,'_',-1) AS UNSIGNED)),0)+1 FROM (" +
                    "SELECT ID_REP FROM Taller_cambio WHERE ID_REP LIKE ?" +
                    " UNION ALL SELECT ID_REP FROM Taller_aviso WHERE ID_REP LIKE ?) t",
                    Integer.class, like, like);
            if (t != null) siguiente = Math.max(siguiente, t);
        }
        return prefijo + hoy + "_" + siguiente;
    }

    private void ensureTelefono(String imei) {
        jdbc.update("INSERT IGNORE INTO Telefono (IMEI) VALUES (?)", imei);
    }

    /** Al asignar trabajo, un teléfono OK vuelve solo al ciclo de revisión (pasada nueva NO: misma pasada). */
    private void resetRevisionAlAsignar(String imei, int idUsu) {
        List<Integer> filasIdCli = jdbc.query("SELECT ID_CLI FROM Telefono WHERE IMEI = ?",
                (rs, row) -> (Integer) rs.getObject("ID_CLI"), imei);
        Integer idCli = filasIdCli.isEmpty() ? null : filasIdCli.get(0);
        if (jdbc.update("UPDATE Telefono SET ESTADO = 'EN_REVISION' WHERE IMEI = ? AND ESTADO = 'OK'", imei) > 0) {
            movimientoDao.registrar(imei, MovimientoDAO.ubicacionDe("OK", idCli), "PARA_REVISAR", idUsu, "Trabajo asignado", null);
        }
    }

    private void deleteIfLastReparacion(String imei) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Reparacion WHERE IMEI = ?", Integer.class, imei);
        if (count != null && count == 0) {
            jdbc.update("DELETE FROM Telefono WHERE IMEI = ?", imei);
        }
    }

    public Optional<ReparacionResumen> getHistorialById(String idRep) {
        List<ReparacionResumen> rows = jdbc.query(
                HISTORIAL_SELECT + " AND r.ID_REP = ?" + ORDER_HISTORIAL,
                RESUMEN_MAPPER, idRep);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<ReparacionResumen> getResumenById(String idRep) {
        if (idRep.startsWith("AG")) return getAsignacionGlassById(idRep);
        if (idRep.startsWith("G"))  return getHistorialGlassById(idRep);
        return idRep.startsWith("A") ? getAsignacionById(idRep) : getHistorialById(idRep);
    }

    /** Asignación pendiente por ID, glass-aware (AG -> glass, A -> reparación). */
    public Optional<ReparacionResumen> getAsignacionAnyById(String idRep) {
        return idRep.startsWith("AG") ? getAsignacionGlassById(idRep) : getAsignacionById(idRep);
    }

    public Optional<ReparacionResumen> getAsignacionGlassById(String idRep) {
        String groupBy = " GROUP BY r.ID_REP, r.IMEI, t.NOMBRE, r.FECHA_ASIG, r.FECHA_FIN," +
                " r.ID_REP_ANTERIOR, r.ID_TEC, r.UPDATED_AT, tel.MODELO, r.COMENTARIO_ASIGNACION," +
                " tel.OBSERVACION, tel.UPDATED_AT, r.URGENTE, r.ES_CHASIS, r.ENTREGADO_AT, r.ENTREGADO_POR, ta.NOMBRE, cli.NOMBRE, cliTel.NOMBRE";
        List<ReparacionResumen> result = jdbc.query(GLASS_ASIGNACION_SELECT + " AND r.ID_REP = ?" + groupBy, RESUMEN_MAPPER, idRep);
        return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
    }

    public Optional<ReparacionResumen> getHistorialGlassById(String idRep) {
        List<ReparacionResumen> rows = jdbc.query(
                GLASS_HISTORIAL_SELECT + " AND r.ID_REP = ?" + ORDER_HISTORIAL, RESUMEN_MAPPER, idRep);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public String getNombreTecnicoById(int idTec) {
        return jdbc.queryForObject(
                "SELECT NOMBRE FROM Tecnico WHERE ID_TEC = ?", String.class, idTec);
    }

    public String getTipoComponenteById(int idCom) {
        return jdbc.queryForObject(
                "SELECT TIPO FROM Componente WHERE ID_COM = ?", String.class, idCom);
    }

    public String getModeloByImei(String imei) {
        List<String> rows = jdbc.query(
                "SELECT COALESCE(MODELO,'?') FROM Telefono WHERE IMEI = ?",
                (rs, i) -> rs.getString(1), imei);
        return rows.isEmpty() ? "?" : rows.get(0);
    }
}
