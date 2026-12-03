package com.reparaciones.servidor.bot;

import com.reparaciones.servidor.nsys.EstadoMovil;
import com.reparaciones.servidor.nsys.Normalizacion;
import com.reparaciones.servidor.nsys.UbicacionNsys;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** La regla de la lista de devoluciones del bot (spec 2026-11-24-bot-devoluciones §5, con «reparado después», «venta anterior
 *  devuelta» y cancelaciones del 25/11: como el aviso de duplicado de Pedidos, una fila pendiente no cancelada, o enviada con
 *  «falta por enviar», se esta vendiendo; una cancelada, no). Pura: recibe lo que se sabe de un IMEI y dice si se devuelve, a
 *  dónde, o por qué no se devuelve solo. */
public final class ReglaDevoluciones {

    public static final String CAJA_PEDIDOS = "Pedidos realizados";
    /** Las cajas de revisar del bot (LOCATIONS_NO_TOCAR de stock/nsys_bot_completo.py): nunca son destino. */
    public static final Set<String> CAJAS_REVISAR = Set.of("Pendiente revisar si hay error de inventario",
            "MV Pendiente revisar si hay error de inventario");
    /** La entrada en «Pedidos realizados» que ve el espejo cae, como mucho, a esta distancia del descuento del bot. */
    public static final Duration MARGEN_ENTRADA = Duration.ofMinutes(30);
    public static final int ERRORES_SEGUIDOS = 3;

    public static final String DESCONTADO = "DESCONTADO";
    public static final String DEVUELTO = "DEVUELTO";
    public static final String OK = "OK";
    public static final String NO_APARECE = "NO_APARECE";
    public static final String ERROR = "ERROR";
    /** El bot no lo devolvio porque esta vendido en su Panel de Control (Simulador o PEDIDOS 2026): una venta que el ERP no ve.
     *  Final, como NO_APARECE. */
    public static final String VENDIDO_PANEL = "VENDIDO_PANEL";
    public static final Set<String> ACCIONES = Set.of(DESCONTADO, DEVUELTO);
    public static final Set<String> RESULTADOS = Set.of(OK, NO_APARECE, ERROR, VENDIDO_PANEL);
    /** Motivos de la lista: el IMEI salio de una fila (cambio o cancelacion) o era la reserva de una fila y se solto. */
    public static final String IMEI_CORREGIDO = "IMEI_CORREGIDO";
    public static final String RESERVA_LIBERADA = "RESERVA_LIBERADA";

    /** Una fila de Bot_movimiento (hora de Madrid). */
    public record Paso(String accion, String resultado, String origen, LocalDateTime fecha) {}
    /** Por donde salio el IMEI de una fila: un apunte que lo quito o sobreescribio, «Cancelar móvil» o «Ya no está en ShippyPro». */
    public static final String SALIDA_IMEI = "IMEI";
    public static final String SALIDA_CANCELADO = "CANCELADO";
    public static final String SALIDA_YA_NO_ESTA = "YA_NO_ESTA";
    /** La reserva de IMEI de una fila se solto sin que nadie picara ese movil: se puso otro (RESERVA_SUSTITUIDA) o se quito
     *  sin IMEI (RESERVA_QUITADA con CANCELADA, MARCADA, SIMULADOR_APAGADO o NO_VENDIBLE). */
    public static final String SALIDA_RESERVA = "RESERVA";
    /** El cliente devolvio el movil (venta deshecha o reentrada en NSYS) y el bot lo volvio a descontar porque el ERP aun daba vendida
     *  la fila de antes (0.9.53). */
    public static final String SALIDA_DEVOLUCION = "DEVOLUCION";
    public static final String QUIEN_DEVOLUCION = "el cliente (devolución en NSYS)";
    /** La reserva se solto con el movil ya en «Pedidos realizados» sin al-bot: nunca se devuelve solo. */
    public static final String SALIDA_COMPROBAR = "COMPROBAR";
    public static final String MOTIVO_COMPROBAR = "la reserva se soltó con el móvil ya en Pedidos realizados: comprobar si se vendió por otro lado";
    /** El SIN_DESTINO de una fila cerrada sin envio y sin cancelar: puede que el movil saliera igualmente. */
    public static final String MOTIVO_YA_NO_ESTA = "el pedido ya no está en ShippyPro: comprobar si salió";
    /** Quien hizo un cambio sin usuario. */
    public static final String UN_PROCESO = "un proceso";

