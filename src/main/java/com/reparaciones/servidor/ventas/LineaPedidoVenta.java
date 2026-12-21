package com.reparaciones.servidor.ventas;

/** Una línea del formulario de un pedido del ERP: {@code idVFila} nulo = nueva; si no, la fila (Venta_fila) que ya tiene el pedido.
 *  Un móvil por {@code cantidad} son tantas filas (una por móvil); un complemento, una fila con esa cantidad. */
public record LineaPedidoVenta(Integer idVFila, String sku, Integer cantidad) {}
