package com.reparaciones.servidor.pedidos;

import java.util.Arrays;

/** Las marcas fijas de una fila de ShippyPro de Pedidos (columna MARCA de Pedido_fila). Como mucho una por fila. */
public enum Marca {
    ESPERA_STOCK, EN_REVISION, PENDIENTE_COLOR, CANCELADO;

    /** Si la fila esta cancelada («Cancelar móvil»): ese movil no sale, su IMEI queda libre, su reserva se suelta y el bot lo devuelve,
     *  tambien con la etiqueta impresa (pudo imprimirse por error, o ser la del resto del pedido). Quien cancela ya lo ha revisado
     *  (Imad, 22/12/2026). */
    public static boolean cancelada(String marca) {
        return CANCELADO.name().equals(marca);
    }

    /** {@code true} si el texto es exactamente el nombre de una de las cuatro marcas. */
    public static boolean valida(String texto) {
        return texto != null && Arrays.stream(values()).anyMatch(m -> m.name().equals(texto));
    }
}
