package com.reparaciones.servidor.service;

import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.util.Horario;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * Carga de trabajo por técnico, en % de capacidad diaria (spec
 * 2026-07-09-carga-capacidad-diaria). Cuentan solo las asignaciones abiertas
 * (o cerradas hoy) de reparación normal, chasis y glass (pulido no computa,
 * decisión A5). Una asignación con solicitud de pieza activa y aún no
 * recibida no consume capacidad y se cuenta aparte (enEsperaPieza) mientras
 * esté abierta. El porcentaje es relativo al tope de jornada de 9h de cada
 * tipo, escalado a las horas de jornada de hoy de cada técnico (su horario o el del taller). Cálculo puro: la UI lo repinta
 * en cada carga de datos.
 */
public final class CargaTecnicos {

    private CargaTecnicos() {}

    public static final double PESO_POR_CERRAR = 1.0 / 12;   // ≈ 0,083

    public record Desglose(int normales, int chasis, int porCerrar, int glass, int enEsperaPieza, double carga) {
        Desglose sumar(int n, int c, int p, int g, int e, double peso) {
            return new Desglose(normales + n, chasis + c, porCerrar + p, glass + g,
                                 enEsperaPieza + e, carga + peso);
        }
    }

    /** {@code true} si la solicitud de pieza de la fila está activa y aún no recibida
     *  (mismo criterio que el badge "Recibido": gestionada y con stock). */
    private static boolean enEsperaDePieza(ReparacionResumen r) {
        if (r.getEsSolicitud() <= 0) return false;
        boolean recibido = "GESTIONADA".equals(r.getEstadoSolicitud()) && r.getStockSolicitud() > 0;
        return !recibido;
    }

    // ── Capacidad diaria (spec 2026-07-09-carga-capacidad-diaria) ────────────
    // Techo de jornada larga (9h) por tipo — el 100% del modelo (spec 2026-07-09-carga-capacidad-diaria).
    // chasis 8 y glass 17: medidos por el usuario en el taller (2026-07-09), "si SOLO haces eso en el día".
    // normales 20: bajado por el usuario de 25 a 20 (2026-07-24, cliente JavaFX e90d9a6), en línea con el dato
    // de BD (mejor día real escalado a 9h = 20,3). Al portar la carga al servidor (8e3ada8, 22/09) se copió
    // el 25 antiguo por error; corregido en la 0.9.36. El glass validado: mejor día del técnico de glass = 18
    // escalado vs techo 17.
    // Futuro apuntado: tabla de BD configurable y topes por técnico (F4).
    public static final int TOPE_CHASIS_9H   = 8;
    public static final int TOPE_GLASS_9H    = 17;
    public static final int TOPE_NORMALES_9H = 20;

    /** Carga del día de un técnico: % ya escalados a la jornada de hoy (pueden superar 100). */
    public record DiaTecnico(double pctHecho, double pctPendiente,
                             Desglose hecho, Desglose pendiente, boolean sinJornada) {
        public double pctTotal() { return pctHecho + pctPendiente; }
    }

    /** Fracción de jornada de 9h que consume una asignación (0 si no computa). Package-private. */
    static double fraccion9h(ReparacionResumen r, boolean esAbierta, boolean soloPedidos) {
        if (soloPedidos && (r.getCliente() == null || r.getCliente().isEmpty())) return 0;
        if (esAbierta && enEsperaDePieza(r)) return 0;   // solicitud pendiente libera carga
        TipoTrabajo tipo = TipoTrabajo.desde(r.getIdRep());
        double base = switch (tipo) {
            case GLASS      -> 1.0 / TOPE_GLASS_9H;
            case REPARACION -> r.isEsChasis() ? 1.0 / TOPE_CHASIS_9H : 1.0 / TOPE_NORMALES_9H;
            case PULIDO     -> 0;   // quien pule, ese día solo pule (decisión A5)
        };
        // Por cerrar = 8,3% del tiempo de su tipo (spec §1); PESO_POR_CERRAR = 1.0/12
        return (r.isPorCerrar() && tipo == TipoTrabajo.REPARACION) ? base * PESO_POR_CERRAR : base;
    }

    /** «Por cerrar» de reparación marcada desde el inicio de hoy (spec 2026-11-16 §2). Sin corte o sin fecha: no. */
    static boolean marcadaHoy(ReparacionResumen r, LocalDateTime inicioHoy) {
        return inicioHoy != null && r.isPorCerrar() && r.getPorCerrarAt() != null
                && TipoTrabajo.desde(r.getIdRep()) == TipoTrabajo.REPARACION
                && !r.getPorCerrarAt().isBefore(inicioHoy);
    }

    /**
     * {hecho, pendiente} de una asignación, en fracción de jornada de 9h (spec 2026-11-16 §2). Una «por cerrar»
     * marcada hoy recupera lo hecho: abierta, 11/12 a hecho y 1/12 a pendiente; cerrada hoy, entera a hecho. El resto
     * como siempre: lo abierto es pendiente y lo cerrado hoy, hecho. Package-private: la usa {@link PrediccionGlass}.
     */
    static double[] reparto(ReparacionResumen r, boolean esAbierta, boolean soloPedidos, LocalDateTime inicioHoy) {
        double f = fraccion9h(r, esAbierta, soloPedidos);
        if (f > 0 && marcadaHoy(r, inicioHoy)) {
            double entera = f / PESO_POR_CERRAR;
            return esAbierta ? new double[]{entera - f, f} : new double[]{entera, 0};
        }
        return esAbierta ? new double[]{0, f} : new double[]{f, 0};
    }

