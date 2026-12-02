package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.ReservaMovil;
import com.reparaciones.servidor.nsys.ReservasDeStock;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Map;

/** Las reservas vivas de Pedidos para Stock de teléfonos (1.1.0, spec «reservados con ayudas» parte 2). */
@Component
public class ReservasParaStock implements ReservasDeStock {

    private final FilasDAO dao;

    public ReservasParaStock(FilasDAO dao) {
        this.dao = dao;
    }

    @Override public Map<String, ReservaMovil> porClave() {
        return dao.reservasParaStock();
    }

    /** Lo que se enseña de una reserva: en Amazon no hay cliente y el pedido solo vale asociado (como {@code pedidoVisible} de la
     *  web); en las webs y el Simulador el cliente es la PLATAFORMA de la fila (vacia: nulo). */
    static ReservaMovil reserva(String canal, String pedido, String plataforma, LocalDateTime asociadaEn, LocalDateTime desde) {
        boolean amazon = "AMAZON".equals(canal) || "AMAZON_STOCKROOM".equals(canal);
        if (amazon) return new ReservaMovil(asociadaEn == null ? null : pedido, null, canal, desde);
        String cliente = plataforma == null || plataforma.isBlank() ? null : plataforma.strip();
        return new ReservaMovil(pedido, cliente, canal, desde);
    }
}
