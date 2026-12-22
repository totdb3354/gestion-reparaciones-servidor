package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.Valores;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.reparaciones.servidor.rendimiento.MigracionCargaPuntosTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** sql/migracion-calibracion-dias.sql y su vuelta atrás (spec 2026-12-22-calibracion-dias-mezclados §6). Se prueba el texto,
 *  como en MigracionCargaPuntosTest (de ahí salen leer, sentencias, seccion, ESCRIBE e indice). */
class MigracionCalibracionDiasTest {

    static final String MIG = "migracion-calibracion-dias.sql", VUELTA = "vuelta-atras-calibracion-dias.sql";

    @Test void lasVistasPreviasYLasComprobacionesNoEscriben() throws Exception {
        for (String f : List.of(MIG, VUELTA))
            for (String marca : List.of("-- 1) Vista previa", "-- 3) Comprobación"))
                for (String s : sentencias(seccion(leer(f), marca)))
                    if (!s.startsWith("USE ") && !s.startsWith("SET SESSION")) assertFalse(ESCRIBE.matcher(s).find(), f + ": " + s);
    }

    @Test void sePuedeRelanzarYDecideDesdeLaCopia() throws Exception {
        List<String> s = sentencias(seccion(leer(MIG), "-- 2) Migración"));
        for (String x : s) {
            if (x.contains("ADD COLUMN")) assertEquals(x.split("ADD COLUMN", -1).length, x.split("ADD COLUMN IF NOT EXISTS", -1).length, x);
            if (x.startsWith("CREATE TABLE")) assertTrue(x.startsWith("CREATE TABLE IF NOT EXISTS"), x);
            if (x.startsWith("UPDATE Dificultad_puntos d")) assertTrue(x.contains("JOIN Dificultad_puntos_antes_cal a"), x);
        }
        String copia = s.get(indice(s, "INSERT INTO Dificultad_puntos_antes_cal"));
        assertTrue(copia.endsWith("WHERE NOT EXISTS (SELECT 1 FROM Dificultad_puntos_antes_cal)"), copia);   // solo la primera vez
        assertTrue(indice(s, "INSERT INTO Dificultad_puntos_antes_cal") < indice(s, "ALTER TABLE Dificultad_puntos"));
    }

    @Test void lasCalibrablesEnSuV7TienenValorDelErpYLasCambiadasQuedanAMano() throws Exception {
        List<String> s = sentencias(leer(MIG));
        String upd = s.stream().filter(x -> x.startsWith("UPDATE Dificultad_puntos d") && x.contains("JOIN Valores_v7 v"))
                .findFirst().orElseThrow();
        assertTrue(upd.contains("d.PUNTOS_ERP = IF(a.PUNTOS = v.V7, a.PUNTOS, v.V7)"), upd);
        assertTrue(upd.contains("d.A_MANO = (a.PUNTOS <> v.V7)"), upd);
        Matcher m = Pattern.compile("d\\.CLAVE IN \\(([^)]*)\\)").matcher(upd);
        assertTrue(m.find());
        Set<String> claves = new TreeSet<>();
        for (String c : m.group(1).split(",")) claves.add(c.strip().replace("'", ""));
        Set<String> esperadas = new TreeSet<>(CalibracionDias.CALIBRABLES);
        esperadas.remove("puerto_carga");                                      // va aparte, a 1,2
        assertEquals(esperadas, claves);
        String v7 = s.get(indice(s, "INSERT INTO Valores_v7"));
        Matcher par = Pattern.compile("\\('([a-z_]+)', ([0-9.]+)\\)").matcher(v7);
        int n = 0;
        while (par.find()) {
            assertEquals(Valores.v7().de(par.group(1)), Double.parseDouble(par.group(2)), 1e-9, par.group(1));
            n++;
        }
        assertEquals(10, n);                                                   // batería y las 9 calibrables
    }

    @Test void elPuertoDeCargaPasaA12SoloSiSeguiaEnLaV7() throws Exception {
        String upd = sentencias(leer(MIG)).stream().filter(x -> x.contains("WHERE d.CLAVE = 'puerto_carga'")).findFirst().orElseThrow();
        assertTrue(upd.contains("d.PUNTOS = IF(a.PUNTOS = 1.5, 1.2, a.PUNTOS)"), upd);
        assertTrue(upd.contains("d.PUNTOS_ERP = 1.2"), upd);
        assertTrue(upd.contains("d.A_MANO = (a.PUNTOS <> 1.5)"), upd);
        String bd = String.join(";\n", sentencias(leer("crear_bd.sql")));
        assertTrue(bd.contains("('puerto_carga', 1.200)"), "crear_bd.sql: puerto de carga a 1,2");
    }

