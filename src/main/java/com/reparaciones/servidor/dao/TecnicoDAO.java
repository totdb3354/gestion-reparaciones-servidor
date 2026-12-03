package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.model.Tecnico;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public class TecnicoDAO {

    private final JdbcTemplate jdbc;

    private static final RowMapper<Tecnico> MAPPER = (rs, row) -> new Tecnico(
            rs.getInt("ID_TEC"),
            rs.getString("NOMBRE"),
            rs.getBoolean("ACTIVO"),
            rs.getBoolean("ES_ESTADISTICA"),
            rs.getBoolean("ES_GLASS")
    );

    public TecnicoDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Técnicos para filtros e historial (1.3.0): los que tienen el rol TECNICO y, para no perder su historial, las
     *  fichas desactivadas (también de quien ya no tiene TECNICO). */
    public List<Tecnico> getAll() {
        return jdbc.query("""
                SELECT t.ID_TEC, t.NOMBRE, t.ACTIVO, t.ES_ESTADISTICA, t.ES_GLASS FROM Tecnico t
                JOIN Usuario u ON t.ID_TEC = u.ID_TEC
                WHERE t.ACTIVO = 0
                   OR EXISTS (SELECT 1 FROM Usuario_Rol r WHERE r.ID_USU = u.ID_USU AND r.ROL = 'TECNICO')
                ORDER BY t.NOMBRE
                """, MAPPER);
    }

    /** Técnicos a los que se puede asignar trabajo (1.3.0): ficha activa y el rol TECNICO. */
    public List<Tecnico> getAllActivos() {
        return jdbc.query("""
                SELECT t.ID_TEC, t.NOMBRE, t.ACTIVO, t.ES_ESTADISTICA, t.ES_GLASS FROM Tecnico t
                JOIN Usuario u ON t.ID_TEC = u.ID_TEC
                WHERE t.ACTIVO = 1
                  AND EXISTS (SELECT 1 FROM Usuario_Rol r WHERE r.ID_USU = u.ID_USU AND r.ROL = 'TECNICO')
                ORDER BY t.NOMBRE
                """, MAPPER);
    }

    /** Habilita/deshabilita al técnico para la glass automática del modal de asignación
     *  (spec 2026-09-05-glass-prediccion). Devuelve filas tocadas: 0 = el técnico no existe. */
    public int setGlass(int idTec, boolean habilitado) {
        return jdbc.update("UPDATE Tecnico SET ES_GLASS = ? WHERE ID_TEC = ?", habilitado, idTec);
    }

    public String getNombreById(int idTec) {
        return jdbc.queryForObject(
                "SELECT NOMBRE FROM Tecnico WHERE ID_TEC = ?", String.class, idTec);
    }
}
