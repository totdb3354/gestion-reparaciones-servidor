package com.reparaciones.servidor.rendimiento;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.reparaciones.servidor.rendimiento.MigracionCargaPuntosTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** sql/migracion-progreso-dia.sql (spec 2026-12-29-progreso-tecnicos §3). */
class MigracionProgresoDiaTest {

    static final String MIG = "migracion-progreso-dia.sql";
    static final String AYER = "('PROGRESO_CERRADO_HASTA', DATE_FORMAT(CURDATE() - INTERVAL 1 DAY, '%Y%m%d'))";
    static final List<String> COLUMNAS = List.of("ID_TEC INT NOT NULL", "FECHA DATE NOT NULL", "PCT SMALLINT NOT NULL",
            "PCT_PENDIENTE SMALLINT NOT NULL", "CON_OBJETIVO BOOLEAN NOT NULL", "HORAS DECIMAL(4,2) NOT NULL",
            "PUNTOS DECIMAL(7,2) NOT NULL", "CIEN DECIMAL(7,2) NOT NULL",
            "CERRADO_AT DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP");

    private static String tabla(String sql, String crear) {
        Matcher m = Pattern.compile(crear + " Progreso_dia (\\(.*?\\))(?=;|$)").matcher(String.join(";\n", sentencias(sql)));
        assertTrue(m.find(), crear);
        return m.group(1);
    }

    @Test void laVistaPreviaYLaComprobacionNoEscriben() throws Exception {
        for (String marca : List.of("-- 1) Vista previa", "-- 3) Comprobación"))
            for (String s : sentencias(seccion(leer(MIG), marca))) assertFalse(ESCRIBE.matcher(s).find(), s);
    }

    @Test void soloAnadeYSePuedeRepetir() throws Exception {
        List<String> s = sentencias(seccion(leer(MIG), "-- 2) Migración"));
        assertEquals(2, s.size(), s.toString());
        assertTrue(s.get(0).startsWith("CREATE TABLE IF NOT EXISTS Progreso_dia ("), s.get(0));
        assertTrue(s.get(1).startsWith("INSERT IGNORE INTO Parametro (CLAVE, VALOR) VALUES"), s.get(1));
    }

    /** El histórico empieza el día de la migración: lo de antes se da por cerrado, y repetirla no lo mueve (INSERT IGNORE). */
    @Test void daPorCerradoHastaAyer() throws Exception {
        assertTrue(sentencias(seccion(leer(MIG), "-- 2) Migración")).get(1).endsWith(AYER));
        assertTrue(String.join(";\n", sentencias(leer("crear_bd.sql"))).contains(AYER));
    }

    @Test void laTablaEsLaMismaQueEnCrearBd() throws Exception {
        String mig = tabla(leer(MIG), "CREATE TABLE IF NOT EXISTS");
        assertEquals(mig, tabla(leer("crear_bd.sql"), "CREATE TABLE"));
        for (String c : COLUMNAS) assertTrue(mig.contains(c + ","), c);
        assertTrue(mig.contains("PRIMARY KEY (ID_TEC, FECHA)"), mig);
        assertTrue(mig.contains("KEY idx_progreso_dia_fecha (FECHA)"), mig);
        assertTrue(mig.contains("FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE"), mig);
    }

    @Test void crearBdSePuedeRelanzar() throws Exception {
        List<String> s = sentencias(leer("crear_bd.sql"));
        assertTrue(indice(s, "DROP TABLE IF EXISTS Progreso_dia") < indice(s, "DROP TABLE IF EXISTS Tecnico"));
        assertTrue(indice(s, "CREATE TABLE Tecnico (") < indice(s, "CREATE TABLE Progreso_dia ("));
    }

    @Test void soloNombraLaBaseEnElUse() throws Exception {
        for (String s : sentencias(leer(MIG)))
            if (!s.equals("USE gestion_reparaciones")) assertFalse(s.contains("gestion_reparaciones"), s);
    }
}