    /** Una salida del IMEI de una fila: la fila, cuando (Madrid), quien («Ana», «el libro de ventas», «ShippyPro»…) y por donde
     *  ({@link #SALIDA_IMEI}, {@link #SALIDA_CANCELADO}, {@link #SALIDA_YA_NO_ESTA} o {@link #SALIDA_RESERVA}). */
    public record Salida(int idFila, LocalDateTime fecha, String quien, String motivo) {}
    /** Una fila que hoy tiene el IMEI: cierre, envío, impresión, «falta por enviar», cancelación (marca CANCELADO: cuándo y quién)
     *  y cuándo se puso el IMEI en ella (último apunte IMEI con IMEI_NUEVO = el IMEI en esa fila; null si no hay, p. ej. histórico).
     *  {@code historico}: fila de la hoja antigua (ORIGEN = HISTORICO) o cerrada del Simulador (SIMULADOR): una venta pasada, sin envío ni apuntes; cuenta como
     *  enviada. «Ya no está en ShippyPro» y la cancelación solo valen para las de ShippyPro. */
    public record FilaConImei(int idFila, LocalDateTime cerradaEn, LocalDateTime envioFecha, LocalDateTime impresaEn,
                              LocalDateTime faltaEnviarEn, boolean cancelada, LocalDateTime canceladaEn, String canceladaPor,
                              LocalDateTime puestoEn, boolean historico) {}
    /** Un trabajo del taller del IMEI, con su asignacion en hora de Madrid. */
    public record Trabajo(String idRep, LocalDateTime asignado) {}
    /** Lo que se sabe de un IMEI candidato: sus pasos del bot (por fecha), su ultima salida de una fila, cuando se puso en filas,
     *  el espejo (estado y caja del lote que esta de pedido, si lo hay; grado de NSYS), su ultima entrada en «Pedidos realizados»
     *  segun Nsys_evento y sus trabajos del taller. Ademas, las filas que hoy tienen el IMEI y las fechas en que NSYS registra que
     *  el movil volvio a la empresa (venta deshecha, reentrada, salida de «Pedidos realizados» o entrada sin localizacion): una
     *  fila enviada solo deja de contar si hay una vuelta posterior a su cierre. */
    public record Datos(String imei, List<Paso> pasos, Salida salida, List<LocalDateTime> puestos, String estadoEspejo,
                        String cajaEspejo, String grado, LocalDateTime entradaPedidos, List<Trabajo> trabajos,
                        List<FilaConImei> filas, List<LocalDateTime> vueltas, String deEntrada,
                        List<LocalDateTime> devoluciones, List<LocalDateTime> ventas) {
        /** Sin las devoluciones ni las ventas de NSYS (como antes de la 0.9.53). */
        public Datos(String imei, List<Paso> pasos, Salida salida, List<LocalDateTime> puestos, String estadoEspejo,
                     String cajaEspejo, String grado, LocalDateTime entradaPedidos, List<Trabajo> trabajos,
                     List<FilaConImei> filas, List<LocalDateTime> vueltas, String deEntrada) {
            this(imei, pasos, salida, puestos, estadoEspejo, cajaEspejo, grado, entradaPedidos, trabajos, filas, vueltas, deEntrada,
                    List.of(), List.of());
        }

        /** Sin la ubicacion de antes de la entrada en «Pedidos realizados» (deEntrada = null). */
        public Datos(String imei, List<Paso> pasos, Salida salida, List<LocalDateTime> puestos, String estadoEspejo,
                     String cajaEspejo, String grado, LocalDateTime entradaPedidos, List<Trabajo> trabajos,
                     List<FilaConImei> filas, List<LocalDateTime> vueltas) {
            this(imei, pasos, salida, puestos, estadoEspejo, cajaEspejo, grado, entradaPedidos, trabajos, filas, vueltas, null);
        }
    }

    /** La ubicacion del ERP de los moviles sin caja en NSYS (Nsys_ubicacion de LOCATION = ''). */
    static final String EN_REVISION = "En revisión";

    public enum Tipo { DEVOLVER, SIN_DESTINO, NADA }

