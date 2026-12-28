package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.controller.ValidacionUsuarios;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * «Sale hoy a las…» (spec 2026-12-28-salida-del-dia): la salida de un día distinta de la de su horario, para que el panel de
 * carga de hoy vaya sobre las horas de verdad. Solo la usa el panel (D1): ni jornadas, ni nivel, ni estadísticas. Puro.
 */
public final class Salidas {

    private Salidas() {}

    public static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    static final DateTimeFormatter DM = DateTimeFormatter.ofPattern("dd/MM");
    public static final LocalTime PRIMERA = LocalTime.of(6, 0), ULTIMA = LocalTime.of(21, 0);
    /** Hasta cuántos días después de hoy se puede marcar con «Hasta el…». */
    public static final int MAX_DIAS = 31;
    private static final Pattern HORA = Pattern.compile("([01]\\d|2[0-3]):[0-5]\\d");
    static final String MSG_SALIDA = "La salida va en cuartos de hora, de 6:00 a 21:00.";

    /** Una salida guardada: la hora y el nombre de quien la marcó (null si esa persona ya no existe). */
    public record Marca(LocalTime salida, String por) {}

    /** Un día laborable del técnico con la entrada y la salida de su horario. */
    public record DiaLab(LocalDate fecha, LocalTime entrada, LocalTime salidaNormal) {}

    /** Un día del rango que no se marca porque la salida no es posterior a su entrada. */
    public record Salto(LocalDate fecha, LocalTime entrada) {}

    /** Lo que hace un «Guardar»: días a poner (o sustituir), días que vuelven a su salida normal y días saltados. */
    public record Plan(List<LocalDate> poner, List<LocalDate> quitar, List<Salto> saltados) {
        public boolean vacio() { return poner.isEmpty() && quitar.isEmpty(); }
    }

    /** La salida si vale ese día: hay franja y es posterior a la entrada. null si no (spec §4). */
    public static LocalTime queVale(Horario h, DayOfWeek dia, LocalTime salida) {
        if (salida == null) return null;
        Horario.Franja f = h.franjaDe(dia);
        return f != null && salida.isAfter(f.entrada()) ? salida : null;
    }

    /** Horas del día con la salida (si vale), con la misma regla de la comida que el horario; si no, las de su horario. */
    public static double horas(Horario h, DayOfWeek dia, LocalTime salida) {
        LocalTime s = queVale(h, dia, salida);
        return s == null ? h.horasDe(dia) : Horario.horas(new Horario.Franja(h.franjaDe(dia).entrada(), s));
    }

    /** Días laborables del técnico de {@code desde} a {@code hasta} (los dos incluidos): de lunes a viernes, no festivo, con
     *  franja en su horario de esa fecha y sin ausencia. */
    public static List<DiaLab> laborables(Periodos periodos, Set<LocalDate> festivos, Set<LocalDate> ausencias,
                                          LocalDate desde, LocalDate hasta) {
        List<DiaLab> out = new ArrayList<>();
        for (LocalDate d = desde; !d.isAfter(hasta); d = d.plusDays(1)) {
            if (!CalendarioLaboral.esLaborable(d, festivos) || ausencias.contains(d)) continue;
            Horario.Franja f = periodos.en(d).franjaDe(d.getDayOfWeek());
            if (f != null) out.add(new DiaLab(d, f.entrada(), f.salida()));
        }
        return out;
    }

    /** Marcar «sale a las {@code salida}» en esos días, con lo que ya hay ({@code ya}, fecha → salida guardada): su salida
     *  normal no se guarda (borra la que hubiera), una salida no posterior a la entrada se salta, y lo que ya está igual no
     *  se toca. Un día saltado que ya tenía una salida marcada la conserva. */
    public static Plan planear(List<DiaLab> dias, LocalTime salida, Map<LocalDate, LocalTime> ya) {
        List<LocalDate> poner = new ArrayList<>(), quitar = new ArrayList<>();
        List<Salto> saltados = new ArrayList<>();
        for (DiaLab d : dias) {
            LocalTime actual = ya.get(d.fecha());
            if (salida.equals(d.salidaNormal())) {
                if (actual != null) quitar.add(d.fecha());
                continue;
            }
            if (!salida.isAfter(d.entrada())) {
                saltados.add(new Salto(d.fecha(), d.entrada()));
                continue;
            }
            if (!salida.equals(actual)) poner.add(d.fecha());
        }
        return new Plan(poner, quitar, saltados);
    }

