package com.reparaciones.servidor.rendimiento;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.util.List;

/** Lo que ve el técnico de su día (spec 2026-12-29-progreso-tecnicos §5.1): porcentajes, racha y mejor marca. Nunca puntos ni la cifra
 *  del objetivo. visible: false para Apoyo o si no está activo (la web no pinta nada). mide: false si hoy no viene o no tiene horas;
 *  entonces pct es null. racha ya incluye hoy si hoy suma. dias: los nueve anteriores a hoy, del más antiguo al más nuevo. */
public record MiProgreso(LocalDate fecha, boolean visible, boolean mide, @Schema(nullable = true) Integer pct, boolean terminado,
                         boolean conObjetivo, int racha, int mejor, boolean esRecord, @Schema(nullable = true) Salida salida,
                         List<Dia> dias) {

    /** La salida marcada hoy: a qué hora sale, a cuál sale normalmente y qué porcentaje tendría con su horario. */
    public record Salida(String hora, String normal, int pctAntes) {}

    public record Dia(LocalDate fecha, Resultado resultado) {}

    public enum Resultado { SUMA, CORTA, NEUTRO }

    public static MiProgreso oculto(LocalDate fecha) {
        return new MiProgreso(fecha, false, false, null, false, false, 0, 0, false, null, List.of());
    }
}
