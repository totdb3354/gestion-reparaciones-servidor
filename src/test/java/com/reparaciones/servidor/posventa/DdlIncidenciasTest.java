package com.reparaciones.servidor.posventa;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Las tablas del espejo de incidencias (1.6.0): el CREATE TABLE de la migración (el que se aplica en la VM) y el de crear_bd.sql
 *  son el mismo, la migración se puede repetir sin daño y trae los 22 motivos fijos. */
class DdlIncidenciasTest {

    static final List<String> TABLAS = List.of("Motivo_incidencia", "Reparador_externo", "Incidencia", "Incidencia_motivo",
            "Incidencia_tecnico", "Incidencia_nota", "Incidencia_historial", "Incidencia_foto", "Incidencia_importacion");

    private static List<String> crear(String fichero, String tabla) throws Exception {
        List<String> lineas = new ArrayList<>();
        boolean dentro = false;
        for (String linea : Files.readAllLines(Path.of("sql", fichero), StandardCharsets.UTF_8)) {
            String l = linea.replace("CREATE TABLE IF NOT EXISTS ", "CREATE TABLE ");
            if (l.startsWith("CREATE TABLE " + tabla + " (")) dentro = true;
            if (dentro) lineas.add(l.stripTrailing());
            if (dentro && l.startsWith(");")) break;
        }
        assertFalse(lineas.isEmpty(), tabla + " en " + fichero);
        return lineas;
    }

    @Test void lasNueveTablasSonIgualesEnLaMigracionYEnCrearBd() throws Exception {
        for (String t : TABLAS) assertEquals(crear("crear_bd.sql", t), crear("migracion-incidencias-espejo.sql", t), t);
    }

    @Test void laMigracionSePuedeRepetir() throws Exception {
        String sql = Files.readString(Path.of("sql", "migracion-incidencias-espejo.sql"), StandardCharsets.UTF_8);
        for (String t : TABLAS) assertTrue(sql.contains("CREATE TABLE IF NOT EXISTS " + t + " ("), t);
        assertTrue(sql.contains("INSERT IGNORE INTO Motivo_incidencia"));
    }

    @Test void traeLosVeintidosMotivosFijos() throws Exception {
        String sql = Files.readString(Path.of("sql", "migracion-incidencias-espejo.sql"), StandardCharsets.UTF_8);
        for (String clave : List.of("bat", "lcd", "cam", "sonido", "reinicia", "botones", "red", "FACE", "estetico", "placa", "rotura",
                "pieza", "ESIM", "Bloqueado", "software", "cliente", "sinmotivo", "error", "Extravio", "otro", "no_enciende", "carga"))
            assertTrue(sql.contains("('" + clave + "', "), clave);
    }

    @Test void laIncidenciaTieneIndicesPorImeiImeiNuevoEstadoYCaja() throws Exception {
        String t = String.join("\n", crear("crear_bd.sql", "Incidencia"));
        for (String k : List.of("KEY idx_inc_imei (IMEI)", "KEY idx_inc_imei_nuevo (IMEI_NUEVO)", "KEY idx_inc_estado (ESTADO)",
                "KEY idx_inc_caja (CAJA)", "UNIQUE KEY uq_inc_numero (NUMERO)"))
            assertTrue(t.contains(k), k);
    }

    @Test void borrarUnTecnicoOUnTallerNoLoImpideElEspejo() throws Exception {
        String inc = String.join("\n", crear("crear_bd.sql", "Incidencia"));
        String tec = String.join("\n", crear("crear_bd.sql", "Incidencia_tecnico"));
        assertTrue(inc.contains("REFERENCES Tecnico (ID_TEC) ON DELETE SET NULL"));
        assertTrue(inc.contains("REFERENCES Reparador_externo (ID_EXT) ON DELETE SET NULL"));
        assertTrue(tec.contains("REFERENCES Tecnico (ID_TEC) ON DELETE SET NULL"));
        assertTrue(tec.contains("REFERENCES Reparador_externo (ID_EXT) ON DELETE SET NULL"));
    }
}
