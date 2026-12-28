package com.reparaciones.servidor.rendimiento;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.reparaciones.servidor.rendimiento.MigracionCargaPuntosTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** sql/migracion-objetivo-racha.sql y su vuelta atrás (spec 2026-12-23-objetivo-por-racha §5 y §6). */
class MigracionObjetivoRachaTest {

    static final String MIG = "migracion-objetivo-racha.sql", VUELTA = "vuelta-atras-objetivo-racha.sql";
    static final List<String> COLUMNAS = List.of("RACHA", "RACHA_DESDE", "RACHA_HASTA", "RACHA_DIAS", "SEMANA", "SEMANA_DESDE",
            "SEMANA_DIAS", "REFERENCIA", "ID_TEC_MEJOR", "REGLA", "P_PESO_MEDIA", "P_PESO_REF", "P_RACHA", "P_MIN_EQUIPO");

    @Test void lasVistasPreviasYLasComprobacionesNoEscriben() throws Exception {
        for (String f : List.of(MIG, VUELTA))
            for (String marca : List.of("-- 1) Vista previa", "-- 3) Comprobación"))
                for (String s : sentencias(seccion(leer(f), marca)))
                    if (!s.startsWith("USE ") && !s.startsWith("SET SESSION")) assertFalse(ESCRIBE.matcher(s).find(), f + ": " + s);
    }

    @Test void laVistaPreviaCuentaTodasLasColumnasNuevas() throws Exception {
        List<String> s = sentencias(seccion(leer(MIG), "-- 1) Vista previa"));
        String ya = s.get(indice(s, "SELECT COUNT(*) AS columnas_ya"));
        for (String c : COLUMNAS) assertTrue(ya.contains("'" + c + "'"), c);
    }

    @Test void esAditivaYSePuedeRelanzar() throws Exception {
        List<String> s = sentencias(seccion(leer(MIG), "-- 2) Migración"));
        String alter = s.get(indice(s, "ALTER TABLE Objetivo_mes"));
        for (String c : COLUMNAS) assertTrue(alter.contains("ADD COLUMN IF NOT EXISTS " + c + " "), c);
        assertFalse(alter.contains("NOT NULL"), alter);
        for (String x : s) assertFalse(x.startsWith("DELETE") || x.startsWith("DROP") || x.startsWith("TRUNCATE"), x);
    }

    @Test void elPesoDeLaReferenciaPasaA25SoloSiSigueEn20() throws Exception {
        List<String> s = sentencias(seccion(leer(MIG), "-- 2) Migración"));
        String upd = s.get(indice(s, "UPDATE Parametro"));
        assertTrue(upd.contains("VALOR = 25") && upd.contains("CLAVE = 'OBJ_PESO_MEJOR'") && upd.contains("VALOR = 20"), upd);
    }

    @Test void laVueltaAtrasDevuelveElPesoYBorraElMesParaQueLaVersionAnteriorLoRehaga() throws Exception {
        List<String> s = sentencias(seccion(leer(VUELTA), "-- 2) Vuelta atrás"));
        assertTrue(s.get(indice(s, "UPDATE Parametro")).contains("VALOR = 20"));
        assertTrue(s.get(indice(s, "DELETE FROM Objetivo_mes")).contains("MES = DATE_FORMAT(CURDATE(), '%Y-%m')"));
    }

    @Test void crearBdTieneLasColumnasNuevas() throws Exception {
        String crear = leer("crear_bd.sql");
        String tabla = crear.substring(crear.indexOf("CREATE TABLE Objetivo_mes"));
        tabla = tabla.substring(0, tabla.indexOf(");"));
        for (String c : COLUMNAS) assertTrue(tabla.contains(c + " "), c);
    }

