package com.reparaciones.servidor.rendimiento;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** Pestaña «Días al 100 %» (spec 2026-12-29-progreso-tecnicos §5.2 y §7). mes y mesActual van como «2026-12». desde: el primer día con
 *  foto (null si aún no hay ninguno). jornadasTramo: las que hacen falta para tener mejor tramo y objetivo. festivos: los del mes
 *  pedido. Los porcentajes, redondeados como el panel. */
public record Dias100(LocalDate hoy, @Schema(nullable = true) LocalDate desde, String mes, String mesActual, int jornadasTramo,
                      List<LocalDate> festivos, List<FilaTecnico> tecnicos) {

    /** racha, mejorRacha: null si no hay. rachas: de la más reciente a la más antigua. media y mejorDia: null sin días medidos.
     *  jornadas: las que lleva en su último año (para «lleva 12 de 20»). dias: los del mes pedido con algo que enseñar, hasta ayer. */
    public record FilaTecnico(int idTec, String nombre, boolean conObjetivo, double jornadas,
                              @Schema(nullable = true) Tramo racha, @Schema(nullable = true) LocalDate ultimoCorte,
                              @Schema(nullable = true) Tramo mejorRacha, Cuenta esteMes, Cuenta mesAnterior,
                              @Schema(nullable = true) Integer mediaMes, @Schema(nullable = true) DiaPct mejorDia,
                              List<Tramo> rachas, List<Mes> meses, List<Dia> dias) {}

    /** corte y pctCorte: null si sigue en curso. */
    public record Tramo(LocalDate desde, LocalDate hasta, int dias, @Schema(nullable = true) LocalDate corte,
                        @Schema(nullable = true) Integer pctCorte) {}

    /** Días al 100 % y días medidos: laborables, con foto, con objetivo y sin ausencia. */
    public record Cuenta(int al100, int medidos) {}

    public record DiaPct(LocalDate fecha, int pct) {}

    /** El mejor tramo y el objetivo guardados de un mes («2026-12»). */
    public record Mes(String mes, double mejorTramo, LocalDate desde, LocalDate hasta, double objetivo) {}

    public record Dia(LocalDate fecha, ResultadoDia resultado, @Schema(nullable = true) Integer pct) {}
}
