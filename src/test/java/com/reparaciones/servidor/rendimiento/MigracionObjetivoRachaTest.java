package com.reparaciones.servidor.rendimiento;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.reparaciones.servidor.rendimiento.MigracionCargaPuntosTest.*;
import static org.junit.jupiter.api.Assertions.*;

/** sql/migracion-objetivo-racha.sql y su vuelta atrás (spec 2026-12-23-objetivo-por-racha §5 y §6). */
class MigracionObjetivoRachaTest {

    static final String MIG = "migracion-objetivo-racha.sql", VUELTA = "vuelta-atras-objetivo-racha.sql";
    static final List<String> COLUMNAS = List.of("RACHA", "RACHA_DESDE", "RACHA_HASTA", "RACHA_DIAS", "SEMANA", "SEMANA_DESDE",
            "SEMANA_DIAS", "REFERENCIA", "ID_TEC_MEJOR", "REGLA");

    @Test void lasVistasPreviasYLasComprobacionesNoEscriben() throws Exception {
        for (String f : List.of(MIG, VUELTA))
            for (String marca : List.of("-- 1) Vista previa", "-- 3) Comprobación"))
                for (String s : sentencias(seccion(leer(f), marca)))
                    if (!s.startsWith("USE ") && !s.startsWith("SET SESSION")) assertFalse(ESCRIBE.matcher(s).find(), f + ": " + s);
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
}
