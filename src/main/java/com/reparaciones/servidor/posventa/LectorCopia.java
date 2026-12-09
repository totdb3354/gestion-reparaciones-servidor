package com.reparaciones.servidor.posventa;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.sqlite.SQLiteConfig;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Abre en solo lectura la copia SQLite de la app externa y lee lo que necesita el espejo (spec 2026-12-09 §5). Las colas y
 *  candados de la app externa no se leen. */
public final class LectorCopia {

    private LectorCopia() {}

    public record FilaInc(int id, String numero, String datos) {}
    public record FilaHist(int incId, String t, String quien, String campo, String antes, String despues) {}
    public record Copia(List<FilaInc> incidencias, List<FilaHist> historial, List<String> motivosAnadidos, boolean modoPrueba) {}

    public static final class CopiaNoValida extends Exception {
        public CopiaNoValida(String mensaje) { super(mensaje); }
    }

    static final Map<String, List<String>> FORMA = Map.of(
            "inc", List.of("id", "numero", "datos"),
            "hist", List.of("inc_id", "t", "quien", "campo", "antes", "despues"),
            "listas", List.of("nombre", "valores"),
            "meta", List.of("clave", "valor"));

    private static final ObjectMapper JSON = new ObjectMapper();

    public static Copia leer(Path fichero) throws CopiaNoValida, SQLException {
        SQLiteConfig cfg = new SQLiteConfig();
        cfg.setReadOnly(true);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + fichero.toAbsolutePath(), cfg.toProperties())) {
            comprobarForma(c);
            List<FilaInc> incs = new ArrayList<>();
            List<FilaHist> hist = new ArrayList<>();
            List<String> motivos = new ArrayList<>();
            boolean prueba = false;
            try (Statement s = c.createStatement()) {
                try (ResultSet r = s.executeQuery("SELECT id, numero, datos FROM inc ORDER BY id")) {
                    while (r.next()) incs.add(new FilaInc(r.getInt(1), r.getString(2), r.getString(3)));
                }
                try (ResultSet r = s.executeQuery("SELECT inc_id, t, quien, campo, antes, despues FROM hist ORDER BY id")) {
                    while (r.next()) hist.add(new FilaHist(r.getInt(1), r.getString(2), r.getString(3), r.getString(4), r.getString(5), r.getString(6)));
                }
                try (ResultSet r = s.executeQuery("SELECT valores FROM listas WHERE nombre = 'motivos'")) {
                    if (r.next()) for (JsonNode n : leerJson(r.getString(1))) if (n.isTextual() && !n.asText().isBlank()) motivos.add(n.asText());
                }
                try (ResultSet r = s.executeQuery("SELECT valor FROM meta WHERE clave = 'modo_prueba'")) {
                    if (r.next()) { JsonNode v = leerJson(r.getString(1)); prueba = v.asBoolean(false) || v.asInt(0) != 0; }
                }
            }
            return new Copia(incs, hist, motivos, prueba);
        } catch (SQLException e) {
            if (e.getMessage() != null && e.getMessage().contains("file is not a database")) throw new CopiaNoValida("La copia no es una base SQLite");
            throw e;
        }
    }

    private static void comprobarForma(Connection c) throws SQLException, CopiaNoValida {
        DatabaseMetaData md = c.getMetaData();
        for (var t : FORMA.entrySet()) {
            List<String> columnas = new ArrayList<>();
            try (ResultSet r = md.getColumns(null, null, t.getKey(), null)) { while (r.next()) columnas.add(r.getString("COLUMN_NAME")); }
            if (columnas.isEmpty()) throw new CopiaNoValida("La copia no tiene la tabla «" + t.getKey() + "»");
            for (String col : t.getValue())
                if (!columnas.contains(col)) throw new CopiaNoValida("La tabla «" + t.getKey() + "» de la copia no tiene la columna «" + col + "»");
        }
    }

    private static JsonNode leerJson(String texto) {
        try { return JSON.readTree(texto == null ? "null" : texto); } catch (Exception e) { return JSON.nullNode(); }
    }
}
