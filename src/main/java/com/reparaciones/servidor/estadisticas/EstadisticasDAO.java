package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.util.Jornada;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Lo que leen las estadísticas (spec §5.1): trabajos R, G y P cerrados desde el 11/06/2026, con sus piezas (sin las
 *  solicitudes); los técnicos con su papel y los festivos. La BD guarda FECHA_FIN en UTC: se pasa a Madrid aquí. */
@Repository
public class EstadisticasDAO {

    private final JdbcTemplate jdbc;

    public EstadisticasDAO(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Objetivos del mes con su nivel y su racha (spec 2026-12-23-objetivo-por-racha §7). Sin objetivo, no sale. */
    public Map<Integer, Referencias.Objetivo> objetivos(YearMonth mes) {
        Map<Integer, Referencias.Objetivo> out = new HashMap<>();
        jdbc.query("SELECT ID_TEC, NIVEL, RACHA, OBJETIVO FROM Objetivo_mes WHERE MES = ? AND OBJETIVO IS NOT NULL"
                        + " AND RACHA IS NOT NULL",
                (RowCallbackHandler) rs -> out.put(rs.getInt("ID_TEC"), new Referencias.Objetivo(rs.getDouble("NIVEL"),
                        rs.getDouble("RACHA"), rs.getDouble("OBJETIVO"))), mes.toString());
        return out;
    }

    public List<FilaTrabajo> trabajos() {
        Timestamp desde = Timestamp.from(Calendario.INICIO.atStartOfDay(Jornada.MADRID).toInstant());
        return jdbc.query("""
                SELECT r.ID_REP, r.ID_TEC, r.IMEI, r.FECHA_FIN, c.TIPO, rc.OBSERVACIONES
                FROM Reparacion r
                LEFT JOIN Reparacion_componente rc ON rc.ID_REP = r.ID_REP AND rc.ES_SOLICITUD = 0
                LEFT JOIN Componente c ON rc.ID_COM = c.ID_COM
                WHERE (r.ID_REP LIKE 'R%' OR r.ID_REP LIKE 'G%' OR r.ID_REP LIKE 'P%')
                  AND r.FECHA_FIN IS NOT NULL AND r.FECHA_FIN >= ?
                ORDER BY r.FECHA_FIN, r.ID_REP, rc.ID_RC""",
                (rs, i) -> new FilaTrabajo(rs.getString("ID_REP"), rs.getInt("ID_TEC"), rs.getString("IMEI"),
                        Jornada.aMadrid(rs.getTimestamp("FECHA_FIN")).toLocalDateTime(), rs.getString("TIPO"),
                        rs.getString("OBSERVACIONES")),
                desde);
    }

    public List<TecnicoEst> tecnicos() {
        return jdbc.query("SELECT ID_TEC, NOMBRE, PAPEL_ESTADISTICA, ACTIVO FROM Tecnico ORDER BY NOMBRE",
                (rs, i) -> new TecnicoEst(rs.getInt("ID_TEC"), rs.getString("NOMBRE"), Papel.valueOf(rs.getString("PAPEL_ESTADISTICA")), rs.getBoolean("ACTIVO")));
    }

    public Map<LocalDate, String> festivos() {
        Map<LocalDate, String> out = new LinkedHashMap<>();
        jdbc.query("SELECT FECHA, NOMBRE FROM Calendario_festivo ORDER BY FECHA",
                rs -> { out.put(rs.getDate("FECHA").toLocalDate(), rs.getString("NOMBRE")); });
        return out;
    }
}
