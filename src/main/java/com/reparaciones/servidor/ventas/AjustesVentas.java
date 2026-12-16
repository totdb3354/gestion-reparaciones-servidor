package com.reparaciones.servidor.ventas;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

@Component
public class AjustesVentas {
    private final boolean escribir;
    private final List<String> excluidos;
    private final String marketplace;
    private final String hoja;
    private final String pestana;

    public AjustesVentas(@Value("${ventas.simulador.escribir:false}") boolean escribir,
                         @Value("${ventas.simulador.excluidos:}") String excluidos,
                         @Value("${pedidos.simulador.cliente:}") String marketplace,
                         @Value("${pedidos.simulador.hoja:}") String hoja,
                         @Value("${pedidos.simulador.pestana:Registro actividad}") String pestana) {
        this.escribir = escribir && hoja != null && !hoja.isBlank();
        this.excluidos = Arrays.stream(excluidos.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        this.marketplace = marketplace == null ? "" : marketplace.strip();
        this.hoja = hoja;
        this.pestana = pestana;
    }

    public boolean escribir() { return escribir; }
    public List<String> excluidos() { return excluidos; }
    public String marketplace() { return marketplace; }
    public String hoja() { return hoja; }
    public String pestana() { return pestana; }
}
