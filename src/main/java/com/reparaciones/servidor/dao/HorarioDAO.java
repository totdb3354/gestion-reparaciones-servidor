package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Time;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Periodos de horario de los técnicos (spec 2026-12-15-horario-por-tecnico): {@code Horario_Periodo} (desde qué día, y si
 * es «como el taller») y {@code Horario_Dia} (entrada y salida de cada día que trabaja). Las tablas son pequeñas (unos
 * pocos periodos por técnico): se leen enteras.
 */
@Repository
public class HorarioDAO {

    /** Una fila del JOIN: los campos del día son nulos en un periodo «como el taller». */
    record Fila(int idPeriodo, int idTec, LocalDate desde, boolean taller, Integer dia, LocalTime entrada, LocalTime salida) {}

    private static final String SELECT = """
            SELECT p.ID_PERIODO, p.ID_TEC, p.DESDE, p.TALLER, d.DIA_SEMANA, d.ENTRADA, d.SALIDA
            FROM Horario_Periodo p
            LEFT JOIN Horario_Dia d ON d.ID_PERIODO = p.ID_PERIODO
            """;

    private static final RowMapper<Fila> FILA = (rs, i) -> {
        int dia = rs.getInt("DIA_SEMANA");
        Integer diaONulo = rs.wasNull() ? null : dia;
        Time entrada = rs.getTime("ENTRADA");
        Time salida = rs.getTime("SALIDA");
        return new Fila(rs.getInt("ID_PERIODO"), rs.getInt("ID_TEC"), rs.getDate("DESDE").toLocalDate(),
                rs.getBoolean("TALLER"), diaONulo,
                entrada == null ? null : entrada.toLocalTime(), salida == null ? null : salida.toLocalTime());
    };

    private final JdbcTemplate jdbc;

    public HorarioDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Los periodos de cada técnico que tiene alguno. */
    public Map<Integer, Periodos> todos() {
        return agrupar(jdbc.query(SELECT + " ORDER BY p.ID_TEC, p.DESDE, d.DIA_SEMANA", FILA));
    }

    /** Los de un técnico (vacío si no tiene). */
    public Periodos periodos(int idTec) {
        return agrupar(jdbc.query(SELECT + " WHERE p.ID_TEC = ? ORDER BY p.DESDE, d.DIA_SEMANA", FILA, idTec))
                .getOrDefault(idTec, new Periodos(List.of()));
    }

    /** El horario en esa fecha de cada técnico con periodos (los que faltan: el del taller). */
    public Map<Integer, Horario> vigentes(LocalDate fecha) {
        Map<Integer, Horario> out = new HashMap<>();
        todos().forEach((idTec, p) -> out.put(idTec, p.en(fecha)));
        return out;
    }

    /** Crea o sustituye el periodo de ese «desde». {@code dias == null}: como el taller. */
    @Transactional
    public void guardar(int idTec, LocalDate desde, Map<DayOfWeek, Horario.Franja> dias) {
        Date fecha = Date.valueOf(desde);
        jdbc.update("DELETE FROM Horario_Periodo WHERE ID_TEC = ? AND DESDE = ?", idTec, fecha);   // sus días, en cascada
        jdbc.update("INSERT INTO Horario_Periodo (ID_TEC, DESDE, TALLER) VALUES (?, ?, ?)", idTec, fecha, dias == null);
        if (dias == null) return;
        Integer idPeriodo = jdbc.queryForObject(
                "SELECT ID_PERIODO FROM Horario_Periodo WHERE ID_TEC = ? AND DESDE = ?", Integer.class, idTec, fecha);
        for (var e : new EnumMap<>(dias).entrySet()) {
            jdbc.update("INSERT INTO Horario_Dia (ID_PERIODO, DIA_SEMANA, ENTRADA, SALIDA) VALUES (?, ?, ?, ?)",
                    idPeriodo, e.getKey().getValue(), Time.valueOf(e.getValue().entrada()), Time.valueOf(e.getValue().salida()));
        }
    }

    /** {@code true} si había un periodo con ese «desde». */
    public boolean borrar(int idTec, LocalDate desde) {
        return jdbc.update("DELETE FROM Horario_Periodo WHERE ID_TEC = ? AND DESDE = ?", idTec, Date.valueOf(desde)) > 0;
    }

    /** Filas del JOIN → periodos por técnico. Puro (se prueba sin base de datos). */
    static Map<Integer, Periodos> agrupar(List<Fila> filas) {
        Map<Integer, Fila> cabeceras = new LinkedHashMap<>();
        Map<Integer, Map<DayOfWeek, Horario.Franja>> dias = new HashMap<>();
        for (Fila f : filas) {
            cabeceras.putIfAbsent(f.idPeriodo(), f);
            if (f.dia() != null) {
                dias.computeIfAbsent(f.idPeriodo(), k -> new EnumMap<>(DayOfWeek.class))
                        .put(DayOfWeek.of(f.dia()), new Horario.Franja(f.entrada(), f.salida()));
            }
        }
        Map<Integer, List<Periodos.Periodo>> porTecnico = new LinkedHashMap<>();
        cabeceras.forEach((idPeriodo, c) -> {
            Horario h = c.taller() ? Horario.TALLER : new Horario(dias.getOrDefault(idPeriodo, Map.of()), true);
            porTecnico.computeIfAbsent(c.idTec(), k -> new ArrayList<>()).add(new Periodos.Periodo(c.desde(), h));
        });
        Map<Integer, Periodos> out = new LinkedHashMap<>();
        porTecnico.forEach((idTec, lista) -> out.put(idTec, new Periodos(lista)));
        return out;
    }
}
