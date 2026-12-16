package com.reparaciones.servidor.service;

/**
 * 1.7.0 (spec 2026-12-14-cambiar-tipo-asignacion): por qué una asignación abierta NO puede cambiar de tipo
 * (reparación ↔ glass). Pura, sin BD: el DAO le pasa lo que lee con la fila bloqueada. Mismo orden y mismos textos que
 * {@code motivoNoCambiaTipo} de la web (asignaciones/cambioTipo.ts).
 */
public final class CambioTipo {

    private CambioTipo() {}

    public static final String POR_CERRAR = "Está «por cerrar»: el técnico ya lo dio por terminado.";
    public static final String SOLICITUD = "Tiene una solicitud de pieza pendiente. Resuélvela o recházala antes.";
    public static final String ENTREGADA = "La glass ya está entregada.";
    public static final String YA_HAY_GLASS = "Este móvil ya tiene una glass abierta.";
    public static final String YA_HAY_REPARACION = "Este móvil ya tiene una reparación abierta.";

    /**
     * Lo que decide, leído con la fila bloqueada.
     * @param solicitudesVivas filas de Reparacion_componente con ES_SOLICITUD = 1 y no rechazadas
     * @param glassEntregada   ENTREGADO_AT o ID_REP_ABRIR no nulos (solo cuenta si el origen es glass)
     * @param otraDelDestinoAbierta el móvil ya tiene abierta otra asignación del tipo de destino
     */
    public record Estado(TipoTrabajo origen, boolean porCerrar, int solicitudesVivas, boolean glassEntregada,
                         String idRepAnterior, boolean otraDelDestinoAbierta) {}

    /** {@code null} = se deja cambiar. Con varios motivos, gana el primero del orden de la spec. */
    public static String motivo(Estado e) {
        if (e.porCerrar()) return POR_CERRAR;
        if (e.solicitudesVivas() > 0) return SOLICITUD;
        if (e.origen() == TipoTrabajo.GLASS && e.glassEntregada()) return ENTREGADA;
        if (e.otraDelDestinoAbierta()) return e.origen() == TipoTrabajo.REPARACION ? YA_HAY_GLASS : YA_HAY_REPARACION;
        if (e.idRepAnterior() != null)
            return "Viene de una incidencia de " + e.idRepAnterior() + ": su tipo lo marca el trabajo original.";
        return null;
    }

    /** Prefijo del ID de una asignación abierta del tipo dado (el de {@code ReparacionDAO.nextId}). */
    public static String prefijo(TipoTrabajo t) {
        return switch (t) {
            case REPARACION -> "A";
            case GLASS -> "AG";
            case PULIDO -> throw new IllegalArgumentException("Un pulido no cambia de tipo");
        };
    }
}
