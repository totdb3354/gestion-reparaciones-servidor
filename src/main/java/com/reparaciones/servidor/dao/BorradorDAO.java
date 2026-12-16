package com.reparaciones.servidor.dao;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Persistencia del borrador (JSON) del modal de reparación, 1:0..1 con Reparacion. */
@Repository
public class BorradorDAO {

    /** El mismo texto que insertarCompleta/guardarFilaIndividual cuando la asignación ya no existe. */
    public static final String MSG_ASIGNACION_YA_NO_EXISTE =
            "La asignación ya fue eliminada, completada o reasignada a otro técnico";

    private final JdbcTemplate jdbc;

    public BorradorDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return el JSON del borrador de esa asignación, o null si no hay. */
    public String get(String idRep) {
        List<String> filas = jdbc.query(
                "SELECT CONTENIDO FROM Reparacion_borrador WHERE ID_REP = ?",
                (rs, n) -> rs.getString("CONTENIDO"), idRep);
        return filas.isEmpty() ? null : filas.get(0);
    }

    /**
     * Inserta o actualiza el borrador (upsert por PK).
     * @throws ResponseStatusException 409 si la asignación desapareció entre la comprobación del controller y el
     *         INSERT (la FK fk_borrador_reparacion lo rechaza): borrada, cerrada o con el tipo cambiado (1.7.0).
     */
    public void guardar(String idRep, String contenidoJson) {
        try {
            jdbc.update(
                    "INSERT INTO Reparacion_borrador (ID_REP, CONTENIDO) VALUES (?, ?)" +
                    " ON DUPLICATE KEY UPDATE CONTENIDO = VALUES(CONTENIDO)",
                    idRep, contenidoJson);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_ASIGNACION_YA_NO_EXISTE);
        }
    }

    public void eliminar(String idRep) {
        jdbc.update("DELETE FROM Reparacion_borrador WHERE ID_REP = ?", idRep);
    }
}
