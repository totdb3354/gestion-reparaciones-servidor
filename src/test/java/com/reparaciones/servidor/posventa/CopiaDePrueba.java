package com.reparaciones.servidor.posventa;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Escribe una copia SQLite con la forma de la app externa y datos inventados (nunca la real). */
final class CopiaDePrueba {
    private final Path fichero;
    private final List<Object[]> incs = new ArrayList<>();
    private final List<Object[]> hists = new ArrayList<>();
    private String motivos = "[]";
    private boolean modoPrueba;
    private final Set<String> sin = new HashSet<>();

    CopiaDePrueba(Path fichero) { this.fichero = fichero; }

    CopiaDePrueba inc(int id, String numero, String json) { incs.add(new Object[]{id, numero, json}); return this; }
    CopiaDePrueba hist(int incId, String t, String quien, String campo, String antesJson, String despuesJson) {
        hists.add(new Object[]{incId, t, quien, campo, antesJson, despuesJson}); return this;
    }
    CopiaDePrueba motivos(String... claves) {
        motivos = "[" + String.join(",", java.util.Arrays.stream(claves).map(c -> "\"" + c + "\"").toList()) + "]"; return this;
    }
    CopiaDePrueba modoPrueba(boolean v) { modoPrueba = v; return this; }
    CopiaDePrueba sinTabla(String t) { sin.add(t); return this; }

    Path escribir() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + fichero); Statement s = c.createStatement()) {
            if (!sin.contains("inc")) s.execute("CREATE TABLE inc (id INTEGER PRIMARY KEY, numero TEXT NOT NULL UNIQUE, imei TEXT NOT NULL DEFAULT '',"
                    + " imei_nuevo TEXT NOT NULL DEFAULT '', estado TEXT NOT NULL DEFAULT '', datos TEXT NOT NULL)");
            if (!sin.contains("hist")) s.execute("CREATE TABLE hist (id INTEGER PRIMARY KEY, inc_id INTEGER NOT NULL, t TEXT, quien TEXT, campo TEXT, antes TEXT, despues TEXT)");
            if (!sin.contains("listas")) s.execute("CREATE TABLE listas (nombre TEXT PRIMARY KEY, valores TEXT)");
            if (!sin.contains("meta")) s.execute("CREATE TABLE meta (clave TEXT PRIMARY KEY, valor TEXT)");
            if (!sin.contains("inc")) try (PreparedStatement p = c.prepareStatement("INSERT INTO inc (id, numero, datos) VALUES (?, ?, ?)")) {
                for (Object[] f : incs) { p.setInt(1, (Integer) f[0]); p.setString(2, (String) f[1]); p.setString(3, (String) f[2]); p.executeUpdate(); }
            }
            if (!sin.contains("hist")) try (PreparedStatement p = c.prepareStatement("INSERT INTO hist (inc_id, t, quien, campo, antes, despues) VALUES (?, ?, ?, ?, ?, ?)")) {
                for (Object[] f : hists) { for (int i = 0; i < 6; i++) p.setObject(i + 1, f[i]); p.executeUpdate(); }
            }
            if (!sin.contains("listas")) s.execute("INSERT INTO listas VALUES ('motivos', '" + motivos + "')");
            if (!sin.contains("meta")) s.execute("INSERT INTO meta VALUES ('modo_prueba', '" + (modoPrueba ? "1" : "0") + "')");
        }
        return fichero;
    }
}
