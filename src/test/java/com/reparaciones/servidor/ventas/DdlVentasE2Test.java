package com.reparaciones.servidor.ventas;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Entrega 2 (crear y editar): la migracion y crear_bd.sql dicen lo mismo y la migracion solo anade. */
class DdlVentasE2Test {

    private static final String MIGRACION = "migracion-ventas-simulador-e2.sql";

    private static String fichero(String nombre) throws Exception {
        return Files.readString(Path.of("sql", nombre), StandardCharsets.UTF_8);
    }

    private static String junto(String texto) {
        return texto.replaceAll("(?m)^--.*$", "").replace("IF NOT EXISTS ", "").replaceAll("\\s+", " ").strip();
    }

    /** Del «CREATE TABLE tabla (» al «);» que cierra la sentencia (el que va seguido de otra sentencia o del final). */
    private static String crear(String sql, String tabla) {
        String j = junto(sql);
        int desde = j.indexOf("CREATE TABLE " + tabla + " (");
        assertTrue(desde >= 0, tabla);
        Matcher fin = Pattern.compile("\\);(?= (CREATE|ALTER|SELECT)|$)").matcher(j);
        assertTrue(fin.find(desde), tabla);
        return j.substring(desde, fin.end());
    }

    @Test void laTablaVentaFilaEsIgualEnLaMigracionYEnCrearBd() throws Exception {
        assertEquals(crear(fichero(MIGRACION), "Venta_fila"), crear(fichero("crear_bd.sql"), "Venta_fila"));
    }

    @Test void lasColumnasNuevasDeVentaPedidoEstanEnLasDos() throws Exception {
        String m = fichero(MIGRACION);
        for (String c : new String[]{"CREADO_USU", "NUMERO_CAMBIADO_DE", "CANCELADO_EN"})
            assertTrue(m.contains("ALTER TABLE Venta_pedido ADD COLUMN IF NOT EXISTS " + c), c);
        String p = crear(fichero("crear_bd.sql"), "Venta_pedido");
        assertTrue(p.contains("CREADO_USU INT NULL"));
        assertTrue(p.contains("NUMERO_CAMBIADO_DE VARCHAR(30) NULL"));
        assertTrue(p.contains("CANCELADO_EN DATETIME NULL"));
    }

    /** Minor-6 (2.ª ronda): la marca de «quitar sin marca» que pone una persona al volver a quitar una línea atascada; también con
     *  ALTER por si la tabla ya se creó con la migración anterior. */
    @Test void laColumnaForzarBorradoEstaEnLasDos() throws Exception {
        assertTrue(crear(fichero(MIGRACION), "Venta_fila").contains("FORZAR_BORRADO TINYINT(1) NOT NULL DEFAULT 0"));
        assertTrue(fichero(MIGRACION).contains("ALTER TABLE Venta_fila ADD COLUMN IF NOT EXISTS FORZAR_BORRADO TINYINT(1) NOT NULL DEFAULT 0"));
    }

    @Test void laMigracionSoloAnade() throws Exception {
        String sinClausulas = fichero(MIGRACION).replace("ON DELETE", "");
        assertFalse(sinClausulas.matches("(?is).*\\b(DROP|DELETE\\s+FROM|TRUNCATE|MODIFY)\\b.*"), "solo anade");
    }
}
