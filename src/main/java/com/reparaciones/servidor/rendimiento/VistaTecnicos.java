package com.reparaciones.servidor.rendimiento;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** Pestaña «Técnicos» de Estadísticas › Rendimiento (spec 2026-12-17-carga-por-puntos §12.2): puntos por jornada de 8 h. Los
 *  periodos en curso van hasta {@code hasta} (ayer); null = sin jornadas en ese periodo (guion en la web). Arriba, el taller
 *  entero (puntos por día laborable); al pie de cada grupo, su media de cada columna (pedido de Imad el 17/12). */
public record VistaTecnicos(LocalDate hasta, Taller taller, List<Grupo> grupos) {

    public record Taller(@Schema(nullable = true) Double esteMes, @Schema(nullable = true) Double mesAnterior,
                         @Schema(nullable = true) Double estaSemana, @Schema(nullable = true) Double semanaAnterior) {}

    public record Grupo(String papel, @Schema(nullable = true) Double media, @Schema(nullable = true) Double mejor,
                        List<FilaTecnico> filas, Equipo equipo) {}

    public record Equipo(@Schema(nullable = true) Double nivel, @Schema(nullable = true) Double objetivo,
                         @Schema(nullable = true) Double esteMes, @Schema(nullable = true) Double mesAnterior,
                         @Schema(nullable = true) Double estaSemana, @Schema(nullable = true) Double semanaAnterior,
                         double horasExtraMes) {}

    public record FilaTecnico(int idTec, String nombre, double nivel, double jornadas, boolean usaMediana,
                              @Schema(nullable = true) Double objetivo,
                              @Schema(nullable = true) Double esteMes, @Schema(nullable = true) Double mesAnterior,
                              @Schema(nullable = true) Double estaSemana, @Schema(nullable = true) Double semanaAnterior,
                              double horasExtraMes, boolean horarioPropio,
                              @Schema(nullable = true) Double mediaGrupo, @Schema(nullable = true) Double mejorGrupo,
                              List<PorCategoria> mesPorCategoria) {}

    /** Puntos de este mes (hasta ayer, sin horas extra) por categoría de Tarea («Batería», «Pantalla»…), de más a menos. */
    public record PorCategoria(String categoria, double puntos) {}
}
