package com.reparaciones.servidor.model;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

/**
 * Carga diaria por técnico en los dos alcances a la vez (spec 3a §5): la ventana del cliente
 * alterna Pedidos|Total sin volver al servidor, así que se mandan juntos.
 */
public record CargaTecnicosRespuesta(List<FilaCarga> pedidos, List<FilaCarga> total) {

    /** Una fila: el técnico y sus porcentajes del día ya escalados a SU jornada de hoy. horasHoy: esas horas (0 = no
     *  trabaja hoy); horarioPropio: si hoy tiene un horario propio (1.11.0). Desde la carga por puntos (spec
     *  2026-12-17-carga-por-puntos §11.4), los % salen de los puntos; de puntosHecho a usaMediana, solo con el rol
     *  RENDIMIENTO (null para los demás); los campos de detrás van a todos los que ven el panel. ausente: hoy no viene
     *  (spec §12.1); va con los % a 0 y sin puntos. salidaHoy: la salida marcada hoy que vale («18:00»), con
     *  salidaHoyPor = quién la marcó; los dos null sin salida, y salidaHoyPor también si quien la marcó ya no existe (spec
     *  2026-12-28-salida-del-dia §4.1). horasHoy ya va con esa salida. hechoPorTarea: lo guardado hoy por pieza o tarea en
     *  este alcance, para la burbuja del panel (spec 2026-12-28-salida-del-dia §8.2); va con todos los roles (no son
     *  puntos); [] si hoy no hay nada; null si la carga en puntos falló. */
    public record FilaCarga(int idTec, String nombre, double pctHecho, double pctPendiente,
                            DesgloseDto hecho, DesgloseDto pendiente, boolean sinJornada,
                            double horasHoy, boolean horarioPropio,
                            @Schema(nullable = true) Double puntosHecho,
                            @Schema(nullable = true) Double puntosPendiente,
                            @Schema(nullable = true) Double puntosCien,
                            @Schema(nullable = true) Double objetivoDia,
                            @Schema(nullable = true) Boolean usaMediana,
                            boolean ausente,
                            @Schema(nullable = true) String salidaHoy,
                            @Schema(nullable = true) String salidaHoyPor,
                            @ArraySchema(arraySchema = @Schema(nullable = true)) List<TareaHecha> hechoPorTarea) {}

    /** Recuento por tipo de trabajo dentro de un tramo (hecho o pendiente). */
    public record DesgloseDto(int normales, int chasis, int porCerrar, int glass, int enEsperaPieza) {}

    /** Una línea de «Hecho hoy» de la burbuja del panel (spec 2026-12-28-salida-del-dia §8.2): la pieza o tarea («Batería»),
     *  cuántas se guardaron hoy y, solo en «Otro», los detalles conocidos («altavoz, lavado/limpieza»; null si no hay). */
    public record TareaHecha(String tarea, int cantidad, @Schema(nullable = true) String detalle) {}
}
