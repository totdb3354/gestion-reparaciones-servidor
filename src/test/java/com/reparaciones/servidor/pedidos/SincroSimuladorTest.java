package com.reparaciones.servidor.pedidos;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class SincroSimuladorTest {

    static final LocalDate HOY = LocalDate.of(2026, 11, 30);

    static SincroSimulador.Linea linea(int fila, String oid, String sku, String imei) {
        return new SincroSimulador.Linea(fila, oid, HOY, "Cli", sku, imei);
    }

    static FilaPedido viva(int id, String oid, String sku, int pos) {
        return new FilaPedido(id, HOY, "Cli", sku, null, oid, HOY, SincroSimulador.ORIGEN, Canal.SIMULADOR, pos, null, null, null, null);
    }

    static FilaPedido cerrada(int id, String oid, String sku, int pos, String imei) {
        return new FilaPedido(id, HOY, "Cli", sku, imei, oid, HOY, SincroSimulador.ORIGEN, Canal.SIMULADOR, pos, HOY.atStartOfDay(), null, null, null);
    }

    static FilaPedido conMarca(FilaPedido f, String marca, String nota) {
        return new FilaPedido(f.id(), f.fecha(), f.plataforma(), f.sku(), f.imei(), f.pedido(), f.fechaCompra(), f.origen(), f.canal(),
                f.posicion(), f.cerradaEn(), null, null, null, null, null, null, null, null, marca, nota, null, null);
    }

    @Test void pedidoNuevoEntraEnteroConSuOrdenYSoloLineasDeMovil() {
        var p = SincroSimulador.de(List.of(linea(10, "6572", "i15256AzulA", ""), linea(11, "6572", "i15256AzulA", "356001112223331"),
                linea(12, "6572", "GLS24", "")), List.of(), "cli", HOY, 14);
        assertEquals(List.of(1, 2), p.insertar().stream().map(FilaPedido::posicion).toList());
        assertNull(p.insertar().get(0).imei());
        assertEquals("356001112223331", p.insertar().get(1).imei());
        assertTrue(p.cerrar().isEmpty(), "las nuevas con IMEI las cierra LecturaSimulador al insertarlas");
    }
    @Test void pedidoSinNingunaLineaVaciaOAntiguoNoEntra() {
        assertTrue(SincroSimulador.de(List.of(linea(10, "1", "i15256AzulA", "356001112223331")), List.of(), "Cli", HOY, 14).insertar().isEmpty());
        var vieja = new SincroSimulador.Linea(10, "2", HOY.minusDays(15), "Cli", "i15256AzulA", "");
        assertTrue(SincroSimulador.de(List.of(vieja), List.of(), "Cli", HOY, 14).insertar().isEmpty());
    }
    @Test void otroClienteNoEntra() {
        assertTrue(SincroSimulador.de(List.of(new SincroSimulador.Linea(10, "3", HOY, "Otro", "i15256AzulA", "")), List.of(), "Cli", HOY, 14)
                .insertar().isEmpty());
    }
    @Test void imeiTecleadoEnElSimuladorCierraLaFilaConEseImei() {
        var p = SincroSimulador.de(List.of(linea(20, "6572", "i15256AzulA", "356001112223331")), List.of(viva(7, "6572", "i15256AzulA", 1)), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Cierre(7, "356001112223331")), p.cerrar());
    }
    @Test void unaLineaBorradaArribaNoDescuadraLasDeDebajo() {
        var p = SincroSimulador.de(List.of(linea(30, "6572", "i15256AzulA", ""), linea(31, "6572", "i15256RosaA", "")),
                List.of(viva(1, "6572", "i15256AzulA", 1), viva(2, "6572", "i15256AzulA", 2), viva(3, "6572", "i15256RosaA", 3)), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Cierre(2, null)), p.cerrar());
        assertTrue(p.insertar().isEmpty());
    }
    @Test void notaEnLaLEsUnaMarcaYSeQuitaAlVaciarse() {
        var conNota = SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "Otro color")), List.of(viva(9, "6572", "i15256AzulA", 1)), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Nota(9, "EN_REVISION", "Simulador: Otro color")), conNota.notas());
        FilaPedido marcada = conMarca(viva(9, "6572", "i15256AzulA", 1), "EN_REVISION", "Simulador: Otro color");
        assertTrue(SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "Otro color")), List.of(marcada), "Cli", HOY, 14).notas().isEmpty());
        assertEquals(List.of(new SincroSimulador.Nota(9, null, null)),
                SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "")), List.of(marcada), "Cli", HOY, 14).notas());
    }
    @Test void pedidoEnteroBorradoCierraSusVivas() {
        assertEquals(List.of(new SincroSimulador.Cierre(5, null)),
                SincroSimulador.de(List.of(), List.of(viva(5, "6500", "i15256AzulA", 1)), "Cli", HOY, 14).cerrar());
    }
    @Test void lineaAnadidaAUnPedidoQueYaExisteEntraDetras() {
        var p = SincroSimulador.de(List.of(linea(50, "6572", "i15256AzulA", ""), linea(51, "6572", "i15256AzulA", "")),
                List.of(viva(1, "6572", "i15256AzulA", 1), cerrada(2, "6572", "i14128AzulA", 2, "356001112223349")), "Cli", HOY, 14);
        assertEquals(List.of(3), p.insertar().stream().map(FilaPedido::posicion).toList());
    }
    @Test void cancelarEsLaMarcaCanceladoYRevEsEnRevision() {
        var p = SincroSimulador.de(List.of(linea(60, "6572", "i15256AzulA", "Cancelar"), linea(61, "6572", "i15256RosaA", "rev")),
                List.of(viva(1, "6572", "i15256AzulA", 1), viva(2, "6572", "i15256RosaA", 2)), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Nota(1, "CANCELADO", "Simulador: Cancelar"),
                new SincroSimulador.Nota(2, "EN_REVISION", "Simulador: rev")), p.notas());
        assertTrue(p.cerrar().isEmpty());
        assertTrue(SincroSimulador.esCancelacion(" NO "));
        assertFalse(SincroSimulador.esCancelacion("Otro color"));
    }
    @Test void elSimuladorMandaTambienSobreUnaFilaYaCerrada() {
        var cambiado = SincroSimulador.de(List.of(linea(70, "6572", "i15256AzulA", "356001112223380")),
                List.of(cerrada(4, "6572", "i15256AzulA", 1, "356001112223372")), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Correccion(4, "356001112223380")), cambiado.corregir());
        var vaciado = SincroSimulador.de(List.of(linea(70, "6572", "i15256AzulA", "")),
                List.of(cerrada(4, "6572", "i15256AzulA", 1, "356001112223372")), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Correccion(4, null)), vaciado.corregir());
        var igual = SincroSimulador.de(List.of(linea(70, "6572", "i15256AzulA", "356001112223372")),
                List.of(cerrada(4, "6572", "i15256AzulA", 1, "356001112223372")), "Cli", HOY, 14);
        assertTrue(igual.corregir().isEmpty());
    }
    @Test void esImeiSolo15Cifras() {
        assertTrue(SincroSimulador.esImei("356001112223331"));
        assertFalse(SincroSimulador.esImei("35938853083255"));
        assertFalse(SincroSimulador.esImei("Ofrecer A-"));
    }
}
