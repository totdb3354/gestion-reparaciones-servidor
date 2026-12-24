package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.model.MarcaPantalla;
import com.reparaciones.servidor.model.PantallaRota;
import com.reparaciones.servidor.model.PantallaRotaHistorial;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** La marca «Pantalla rota» del IMEI (spec 2026-12-23-pantalla-rota-etiqueta). Una ABIERTA como mucho por IMEI (lo garantiza
 *  la columna generada IMEI_ABIERTA, UNIQUE); las CERRADAS y QUITADAS se quedan como rastro. */
@Repository
public class PantallaRotaDAO {

    private final JdbcTemplate jdbc;

    public PantallaRotaDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** La marca ABIERTA del IMEI, si hay. */
    public Optional<MarcaPantalla> abierta(String imei) {
        return jdbc.query(
                "SELECT ID_PR, IMEI, TIPO, ID_TEC_CARGADO FROM Pantalla_rota WHERE IMEI = ? AND ESTADO = 'ABIERTA'",
                (rs, row) -> {
                    int tec = rs.getInt("ID_TEC_CARGADO");
                    return new MarcaPantalla(rs.getInt("ID_PR"), rs.getString("IMEI"),
                            PantallaRota.valueOf(rs.getString("TIPO")), rs.wasNull() ? null : tec);
                },
                imei).stream().findFirst();
    }

    /** Todas las filas del IMEI (abierta, cerradas y quitadas) con los nombres de técnico y usuarios, por ID_PR: el Rastro
     *  del teléfono (1.18.3). Los LEFT JOIN dejan los nombres a null si no hay técnico o usuario. */
    public List<PantallaRotaHistorial> historial(String imei) {
        return jdbc.query(
                "SELECT p.ID_PR, p.TIPO, t.NOMBRE AS TECNICO, up.NOMBRE_USUARIO AS USU_PUESTA, p.PUESTA_AT, p.ESTADO," +
                " p.ID_REP_CIERRE, p.CERRADA_AT, uq.NOMBRE_USUARIO AS USU_QUITADA, p.QUITADA_AT" +
                " FROM Pantalla_rota p LEFT JOIN Tecnico t ON t.ID_TEC = p.ID_TEC_CARGADO" +
                " LEFT JOIN Usuario up ON up.ID_USU = p.ID_USU_PUESTA LEFT JOIN Usuario uq ON uq.ID_USU = p.ID_USU_QUITADA" +
                " WHERE p.IMEI = ? ORDER BY p.ID_PR",
                (rs, row) -> new PantallaRotaHistorial(rs.getInt("ID_PR"), PantallaRota.valueOf(rs.getString("TIPO")),
                        rs.getString("TECNICO"), rs.getString("USU_PUESTA"), fecha(rs.getTimestamp("PUESTA_AT")),
                        rs.getString("ESTADO"), rs.getString("ID_REP_CIERRE"), fecha(rs.getTimestamp("CERRADA_AT")),
                        rs.getString("USU_QUITADA"), fecha(rs.getTimestamp("QUITADA_AT"))),
                imei);
    }

    private static LocalDateTime fecha(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }

    /** A quién se carga (spec §3), a partir de la AG abierta más antigua del IMEI (la de la asignación si idRep es una AG):
     *  GLASS → su ID_TEC; ABRIR → su ENTREGADO_POR; sin AG abierta, o ABRIR sin entrega → null. */
    public Integer tecnicoCargado(String imei, String idRep, PantallaRota tipo) {
        String col = tipo == PantallaRota.ABRIR ? "ENTREGADO_POR" : "ID_TEC";
        List<Integer> r;
        if (idRep != null && idRep.startsWith("AG")) {
            r = jdbc.query("SELECT " + col + " FROM Reparacion WHERE ID_REP = ? AND ID_REP LIKE 'AG%'",
                    (rs, row) -> entero(rs.getInt(1), rs.wasNull()), idRep);
        } else {
            r = jdbc.query("SELECT " + col + " FROM Reparacion WHERE IMEI = ? AND ID_REP LIKE 'AG%' AND FECHA_FIN IS NULL" +
                            " ORDER BY FECHA_ASIG ASC, ID_REP ASC LIMIT 1",
                    (rs, row) -> entero(rs.getInt(1), rs.wasNull()), imei);
        }
        return r.isEmpty() ? null : r.get(0);
    }

    private static Integer entero(int valor, boolean esNulo) {
        return esNulo ? null : valor;
    }

    /** Inserta una ABIERTA o, si ya hay una, actualiza su tipo, a quién se carga, quién la puso y la hora. */
    public void poner(String imei, PantallaRota tipo, Integer idTecCargado, int idUsu) {
        int tocadas = jdbc.update(
                "UPDATE Pantalla_rota SET TIPO = ?, ID_TEC_CARGADO = ?, ID_USU_PUESTA = ?, PUESTA_AT = NOW()" +
                " WHERE IMEI = ? AND ESTADO = 'ABIERTA'",
                tipo.name(), idTecCargado, idUsu, imei);
        if (tocadas > 0) return;
        try {
            jdbc.update("INSERT INTO Pantalla_rota (IMEI, TIPO, ID_TEC_CARGADO, ID_USU_PUESTA) VALUES (?, ?, ?, ?)",
                    imei, tipo.name(), idTecCargado, idUsu);
        } catch (DuplicateKeyException e) {
            // Otro la puso entre el UPDATE y el INSERT (la UNIQUE de IMEI_ABIERTA): ahora sí hay una que actualizar.
            jdbc.update(
                    "UPDATE Pantalla_rota SET TIPO = ?, ID_TEC_CARGADO = ?, ID_USU_PUESTA = ?, PUESTA_AT = NOW()" +
                    " WHERE IMEI = ? AND ESTADO = 'ABIERTA'",
                    tipo.name(), idTecCargado, idUsu, imei);
        }
    }

    /** La ABIERTA pasa a QUITADA, con quién y cuándo. true si había. */
    public boolean quitar(String imei, int idUsu) {
        return jdbc.update(
                "UPDATE Pantalla_rota SET ESTADO = 'QUITADA', ID_USU_QUITADA = ?, QUITADA_AT = NOW()" +
                " WHERE IMEI = ? AND ESTADO = 'ABIERTA'",
                idUsu, imei) > 0;
    }

    /** La ABIERTA pasa a CERRADA por la R… que puso la pantalla. true si había. */
    public boolean cerrar(String imei, String idRepCierre) {
        return jdbc.update(
                "UPDATE Pantalla_rota SET ESTADO = 'CERRADA', ID_REP_CIERRE = ?, CERRADA_AT = NOW()" +
                " WHERE IMEI = ? AND ESTADO = 'ABIERTA'",
                idRepCierre, imei) > 0;
    }
}
