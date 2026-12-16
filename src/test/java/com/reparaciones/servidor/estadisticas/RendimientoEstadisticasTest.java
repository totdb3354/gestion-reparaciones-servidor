package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Criterio de la spec §6.2: con dos años de datos (unas 150.000 piezas), la foto y lo que no depende del periodo en
 *  menos de 3 s, y cada pestaña con la foto hecha en menos de 300 ms. Si falla, pasar a la opción C (tabla de hechos). */
class RendimientoEstadisticasTest {

    @Test void dosAnosDeDatos() {
        LocalDate desde = Calendario.INICIO, hasta = desde.plusYears(2);
        List<TecnicoEst> tecs = new ArrayList<>();
        List<FilaTrabajo> filas = new ArrayList<>();
        for (int t = 1; t <= 12; t++) {
            tecs.add(new TecnicoEst(t, "Técnico " + t, t <= 2 ? Papel.CRISTAL : Papel.REPARACION));
            filas.addAll(Fabrica.baterias(t, desde, hasta, 24));
        }
        assertTrue(filas.size() > 140_000, "filas: " + filas.size());
        LocalDateTime ahora = hasta.atTime(19, 0);

        long t0 = System.nanoTime();
        Foto f = Foto.construir(ahora, filas, tecs, Map.of(), Map.of(), Valores.v7());
        Vistas.metodo(f);                                    // ritmo, calibración, anotación, controles, objetivos
        Vistas.productividad(f, f.calendario().de(Calendario.Tipo.SEMANA).get(1).id(), "semana");
        long foto = (System.nanoTime() - t0) / 1_000_000;
        assertTrue(foto < 3000, "foto y memorias: " + foto + " ms");

        for (String id : List.of("ult7", f.calendario().de(Calendario.Tipo.MES).get(1).id(), "ult6m")) {
            long t1 = System.nanoTime();
            Vistas.equipo(f, id, "semana");
            long ms = (System.nanoTime() - t1) / 1_000_000;
            assertTrue(ms < 300, "equipo " + id + ": " + ms + " ms");
        }
        long t2 = System.nanoTime();
        Vistas.dia(f, f.hoy());
        assertTrue((System.nanoTime() - t2) / 1_000_000 < 300, "día");
    }
}
