package com.reparaciones.servidor.rendimiento;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/** Cuerpos y respuestas de /api/rendimiento (spec 2026-12-17-carga-por-puntos §11.4 y §12.2). */
public final class VistasRendimiento {

    private VistasRendimiento() {}

    /** Una tarea de la tabla de puntos por fila. medible = el ERP le calcula un valor: glass, marco y láser (igualación) y las
     *  calibrables (calibración por días mezclados); se puede devolver a él con «×». minutos y casos: los de la última
     *  calibración. medido = el texto de la columna «Medido» (spec 2026-12-22-calibracion-dias-mezclados §8). */
    public record FilaPuntosVista(String clave, String nombre, double puntos, @Schema(nullable = true) Double puntosErp,
                                  boolean aMano, boolean medible, boolean principal,
                                  @Schema(nullable = true) Double minutos, @Schema(nullable = true) Integer casos,
                                  String reconoce, String medido) {}

    public record Regla(String clave, String nombre, double valor, String explicacion) {}

    public record CambioVista(LocalDateTime fecha, @Schema(nullable = true) String usuario, String accion, String detalle) {}

    public record TablaPuntos(List<FilaPuntosVista> filas, List<Regla> reglas, List<CambioVista> registro) {}

    /** puntos = null: quitar lo puesto a mano y volver al valor del ERP. */
    public record CambioValor(String clave, @Schema(nullable = true) Double puntos) {}

    public record FilaEstimacionVista(String tipo, String nombre, double puntos, @Schema(nullable = true) Double puntosErp,
                                      boolean aMano, @Schema(nullable = true) Integer casos) {}

    /** pesoMejor = peso de la referencia del mejor; minObjetivo = jornadas seguidas de la racha
     *  (spec 2026-12-23-objetivo-por-racha §6). */
    public record Objetivos(double pesoMedia, double pesoMejor, double minEquipo, double minObjetivo) {}

    /** Una fila de la vista previa de Objetivos (spec 2026-12-23-objetivo-por-racha §6): racha con las jornadas pedidas y
     *  mejor semana (null sin racha o sin semana válida), el objetivo guardado del mes y el que saldría con estos valores. */
    public record PreviaObjetivo(int idTec, String nombre, String papel, double nivel, boolean usaMediana,
                                 @Schema(nullable = true) Double racha, @Schema(nullable = true) Double semana,
                                 @Schema(nullable = true) Double objetivoActual, @Schema(nullable = true) Double objetivoNuevo) {}

    public record LineaCalculo(String clave, String nombre, double base, double puntos) {}

    public record Calculo(List<LineaCalculo> lineas, double total) {}

    /** Ritmo de un técnico en un rango; papel = su grupo actual (para medir la escala por grupo). */
    public record RitmoTecnico(int idTec, String nombre, String papel, double puntos, double jornadas, double puntosExtra,
                               double horasExtra) {}

    /** R y G de un rango (spec §10.3 y §14.3). */
    public record EscalaGlass(@Schema(nullable = true) Double r, @Schema(nullable = true) Double g, int diasR, int diasG,
                              @Schema(nullable = true) Double factor) {}
}