    /** DEVOLVER con su destino; SIN_DESTINO con el motivo (va al historial de la fila de la salida); NADA. */
    public record Veredicto(Tipo tipo, String destino, String motivo, Salida salida) {
        public static final Veredicto NADA = new Veredicto(Tipo.NADA, null, null, null);
    }

    private ReglaDevoluciones() {}

    public static Veredicto evaluar(Datos d, Map<String, UbicacionNsys> ubicaciones) {
        Paso descuento = d.pasos().stream()
                .filter(p -> DESCONTADO.equals(p.accion()) && OK.equals(p.resultado()) && p.fecha() != null)
                .max(Comparator.comparing(Paso::fecha)).orElse(null);
        if (descuento == null) return Veredicto.NADA;
        LocalDateTime t = descuento.fecha();
        // Las filas que hoy tienen el IMEI: si alguna lo esta vendiendo, nada (vender gana a devolver); las canceladas y las
        // cerradas sin envio dan una salida mas, ademas del apunte que quito el IMEI.
        Salida salida = d.salida();
        for (FilaConImei f : d.filas()) {
            Salida otra = null;
            if (f.cancelada() && !f.historico()) {
                if (f.impresaEn() != null) return Veredicto.NADA; // salio con etiqueta
                if (f.canceladaEn() != null)
                    otra = new Salida(f.idFila(), f.canceladaEn(), f.canceladaPor() == null ? UN_PROCESO : f.canceladaPor(), SALIDA_CANCELADO);
            } else if (f.cerradaEn() == null) {
                return Veredicto.NADA; // abierta: se esta vendiendo
            } else if (f.envioFecha() != null || f.historico()) {
                if (f.faltaEnviarEn() != null) return Veredicto.NADA; // «falta por enviar»: se esta vendiendo
                // Venta que salio (o venta del historico), salvo que NSYS registre una vuelta posterior a su cierre (venta vieja devuelta por el cliente).
                if (d.vueltas().stream().noneMatch(v -> v.isAfter(f.cerradaEn()))) return Veredicto.NADA;
            } else {
                // «Ya no está en ShippyPro»: si el IMEI se tecleo tras el cierre (o no se sabe cuando), el ERP lo da por vendido.
                if (f.puestoEn() == null || f.puestoEn().isAfter(f.cerradaEn())) return Veredicto.NADA;
                otra = new Salida(f.idFila(), f.cerradaEn(), "ShippyPro", SALIDA_YA_NO_ESTA);
            }
            if (otra != null && (salida == null || otra.fecha().isAfter(salida.fecha()))) salida = otra;
        }
        boolean porDevolucion = false;
        if (salida == null || !salida.fecha().isAfter(t)) {
            // 0.9.53: el cliente lo devolvio y el bot lo volvio a descontar por la venta de antes.
            salida = devolucionYDescuentoDespues(d, t);
            if (salida == null) return Veredicto.NADA;
            porDevolucion = true;
        }
        if (!porDevolucion && d.puestos().stream().noneMatch(p -> !p.isAfter(t))) return Veredicto.NADA;
        if (!EstadoMovil.DE_PEDIDO.name().equals(d.estadoEspejo()) || !CAJA_PEDIDOS.equals(d.cajaEspejo())) return Veredicto.NADA;
        LocalDateTime entrada = d.entradaPedidos();
        if (entrada == null || entrada.isBefore(t.minus(MARGEN_ENTRADA)) || entrada.isAfter(t.plus(MARGEN_ENTRADA))) return Veredicto.NADA;
        List<Paso> devueltos = d.pasos().stream()
                .filter(p -> DEVUELTO.equals(p.accion()) && p.fecha() != null && !p.fecha().isBefore(t)).toList();
        if (devueltos.stream().anyMatch(p -> OK.equals(p.resultado()) || NO_APARECE.equals(p.resultado())
                || VENDIDO_PANEL.equals(p.resultado()))) return Veredicto.NADA;
        if (erroresSeguidosAlFinal(devueltos) >= ERRORES_SEGUIDOS) return Veredicto.NADA;
        if (SALIDA_YA_NO_ESTA.equals(salida.motivo())) return sinDestino(MOTIVO_YA_NO_ESTA, salida);
        if (SALIDA_COMPROBAR.equals(salida.motivo())) return sinDestino(MOTIVO_COMPROBAR, salida);

        List<String> reparaciones = d.trabajos().stream()
                .filter(tr -> tr.asignado() != null && tr.asignado().isAfter(t)).map(Trabajo::idRep).toList();
        if (!reparaciones.isEmpty()) return sinDestino("reparado después (" + String.join(", ", reparaciones) + ")", salida);
        String caja = Normalizacion.caja(descuento.origen());
        String destino;
        if (caja.isEmpty() && porDevolucion) {
            // Una devolucion del cliente sin caja va a «sin localizacion» (SIN_LOCALIZACION) para que una persona la revise.
            destino = Normalizacion.SIN_LOCALIZACION;
        } else if (caja.isEmpty()) {
            // Sin caja (o en «--------------»): solo si el espejo confirma que entro en «Pedidos realizados» desde «En revisión»
            // (el bot manda la caja vacia tambien si no pudo leerla). NSYS no deja volver a «sin localizacion»: va a
            // SIN_LOCALIZACION, que es lo mismo (0.9.48.3).
            if (!EN_REVISION.equals(d.deEntrada())) return sinDestino("sin caja", salida);
            destino = Normalizacion.SIN_LOCALIZACION;
        } else {
            if (!vendible(caja, ubicaciones.get(caja))) return sinDestino(caja + " no es vendible", salida);
            destino = caja;
        }
        String grado = Normalizacion.gradoSinBateria(d.grado()).strip().toUpperCase(Locale.ROOT);
        if (EstadoMovil.NO_VENDIBLES.contains(grado)) return sinDestino("grado " + grado + " no es vendible", salida);
        return new Veredicto(Tipo.DEVOLVER, destino, null, salida);
    }

