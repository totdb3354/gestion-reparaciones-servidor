package com.reparaciones.servidor.administracion;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** Un periodo de horario de un técnico (1.11.0): desde qué día, hasta cuándo (deducido; null en el último), si es «como
 *  el taller» y, si no, sus días. */
public record PeriodoHorario(LocalDate desde, @Schema(nullable = true) LocalDate hasta, boolean taller, List<DiaHorario> dias) {}
