package com.reparaciones.servidor.nsys;

import java.util.Map;

/** Las reservas de IMEI de Pedidos que enseña el stock (1.1.0), por {@link NsysDAO#claveCruce}. Es una interfaz para que nsys no
 *  dependa de pedidos: la implementa {@code pedidos.ReservasParaStock}. */
@FunctionalInterface
public interface ReservasDeStock {
    Map<String, ReservaMovil> porClave();
}
