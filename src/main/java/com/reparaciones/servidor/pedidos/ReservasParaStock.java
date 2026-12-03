package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.AvisoReserva;
import com.reparaciones.servidor.nsys.NsysDAO;
import com.reparaciones.servidor.nsys.ReservaMovil;
import com.reparaciones.servidor.nsys.ReservasDeStock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Las reservas vivas de Pedidos para Stock de teléfonos (1.1.0, spec «reservados con ayudas» parte 2), con el aviso de su fila (1.2.0). */
@Component
public class ReservasParaStock implements ReservasDeStock {

    private static final Logger log = LoggerFactory.getLogger(ReservasParaStock.class);

    private final FilasDAO dao;
    private final VistaFilas vistaFilas;

    public ReservasParaStock(FilasDAO dao, VistaFilas vistaFilas) {
        this.dao = dao;
        this.vistaFilas = vistaFilas;
    }

    /** Las reservas de ahora por IMEI ({@link NsysDAO#claveCruce}): las filas con IMEI reservado y sin IMEI picado; con un IMEI en dos
     *  filas (no deberia), la mas antigua. El aviso es el de la vista de Pedidos de esa fila. */
    @Override public Map<String, ReservaMovil> porClave() {
        List<FilaPedido> filas = new ArrayList<>();
        for (FilaPedido f : dao.conReservaOEsperando())
            if (f.imeiReservado() != null && !f.imeiReservado().isBlank() && (f.imei() == null || f.imei().isEmpty())) filas.add(f);
        filas.sort(Comparator.comparing(FilaPedido::reservadaEn, Comparator.nullsLast(Comparator.naturalOrder())).thenComparingInt(FilaPedido::id));
        // Si el aviso falla, el stock sigue: las reservas van sin color (aviso nulo).
        List<FilaVista> vistas = null;
        try {
            vistas = vistaFilas.vistasDe(filas);
        } catch (RuntimeException e) {
            log.warn("Stock: no se pudo calcular el aviso de las reservas; van sin color", e);
        }
        Map<String, ReservaMovil> r = new LinkedHashMap<>();
        for (int i = 0; i < filas.size(); i++) {
            FilaPedido f = filas.get(i);
            FilaVista v = vistas == null ? null : vistas.get(i);
            r.putIfAbsent(NsysDAO.claveCruce(f.imeiReservado()), reserva(f.canal() == null ? null : f.canal().name(), f.pedido(),
                    f.plataforma(), f.asociadaEn(), f.reservadaEn(), v == null ? null : v.nivel(), v == null ? null : v.motivo(), v == null ? null : v.detalle()));
        }
        return r;
    }

    /** Lo que se enseña de una reserva: en Amazon no hay cliente y el pedido solo vale asociado (como {@code pedidoVisible} de la
     *  web); en las webs y el Simulador el cliente es la PLATAFORMA de la fila (vacia: nulo). */
    static ReservaMovil reserva(String canal, String pedido, String plataforma, LocalDateTime asociadaEn, LocalDateTime desde,
                                String nivel, String motivo, DetalleAviso detalle) {
        AvisoReserva aviso = aviso(nivel, motivo, detalle);
        boolean amazon = "AMAZON".equals(canal) || "AMAZON_STOCKROOM".equals(canal);
        if (amazon) return new ReservaMovil(asociadaEn == null ? null : pedido, null, canal, desde, aviso);
        String cliente = plataforma == null || plataforma.isBlank() ? null : plataforma.strip();
        return new ReservaMovil(pedido, cliente, canal, desde, aviso);
    }

    /** El aviso de la fila: nulo sin nivel, o con OK sin motivo ni SIM/n/a/Ms (nada que colorear). */
    static AvisoReserva aviso(String nivel, String motivo, DetalleAviso d) {
        if (nivel == null) return null;
        boolean nada = motivo == null && (d == null || (d.sim() == null && !d.na() && !d.ms()));
        if (AvisoImei.OK.equals(nivel) && nada) return null;
        return new AvisoReserva(nivel, motivo, d == null ? null : d.sim(), d != null && d.na(), d != null && d.ms(), d == null ? null : d.dato());
    }
}
