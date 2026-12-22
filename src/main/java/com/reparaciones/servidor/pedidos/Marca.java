package com.reparaciones.servidor.pedidos;

import java.time.LocalDateTime;
import java.util.Arrays;

/** Las marcas fijas de una fila de ShippyPro de Pedidos (columna MARCA de Pedido_fila). Como mucho una por fila. */
public enum Marca {
    ESPERA_STOCK, EN_REVISION, PENDIENTE_COLOR, CANCELADO;

    /** Si la fila se cancelo («Cancelar móvil») y no consta su etiqueta impresa: ese movil no salio, su IMEI queda libre y su reserva se
     *  suelta. Con la etiqueta impresa, antes o despues de cancelar, pudo salir: la hora no basta para saber si era la del resto del
     *  pedido o si alguien lo envio sin quitar la cancelacion. Es la misma regla que las devoluciones del bot. */
    public static boolean canceladaSinSalir(String marca, LocalDateTime impresaEn) {
        return CANCELADO.name().equals(marca) && impresaEn == null;
    }

    /** {@code true} si el texto es exactamente el nombre de una de las cuatro marcas. */
    public static boolean valida(String texto) {
        return texto != null && Arrays.stream(values()).anyMatch(m -> m.name().equals(texto));
    }
}
