package com.reparaciones.servidor.pedidos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** La pasada del Simulador dentro de la vuelta de lectura: lee la pestana «Registro actividad», saca el plan de
 *  {@link SincroSimulador} y lo aplica a la base. Apagada por defecto. Nunca se registran ids de hoja, clientes ni IMEIs:
 *  solo clases de excepcion y cantidades. */
@Component
public class LecturaSimulador {

    private static final Logger log = LoggerFactory.getLogger(LecturaSimulador.class);
    static final String AVISO = "No se pudo leer el Simulador";
    static final String AVISO_IMEI_REPETIDO = "IMEI repetido en el Simulador";
    static final FormatoHoja FORMATO = new FormatoHoja(List.of("Order id", "Fecha", "Cliente", "SKU", "IMEI"), List.of());

    private final ClienteSheets sheets;
    private final FilasDAO dao;
    private final boolean activo;
    private final String hoja;
    private final String pestana;
    private final String cliente;
    private final int diasEntrada;
    private final int filas;

    public LecturaSimulador(ClienteSheets sheets, FilasDAO dao,
                            @Value("${pedidos.simulador.activo:false}") boolean activo,
                            @Value("${pedidos.simulador.hoja:}") String hoja,
                            @Value("${pedidos.simulador.pestana:Registro actividad}") String pestana,
                            @Value("${pedidos.simulador.cliente:}") String cliente,
                            @Value("${pedidos.simulador.dias-entrada:14}") int diasEntrada,
                            @Value("${pedidos.simulador.filas:5000}") int filas) {
        this.sheets = sheets;
        this.dao = dao;
        this.hoja = hoja;
        this.pestana = pestana;
        this.cliente = cliente;
        this.diasEntrada = diasEntrada;
        this.filas = filas;
        this.activo = activo && hoja != null && !hoja.isBlank() && cliente != null && !cliente.isBlank();
        log.info("Pedidos: lectura del Simulador {}", this.activo ? "activada" : "apagada");
    }

    /** Lee, planifica y aplica. Devuelve null si fue bien o esta apagada; el texto del aviso si fallo (la vuelta sigue). */
    public String pasada(LocalDateTime ahora) {
        if (!activo) return null;
        List<SincroSimulador.Linea> lineas = new ArrayList<>();
        try {
            TablaHoja t = sheets.leerUltimas(hoja, pestana, FORMATO, filas);
            for (TablaHoja.Fila f : t.filas()) lineas.add(linea(t, f));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AVISO;
        } catch (IOException | RuntimeException e) {
            log.warn("Pedidos: no se pudo leer el Simulador: {}", e.getClass().getSimpleName());
            return AVISO;
        }
        try {
            return aplicar(lineas, ahora);
        } catch (RuntimeException e) {
            log.warn("Pedidos: no se pudo aplicar el Simulador: {}", e.getClass().getSimpleName());
            return AVISO;
        }
    }

    private static SincroSimulador.Linea linea(TablaHoja t, TablaHoja.Fila f) {
        // TablaHoja.texto ya da un numero entero sin decimales ni notacion cientifica (356001112223331.0 -> «356001112223331»)
        String imeiTexto = Objects.requireNonNullElse(TablaHoja.texto(t.celda(f, "IMEI")), "");
        LocalDateTime fecha = TablaHoja.fecha(t.celda(f, "Fecha"));
        return new SincroSimulador.Linea(f.numero(), TablaHoja.texto(t.celda(f, "Order id")),
                fecha == null ? null : fecha.toLocalDate(), TablaHoja.texto(t.celda(f, "Cliente")),
                TablaHoja.texto(t.celda(f, "SKU")), imeiTexto);
    }

