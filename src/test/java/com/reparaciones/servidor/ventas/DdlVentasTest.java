package com.reparaciones.servidor.ventas;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La migracion de ventas y crear_bd.sql dicen lo mismo (con los espacios juntados y sin «IF NOT EXISTS»), y la migracion solo anade. */
class DdlVentasTest {

    private static final String MIGRACION = "migracion-ventas-simulador.sql";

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

    /** crear_bd.sql ya lleva las 3 columnas de la entrega 2 (las anade migracion-ventas-simulador-e2.sql): se quitan para comparar con la migracion de la entrega 1. */
    private static String sinColumnasDeLaEntrega2(String tabla) {
        return tabla.replace(" CREADO_USU INT NULL,", "")
                .replace(" NUMERO_CAMBIADO_DE VARCHAR(30) NULL,", "")
                .replace(" CANCELADO_EN DATETIME NULL,", "");
    }

    @Test void lasTresTablasSonIgualesEnLaMigracionYEnCrearBd() throws Exception {
        for (String t : new String[]{"Venta_pedido", "Venta_linea", "Venta_complemento"})
            assertEquals(crear(fichero(MIGRACION), t), sinColumnasDeLaEntrega2(crear(fichero("crear_bd.sql"), t)), t);
    }

    @Test void laMigracionSoloAnadeYSePuedeRepetir() throws Exception {
        String m = fichero(MIGRACION);
        // «ON DELETE» (clausula de la clave ajena) no cuenta como sentencia DELETE.
        String sinClausulas = m.replace("ON DELETE", "");
        assertTrue(!sinClausulas.matches("(?is).*\\b(DROP|DELETE|TRUNCATE|ALTER TABLE \\w+ (DROP|MODIFY))\\b.*"), "solo anade");
        assertEquals(3, m.split("CREATE TABLE IF NOT EXISTS").length - 1);
    }

    @Test void laLineaApuntaALaFilaYAlPedido() throws Exception {
        String l = crear(fichero(MIGRACION), "Venta_linea");
        assertTrue(l.contains("PRIMARY KEY (ID_FILA)"));
        assertTrue(l.contains("FOREIGN KEY (ID_FILA) REFERENCES Pedido_fila (ID_FILA) ON DELETE CASCADE"));
        assertTrue(l.contains("FOREIGN KEY (ID_VENTA) REFERENCES Venta_pedido (ID_VENTA)"));
        assertTrue(l.contains("KEY idx_venta_linea_pendiente (PENDIENTE_DESDE)"));
    }

    /** I5: la espera creciente del volcador necesita la hora del ultimo fallo de cada linea. */
    @Test void laLineaGuardaLaHoraDelUltimoIntento() throws Exception {
        assertTrue(crear(fichero(MIGRACION), "Venta_linea").contains("ULTIMO_INTENTO DATETIME NULL"));
    }

    /** n5: una base donde la migracion antigua ya corrio no tiene ULTIMO_INTENTO: la migracion la anade, sin fallar si ya esta. */
    @Test void laMigracionAnadeUltimoIntentoALasBasesYaMigradas() throws Exception {
        assertTrue(junto(fichero(MIGRACION)).contains(
                "ALTER TABLE Venta_linea ADD COLUMN ULTIMO_INTENTO DATETIME NULL"));
        assertTrue(fichero(MIGRACION).contains("ADD COLUMN IF NOT EXISTS ULTIMO_INTENTO DATETIME NULL"));
    }

    @Test void laMigracionNoLlevaNumeroDeVersionYDiceElOrdenDeDespliegue() throws Exception {
        String m = fichero(MIGRACION);
        assertTrue(!m.contains("1.6.0"));
        assertTrue(m.contains("migración, después el servidor y después la web"));
    }
}