    @Test void crearBdTieneLasColumnasNuevasConLosMismosTiposQueLaMigracion() throws Exception {
        List<String> s = sentencias(seccion(leer(MIG), "-- 2) Migración"));
        Map<String, String> enMigracion = new HashMap<>();
        Matcher m = Pattern.compile("ADD COLUMN IF NOT EXISTS (\\w+) (.+?) (?:NOT )?NULL").matcher(s.get(indice(s, "ALTER TABLE Objetivo_mes")));
        while (m.find()) enMigracion.put(m.group(1), m.group(2).trim().replaceAll("\\s+", " "));
        String crear = leer("crear_bd.sql");
        String tabla = crear.substring(crear.indexOf("CREATE TABLE Objetivo_mes"));
        tabla = tabla.substring(0, tabla.indexOf(");"));
        Map<String, String> enCrear = new HashMap<>();
        Matcher c = Pattern.compile("(?m)^\\s*(\\w+)\\s+(.+?)\\s+(?:NOT )?NULL\\b").matcher(tabla);
        while (c.find()) enCrear.put(c.group(1), c.group(2).trim().replaceAll("\\s+", " "));
        for (String col : COLUMNAS) {
            assertNotNull(enMigracion.get(col), "migración: " + col);
            assertEquals(enMigracion.get(col), enCrear.get(col), col);
        }
    }

    @Test void crearBdArrancaElPesoDeLaReferenciaEn25() throws Exception {
        String crear = leer("crear_bd.sql");
        assertTrue(crear.contains("('OBJ_PESO_MEJOR', 25)"), "OBJ_PESO_MEJOR de partida");
        assertFalse(crear.contains("('OBJ_PESO_MEJOR', 20)"));
        assertEquals(25, (int) Niveles.Parametros.porDefecto().pesoMejor());   // el mismo que el servidor sin fila
    }

    @Test void laVistaPreviaAvisaDeLosValoresQueLaPestanaObjetivosNoAdmite() throws Exception {
        String previa = String.join("\n", sentencias(seccion(leer(MIG), "-- 1) Vista previa")));
        assertTrue(previa.contains("peso_media + peso_mejor_tras_migrar >= 100"), previa);
        assertTrue(previa.contains("NULLIF((SELECT VALOR FROM Parametro WHERE CLAVE = 'OBJ_PESO_MEJOR'), 20), 25)"), previa);
        assertTrue(previa.contains("CLAVE = 'OBJ_MIN_OBJETIVO' AND VALOR NOT BETWEEN 5 AND 120"), previa);
        assertTrue(previa.contains("CLAVE = 'OBJ_MIN_EQUIPO' AND VALOR NOT BETWEEN 1 AND 250"), previa);
    }

    @Test void losParametrosDelMesVanDetrasDeLaReglaConSusTipos() throws Exception {
        String alter = sentencias(seccion(leer(MIG), "-- 2) Migración")).stream()
                .filter(x -> x.startsWith("ALTER TABLE Objetivo_mes")).findFirst().orElseThrow();
        assertTrue(alter.contains("ADD COLUMN IF NOT EXISTS P_PESO_MEDIA DECIMAL(5,2) NULL AFTER REGLA"), alter);
        assertTrue(alter.contains("ADD COLUMN IF NOT EXISTS P_PESO_REF DECIMAL(5,2) NULL AFTER P_PESO_MEDIA"), alter);
        assertTrue(alter.contains("ADD COLUMN IF NOT EXISTS P_RACHA SMALLINT NULL AFTER P_PESO_REF"), alter);
        assertTrue(alter.contains("ADD COLUMN IF NOT EXISTS P_MIN_EQUIPO SMALLINT NULL AFTER P_RACHA"), alter);
        // la vuelta atrás no las quita: la versión anterior no las lee
        for (String c : List.of("P_PESO_MEDIA", "P_PESO_REF", "P_RACHA", "P_MIN_EQUIPO")) assertFalse(leer(VUELTA).contains(c), c);
    }

    @Test void laVueltaAtrasPidePararElServidorNuevoAntesDeBorrarElMes() throws Exception {
        String cabecera = leer(VUELTA);
        cabecera = cabecera.substring(0, cabecera.indexOf("USE gestion_reparaciones"));
        assertTrue(cabecera.contains("PARAR el servidor NUEVO"), cabecera);
        assertTrue(cabecera.indexOf("PARAR") < cabecera.indexOf("Arrancar la versión anterior"), cabecera);
    }
}
