package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.controller.ValidacionUsuarios;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Validación del horario de Gestión › Usuarios (1.11.0) y sus textos (API y log). Puro. */
final class ValidacionHorario {

    private ValidacionHorario() {}

    static final String MSG_FECHA = "Fecha no válida: usa aaaa-mm-dd.";
    static final String MSG_SIN_DIAS = "Marca al menos un día de trabajo, o elige «Como el taller».";
    static final String MSG_DIA = "Día de la semana no válido.";
    static final String MSG_DIA_REPETIDO = "Hay un día repetido.";
    static final String MSG_HORA = "Hora no válida: usa HH:mm.";
    static final String MSG_NO_TECNICO = "Solo los técnicos tienen horario.";
    static final String MSG_SIN_PERIODO = "Ese periodo ya no existe.";

    private static final String[] NOMBRES = {"Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo"};
    private static final String[] CORTOS = {"L", "M", "X", "J", "V", "S", "D"};
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter HH_MM_ESTRICTO = HH_MM.withResolverStyle(java.time.format.ResolverStyle.STRICT);
    private static final DateTimeFormatter H_MM = DateTimeFormatter.ofPattern("H:mm");
    static final DateTimeFormatter DD_MM_AAAA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    static LocalDate fecha(String texto) {
        try {
            LocalDate f = LocalDate.parse(texto);
            if (f.getYear() < 2000 || f.getYear() > 2100) throw ValidacionUsuarios.regla(MSG_FECHA);
            return f;
        } catch (DateTimeParseException | NullPointerException e) {
            throw ValidacionUsuarios.regla(MSG_FECHA);
        }
    }

    static Map<DayOfWeek, Horario.Franja> dias(List<DiaHorario> dias) {
        if (dias == null || dias.isEmpty()) throw ValidacionUsuarios.regla(MSG_SIN_DIAS);
        Map<DayOfWeek, Horario.Franja> m = new EnumMap<>(DayOfWeek.class);
        for (DiaHorario d : dias) {
            if (d == null || d.dia() < 1 || d.dia() > 7) throw ValidacionUsuarios.regla(MSG_DIA);
            DayOfWeek dia = DayOfWeek.of(d.dia());
            if (m.containsKey(dia)) throw ValidacionUsuarios.regla(MSG_DIA_REPETIDO);
            LocalTime entrada = hora(d.entrada());
            LocalTime salida = hora(d.salida());
            if (!salida.isAfter(entrada))
                throw ValidacionUsuarios.regla("La salida tiene que ser posterior a la entrada: " + NOMBRES[d.dia() - 1] + ".");
            m.put(dia, new Horario.Franja(entrada, salida));
        }
        return m;
    }

    private static LocalTime hora(String texto) {
        if (texto == null || !texto.matches("\\d{2}:\\d{2}")) throw ValidacionUsuarios.regla(MSG_HORA);
        try {
            return LocalTime.parse(texto, HH_MM_ESTRICTO);
        } catch (DateTimeParseException e) {
            throw ValidacionUsuarios.regla(MSG_HORA);
        }
    }

    /** Días de un horario para la API, de lunes a domingo; vacío en el del taller. */
    static List<DiaHorario> diasDe(Horario h) {
        if (!h.propio()) return List.of();
        List<DiaHorario> out = new ArrayList<>();
        for (DayOfWeek dia : DayOfWeek.values()) {
            Horario.Franja f = h.franjaDe(dia);
            if (f != null) out.add(new DiaHorario(dia.getValue(), f.entrada().format(HH_MM), f.salida().format(HH_MM)));
        }
        return out;
    }

    /** Los periodos para la API, del más nuevo al más viejo. */
    static List<PeriodoHorario> lista(Periodos periodos) {
        List<PeriodoHorario> out = new ArrayList<>();
        for (Periodos.Periodo p : periodos.lista())
            out.add(0, new PeriodoHorario(p.desde(), periodos.hasta(p), !p.horario().propio(), diasDe(p.horario())));
        return out;
    }

    /** «como el taller» o los días agrupados por franjas seguidas: «L–M 8:30–14:30 · X 8:30–13:00 · J–V 8:30–14:30». */
    static String texto(Horario h) {
        if (!h.propio()) return "como el taller";
        List<String> grupos = new ArrayList<>();
        int ini = -1;
        Horario.Franja actual = null;
        for (int i = 0; i <= 7; i++) {
            Horario.Franja f = i < 7 ? h.franjaDe(DayOfWeek.of(i + 1)) : null;
            if (actual != null && (f == null || !f.equals(actual))) {
                String rango = ini == i - 1 ? CORTOS[ini] : CORTOS[ini] + "–" + CORTOS[i - 1];
                grupos.add(rango + " " + actual.entrada().format(H_MM) + "–" + actual.salida().format(H_MM));
                actual = null;
            }
            if (f != null && actual == null) { actual = f; ini = i; }
        }
        return String.join(" · ", grupos);
    }
}
