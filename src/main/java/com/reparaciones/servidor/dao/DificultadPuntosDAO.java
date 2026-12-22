package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.model.ValorDificultad;
import com.reparaciones.servidor.util.Jornada;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class DificultadPuntosDAO {

    private final JdbcTemplate jdbc;

    public DificultadPuntosDAO(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Map<String, Double> getValores() {
        Map<String, Double> out = new HashMap<>();
        jdbc.query("SELECT CLAVE, PUNTOS FROM Dificultad_puntos",
                rs -> { out.put(rs.getString("CLAVE"), rs.getDouble("PUNTOS")); });
        return out;
    }

    public List<ValorDificultad> getAll() {
        return jdbc.query("SELECT CLAVE, PUNTOS FROM Dificultad_puntos ORDER BY CLAVE",
                (rs, row) -> new ValorDificultad(rs.getString("CLAVE"), rs.getDouble("PUNTOS")));
    }

    /** @return filas afectadas (0 si la clave no existe — el controller lo convierte en 422). */
    public int actualizar(String clave, double puntos) {
        return jdbc.update("UPDATE Dificultad_puntos SET PUNTOS = ? WHERE CLAVE = ?", puntos, clave);
    }

    /** Una fila de la tabla (spec 2026-12-17-carga-por-puntos §10.1). puntos = el vigente; puntosErp = el último cálculo del
     *  ERP (null si la clave no se mide o aún no se calculó); aMano = lo puso una persona y el ERP no lo toca. calculadoAt en
     *  hora de Madrid (la base va en UTC: sin pasarla, el día 1 entre las 00:00 y la 01:00 contaría como el mes anterior). */
    public record FilaPuntos(String clave, double puntos, Double puntosErp, boolean aMano, Double minutos, Integer casos,
                             java.time.LocalDateTime calculadoAt) {}

    public List<FilaPuntos> getFilas() {
        return jdbc.query("SELECT CLAVE, PUNTOS, PUNTOS_ERP, A_MANO, MINUTOS, CASOS, CALCULADO_AT FROM Dificultad_puntos ORDER BY CLAVE",
                (rs, i) -> {
                    java.sql.Timestamp ts = rs.getTimestamp("CALCULADO_AT");
                    return new FilaPuntos(rs.getString("CLAVE"), rs.getDouble("PUNTOS"),
                            rs.getObject("PUNTOS_ERP") == null ? null : rs.getDouble("PUNTOS_ERP"),
                            rs.getBoolean("A_MANO"),
                            rs.getObject("MINUTOS") == null ? null : rs.getDouble("MINUTOS"),
                            rs.getObject("CASOS") == null ? null : rs.getInt("CASOS"),
                            ts == null ? null : Jornada.aMadrid(ts).toLocalDateTime());
                });
    }

    /** Cálculo del ERP del día 1: se guarda siempre y pasa a vigente si nadie lo fijó a mano. */
    public void guardarErp(String clave, double puntos, double minutos, int casos) {
        jdbc.update("UPDATE Dificultad_puntos SET PUNTOS_ERP = ?, MINUTOS = ?, CASOS = ?, CALCULADO_AT = NOW(),"
                + " PUNTOS = IF(A_MANO, PUNTOS, ?) WHERE CLAVE = ?", puntos, minutos, casos, puntos, clave);
    }

    /** Valor del ERP de glass, marco o láser tras la igualación (spec §10.3). No toca minutos ni casos (no se miden). */
    public void guardarIgualado(String clave, double puntos) {
        jdbc.update("UPDATE Dificultad_puntos SET PUNTOS_ERP = ?, CALCULADO_AT = NOW(), PUNTOS = IF(A_MANO, PUNTOS, ?)"
                + " WHERE CLAVE = ?", puntos, puntos, clave);
    }

    /** @return filas afectadas (0 si la clave no existe). */
    public int fijarAMano(String clave, double puntos) {
        return jdbc.update("UPDATE Dificultad_puntos SET PUNTOS = ?, A_MANO = TRUE WHERE CLAVE = ?", puntos, clave);
    }

    /** Vuelve al valor del ERP. Si el ERP nunca lo calculó, se queda el que hay (ya sin marca de a mano). */
    public int quitarAMano(String clave) {
        return jdbc.update("UPDATE Dificultad_puntos SET A_MANO = FALSE, PUNTOS = COALESCE(PUNTOS_ERP, PUNTOS) WHERE CLAVE = ?",
                clave);
    }
}
