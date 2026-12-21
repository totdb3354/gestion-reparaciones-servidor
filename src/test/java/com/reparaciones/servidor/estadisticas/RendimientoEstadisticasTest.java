package com.reparaciones.servidor.estadisticas;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** Criterio de la spec §6.2: con dos años de datos (unas 150.000 piezas), la foto y lo que no depende del periodo en
 *  menos de 3 s, y cada pestaña con la foto hecha en menos de 300 ms. Si falla, pasar a la opción C (tabla de hechos).
 *  <p>Los límites no se aflojan (Imad, 18/12). Como el PC puede estar cargado por otras pruebas, si una pasada se pasa de
 *  algún límite se repite la medida entera, con una foto nueva (sin memorias de la pasada anterior), hasta 3 veces: basta
 *  con que una pasada cumpla todos los límites. */
class RendimientoEstadisticasTest {

    private static final int PASADAS = 3;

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

        List<String> fallos = new ArrayList<>();
        for (int i = 1; i <= PASADAS; i++) {
            List<String> pasada = medir(ahora, filas, tecs);
            if (pasada.isEmpty()) return;
            fallos.add("pasada " + i + ": " + String.join(", ", pasada));
        }
        fail("Ninguna de las " + PASADAS + " pasadas cumple los límites. " + String.join(" | ", fallos));
    }

    /** Una pasada completa con una foto nueva; devuelve los límites que no cumple (vacía si los cumple todos). */
    private static List<String> medir(LocalDateTime ahora, List<FilaTrabajo> filas, List<TecnicoEst> tecs) {
        List<String> fuera = new ArrayList<>();
        StringBuilder tiempos = new StringBuilder("RENDIMIENTO");
        long t0 = System.nanoTime();
        Foto f = Foto.construir(ahora, filas, tecs, Map.of(), Map.of(), Valores.v7());
        Vistas.metodo(f);                                    // ritmo, calibración, anotación, controles, objetivos
        Vistas.productividad(f, f.calendario().de(Calendario.Tipo.SEMANA).get(1).id(), "semana");
        long foto = (System.nanoTime() - t0) / 1_000_000;
        tiempos.append(" foto=").append(foto);
        if (foto >= 3000) fuera.add("foto y memorias " + foto + " ms (límite 3000)");

        for (String id : List.of("ult7", f.calendario().de(Calendario.Tipo.MES).get(1).id(), "ult6m")) {
            long t1 = System.nanoTime();
            Vistas.equipo(f, id, "semana");
            long ms = (System.nanoTime() - t1) / 1_000_000;
            tiempos.append(" ").append(id).append("=").append(ms);
            if (ms >= 300) fuera.add("equipo " + id + " " + ms + " ms (límite 300)");
        }
        long t2 = System.nanoTime();
        Vistas.dia(f, f.hoy());
        long dia = (System.nanoTime() - t2) / 1_000_000;
        if (dia >= 300) fuera.add("día " + dia + " ms (límite 300)");
        System.out.println(tiempos.append(" dia=").append(dia));
        return fuera;
    }
}