    @Test void lasColumnasNuevasSonLasDeCrearBd() throws Exception {
        String mig = String.join(";\n", sentencias(leer(MIG)));
        String bd = String.join(";\n", sentencias(leer("crear_bd.sql")));
        for (String col : List.of("MEDIDO DECIMAL(5,3) NULL", "MARGEN DECIMAL(5,1) NULL")) {
            assertTrue(mig.contains("ADD COLUMN IF NOT EXISTS " + col), col);
            assertTrue(bd.contains(col), "crear_bd.sql: " + col);
        }
    }

    @Test void laVueltaAtrasDevuelveTodoDeLaCopiaYQuitaLasColumnasAlFinal() throws Exception {
        List<String> s = sentencias(seccion(leer(VUELTA), "-- 2) Vuelta atrás"));
        int devuelve = indice(s, "UPDATE Dificultad_puntos d JOIN Dificultad_puntos_antes_cal a");
        for (String c : List.of("PUNTOS", "PUNTOS_ERP", "A_MANO", "MINUTOS", "CASOS", "CALCULADO_AT"))
            assertTrue(s.get(devuelve).contains("d." + c + " = a." + c), c);
        int marca = indice(s, "DELETE FROM Parametro WHERE CLAVE = 'CALIBRACION_MES'");
        int columnas = indice(s, "ALTER TABLE Dificultad_puntos DROP COLUMN IF EXISTS MEDIDO, DROP COLUMN IF EXISTS MARGEN");
        int renombra = indice(s, "RENAME TABLE Dificultad_puntos_antes_cal TO Dificultad_puntos_cal_devuelta");
        assertTrue(devuelve < marca && marca < columnas && columnas < renombra);
    }

    @Test void laLimpiezaTocaSoloBateriaYCalibrablesYVaDespuesDelPuerto() throws Exception {
        List<String> s = sentencias(seccion(leer(MIG), "-- 2) Migración"));
        int limpieza = indice(s, "UPDATE Dificultad_puntos SET MINUTOS = NULL");
        Matcher m = Pattern.compile("CLAVE IN \\(([^)]*)\\)").matcher(s.get(limpieza));
        assertTrue(m.find());
        Set<String> claves = new TreeSet<>();
        for (String c : m.group(1).split(",")) claves.add(c.strip().replace("'", ""));
        Set<String> esperadas = new TreeSet<>(CalibracionDias.CALIBRABLES);
        esperadas.add("bateria");
        assertEquals(esperadas, claves);
        for (String x : List.of("glass", "marco", "laser")) assertFalse(claves.contains(x), x);
        int puerto = indice(s, "UPDATE Dificultad_puntos d JOIN Dificultad_puntos_antes_cal a ON a.CLAVE = d.CLAVE SET");
        assertTrue(s.get(puerto).contains("'puerto_carga'") || s.get(puerto).contains("WHERE d.CLAVE = 'puerto_carga'"));
        assertTrue(puerto < limpieza, "el puerto de carga va antes de la limpieza");
    }

    @Test void laVistaPreviaDeLaMigracionAvisaSiYaSeCalibro() throws Exception {
        String previa = seccion(leer(MIG), "-- 1) Vista previa");
        assertTrue(previa.contains("AS ya_calibradas"), previa);
        assertTrue(previa.contains("MEDIDO IS NOT NULL"), previa);
        assertTrue(previa.contains("CALCULADO_AT IS NOT NULL"), previa);
    }

    @Test void laVistaPreviaDeLaVueltaCuentaLaCopiaYComparaLasSeisColumnas() throws Exception {
        String previa = seccion(leer(VUELTA), "-- 1) Vista previa");
        assertTrue(previa.contains("AS FILAS_DE_LA_COPIA") && previa.contains("tiene que dar 21"), previa);
        for (String c : List.of("PUNTOS", "PUNTOS_ERP", "A_MANO", "MINUTOS", "CASOS", "CALCULADO_AT"))
            assertTrue(previa.contains("d." + c + " <=> a." + c), c);
        assertFalse(previa.contains("d.PUNTOS <> a.PUNTOS"), previa);
    }

    @Test void laVueltaAvisaDeBorrarLaCopiaDevueltaYDelErrorDelCliente() throws Exception {
        String v = leer(VUELTA);
        assertTrue(v.contains("borrar la vieja a mano"), v);
        assertTrue(v.contains("El cliente sale con error (código 1) al primer fallo"), v);
        assertFalse(v.contains("SE PARA en la primera"), v);
    }
}