    /** Sin corte: nada cuenta como marcado «por cerrar» hoy (el cálculo de antes de la 0.9.36). */
    public static java.util.Map<Integer, DiaTecnico> calcularDia(
            List<ReparacionResumen> abiertas, List<ReparacionResumen> cerradasHoy,
            java.time.DayOfWeek dia, boolean soloPedidos) {
        return calcularDia(abiertas, cerradasHoy, dia, soloPedidos, null);
    }

    /** Con el horario del taller para todos (el cálculo de antes de la 1.11.0). */
    public static java.util.Map<Integer, DiaTecnico> calcularDia(
            List<ReparacionResumen> abiertas, List<ReparacionResumen> cerradasHoy,
            java.time.DayOfWeek dia, boolean soloPedidos, LocalDateTime inicioHoy) {
        return calcularDia(abiertas, cerradasHoy, id -> Horario.TALLER.horasDe(dia), soloPedidos, inicioHoy);
    }

    /**
     * @param horasHoy  horas de jornada de hoy de cada técnico (spec 2026-12-15-horario-por-tecnico): el % de cada uno va
     *                  sobre las suyas; con 0, {@code sinJornada} y sin porcentaje
     * @param inicioHoy inicio de hoy en Madrid, en la zona de la JVM (el mismo corte que las completadas hoy)
     */
    public static java.util.Map<Integer, DiaTecnico> calcularDia(
            List<ReparacionResumen> abiertas, List<ReparacionResumen> cerradasHoy,
            ToDoubleFunction<Integer> horasHoy, boolean soloPedidos, LocalDateTime inicioHoy) {
        java.util.Map<Integer, double[]> acum = new java.util.HashMap<>();      // [hecho, pendiente]
        java.util.Map<Integer, Desglose[]> desg = new java.util.HashMap<>();    // [hecho, pendiente]
        java.util.function.BiConsumer<ReparacionResumen, Boolean> suma = (r, esAbierta) -> {
            if (TipoTrabajo.desde(r.getIdRep()) == TipoTrabajo.PULIDO) return;
            if (soloPedidos && (r.getCliente() == null || r.getCliente().isEmpty())) return;
            double[] p = reparto(r, esAbierta, soloPedidos, inicioHoy);
            double[] a = acum.computeIfAbsent(r.getIdTec(), k -> new double[2]);
            Desglose[] d = desg.computeIfAbsent(r.getIdTec(),
                    k -> new Desglose[]{ new Desglose(0,0,0,0,0,0), new Desglose(0,0,0,0,0,0) });
            if (esAbierta) {
                // Una «por cerrar» marcada hoy y abierta cuenta en los dos tramos (spec 2026-11-16 §2, desglose).
                if (p[0] > 0) { a[0] += p[0]; d[0] = sumarDesglose(d[0], r, false, p[0]); }
                a[1] += p[1];
                d[1] = sumarDesglose(d[1], r, true, p[1]);
            } else {
                a[0] += p[0];
                d[0] = sumarDesglose(d[0], r, false, p[0]);
            }
        };
        cerradasHoy.forEach(r -> suma.accept(r, false));
        abiertas.forEach(r -> suma.accept(r, true));
        java.util.Map<Integer, DiaTecnico> out = new java.util.HashMap<>();
        acum.forEach((idTec, a) -> {
            double horas = horasHoy.applyAsDouble(idTec);
            boolean sinJornada = horas <= 0;
            double factor = sinJornada ? 0 : 9.0 / horas;   // pct del día = fracción9h × 9/horas × 100
            out.put(idTec, new DiaTecnico(a[0] * factor * 100, a[1] * factor * 100,
                    desg.get(idTec)[0], desg.get(idTec)[1], sinJornada));
        });
        return out;
    }

    /** Cuenta la asignación en el contador que le toca (glass manda; si no, por cerrar; si no, chasis; si no, normal). */
    private static Desglose sumarDesglose(Desglose base, ReparacionResumen r, boolean esAbierta, double fraccion) {
        if (esAbierta && enEsperaDePieza(r)) return base.sumar(0, 0, 0, 0, 1, 0);
        TipoTrabajo tipo = TipoTrabajo.desde(r.getIdRep());
        if (tipo == TipoTrabajo.GLASS)  return base.sumar(0, 0, 0, 1, 0, fraccion);
        if (r.isPorCerrar())            return base.sumar(0, 0, 1, 0, 0, fraccion);
        if (r.isEsChasis())             return base.sumar(0, 1, 0, 0, 0, fraccion);
        return base.sumar(1, 0, 0, 0, 0, fraccion);
    }

    /** "79%" — entero redondeado; el color lo pone la UI según nivel. */
    public static String formatearPct(double pct) {
        return Math.round(pct) + "%";
    }

    /** Día de la semana en Madrid, a partir del instante del reloj dado — la zona propia del
     *  reloj se ignora, siempre se interpreta en Europe/Madrid. Sobrecarga testeable con un
     *  {@link Clock} fijo, para poder afirmar el cruce de medianoche sin depender del reloj real. */
    public static DayOfWeek diaDeHoy(Clock clock) {
        return LocalDate.now(clock.withZone(ZoneId.of("Europe/Madrid"))).getDayOfWeek();
    }

    /** Día de la semana en Madrid con el reloj real del sistema. El proceso del servidor puede
     *  correr en UTC: resolverlo ahí desplazaría el fin de semana entre medianoche y las 02:00. */
    public static DayOfWeek diaDeHoy() {
        return diaDeHoy(Clock.systemUTC());
    }
}
