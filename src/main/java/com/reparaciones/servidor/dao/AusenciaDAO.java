package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.util.Jornada;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** Tabla Ausencia: días enteros que no viene un técnico (spec 2026-12-17-carga-por-puntos §17). Y tabla Salida_dia: la
 *  salida de un día distinta de la de su horario (spec 2026-12-28-salida-del-dia; van aquí porque la carga del panel ya
 *  depende de este DAO). */
@Repository
public class AusenciaDAO {

    private final JdbcTemplate jdbc;

    public AusenciaDAO(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    private static Timestamp inicio(LocalDate dia) {
        return Timestamp.from(dia.atStartOfDay(Jornada.MADRID).toInstant());
    }

    public Set<LocalDate> deTecnico(int idTec, LocalDate desde, LocalDate hasta) {
        return new TreeSet<>(jdbc.query("SELECT FECHA FROM Ausencia WHERE ID_TEC = ? AND FECHA BETWEEN ? AND ?",
                (rs, i) -> rs.getDate(1).toLocalDate(), idTec, Date.valueOf(desde), Date.valueOf(hasta)));
    }

    public Map<Integer, Set<LocalDate>> entre(LocalDate desde, LocalDate hasta) {
        Map<Integer, Set<LocalDate>> out = new HashMap<>();
        jdbc.query("SELECT ID_TEC, FECHA FROM Ausencia WHERE FECHA BETWEEN ? AND ?",
                rs -> { out.computeIfAbsent(rs.getInt(1), k -> new TreeSet<>()).add(rs.getDate(2).toLocalDate()); },
                Date.valueOf(desde), Date.valueOf(hasta));
        return out;
    }

    public Set<Integer> ausentesEl(LocalDate dia) {
        return new HashSet<>(jdbc.queryForList("SELECT ID_TEC FROM Ausencia WHERE FECHA = ?", Integer.class, Date.valueOf(dia)));
    }

    @Transactional
    public void cambiar(int idTec, Collection<LocalDate> marcar, Collection<LocalDate> quitar, int idUsu) {
        for (LocalDate d : marcar)
            jdbc.update("INSERT IGNORE INTO Ausencia (ID_TEC, FECHA, CREADO_POR) VALUES (?, ?, ?)", idTec, Date.valueOf(d), idUsu);
        for (LocalDate d : quitar)
            jdbc.update("DELETE FROM Ausencia WHERE ID_TEC = ? AND FECHA = ?", idTec, Date.valueOf(d));
    }

    /** Quita la marca de un día. true si la había. */
    public boolean quitarUno(int idTec, LocalDate dia) {
        return jdbc.update("DELETE FROM Ausencia WHERE ID_TEC = ? AND FECHA = ?", idTec, Date.valueOf(dia)) > 0;
    }

    /**
     * Filas cerradas del técnico en el rango, con lo que hace falta para saber si las registró él desde el formulario:
     * <ul>
     *   <li>{@code ES_ABRIR}: la R… es el «Abrir» automático de una entrega a glass (la apunta una AG por {@code ID_REP_ABRIR});</li>
     *   <li>{@code CON_ASIGNACION}: cuando se cerró, tenía abierta una asignación suya (A… o AG…) del mismo móvil. El formulario
     *       solo guarda dentro de una asignación propia y abierta (ReparacionDAO.insertarCompleta y guardarFilaIndividual
     *       lo comprueban con FOR UPDATE); la corrección de LOGISTICA va sin asignación.</li>
     * </ul>
     */
    static final String SQL_TRABAJADOS = """
            SELECT r.ID_REP, r.FECHA_FIN,
                   r.ID_REP IN (SELECT g.ID_REP_ABRIR FROM Reparacion g
                                 WHERE g.ID_REP LIKE 'AG%' AND g.ID_REP_ABRIR IS NOT NULL) AS ES_ABRIR,
                   EXISTS (SELECT 1 FROM Reparacion a
                            WHERE a.IMEI = r.IMEI AND a.ID_TEC = r.ID_TEC
                              AND a.ID_REP LIKE 'A%' AND a.ID_REP NOT LIKE 'AP%'
                              AND a.FECHA_ASIG <= r.FECHA_FIN
                              AND (a.FECHA_FIN IS NULL OR a.FECHA_FIN >= r.FECHA_FIN)) AS CON_ASIGNACION
              FROM Reparacion r
             WHERE r.ID_TEC = ? AND r.FECHA_FIN >= ? AND r.FECHA_FIN < ?
               AND (r.ID_REP LIKE 'R%' OR r.ID_REP LIKE 'G%' OR r.ID_REP LIKE 'P%' OR r.ID_REP LIKE 'A%')""";

    /**
     * ¿La registró el técnico desde el formulario? El mismo criterio que quita sola la marca (AusenciaAlRegistrar, spec
     * 2026-12-17-carga-por-puntos §17): terminar su asignación (la A… o AG… cerrada), una R… o G… guardada dentro de su
     * asignación, o un pulido completado (la P…; su AP… no cuenta aparte). No cuentan el «Abrir» automático de glass, que
     * lo crea el ERP, ni la corrección de LOGISTICA, que va sin asignación.
     */
    static boolean delFormulario(String idRep, boolean esAbrir, boolean conAsignacion) {
        if (idRep.startsWith("P")) return true;
        if (idRep.startsWith("AP")) return false;
        if (idRep.startsWith("A")) return true;
        return !esAbrir && conAsignacion;
    }

    /** Días con trabajo registrado por el técnico desde el formulario ({@link #delFormulario}) y la hora de Madrid de la
     *  primera línea de cada uno. Es lo que dice «ese día sí vino». */
    public Map<LocalDate, LocalTime> trabajados(int idTec, LocalDate desde, LocalDate hasta) {
        Map<LocalDate, LocalTime> out = new TreeMap<>();
        jdbc.query(SQL_TRABAJADOS,
                rs -> {
                    if (!delFormulario(rs.getString("ID_REP"), rs.getBoolean("ES_ABRIR"), rs.getBoolean("CON_ASIGNACION"))) return;
                    LocalDateTime t = Jornada.aMadrid(rs.getTimestamp("FECHA_FIN")).toLocalDateTime();
                    out.merge(t.toLocalDate(), t.toLocalTime(), (a, b) -> a.isBefore(b) ? a : b);
                }, idTec, inicio(desde), inicio(hasta.plusDays(1)));
        return out;
    }

    // ── Salida_dia («Sale hoy a las…», spec 2026-12-28-salida-del-dia) ─────────────────────────────────────────────

    static final String SQL_SALIDAS = "SELECT s.ID_TEC, s.FECHA, s.SALIDA, u.NOMBRE FROM Salida_dia s"
            + " LEFT JOIN Usuario u ON u.ID_USU = s.CREADO_POR";

    private static Salidas.Marca marca(ResultSet rs) throws SQLException {
        return new Salidas.Marca(rs.getTime("SALIDA").toLocalTime(), rs.getString("NOMBRE"));
    }

    /** Salidas marcadas para ese día, por técnico. */
    public Map<Integer, Salidas.Marca> salidasEl(LocalDate dia) {
        Map<Integer, Salidas.Marca> out = new HashMap<>();
        jdbc.query(SQL_SALIDAS + " WHERE s.FECHA = ?", rs -> { out.put(rs.getInt("ID_TEC"), marca(rs)); }, Date.valueOf(dia));
        return out;
    }

    /** Salidas marcadas de un técnico en el rango (los dos días incluidos), por fecha. */
    public Map<LocalDate, Salidas.Marca> salidasDe(int idTec, LocalDate desde, LocalDate hasta) {
        Map<LocalDate, Salidas.Marca> out = new TreeMap<>();
        jdbc.query(SQL_SALIDAS + " WHERE s.ID_TEC = ? AND s.FECHA BETWEEN ? AND ?",
                rs -> { out.put(rs.getDate("FECHA").toLocalDate(), marca(rs)); }, idTec, Date.valueOf(desde), Date.valueOf(hasta));
        return out;
    }

    /** Pone (o sustituye) la salida en esos días y borra la de los otros, todo o nada. Va por fecha, mezclando los dos: así
     *  dos guardados a la vez del mismo técnico cogen las filas en el mismo orden y no se bloquean entre ellos. */
    @Transactional
    public void cambiarSalidas(int idTec, Collection<LocalDate> poner, LocalTime salida, Collection<LocalDate> quitar, int idUsu) {
        SortedSet<LocalDate> dias = new TreeSet<>(poner);
        dias.addAll(quitar);
        for (LocalDate d : dias) {
            if (quitar.contains(d)) {
                jdbc.update("DELETE FROM Salida_dia WHERE ID_TEC = ? AND FECHA = ?", idTec, Date.valueOf(d));
                continue;
            }
            jdbc.update("INSERT INTO Salida_dia (ID_TEC, FECHA, SALIDA, CREADO_POR) VALUES (?, ?, ?, ?)"
                    + " ON DUPLICATE KEY UPDATE SALIDA = VALUES(SALIDA), CREADO_POR = VALUES(CREADO_POR), CREADO_AT = CURRENT_TIMESTAMP",
                    idTec, Date.valueOf(d), Time.valueOf(salida), idUsu);
        }
    }

    public String nombre(int idTec) {
        List<String> n = jdbc.queryForList("SELECT NOMBRE FROM Tecnico WHERE ID_TEC = ?", String.class, idTec);
        return n.isEmpty() ? "Técnico " + idTec : n.get(0);
    }
}
