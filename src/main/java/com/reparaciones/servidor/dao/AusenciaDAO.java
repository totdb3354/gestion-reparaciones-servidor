package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.util.Jornada;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** Tabla Ausencia: días enteros que no viene un técnico (spec 2026-12-17-carga-por-puntos §17). */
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

    /** Días con trabajo (una reparación, glass o pulido terminado a su nombre) y la hora de Madrid de la primera línea. */
    public Map<LocalDate, LocalTime> trabajados(int idTec, LocalDate desde, LocalDate hasta) {
        Map<LocalDate, LocalTime> out = new TreeMap<>();
        jdbc.query("SELECT FECHA_FIN FROM Reparacion WHERE ID_TEC = ?"
                        + " AND (ID_REP LIKE 'R%' OR ID_REP LIKE 'G%' OR ID_REP LIKE 'P%') AND FECHA_FIN >= ? AND FECHA_FIN < ?",
                rs -> {
                    LocalDateTime t = Jornada.aMadrid(rs.getTimestamp(1)).toLocalDateTime();
                    out.merge(t.toLocalDate(), t.toLocalTime(), (a, b) -> a.isBefore(b) ? a : b);
                }, idTec, inicio(desde), inicio(hasta.plusDays(1)));
        return out;
    }

    public String nombre(int idTec) {
        List<String> n = jdbc.queryForList("SELECT NOMBRE FROM Tecnico WHERE ID_TEC = ?", String.class, idTec);
        return n.isEmpty() ? "Técnico " + idTec : n.get(0);
    }
}
