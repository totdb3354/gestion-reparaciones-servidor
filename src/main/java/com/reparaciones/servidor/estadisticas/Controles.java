package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/** Controles de los datos (spec §5.10; programa externo controles.ejecutar y controles.calendario). */
public final class Controles {

    private Controles() {}

    @Schema(name = "ControlDatos")
    public record Control(String estado, String control, String valor, String umbral, String detalle) {}

    static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final EnumSet<Tarea> CON_IMEI = EnumSet.of(Tarea.BATERIA, Tarea.CHASIS, Tarea.PANTALLA);

    private static Control fila(String control, Object valor, String umbral, boolean ok, String detalle) {
        return new Control(ok ? "OK" : "REVISAR", control, String.valueOf(valor), umbral, detalle == null ? "" : detalle);
    }

    private static List<Evento> entre(Foto f, LocalDate desde, LocalDate hasta) {
        List<Evento> out = new ArrayList<>();
        f.porDia().subMap(desde, true, hasta, true).values().forEach(out::addAll);
        return out;
    }

    /** Su clave en la memoria de la foto. */
    static final String CLAVE = "controles";

    public static List<Control> calcular(Foto f) {
        return f.memo(CLAVE, () -> calcularSinMemo(f));
    }

    private static List<Control> calcularSinMemo(Foto f) {
        LocalDate hoy = f.hoy();
        List<Control> out = new ArrayList<>();
        Collection<List<Evento>> todos = f.porDia().subMap(Calendario.INICIO, true, hoy, true).values();
        List<Evento> semana = entre(f, hoy.minusDays(6), hoy);

        // 1. Piezas sin IMEI válido
        List<FilaTrabajo> malos = f.limpieza().imeiNoValido().stream().filter(x -> x.tipo() != null
                && (x.tipo().toLowerCase().startsWith("bat") || x.tipo().toLowerCase().startsWith("cha")
                || x.tipo().toLowerCase().startsWith("lcd"))).toList();
        long buenos = 0;
        for (List<Evento> l : todos) for (Evento e : l) if (CON_IMEI.contains(e.tarea())) buenos++;
        double pct = malos.size() * 100.0 / Math.max(1, malos.size() + buenos);
        out.add(fila("Piezas sin IMEI válido (pantalla, batería, chasis)", String.format(Referencias.ES, "%.2f %%", pct), "< 2 %",
                pct < 2, malos.stream().map(FilaTrabajo::imei).distinct().limit(10).collect(Collectors.joining(", "))));

        // 2. Duplicados
        out.add(fila("Líneas duplicadas quitadas", f.limpieza().duplicadosQuitados(), "informativo", true, ""));

        // 3. Técnicos con muchos menos días de lo normal en la última semana
        List<String> pocos = new ArrayList<>();
        int habituales = 0;
        for (TecnicoEst t : f.tecnicos().values().stream().sorted(Comparator.comparing(TecnicoEst::nombre)).toList()) {
            if (t.papel() == Papel.APOYO || t.papel() == Papel.NO_CUENTA) continue;
            if (!t.activo()) continue;      // quien se fue (o perdió el rol) no se espera: no es un aviso de datos
            // días con trabajo de cada semana hacia atrás (en el índice por técnico solo hay días con algún evento)
            Map<Long, Integer> porSemana = new HashMap<>();
            for (LocalDate d : f.deTecnico(t.idTec()).subMap(hoy.minusDays(62), true, hoy.minusDays(7), true).keySet())
                porSemana.merge(java.time.temporal.ChronoUnit.DAYS.between(d, hoy) / 7, 1, Integer::sum);
            if (porSemana.isEmpty()) continue;
            double normal = Calibracion.mediana(porSemana.values().stream().map(n -> (double) n).toList());
            if (normal < 3) continue;
            habituales++;
            long dias = f.deTecnico(t.idTec()).subMap(hoy.minusDays(6), true, hoy, true).size();
            if (dias <= normal / 2) pocos.add(String.format(Referencias.ES, "%s: %d días (lo normal, %.0f)", t.nombre(), dias, normal));
        }
        String detPocos = pocos.isEmpty() ? "" : habituales > 0 && pocos.size() >= 0.75 * habituales
                ? "Le pasa a casi todo el taller: ¿vacaciones o faltan datos del ERP?"
                : String.join("; ", pocos) + ". ¿Vacaciones, baja o trabajo sin cerrar? Sus cifras de la semana no son comparables.";
        out.add(fila("Técnicos con muchos menos días de lo normal en la última semana", pocos.size(), "0", pocos.isEmpty(), detPocos));

        // 4. «Otro» sin comentario
        List<Evento> sinCom = semana.stream().filter(e -> e.tarea() == Tarea.SIN_COMENTARIO).toList();
        out.add(fila("«Otro» sin comentario en la última semana", sinCom.size(), "< 5", sinCom.size() < 5,
                sinCom.stream().collect(Collectors.groupingBy(e -> f.nombre(e.idTec()), Collectors.counting())).entrySet().stream()
                        .sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(5).map(Map.Entry::getKey)
                        .collect(Collectors.joining(", "))));

        // 5. «Otro» de glass
        out.add(fila("«Otro» en glass que no es láser, abrir ni cerrar (última semana)",
                semana.stream().filter(e -> e.tarea() == Tarea.OTRO_REFURBISH).count(), "informativo", true, ""));

        // 6. Teléfonos abiertos sin movimiento posterior (15 a 180 días)
        // último día de cada teléfono y sus tareas de ese día (los días van en orden: un día nuevo sustituye al anterior)
        record UltimoDia(LocalDate dia, Set<Tarea> tareas) {}
        Map<String, UltimoDia> ultimoDia = new HashMap<>();
        for (List<Evento> l : todos)
            for (Evento e : l) {
                UltimoDia u = ultimoDia.get(e.imei());
                if (u == null || e.dia().isAfter(u.dia())) ultimoDia.put(e.imei(), new UltimoDia(e.dia(), EnumSet.of(e.tarea())));
                else u.tareas().add(e.tarea());
            }
        Set<Tarea> soloAbrir = EnumSet.of(Tarea.ABRIR, Tarea.LASER, Tarea.OTRO_REFURBISH);
        List<Map.Entry<String, LocalDate>> parados = ultimoDia.entrySet().stream().filter(en -> {
            Set<Tarea> s = en.getValue().tareas();
            long edad = java.time.temporal.ChronoUnit.DAYS.between(en.getValue().dia(), hoy);
            return soloAbrir.containsAll(s) && s.contains(Tarea.ABRIR) && edad > 14 && edad <= 180;
        }).map(en -> Map.entry(en.getKey(), en.getValue().dia())).sorted(Map.Entry.comparingByValue()).toList();
        out.add(fila("Teléfonos abiertos sin ningún movimiento posterior (15 a 180 días)", parados.size(), "< 10", parados.size() < 10,
                parados.stream().limit(30).map(en -> en.getKey() + " (" + java.time.temporal.ChronoUnit.DAYS.between(en.getValue(), hoy) + " d)")
                        .collect(Collectors.joining("; "))));

        // 7. Apoyo
        List<Evento> dosSemanas = entre(f, hoy.minusDays(13), hoy);
        Map<String, Long> apoyo = dosSemanas.stream().filter(e -> f.papel(e.idTec()) == Papel.APOYO)
                .collect(Collectors.groupingBy(e -> f.nombre(e.idTec()), TreeMap::new,
                        Collectors.collectingAndThen(Collectors.mapping(Evento::imei, Collectors.toSet()), s -> (long) s.size())));
        out.add(fila("Apoyo con trabajo en las últimas 2 semanas", apoyo.values().stream().mapToLong(Long::longValue).sum(), "informativo", true,
                apoyo.isEmpty() ? "" : apoyo.entrySet().stream().map(en -> en.getKey() + ": " + en.getValue() + " teléfonos")
                        .collect(Collectors.joining(", ")) + ". Cuentan en los teléfonos del taller, no en sus jornadas ni en sus medias"));

        // 8. No cuenta
        Map<String, Long> nc = f.deNoCuenta().stream().filter(x -> !x.cierre().toLocalDate().isBefore(hoy.minusDays(13)))
                .collect(Collectors.groupingBy(x -> f.nombre(x.idTec()), TreeMap::new, Collectors.counting()));
        out.add(fila("Técnicos con «No cuenta» que cierran trabajos (2 semanas)", nc.size(), "0", nc.isEmpty(),
                nc.isEmpty() ? "" : nc.entrySet().stream().map(en -> en.getKey() + " (" + en.getValue() + " líneas)").collect(Collectors.joining(", "))
                        + ". Su trabajo no cuenta en nada: cambiar su papel en Gestión › Usuarios si es del taller"));

        // 9. Trabajos sin piezas
        out.add(fila("Trabajos cerrados sin piezas en la última semana",
                f.limpieza().sinPiezas().stream().filter(x -> !x.cierre().toLocalDate().isBefore(hoy.minusDays(6))).count(),
                "informativo", true, ""));

        // 10. Días laborables sin trabajo que no son festivo (8 semanas, hasta ayer)
        LocalDate desde8 = hoy.minusWeeks(8).isBefore(Calendario.INICIO) ? Calendario.INICIO : hoy.minusWeeks(8);
        Set<LocalDate> conTrabajo = new HashSet<>();
        for (var en : f.porDia().subMap(desde8, true, hoy, false).entrySet())
            if (en.getValue().stream().anyMatch(e -> !e.extra())) conTrabajo.add(en.getKey());
        List<LocalDate> sin = new ArrayList<>();
        for (LocalDate d = desde8; d.isBefore(hoy); d = d.plusDays(1))
            if (d.getDayOfWeek().getValue() <= 5 && !conTrabajo.contains(d) && !f.festivos().containsKey(d)) sin.add(d);
        out.add(fila("Días laborables sin trabajo que no son festivo (8 semanas)", sin.size(), "0", sin.isEmpty(),
                sin.isEmpty() ? "" : sin.stream().map(DMY::format).collect(Collectors.joining(", ")) + ": ¿faltan datos? Si el taller cerró, añadirlo a los festivos"));

        // 11. Trabajo en festivo (informativo: en el ERP no hay festivos por confirmar)
        Map<LocalDate, List<Evento>> enFestivo = entre(f, desde8, hoy).stream().filter(e -> f.festivos().containsKey(e.dia()))
                .collect(Collectors.groupingBy(Evento::dia, TreeMap::new, Collectors.toList()));
        out.add(fila("Trabajo en festivo", enFestivo.values().stream().mapToLong(l -> l.stream().map(Evento::imei).distinct().count()).sum(),
                "informativo", true, enFestivo.isEmpty() ? "" : enFestivo.entrySet().stream().map(en -> DMY.format(en.getKey()) + " ("
                        + f.festivos().get(en.getKey()) + "): " + en.getValue().stream().map(Evento::imei).distinct().count() + " teléfonos, "
                        + en.getValue().stream().map(Evento::idTec).distinct().count() + " técnicos").collect(Collectors.joining("; "))
                        + ". En un festivo, todo cuenta como horas extra"));

        // 12. Festivos del año siguiente (desde octubre)
        if (hoy.getMonthValue() >= 10) {
            int sig = hoy.getYear() + 1;
            long n = f.festivos().keySet().stream().filter(d -> d.getYear() == sig).count();
            out.add(fila("Festivos de " + sig + " en el calendario", n, "informativo", true,
                    n > 0 ? "" : "aún no están: añadirlos a Calendario_festivo (BOE, «fiestas laborales para el año " + sig + "»)"));
        }
        out.sort(Comparator.comparing((Control c) -> !c.estado().equals("REVISAR")));
        return List.copyOf(out);
    }
}
