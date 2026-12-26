package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Valores;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/** sql/migracion-carga-puntos.sql sobre una base con la 1.15.0, su vuelta atrás y su comprobación (no hay base embebida: se
 *  prueba el texto, como DdlTallerTest). Secciones: «-- 0)», «-- 1) Vista previa», «-- 2) Migración», «-- 3) Comprobación». */
class MigracionCargaPuntosTest {

    static String leer(String f) throws Exception { return Files.readString(Path.of("sql", f), StandardCharsets.UTF_8); }

    /** Sentencias sin comentarios «--», en orden, con los espacios juntados. */
    static List<String> sentencias(String sql) {
        StringBuilder sin = new StringBuilder();
        for (String l : sql.split("\n")) {
            int c = l.indexOf("--");
            sin.append(c >= 0 ? l.substring(0, c) : l).append('\n');
        }
        List<String> out = new ArrayList<>();
        for (String s : sin.toString().split(";")) {
            String t = s.strip().replaceAll("\\s+", " ");
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** Lo que hay entre la marca de una sección y la siguiente «-- N)». La marca sale una sola vez: si una cabecera empezara
     *  igual, la «sección» sería la cabecera y la prueba pasaría sin mirar nada. */
    static String seccion(String sql, String marca) {
        int i = sql.indexOf(marca);
        assertTrue(i >= 0, "falta la sección " + marca);
        assertEquals(-1, sql.indexOf(marca, i + 1), "la marca sale más de una vez: " + marca);
        Matcher m = Pattern.compile("\n-- \\d\\)").matcher(sql);
        int fin = m.find(i + marca.length()) ? m.start() : sql.length();
        return sql.substring(i, fin);
    }

    static final Pattern ESCRIBE = Pattern.compile("^(ALTER|UPDATE|INSERT|DELETE|DROP|RENAME|CREATE(?! TEMPORARY))\\b",
            Pattern.CASE_INSENSITIVE);

    static int indice(List<String> s, String empieza) {
        for (int i = 0; i < s.size(); i++) if (s.get(i).startsWith(empieza)) return i;
        return fail("no está: " + empieza);
    }

    @Test void lasVistasPreviasYLaComprobacionNoEscriben() throws Exception {
        String mig = leer("migracion-carga-puntos.sql"), vuelta = leer("vuelta-atras-carga-puntos.sql");
        for (String trozo : List.of(seccion(mig, "-- 1) Vista previa"), seccion(mig, "-- 3) Comprobación"),
                seccion(vuelta, "-- 1) Vista previa"), seccion(vuelta, "-- 3) Comprobación"), leer("comprobar-carga-puntos.sql")))
            for (String s : sentencias(trozo))
                if (!s.startsWith("USE ") && !s.startsWith("SET SESSION")) assertFalse(ESCRIBE.matcher(s).find(), s);
    }

    @Test void loPrimeroQueEscribeEsGuardarElRepartoYLosValoresSinIfNotExists() throws Exception {
        List<String> s = sentencias(seccion(leer("migracion-carga-puntos.sql"), "-- 2) Migración"));
        assertTrue(s.get(0).startsWith("CREATE TABLE Tecnico_papel_antes AS SELECT ID_TEC, PAPEL_ESTADISTICA"), s.get(0));
        assertTrue(s.get(1).startsWith("CREATE TABLE Dificultad_puntos_antes AS SELECT CLAVE, PUNTOS"), s.get(1));
    }

    @Test void elPapelPasaPorSeisValoresYAcabaEnTallerYApoyo() throws Exception {
        List<String> s = sentencias(seccion(leer("migracion-carga-puntos.sql"), "-- 2) Migración"));
        String t = String.join(";\n", s);
        assertFalse(t.contains("ADD COLUMN PAPEL_ESTADISTICA") || t.contains("ADD COLUMN IF NOT EXISTS PAPEL_ESTADISTICA"));
        int seis = indice(s, "ALTER TABLE Tecnico MODIFY PAPEL_ESTADISTICA ENUM('REPARACION','CRISTAL','POSVENTA','APOYO','NO_CUENTA','TALLER')");
        int conv = indice(s, "UPDATE Tecnico SET PAPEL_ESTADISTICA = CASE");
        int dos = indice(s, "ALTER TABLE Tecnico MODIFY PAPEL_ESTADISTICA ENUM('TALLER','APOYO') NOT NULL DEFAULT 'TALLER'");
        assertTrue(seis < conv && conv < dos);
        assertEquals("UPDATE Tecnico SET PAPEL_ESTADISTICA = CASE"
                + " WHEN PAPEL_ESTADISTICA IN ('REPARACION','CRISTAL','TALLER') THEN 'TALLER'"
                + " WHEN PAPEL_ESTADISTICA IN ('APOYO','POSVENTA','NO_CUENTA') THEN 'APOYO'"
                + " ELSE PAPEL_ESTADISTICA END", s.get(conv));   // lo raro se queda y el último MODIFY se para
    }

    @Test void losValoresV7DelFicheroSonLosDelMotor() throws Exception {
        String ins = sentencias(leer("migracion-carga-puntos.sql")).stream()
                .filter(x -> x.startsWith("INSERT INTO Valores_v7")).findFirst().orElseThrow();
        Map<String, Double> leidos = new TreeMap<>();
        Matcher m = Pattern.compile("\\('([a-z_]+)', ([0-9.]+)\\)").matcher(ins);
        while (m.find()) leidos.put(m.group(1), Double.valueOf(m.group(2)));
        assertEquals(new TreeMap<>(Valores.v7().mapa()), leidos);
    }

    /** En las VMs Dificultad_puntos.CLAVE es utf8mb4_uca1400_ai_ci y la base utf8mb4_unicode_ci: una tabla temporal con
     *  su propia columna CLAVE da ERROR 1267 en los JOIN (P1b de preprod, 21/12). La columna se copia de Dificultad_puntos. */
    @Test void laTablaTemporalCopiaLaColumnaClaveDeDificultadPuntos() throws Exception {
        List<String> s = sentencias(leer("migracion-carga-puntos.sql"));
        String crear = s.stream().filter(x -> x.startsWith("CREATE TEMPORARY TABLE Valores_v7")).findFirst().orElseThrow();
        assertEquals("CREATE TEMPORARY TABLE Valores_v7 AS SELECT CLAVE, PUNTOS AS V7 FROM Dificultad_puntos WHERE 1 = 0", crear);
        assertFalse(crear.contains("VARCHAR"), crear);
        int i = s.indexOf(crear);
        assertEquals("ALTER TABLE Valores_v7 ADD PRIMARY KEY (CLAVE)", s.get(i + 1));
        assertTrue(s.get(i + 2).startsWith("INSERT INTO Valores_v7"), s.get(i + 2));
    }

    @Test void noPisaNingunValorDeDificultadPuntos() throws Exception {
        String t = String.join(";\n", sentencias(leer("migracion-carga-puntos.sql")));
        assertFalse(Pattern.compile("UPDATE Dificultad_puntos[^;]*SET[^;]*\\bPUNTOS\\s*=").matcher(t).find());
        assertFalse(t.contains("ON DUPLICATE KEY UPDATE"));
        assertFalse(t.contains("REPLACE INTO Dificultad_puntos") || t.contains("DELETE FROM Dificultad_puntos"));
        assertTrue(t.contains("INSERT IGNORE INTO Dificultad_puntos (CLAVE, PUNTOS) SELECT CLAVE, V7 FROM Valores_v7"));
    }

    @Test void loCambiadoPorElAdminQuedaAManoSoloEnGlassMarcoYLaser() throws Exception {
        // desde el 22/12 el ERP solo calcula las tres igualadas; las que medía por tiempo se quedan sin marca
        String upd = sentencias(leer("migracion-carga-puntos.sql")).stream()
                .filter(x -> x.startsWith("UPDATE Dificultad_puntos d JOIN Valores_v7 v")).findFirst().orElseThrow();
        assertTrue(upd.contains("SET d.A_MANO = TRUE"));
        assertTrue(upd.contains("AND d.PUNTOS <> v.V7 AND (d.PUNTOS_ERP IS NULL OR d.PUNTOS <> d.PUNTOS_ERP)"));
        Matcher m = Pattern.compile("d\\.CLAVE IN \\(([^)]*)\\)").matcher(upd);
        assertTrue(m.find());
        Set<String> claves = new TreeSet<>();
        for (String c : m.group(1).split(",")) claves.add(c.strip().replace("'", ""));
        assertEquals(new TreeSet<>(IgualacionGlass.CLAVES), claves);
        for (String c : claves) assertTrue(IgualacionGlass.calculaElErp(c), c);
    }

    @Test void loNuevoSePuedeRelanzar() throws Exception {
        for (String s : sentencias(seccion(leer("migracion-carga-puntos.sql"), "-- 2) Migración"))) {
            if (s.contains("ADD COLUMN")) assertEquals(s.split("ADD COLUMN", -1).length, s.split("ADD COLUMN IF NOT EXISTS", -1).length, s);
            if (s.startsWith("CREATE TABLE") && !s.contains("_antes AS SELECT")) assertTrue(s.startsWith("CREATE TABLE IF NOT EXISTS"), s);
            if (s.startsWith("INSERT INTO")) fail("sin IGNORE: " + s);
        }
    }

    @Test void soloNombraLaBaseEnElUse() throws Exception {
        for (String f : List.of("migracion-carga-puntos.sql", "vuelta-atras-carga-puntos.sql", "comprobar-carga-puntos.sql"))
            for (String s : sentencias(leer(f)))
                if (!s.equals("USE gestion_reparaciones")) assertFalse(s.contains("gestion_reparaciones"), f + ": " + s);
    }

    @Test void lasTablasNuevasYElPapelSonLosDeCrearBd() throws Exception {
        String mig = String.join(";\n", sentencias(leer("migracion-carga-puntos.sql")));
        String bd = String.join(";\n", sentencias(leer("crear_bd.sql")));
        for (String tabla : List.of("Carga_estimacion", "Objetivo_mes", "Ausencia", "Igualacion_glass")) {
            Matcher a = Pattern.compile("CREATE TABLE IF NOT EXISTS " + tabla + " (\\(.*?\\))(?=;|$)").matcher(mig);
            Matcher b = Pattern.compile("CREATE TABLE " + tabla + " (\\(.*?\\))(?=;|$)").matcher(bd);
            assertTrue(a.find() && b.find(), tabla);
            // las catorce columnas de la racha (de RACHA a P_MIN_EQUIPO) las añade migracion-objetivo-racha.sql (después):
            // aquí no cuentan
            String esperada = tabla.equals("Objetivo_mes") ? b.group(1).replaceAll(" RACHA DECIMAL.*? P_MIN_EQUIPO SMALLINT NULL,", "") : b.group(1);
            assertEquals(esperada, a.group(1), tabla);
        }
        assertTrue(bd.contains("PAPEL_ESTADISTICA ENUM('TALLER','APOYO') NOT NULL DEFAULT 'TALLER'"));
        // Solo en Tecnico: Nsys_movil.ESTADO tiene su propio 'NO_CUENTA' (stock de NSYS), que no tiene que ver con el papel.
        Matcher tecnico = Pattern.compile("CREATE TABLE Tecnico (\\(.*?\\))(?=;|$)").matcher(bd);
        assertTrue(tecnico.find());
        assertFalse(tecnico.group(1).contains("'NO_CUENTA'"), tecnico.group(1));
    }

    @Test void laVueltaAtrasSeParaSinCopiaYDeshaceEnOrden() throws Exception {
        List<String> s = sentencias(leer("vuelta-atras-carga-puntos.sql"));
        int primera = 0;
        while (s.get(primera).startsWith("USE ") || s.get(primera).startsWith("SET SESSION")) primera++;
        assertTrue(s.get(primera).startsWith("SELECT COUNT(*) AS GUARDADOS FROM Tecnico_papel_antes"), s.get(primera));
        int roles = indice(s, "DELETE FROM Usuario_Rol WHERE ROL = 'RENDIMIENTO'");
        int enumRoles = indice(s, "ALTER TABLE Usuario_Rol MODIFY ROL ENUM('TECNICO','LOGISTICA','ADMIN') NOT NULL");
        int valores = indice(s, "UPDATE Dificultad_puntos d JOIN Dificultad_puntos_antes a ON a.CLAVE = d.CLAVE SET d.PUNTOS = a.PUNTOS");
        int seis = indice(s, "ALTER TABLE Tecnico MODIFY PAPEL_ESTADISTICA ENUM('REPARACION','CRISTAL','POSVENTA','APOYO','NO_CUENTA','TALLER')");
        int datos = indice(s, "UPDATE Tecnico t JOIN Tecnico_papel_antes a ON a.ID_TEC = t.ID_TEC SET t.PAPEL_ESTADISTICA = a.PAPEL_ESTADISTICA");
        int altas = indice(s, "UPDATE Tecnico SET PAPEL_ESTADISTICA = 'REPARACION' WHERE PAPEL_ESTADISTICA = 'TALLER'");
        int cinco = indice(s, "ALTER TABLE Tecnico MODIFY PAPEL_ESTADISTICA ENUM('REPARACION','CRISTAL','POSVENTA','APOYO','NO_CUENTA') NOT NULL DEFAULT 'REPARACION'");
        int renombra = indice(s, "RENAME TABLE Tecnico_papel_antes TO Tecnico_papel_devuelto");
        assertTrue(primera < roles && roles < enumRoles && enumRoles < valores && valores < seis && seis < datos
                && datos < altas && altas < cinco && cinco < renombra);
    }

    /** Una segunda migración tiene que hacer lo mismo que la primera: sin marcas a mano ni valores del ERP viejos, y sin
     *  «ya se calibró / ya se igualó este mes» (RendimientoDAO.calibracionIntentada y hayIgualacion). Va al final de la
     *  vuelta atrás: si la migración se paró antes de crear las columnas o las tablas, falla sin dejar lo demás a medias. */
    @Test void laVueltaAtrasDejaComoAntesLoQueLeeLaMigracion() throws Exception {
        List<String> s = sentencias(seccion(leer("vuelta-atras-carga-puntos.sql"), "-- 2) Vuelta atrás"));
        int renombra = indice(s, "RENAME TABLE Tecnico_papel_antes TO Tecnico_papel_devuelto");
        int calibracion = indice(s, "DELETE FROM Parametro WHERE CLAVE = 'CALIBRACION_MES'");
        int marcas = indice(s, "UPDATE Dificultad_puntos SET A_MANO = FALSE, PUNTOS_ERP = NULL, MINUTOS = NULL, CASOS = NULL, CALCULADO_AT = NULL");
        int igualacion = indice(s, "DELETE FROM Igualacion_glass");
        assertEquals(List.of(renombra, renombra + 1, renombra + 2, renombra + 3), List.of(renombra, calibracion, marcas, igualacion));
        assertEquals(s.size() - 1, igualacion);
        assertFalse(s.get(marcas).contains("WHERE"), s.get(marcas));   // todas las claves
    }
}