    /** La salida por devolucion del cliente (0.9.53), o null: la ultima venta deshecha de NSYS ({@code devoluciones}) sin ninguna
     *  venta despues, un descuento del bot {@code t} posterior a ella (o hasta {@link #MARGEN_ENTRADA} antes: la fecha del evento es la
     *  de la importacion), la fila de la venta deshecha (el IMEI se puso en ella antes de la devolucion, y NSYS registra la venta entre
     *  las dos: prueba de que esa venta se hizo y se deshizo) y ninguna fila con el IMEI puesto despues (seria una venta nueva). La
     *  salida va a la fila de la venta deshecha. */
    static Salida devolucionYDescuentoDespues(Datos d, LocalDateTime t) {
        LocalDateTime devolucion = d.devoluciones().stream().filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
        if (devolucion == null) return null;
        if (d.ventas().stream().anyMatch(v -> v != null && v.isAfter(devolucion))) return null;
        if (t.isBefore(devolucion.minus(MARGEN_ENTRADA))) return null;
        FilaConImei deshecha = null;
        for (FilaConImei f : d.filas()) {
            if (f.puestoEn() == null) continue;
            if (!f.puestoEn().isBefore(devolucion)) return null;
            if (deshecha == null || f.puestoEn().isAfter(deshecha.puestoEn())) deshecha = f;
        }
        if (deshecha == null) return null;
        LocalDateTime puesto = deshecha.puestoEn();
        if (d.ventas().stream().noneMatch(v -> v != null && v.isAfter(puesto) && v.isBefore(devolucion))) return null;
        return new Salida(deshecha.idFila(), devolucion, QUIEN_DEVOLUCION, SALIDA_DEVOLUCION);
    }

    /** Cuantos ERROR seguidos hay al final de la lista (en su orden). */
    public static int erroresSeguidosAlFinal(List<Paso> devueltos) {
        int n = 0;
        for (int i = devueltos.size() - 1; i >= 0 && ERROR.equals(devueltos.get(i).resultado()); i--) n++;
        return n;
    }

    /** Una caja de NSYS a la que se puede devolver: conocida por el ERP, cuenta como stock, no es «Pedidos realizados» ni de revisar. */
    static boolean vendible(String caja, UbicacionNsys ubicacion) {
        return !CAJAS_REVISAR.contains(caja) && ubicacion != null && EstadoMovil.de("Available", ubicacion) == EstadoMovil.STOCK;
    }

    private static Veredicto sinDestino(String motivo, Salida salida) {
        return new Veredicto(Tipo.SIN_DESTINO, null, motivo, salida);
    }
}