    /** En cuartos de hora y de 6:00 a 21:00. El horario admite cualquier hora: una salida normal puede quedar fuera. */
    private static boolean enLimites(LocalTime s) {
        return s.getMinute() % 15 == 0 && !s.isBefore(PRIMERA) && !s.isAfter(ULTIMA);
    }

    /** «18:00» → 18:00. 422 si no es una hora o queda fuera de los límites, salvo que sea su salida normal de hoy
     *  ({@code normalHoy}, null si hoy no tiene franja): esa es «volver a lo normal» y vale siempre. */
    public static LocalTime leerSalida(String texto, LocalTime normalHoy) {
        if (texto == null || !HORA.matcher(texto).matches()) throw ValidacionUsuarios.regla(MSG_SALIDA);
        LocalTime s = LocalTime.parse(texto);
        if (!s.equals(normalHoy) && !enLimites(s)) throw ValidacionUsuarios.regla(MSG_SALIDA);
        return s;
    }

    /** Una salida fuera de los límites (la normal de hoy) solo vale si lo es también de todos los días: 422 si alguno sale a
     *  otra hora, porque ahí sería una salida marcada. */
    public static void exigirQueValga(LocalTime salida, List<DiaLab> dias) {
        if (!enLimites(salida) && dias.stream().anyMatch(d -> !salida.equals(d.salidaNormal())))
            throw ValidacionUsuarios.regla(MSG_SALIDA);
    }

    /** «Salida de Técnico A: 18:00 el 28/12, 29/12 (2 días); quitada el 30/12». */
    public static String textoLog(String nombre, LocalTime salida, List<LocalDate> puestos, List<LocalDate> quitados) {
        StringJoiner j = new StringJoiner("; ", "Salida de " + nombre + ": ", "");
        if (!puestos.isEmpty())
            j.add(salida.format(HM) + " el " + fechas(puestos) + " (" + puestos.size() + (puestos.size() == 1 ? " día)" : " días)"));
        if (!quitados.isEmpty()) j.add("quitada el " + fechas(quitados));
        return j.toString();
    }

    private static String fechas(List<LocalDate> dias) {
        return dias.stream().sorted().map(d -> d.format(DM)).collect(Collectors.joining(", "));
    }

    // ── Lo que viaja por la API (spec §5) ────────────────────────────────────────────────────────────────────────────

    /** Un día laborable para el «Hasta el…» de la ventana. */
    public record Dia(LocalDate fecha, String entrada, String salidaNormal) {}

    /** Un día marcado de hoy en adelante. */
    public record Marcada(LocalDate fecha, String salida, @Schema(nullable = true) String por) {}

    /** Un día del último «Guardar» que no se marcó porque entra a esa hora o después. */
    public record Saltado(LocalDate fecha, String entrada) {}

    /** Lo que pinta la ventana. entradaHoy y salidaNormalHoy, null si hoy no tiene franja; saltados, vacío salvo en la
     *  respuesta de un PUT que marca. */
    public record Vista(LocalDate hoy, @Schema(nullable = true) String entradaHoy, @Schema(nullable = true) String salidaNormalHoy,
                        List<Dia> dias, List<Marcada> marcadas, List<Saltado> saltados) {}

    /** Cuerpo del PUT: o {@code salida} (con {@code hasta}, o sin él para solo hoy), o {@code quitar}. */
    public record Cambio(@Schema(nullable = true) String salida, @Schema(nullable = true) LocalDate hasta,
                         @Schema(nullable = true) List<LocalDate> quitar) {}
}
