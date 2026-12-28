package com.reparaciones.servidor.rendimiento;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** Pestaña «Técnicos» de Estadísticas › Rendimiento (spec 2026-12-17-carga-por-puntos §12.2): puntos por jornada de 8 h. Los
 *  periodos en curso van hasta {@code hasta} (ayer); null = sin jornadas en ese periodo (guion en la web). Arriba, el taller
 *  entero (puntos por día laborable); al pie, la media de cada columna (pedido del 17/12). Cambios del 18/12: un solo
 *  equipo (grupo Taller), con su media y su mejor, y el apoyo aparte, solo con teléfonos y puntos. Todo hasta ayer.
 *  Objetivo por racha (spec 2026-12-23-objetivo-por-racha §8): nivel, racha y mejor semana son del último año; la cabecera
 *  del equipo sale de lo guardado del mes: {@code media} = media de rachas, {@code mejor} = racha del mejor
 *  ({@code idMejor}), {@code semanaMejor} = su mejor semana y {@code referencia} = la referencia del objetivo.
 *  {@code parametros}: los pesos y jornadas con los que se calculó el mes (§6; un cambio en Objetivos entra el día 1
 *  siguiente), para explicar el objetivo guardado; null si el mes no los tiene guardados. La fila del equipo cuenta con
 *  su mínimo de jornadas (o con el vigente si es null). */
public record VistaTecnicos(LocalDate hasta, Taller taller, Produccion produccion,
                            @Schema(nullable = true) Double media, @Schema(nullable = true) Double mejor,
                            @Schema(nullable = true) Double semanaMejor, @Schema(nullable = true) Double referencia,
                            @Schema(nullable = true) Integer idMejor,
                            @Schema(nullable = true) VistasRendimiento.Objetivos parametros,
                            List<FilaTecnico> filas, Equipo equipo, List<FilaApoyo> apoyo) {

    public record Taller(@Schema(nullable = true) Double esteMes, @Schema(nullable = true) Double mesAnterior,
                         @Schema(nullable = true) Double estaSemana, @Schema(nullable = true) Double semanaAnterior) {}

    /** Lo que genera el taller este mes (hasta ayer): en horario laboral, en horas extra y del apoyo, cada cosa aparte.
     *  Teléfonos: reparaciones distintas (técnico + reparación); si una tiene líneas en horario y fuera, cuenta en horario. */
    public record Produccion(double puntos, int telefonos, double puntosExtra, int telefonosExtra,
                             double puntosApoyo, int telefonosApoyo) {}

    /** Una fila de la sección «Apoyo»: todo lo suyo (en horario o no), sin nivel, objetivo ni colores. */
    public record FilaApoyo(int idTec, String nombre, double puntosMes, int telefonosMes,
                            double puntosMesAnterior, int telefonosMesAnterior,
                            double puntosSemana, int telefonosSemana,
                            double puntosSemanaAnterior, int telefonosSemanaAnterior) {}

    /** La fila «Media del equipo»: la media de cada columna entre quienes cuentan; racha = media de sus rachas. */
    public record Equipo(@Schema(nullable = true) Double nivel, @Schema(nullable = true) Double racha,
                         @Schema(nullable = true) Double objetivo,
                         @Schema(nullable = true) Double esteMes, @Schema(nullable = true) Double mesAnterior,
                         @Schema(nullable = true) Double estaSemana, @Schema(nullable = true) Double semanaAnterior,
                         double horasExtraMes) {}

    /** racha: su mejor media de N jornadas seguidas del año, del día rachaDesde al rachaHasta (rachaDias días con jornada);
     *  semana: su mejor semana (semanaDesde = su lunes; semanaDias días con jornada). Null sin racha o sin semana válida. */
    public record FilaTecnico(int idTec, String nombre, double nivel, double jornadas, boolean usaMediana,
                              @Schema(nullable = true) Double objetivo,
                              @Schema(nullable = true) Double esteMes, @Schema(nullable = true) Double mesAnterior,
                              @Schema(nullable = true) Double estaSemana, @Schema(nullable = true) Double semanaAnterior,
                              double horasExtraMes, boolean horarioPropio,
                              @Schema(nullable = true) Double mediaGrupo, @Schema(nullable = true) Double mejorGrupo,
                              List<PorCategoria> mesPorCategoria,
                              @Schema(nullable = true) Double racha, @Schema(nullable = true) LocalDate rachaDesde,
                              @Schema(nullable = true) LocalDate rachaHasta, @Schema(nullable = true) Integer rachaDias,
                              @Schema(nullable = true) Double semana, @Schema(nullable = true) LocalDate semanaDesde,
                              @Schema(nullable = true) Integer semanaDias) {}

    /** Puntos de este mes (hasta ayer, sin horas extra) por categoría de Tarea («Batería», «Pantalla»…), de más a menos, con
     *  las unidades: las tareas de esa categoría que dieron puntos (spec 2026-12-23-objetivo-por-racha §8). */
    public record PorCategoria(String categoria, double puntos, int unidades) {}
}