    private String aplicar(List<SincroSimulador.Linea> lineas, LocalDateTime ahora) {
        Set<String> pedidos = new LinkedHashSet<>();
        for (SincroSimulador.Linea l : lineas)
            if (l.orderId() != null && !l.orderId().isBlank()) pedidos.add(l.orderId().strip());
        SincroSimulador.Plan plan = SincroSimulador.de(lineas, dao.deSimulador(pedidos), cliente, ahora.toLocalDate(), diasEntrada);
        List<String> avisos = new ArrayList<>();

        // 1. Filas nuevas SIN IMEI (SQL_INSERTAR lo escribiria antes de poder comprobar si esta repetido);
        // 2. las que traen IMEI o marca se completan despues, con la comprobacion hecha.
        if (!plan.insertar().isEmpty()) {
            dao.insertar(plan.insertar().stream().map(LecturaSimulador::sinImei).toList());
            Set<String> nuevos = new LinkedHashSet<>();
            for (FilaPedido f : plan.insertar()) nuevos.add(f.pedido());
            Map<String, Integer> ids = new HashMap<>();
            for (FilaPedido f : dao.deSimulador(nuevos)) ids.putIfAbsent(f.pedido() + "#" + f.posicion(), f.id());
            for (FilaPedido f : plan.insertar()) {
                Integer id = ids.get(f.pedido() + "#" + f.posicion());
                if (id == null) continue;
                // la primera con un IMEI ya esta guardada cuando se comprueba la segunda: la repetida se rechaza
                if (f.imei() != null && !f.imei().isBlank() && imeiLibre(f.imei(), id, avisos))
                    dao.cerrarSimulador(id, f.imei(), ahora);
                if (f.marca() != null) dao.notaSimulador(id, f.marca(), f.marcaNota(), ahora);
            }
        }
        // 3. Primero se sueltan los IMEI (uno que cambio de linea) y despues se ponen.
        for (Integer id : plan.quitarImei()) dao.quitarImeiSimulador(id, ahora);
        Set<Integer> rechazadas = new HashSet<>();
        for (SincroSimulador.Correccion c : plan.corregir()) {
            if (c.imei() == null || imeiLibre(c.imei(), c.idFila(), avisos)) dao.corregirSimulador(c.idFila(), c.imei(), ahora);
            else rechazadas.add(c.idFila());
        }
        // 4. Cierres.
        for (SincroSimulador.Cierre c : plan.cerrar()) {
            if (c.imei() == null || imeiLibre(c.imei(), c.idFila(), avisos)) dao.cerrarSimulador(c.idFila(), c.imei(), ahora);
            else rechazadas.add(c.idFila());
        }
        // 5. Notas, al final. La que quita la marca y iba con un cierre rechazado se salta: la fila sigue abierta.
        for (SincroSimulador.Nota n : plan.notas()) {
            if (n.marca() == null && rechazadas.contains(n.idFila())) continue;
            dao.notaSimulador(n.idFila(), n.marca(), n.nota(), ahora);
        }
        return avisos.isEmpty() ? null : String.join("; ", avisos);
    }

    /** La misma fila sin IMEI, para insertarla sin comprobar nada todavia. */
    private static FilaPedido sinImei(FilaPedido f) {
        return new FilaPedido(f.id(), f.fecha(), f.plataforma(), f.sku(), null, f.pedido(), f.fechaCompra(), f.origen(),
                f.canal(), f.posicion(), f.cerradaEn(), f.envioFecha(), f.transportista(), f.seguimiento(), f.reabiertaEn(),
                f.envioId(), f.impresaEn(), f.faltaEnviarEn(), f.sincronizadaEn(), f.marca(), f.marcaNota(), f.marcaEn(),
                f.marcaPor(), f.asociadaEn(), f.asociadaOrigen(), f.validadaImei(), f.validadaEn(), f.validadaPor(),
                f.fechaSalida(), f.pais(), f.imeiReservado(), f.reservadaEn(), f.sinStockEn());
    }

    /** false (y aviso) si otra fila del Simulador ya tiene ese IMEI; el IMEI no va al registro. */
    private boolean imeiLibre(String imei, int idFila, List<String> avisos) {
        if (!dao.imeiEnOtraFilaSimulador(imei, idFila)) return true;
        log.warn("Pedidos: IMEI repetido en el Simulador, no se pone en la fila {}", idFila);
        if (!avisos.contains(AVISO_IMEI_REPETIDO)) avisos.add(AVISO_IMEI_REPETIDO);
        return false;
    }
}
