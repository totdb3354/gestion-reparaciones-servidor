package com.reparaciones.servidor.pedidos;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SincroSimuladorTest {

    static final LocalDate HOY = LocalDate.of(2026, 11, 30);

    static SincroSimulador.Linea linea(int fila, String oid, String sku, String imei) {
        return new SincroSimulador.Linea(fila, oid, HOY, "Cli", sku, imei);
    }

    static SincroSimulador.Linea anulada(int fila, String oid, String sku, String imei) {
        return new SincroSimulador.Linea(fila, oid, HOY, "Cli", sku, imei, "cancelado");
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

    static FilaPedido vivaConImei(int id, String oid, String sku, int pos, String imei) {
        return new FilaPedido(id, HOY, "Cli", sku, imei, oid, HOY, SincroSimulador.ORIGEN, Canal.SIMULADOR, pos, null, null, null, null);
    }

    /** C1 (fase 2): el IMEI picado en el ERP en una fila viva se empareja con la linea que lo tiene, sea cual sea su orden; la otra
     *  linea del mismo SKU sigue con su fila y no se cierra con el IMEI de la primera. */
    @Test void unaVivaConImeiDelErpSeEmparejaConLaLineaDeEseImei() {
        String x = "359000000000011";
        var primera = SincroSimulador.de(List.of(linea(100, "6605", "i13-128-A", x), linea(101, "6605", "i13-128-A", "")),
                List.of(vivaConImei(1, "6605", "i13-128-A", 1, x), viva(2, "6605", "i13-128-A", 2)), "Cli", HOY, 14);
        assertEquals(Map.of(100, 1, 101, 2), primera.emparejadas());
        assertEquals(List.of(new SincroSimulador.Cierre(1, x)), primera.cerrar());
        assertTrue(primera.insertar().isEmpty());

        var segunda = SincroSimulador.de(List.of(linea(100, "6605", "i13-128-A", ""), linea(101, "6605", "i13-128-A", x)),
                List.of(viva(1, "6605", "i13-128-A", 1), vivaConImei(2, "6605", "i13-128-A", 2, x)), "Cli", HOY, 14);
        assertEquals(Map.of(100, 1, 101, 2), segunda.emparejadas());
        assertEquals(List.of(new SincroSimulador.Cierre(2, x)), segunda.cerrar());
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
    @Test void textoEnLaLCuentaComoVaciaYSeQuitaLaMarcaViejaDeTexto() {
        var sinMarca = SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "Otro color")), List.of(viva(9, "6572", "i15256AzulA", 1)), "Cli", HOY, 14);
        assertTrue(vacio(sinMarca), sinMarca.toString());
        FilaPedido marcada = conMarca(viva(9, "6572", "i15256AzulA", 1), "EN_REVISION", "Simulador: rev");
        assertEquals(List.of(new SincroSimulador.Nota(9, null, null)),
                SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "rev")), List.of(marcada), "Cli", HOY, 14).notas());
        assertEquals(List.of(new SincroSimulador.Nota(9, null, null)),
                SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "")), List.of(marcada), "Cli", HOY, 14).notas());
    }
    @Test void laMarcaDeImeiRepetidoSeQuitaSoloSiLaLYaNoTieneElImei() {
        FilaPedido repetida = conMarca(viva(9, "6572", "i15256AzulA", 1), "EN_REVISION", "Simulador: IMEI repetido");
        var p = SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "356001112223331")), List.of(repetida), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Cierre(9, "356001112223331")), p.cerrar());
    }
    @Test void pedidoNuevoConTextoEntraComoPendienteSinMarca() {
        var p = SincroSimulador.de(List.of(linea(10, "6572", "i15256AzulA", "rev")), List.of(), "Cli", HOY, 14);
        assertEquals(1, p.insertar().size());
        assertNull(p.insertar().get(0).marca());
        assertNull(p.insertar().get(0).marcaNota());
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
    @Test void cancelarEsLaMarcaCanceladoYElOtroTextoNoMarcaNada() {
        var p = SincroSimulador.de(List.of(linea(60, "6572", "i15256AzulA", "Cancelar"), linea(61, "6572", "i15256RosaA", "rev")),
                List.of(viva(1, "6572", "i15256AzulA", 1), viva(2, "6572", "i15256RosaA", 2)), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Nota(1, "CANCELADO", "Simulador: Cancelar")), p.notas());
        assertTrue(p.cerrar().isEmpty());
        for (String t : List.of("Cancelar", " NO ", "no se envía", "Anulado", "cancelada", "no", "Anular", "No hay", "cancelado", "CANCELADO", "Cancelado."))
            assertTrue(SincroSimulador.esCancelacion(t), t);
        for (String t : List.of("nota", "nos debe 10", "nd", "rev", "otro color", "", "  "))
            assertFalse(SincroSimulador.esCancelacion(t), t);
        assertFalse(SincroSimulador.esCancelacion(null));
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
    @Test void unaMarcaPuestaAManoNoLaTocaElSimulador() {
        FilaPedido aMano = conMarca(viva(9, "6572", "i15256AzulA", 1), "CANCELADO", "a mano");
        assertTrue(SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "rev")), List.of(aMano), "Cli", HOY, 14).notas().isEmpty());
        assertTrue(SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "")), List.of(aMano), "Cli", HOY, 14).notas().isEmpty());
    }
    @Test void unaLineaCerradaBorradaEnElSheetSoloQuitaSuImei() {
        var p = SincroSimulador.de(List.of(linea(80, "6572", "i15256AzulA", "356001112223331"), linea(81, "6572", "i15256AzulA", "356001112223349")),
                List.of(cerrada(1, "6572", "i15256AzulA", 1, "356001112223331"), cerrada(2, "6572", "i15256AzulA", 2, "356001112223380"),
                        cerrada(3, "6572", "i15256AzulA", 3, "356001112223349")), "Cli", HOY, 14);
        assertEquals(List.of(2), p.quitarImei());
        assertTrue(p.corregir().isEmpty());
        assertTrue(p.cerrar().isEmpty());
        assertTrue(p.insertar().isEmpty());
    }
    @Test void lasCerradasSinImeiNoSeEmparejan() {
        // pos1 se borro antes (cerrada sin IMEI); en el Sheet hay ahora dos AzulA vacias.
        var p = SincroSimulador.de(List.of(linea(90, "6572", "i15256AzulA", ""), linea(91, "6572", "i15256AzulA", "")),
                List.of(cerrada(1, "6572", "i15256AzulA", 1, null), viva(2, "6572", "i15256AzulA", 2)), "Cli", HOY, 14);
        assertEquals(List.of(3), p.insertar().stream().map(FilaPedido::posicion).toList());
        assertTrue(p.cerrar().isEmpty());
        assertTrue(p.notas().isEmpty());
        assertTrue(p.corregir().isEmpty());
        assertTrue(p.quitarImei().isEmpty());
    }
    @Test void otroImeiEnElSitioDeUnaCerradaLaCorrige() {
        var p = SincroSimulador.de(List.of(linea(80, "6572", "i15256AzulA", "356001112223331"), linea(81, "6572", "i15256AzulA", "356001112223398")),
                List.of(cerrada(1, "6572", "i15256AzulA", 1, "356001112223331"), cerrada(2, "6572", "i15256AzulA", 2, "356001112223380")),
                "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Correccion(2, "356001112223398")), p.corregir());
        assertTrue(p.quitarImei().isEmpty());
    }
    @Test void alCerrarConImeiSeQuitaLaMarcaDelSimulador() {
        FilaPedido marcada = conMarca(viva(9, "6572", "i15256AzulA", 1), "EN_REVISION", "Simulador: rev");
        var p = SincroSimulador.de(List.of(linea(40, "6572", "i15256AzulA", "356001112223331")), List.of(marcada), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Cierre(9, "356001112223331")), p.cerrar());
        assertEquals(List.of(new SincroSimulador.Nota(9, null, null)), p.notas());
    }
    @Test void elSkuSeComparaSinMayusculas() {
        var p = SincroSimulador.de(List.of(linea(20, "6572", "I15256azula", "")), List.of(viva(7, "6572", "i15256AzulA", 1)), "Cli", HOY, 14);
        assertTrue(p.insertar().isEmpty());
        assertTrue(p.cerrar().isEmpty());
    }
    @Test void sinClienteElPlanVaVacio() {
        var p = SincroSimulador.de(List.of(linea(20, "6572", "i15256AzulA", "")), List.of(viva(5, "6500", "i15256AzulA", 1)), " ", HOY, 14);
        assertTrue(p.insertar().isEmpty() && p.cerrar().isEmpty() && p.notas().isEmpty() && p.corregir().isEmpty() && p.quitarImei().isEmpty());
        assertTrue(SincroSimulador.de(List.of(), List.of(viva(5, "6500", "i15256AzulA", 1)), null, HOY, 14).cerrar().isEmpty());
    }
    @Test void aplicarElPlanYVolverALeerNoCambiaNada() {
        var lineas = List.of(linea(10, "6572", "i15256AzulA", ""), linea(11, "6572", "i15256AzulA", "356001112223331"),
                linea(12, "6572", "i15256RosaA", "rev"), linea(13, "6572", "i14128AzulA", "cancelar"),
                linea(14, "6572", "i14128RosaA", "otro color"));
        var p = SincroSimulador.de(lineas, List.of(), "Cli", HOY, 14);
        assertEquals(5, p.insertar().size());
        // Se aplica como lo hace LecturaSimulador: inserta (con su id), cierra las que traen IMEI y pone la marca que traen.
        List<FilaPedido> erp = new ArrayList<>();
        int id = 100;
        for (FilaPedido f : p.insertar()) {
            FilaPedido nueva = f.imei() != null ? cerrada(++id, f.pedido(), f.sku(), f.posicion(), f.imei()) : viva(++id, f.pedido(), f.sku(), f.posicion());
            erp.add(f.marca() != null ? conMarca(nueva, f.marca(), f.marcaNota()) : nueva);
        }
        var otra = SincroSimulador.de(lineas, erp, "Cli", HOY, 14);
        assertTrue(vacio(otra));
    }
    @Test void esImeiSolo15Cifras() {
        assertTrue(SincroSimulador.esImei("356001112223331"));
        assertFalse(SincroSimulador.esImei("35938853083255"));
        assertFalse(SincroSimulador.esImei("Ofrecer A-"));
    }
    // ---------------------------------------------------------------- ventana de lectura (solo las ultimas filas)

    static FilaPedido vivaDel(int id, String oid, LocalDate fecha) {
        return new FilaPedido(id, fecha, "Cli", "i15256AzulA", null, oid, fecha, SincroSimulador.ORIGEN, Canal.SIMULADOR, 1, null, null, null, null);
    }

    static FilaPedido cerradaDel(int id, String oid, LocalDate fecha, String imei) {
        return new FilaPedido(id, fecha, "Cli", "i15256AzulA", imei, oid, fecha, SincroSimulador.ORIGEN, Canal.SIMULADOR, 1,
                fecha.atStartOfDay(), null, null, null);
    }

    static boolean vacio(SincroSimulador.Plan p) {
        return p.insertar().isEmpty() && p.cerrar().isEmpty() && p.notas().isEmpty() && p.corregir().isEmpty() && p.quitarImei().isEmpty();
    }

    @Test void unPedidoCortadoPorLaVentanaNoProduceNada() {
        // la primera fila leida (100) es de 6572: sus otras lineas pueden estar por encima, fuera de lo leido
        var lineas = List.of(linea(100, "6572", "GLS24", ""), linea(101, "6572", "i15256AzulA", "rev"));
        var erp = List.of(viva(1, "6572", "i15256AzulA", 1), viva(2, "6572", "i15256AzulA", 2),
                cerrada(3, "6572", "i15256AzulA", 3, "356001112223331"));
        assertTrue(vacio(SincroSimulador.de(lineas, erp, "Cli", HOY, 14, 100, HOY.minusDays(3))));
        // un pedido nuevo cortado tampoco entra; el de debajo si
        var p = SincroSimulador.de(List.of(linea(100, "6580", "i15256AzulA", ""), linea(101, "6581", "i15256AzulA", "")),
                List.of(), "Cli", HOY, 14, 100, HOY.minusDays(3));
        assertEquals(List.of("6581"), p.insertar().stream().map(FilaPedido::pedido).toList());
    }

    @Test void unPedidoQueYaNoSaleSoloSeTocaSiEsMasNuevoQueLoMasAntiguoLeido() {
        LocalDate masAntigua = HOY.minusDays(5);
        var lineas = List.of(linea(200, "6000", "i15256AzulA", ""), linea(201, "6572", "i15256AzulA", ""));
        var erp = List.of(viva(1, "6572", "i15256AzulA", 1),
                vivaDel(5, "6500", HOY.minusDays(10)),                         // fuera de la ventana: no se toca
                vivaDel(6, "6501", masAntigua),                                // el mismo dia que lo mas antiguo: puede estar fuera
                vivaDel(7, "6502", HOY.minusDays(2)),                          // deberia estar dentro: se cierra
                cerradaDel(8, "6503", HOY.minusDays(10), "356001112223331"),   // fuera: conserva su IMEI
                cerradaDel(9, "6504", HOY.minusDays(1), "356001112223349"));   // dentro: se le quita
        var p = SincroSimulador.de(lineas, erp, "Cli", HOY, 14, 200, masAntigua);
        assertEquals(List.of(new SincroSimulador.Cierre(7, null)), p.cerrar());
        assertEquals(List.of(9), p.quitarImei());
        // sin ninguna fecha leida no se sabe que entra en la ventana: no se toca ningun pedido ausente
        var sinFecha = SincroSimulador.de(lineas, erp, "Cli", HOY, 14, 200, null);
        assertTrue(sinFecha.cerrar().isEmpty() && sinFecha.quitarImei().isEmpty());
    }

    @Test void conLaHojaEnteraSeCierraTodoLoQueFalta() {
        var p = SincroSimulador.de(List.of(), List.of(vivaDel(5, "6500", HOY.minusDays(100))), "Cli", HOY, 14, 0, LocalDate.MIN);
        assertEquals(List.of(new SincroSimulador.Cierre(5, null)), p.cerrar());
    }

    // ---------------------------------------------------------------- emparejar: IMEI con cerradas, vacias con vivas

    @Test void borrarUnaLineaCerradaNoReabreLaCerradaNiCierraLaViva() {
        // pos1 cerrada con un IMEI cuya linea se borro; queda la linea vacia de la viva pos2
        var p = SincroSimulador.de(List.of(linea(10, "6572", "i15256AzulA", "")),
                List.of(cerrada(1, "6572", "i15256AzulA", 1, "356001112223331"), viva(2, "6572", "i15256AzulA", 2)), "Cli", HOY, 14);
        assertTrue(p.cerrar().isEmpty(), p.toString());
        assertTrue(p.corregir().isEmpty(), p.toString());
        assertEquals(List.of(1), p.quitarImei());
    }

    @Test void unImeiCambiadoVaALaCerradaAunqueHayaUnaVivaAntes() {
        // pos1 viva borrada en el Sheet; en la linea de la cerrada pos2 cambian el IMEI
        var p = SincroSimulador.de(List.of(linea(10, "6572", "i15256AzulA", "356001112223398")),
                List.of(viva(1, "6572", "i15256AzulA", 1), cerrada(2, "6572", "i15256AzulA", 2, "356001112223380")), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Correccion(2, "356001112223398")), p.corregir());
        assertEquals(List.of(new SincroSimulador.Cierre(1, null)), p.cerrar());
        assertTrue(p.quitarImei().isEmpty());
    }

    @Test void sobranLineasConImeiYVivas() {
        // dos lineas con IMEI nuevos, una cerrada (IMEI distinto) y una viva: una corrige la cerrada y la otra cierra la viva
        var p = SincroSimulador.de(List.of(linea(10, "6572", "i15256AzulA", "356001112223398"), linea(11, "6572", "i15256AzulA", "356001112223399")),
                List.of(viva(1, "6572", "i15256AzulA", 1), cerrada(2, "6572", "i15256AzulA", 2, "356001112223380")), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Correccion(2, "356001112223398")), p.corregir());
        assertEquals(List.of(new SincroSimulador.Cierre(1, "356001112223399")), p.cerrar());
    }

    @Test void laMCanceladaCierraLaVivaComoSiLaLineaNoEstuviera() {
        var p = SincroSimulador.de(List.of(linea(10, "6582", "i15256AzulA", ""), anulada(11, "6582", "i14128NegroA", "")),
                List.of(viva(1, "6582", "i15256AzulA", 1), viva(2, "6582", "i14128NegroA", 2)), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Cierre(2, null)), p.cerrar());
        assertTrue(p.notas().isEmpty());
        assertTrue(p.insertar().isEmpty());
    }

    @Test void laMCanceladaQuitaElImeiDeLaCerradaAunqueLaLLoTenga() {
        var p = SincroSimulador.de(List.of(anulada(10, "6582", "i15256AzulA", "356001112223331")),
                List.of(cerrada(1, "6582", "i15256AzulA", 1, "356001112223331")), "Cli", HOY, 14);
        assertEquals(List.of(1), p.quitarImei());
        assertTrue(p.corregir().isEmpty());
        assertTrue(p.insertar().isEmpty());
    }

    @Test void unPedidoConTodasSusLineasCanceladasEnLaMSigueContandoComoPresente() {
        // Ventana: primera fila 9 (pedido 6500 cortado) y fecha más antigua HOY. Si 6582 se diera por ausente, sus filas (de HOY,
        // no posteriores) no se tocarían; como sigue presente, se miran.
        var p = SincroSimulador.de(
                List.of(linea(9, "6500", "i13128AzulA", ""), anulada(10, "6582", "i15256AzulA", "356001112223331"),
                        anulada(11, "6582", "i15256AzulA", "")),
                List.of(viva(5, "6500", "i13128AzulA", 1), cerrada(1, "6582", "i15256AzulA", 1, "356001112223331"),
                        viva(2, "6582", "i15256AzulA", 2)),
                "Cli", HOY, 14, 9, HOY);
        assertEquals(List.of(new SincroSimulador.Cierre(2, null)), p.cerrar());
        assertEquals(List.of(1), p.quitarImei());
    }

    @Test void unPedidoNuevoConTodasSusLineasCanceladasEnLaMNoEntra() {
        assertTrue(SincroSimulador.de(List.of(anulada(10, "6590", "i15256AzulA", "")), List.of(), "Cli", HOY, 14).insertar().isEmpty());
    }

    @Test void deDosLineasDelMismoSkuCanceladaUnaEnLaMSeCierraUnaSolaFila() {
        var p = SincroSimulador.de(List.of(anulada(10, "6388", "i13256BlancoA100", ""), linea(11, "6388", "i13256BlancoA100", "")),
                List.of(viva(1, "6388", "i13256BlancoA100", 1), viva(2, "6388", "i13256BlancoA100", 2)), "Cli", HOY, 14);
        assertEquals(List.of(new SincroSimulador.Cierre(2, null)), p.cerrar());
    }

    @Test void laMConOkUOtroTextoNoCambiaNada() {
        var p = SincroSimulador.de(
                List.of(new SincroSimulador.Linea(10, "6582", HOY, "Cli", "i15256AzulA", "356001112223331", "OK"),
                        new SincroSimulador.Linea(11, "6582", HOY, "Cli", "i14128NegroA", "", "rectificar")),
                List.of(cerrada(1, "6582", "i15256AzulA", 1, "356001112223331"), viva(2, "6582", "i14128NegroA", 2)), "Cli", HOY, 14);
        assertTrue(p.cerrar().isEmpty());
        assertTrue(p.quitarImei().isEmpty());
        assertTrue(p.corregir().isEmpty());
        assertTrue(p.insertar().isEmpty());
        assertTrue(p.notas().isEmpty());
    }

    @Test void laMQueVuelveAVaciaTrasAplicarseEntraComoFilaNueva() {
        // Test de caracterización: también pasa sin la 1.3.0.
        // La fila 2 ya se cerró sin IMEI por la M; ahora la M está vacía otra vez: las cerradas sin IMEI no se emparejan.
        var p = SincroSimulador.de(List.of(linea(10, "6582", "i15256AzulA", "")),
                List.of(cerrada(2, "6582", "i15256AzulA", 1, null)), "Cli", HOY, 14);
        assertEquals(1, p.insertar().size());
        assertEquals(2, p.insertar().get(0).posicion());
        assertTrue(p.cerrar().isEmpty());
    }

    @Test void enLaMSoloCuentaLoQueEmpiezaPorCancel() {
        for (String m : new String[]{"Cancelado", "CANCELADA", " cancelar "})
            assertTrue(new SincroSimulador.Linea(1, "1", HOY, "Cli", "i15", "", m).anuladaEnM(), m);
        for (String m : new String[]{"no confirmado", "NO", "No procede", "anulado", "OK", "", null})
            assertFalse(new SincroSimulador.Linea(1, "1", HOY, "Cli", "i15", "", m).anuladaEnM(), String.valueOf(m));
        assertFalse(linea(1, "1", "i15", "").anuladaEnM());
    }

    @Test void unaLineaCanceladaEnLaMEnLaPrimeraFilaLeidaDejaSuPedidoCortado() {
        var p = SincroSimulador.de(List.of(anulada(9, "6582", "i15256AzulA", ""), linea(10, "6582", "i14128NegroA", "")),
                List.of(viva(1, "6582", "i15256AzulA", 1), viva(2, "6582", "i14128NegroA", 2)), "Cli", HOY, 14, 9, HOY);
        assertTrue(p.cerrar().isEmpty());
        assertTrue(p.quitarImei().isEmpty());
        assertTrue(p.insertar().isEmpty());
        assertTrue(p.notas().isEmpty());
        assertTrue(p.corregir().isEmpty());
    }

    @Test void unaLineaDeOtroClienteCanceladaEnLaMNoHaceNada() {
        var p = SincroSimulador.de(List.of(new SincroSimulador.Linea(10, "6600", HOY, "Otro", "i15256AzulA", "", "cancelado")),
                List.of(), "Cli", HOY, 14);
        assertTrue(p.cerrar().isEmpty());
        assertTrue(p.quitarImei().isEmpty());
        assertTrue(p.insertar().isEmpty());
        assertTrue(p.notas().isEmpty());
        assertTrue(p.corregir().isEmpty());
    }

    @Test void conTodosMenosEntranLosPedidosDeVariosClientesYNoLosExcluidos() {
        LocalDate hoy = LocalDate.of(2026, 12, 14);
        List<SincroSimulador.Linea> lineas = List.of(
                new SincroSimulador.Linea(10, "6605", hoy, "Marketplace B2B SL", "i14esim128RojoA100", ""),
                new SincroSimulador.Linea(11, "6606", hoy, "Cliente Uno SL", "i15esim512VerdeA", ""),
                new SincroSimulador.Linea(12, "6607", hoy, "Reventa BV", "i13128RosaA100", "359000000000001"));
        SincroSimulador.Plan p = SincroSimulador.de(lineas, List.of(),
                SincroSimulador.FiltroClientes.todosMenos(List.of(" reventa bv ")), hoy, 14, 0, LocalDate.MIN);
        assertEquals(List.of("6605", "6606"), p.insertar().stream().map(FilaPedido::pedido).toList());
        assertEquals(Map.of("6605#1", 10, "6606#1", 11), p.filaDeNueva());
    }

    @Test void elPlanDiceQueFilaDeLaHojaQuedoConQueFila() {
        LocalDate hoy = LocalDate.of(2026, 12, 14);
        FilaPedido viva = new FilaPedido(7, hoy, "Cliente Uno SL", "i14esim128RojoA100", null, "6606", hoy,
                SincroSimulador.ORIGEN, Canal.SIMULADOR, 1, null);
        FilaPedido cerrada = new FilaPedido(8, hoy, "Cliente Uno SL", "i14esim128RojoA100", "359000000000002", "6606", hoy,
                SincroSimulador.ORIGEN, Canal.SIMULADOR, 2, LocalDateTime.of(2026, 12, 14, 9, 0));
        List<SincroSimulador.Linea> lineas = List.of(
                new SincroSimulador.Linea(20, "6606", hoy, "Cliente Uno SL", "i14esim128RojoA100", "Llega 29"),
                new SincroSimulador.Linea(21, "6606", hoy, "Cliente Uno SL", "i14esim128RojoA100", "359000000000002"));
        SincroSimulador.Plan p = SincroSimulador.de(lineas, List.of(viva, cerrada),
                SincroSimulador.FiltroClientes.todosMenos(List.of()), hoy, 14, 0, LocalDate.MIN);
        assertEquals(Map.of(20, 7, 21, 8), p.emparejadas());
    }

    @Test void conUnSoloClienteSigueComoAntes() {
        LocalDate hoy = LocalDate.of(2026, 12, 14);
        List<SincroSimulador.Linea> lineas = List.of(
                new SincroSimulador.Linea(10, "6605", hoy, "Marketplace B2B SL", "i14esim128RojoA100", ""),
                new SincroSimulador.Linea(11, "6606", hoy, "Cliente Uno SL", "i15esim512VerdeA", ""));
        assertEquals(List.of("6605"), SincroSimulador.de(lineas, List.of(), "Marketplace B2B SL", hoy, 14)
                .insertar().stream().map(FilaPedido::pedido).toList());
    }

    // ---- Entrega 2: filas del ERP (marca oculta en la hoja y lineas por crear) ----

    static final String SKU = "i13-128-A";

    /** Plan con la hoja entera y las filas del ERP dadas. */
    static SincroSimulador.Plan conErp(List<SincroSimulador.Linea> lineas, List<FilaPedido> existentes, Map<Integer, Integer> marcadas,
                                       Set<Integer> ambiguas, Set<Integer> protegidas) {
        return SincroSimulador.de(lineas, existentes, SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN,
                new SincroSimulador.DelErp(marcadas, ambiguas, protegidas));
    }

    /** Dos lineas del mismo SKU: la huella las emparejaria en orden (100-1, 101-2); la marca dice lo contrario y manda ella. */
    @Test void unaFilaConMarcaSeEmparejaConSuIdAunqueLaHuellaDigaOtra() {
        List<SincroSimulador.Linea> lineas = List.of(linea(100, "7001", SKU, "cancelado"), linea(101, "7001", SKU, ""));
        List<FilaPedido> erp = List.of(viva(1, "7001", SKU, 1), viva(2, "7001", SKU, 2));
        var porHuella = SincroSimulador.de(lineas, erp, "Cli", HOY, 14);
        assertEquals(Map.of(100, 1, 101, 2), porHuella.emparejadas());

        var porMarca = SincroSimulador.de(lineas, erp, SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN,
                Map.of(100, 2, 101, 1), Set.of());
        assertEquals(Map.of(100, 2, 101, 1), porMarca.emparejadas());
        assertEquals(List.of(new SincroSimulador.Nota(2, "CANCELADO", "Simulador: cancelado")), porMarca.notas());
        assertTrue(porMarca.cerrar().isEmpty() && porMarca.insertar().isEmpty() && porMarca.quitarImei().isEmpty(), porMarca.toString());
    }

    /** Con marca se empareja tambien con una cerrada con IMEI (y manda la L), aunque el SKU de la hoja ya no sea el mismo. */
    @Test void conMarcaSeEmparejaConUnaCerradaAunqueCambieElSku() {
        String x = "359000000000031";
        var p = conErp(List.of(linea(100, "7001", "i14-128-B", "")), List.of(cerrada(1, "7001", SKU, 1, x)),
                Map.of(100, 1), Set.of(), Set.of());
        assertEquals(Map.of(100, 1), p.emparejadas());
        assertEquals(List.of(new SincroSimulador.Correccion(1, null)), p.corregir());
        assertTrue(p.insertar().isEmpty() && p.quitarImei().isEmpty(), p.toString());
    }

    /** Una linea del ERP que aun no esta en la hoja (por crear) no se cierra: ni en su pedido (paso C) ni en un pedido que no sale
     *  (paso 4), por muchas lecturas seguidas que falte. */
    @Test void unaFilaProtegidaNoSeCierraAunqueNoEsteEnLaHoja() {
        List<SincroSimulador.Linea> lineas = List.of(linea(100, "7002", SKU, ""));
        List<FilaPedido> erp = List.of(viva(1, "7002", SKU, 1), viva(2, "7002", SKU, 2), viva(3, "7003", SKU, 1),
                cerrada(4, "7003", SKU, 2, "359000000000041"));
        for (int lectura = 0; lectura < 2; lectura++) {
            var p = conErp(lineas, erp, Map.of(), Set.of(), Set.of(2, 3, 4));
            assertEquals(Map.of(100, 1), p.emparejadas());
            assertTrue(p.cerrar().isEmpty(), p.toString());
            assertTrue(p.quitarImei().isEmpty(), p.toString());
            assertTrue(p.insertar().isEmpty(), p.toString());
        }
        // sin protegerlas, las mismas se cerrarian
        var sin = conErp(lineas, erp, Map.of(), Set.of(), Set.of());
        assertEquals(List.of(new SincroSimulador.Cierre(2, null), new SincroSimulador.Cierre(3, null)), sin.cerrar());
        assertEquals(List.of(4), sin.quitarImei());
    }

    /** Una protegida sin pareja hace esperar a las lineas sobrantes de su mismo SKU (podria ser ella, ya escrita y con la marca
     *  sin encontrar): no se da de alta otra fila que reservaria otro movil. Las de otro SKU entran. */
    @Test void unaProtegidaSinParejaHaceEsperarALasLineasSobrantesDeSuSku() {
        var p = conErp(List.of(linea(100, "7004", SKU, ""), linea(101, "7004", "i15-256-A", "")),
                List.of(viva(1, "7004", SKU, 1)), Map.of(), Set.of(), Set.of(1));
        assertTrue(p.cerrar().isEmpty(), p.toString());
        assertEquals(List.of("i15-256-A"), p.insertar().stream().map(FilaPedido::sku).toList());
        assertEquals(Map.of("7004#2", 101), p.filaDeNueva());
        assertTrue(p.emparejadas().isEmpty(), p.toString());
        // el plan dice que pedido espera y a que filas del ERP (para avisar una vez)
        assertEquals(List.of(new SincroSimulador.Espera("7004", List.of(1), 1)), p.enEspera());
    }

    /** Una protegida con su fila ya marcada en la hoja se empareja por la marca. */
    @Test void unaProtegidaConMarcaSeEmparejaPorLaMarca() {
        String x = "359000000000051";
        var p = conErp(List.of(linea(100, "7004", SKU, x)), List.of(viva(1, "7004", SKU, 1)), Map.of(100, 1), Set.of(), Set.of(1));
        assertEquals(Map.of(100, 1), p.emparejadas());
        assertEquals(List.of(new SincroSimulador.Cierre(1, x)), p.cerrar());
        assertTrue(p.insertar().isEmpty(), p.toString());
    }

    /** Sin marcas ni protegidas el plan es el mismo que el de la sobrecarga de antes. */
    @Test void sinMarcasNiProtegidasTodoIgualQueAntes() {
        List<SincroSimulador.Linea> lineas = List.of(linea(100, "7001", SKU, "cancelado"), linea(101, "7001", SKU, ""),
                linea(102, "7001", SKU, "359000000000061"), linea(103, "7009", SKU, ""), anulada(104, "7001", SKU, ""));
        List<FilaPedido> erp = List.of(viva(1, "7001", SKU, 1), cerrada(2, "7001", SKU, 2, "359000000000062"),
                viva(3, "7008", SKU, 1), cerrada(4, "7008", SKU, 2, "359000000000063"));
        var antes = SincroSimulador.de(lineas, erp, SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN);
        assertEquals(antes, SincroSimulador.de(lineas, erp, SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN,
                Map.of(), Set.of()));
        assertEquals(antes, conErp(lineas, erp, Map.of(), Set.of(), Set.of()));
        assertEquals(antes, SincroSimulador.de(lineas, erp, SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN,
                SincroSimulador.DelErp.NADA));
        assertFalse(vacio(antes));
    }

    /** Una fila copiada a mano arrastra la marca (marca ambigua): ni la copia ni la original se emparejan ni entran como nuevas
     *  (no se reserva un movil para la copia) y la fila del ERP de esa marca no se cierra. Lo arregla una persona. */
    @Test void lasFilasConMarcaAmbiguaNoSeTocanYSuFilaDelErpNoSeCierra() {
        List<SincroSimulador.Linea> lineas = List.of(linea(100, "7005", SKU, ""), linea(101, "7005", SKU, ""),
                linea(102, "7005", "i15-256-A", "359000000000071"));
        List<FilaPedido> erp = List.of(viva(1, "7005", SKU, 1), viva(2, "7005", "i15-256-A", 2));
        var p = conErp(lineas, erp, Map.of(102, 2), Set.of(100, 101), Set.of(1));
        assertEquals(Map.of(102, 2), p.emparejadas());
        assertEquals(List.of(new SincroSimulador.Cierre(2, "359000000000071")), p.cerrar());
        assertTrue(p.insertar().isEmpty(), p.toString());
        assertTrue(p.quitarImei().isEmpty(), p.toString());
    }

    /** Un pedido con todas sus lineas ambiguas sigue presente: el paso 4 no cierra sus filas. */
    @Test void unPedidoConTodasSusLineasAmbiguasNoSeDaPorDesaparecido() {
        var p = conErp(List.of(linea(100, "7006", SKU, ""), linea(101, "7006", SKU, "")),
                List.of(viva(1, "7006", SKU, 1), viva(2, "7006", "i15-256-A", 2)), Map.of(), Set.of(100, 101), Set.of(1));
        // la 2 (otro SKU, sin linea en la hoja) se cierra como siempre; la 1, protegida, no
        assertEquals(List.of(new SincroSimulador.Cierre(2, null)), p.cerrar());
        assertTrue(p.insertar().isEmpty() && p.emparejadas().isEmpty(), p.toString());
    }

    /** Una marca que apunta a una fila de otro pedido no empareja (la linea sigue los pasos de siempre). */
    @Test void unaMarcaConElIdDeOtroPedidoNoSeEmpareja() {
        List<SincroSimulador.Linea> lineas = List.of(linea(100, "7007", SKU, ""), linea(200, "7008", SKU, ""));
        List<FilaPedido> erp = List.of(viva(1, "7007", SKU, 1), viva(9, "7008", SKU, 1));
        var p = conErp(lineas, erp, Map.of(100, 9), Set.of(), Set.of());
        assertEquals(Map.of(100, 1, 200, 9), p.emparejadas());
        assertTrue(p.cerrar().isEmpty() && p.insertar().isEmpty(), p.toString());
    }

    /** Lápida: una linea ignorada (de un pedido del ERP cancelado con lapida) no se mira en ningun paso: con el pedido de un script
     *  que ya existe no se empareja con su fila (aunque sea del mismo SKU) ni entra como posicion sobrante; sola, no da de alta ni
     *  hace presente su pedido (el paso 4 lo trata como ausente). */
    @Test void unaLineaIgnoradaNoSeMiraEnNingunPaso() {
        List<SincroSimulador.Linea> lineas = List.of(linea(100, "7030", SKU, ""), linea(101, "7030", SKU, ""), linea(102, "7031", SKU, ""));
        List<FilaPedido> erp = List.of(viva(1, "7030", SKU, 1));
        var p = SincroSimulador.de(lineas, erp, SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN,
                new SincroSimulador.DelErp(Map.of(100, 9), Set.of(), Set.of(), Set.of(), Set.of(100, 102)));
        assertEquals(Map.of(101, 1), p.emparejadas());
        assertTrue(p.insertar().isEmpty() && p.cerrar().isEmpty(), p.toString());
        // la misma marca sin ignorar: como siempre, otro pedido → pasos de siempre (la 100 se empareja por orden y la 101 sobra)
        var q = conErp(lineas, erp, Map.of(100, 9), Set.of(), Set.of());
        assertEquals(Map.of(100, 1), q.emparejadas());
        assertEquals(List.of("7030", "7031"), q.insertar().stream().map(FilaPedido::pedido).toList());
    }

    /** Una marca hacia una fila cerrada sin IMEI no empareja (como en los pasos de siempre): la linea entra como nueva. */
    @Test void unaMarcaHaciaUnaCerradaSinImeiNoEmpareja() {
        var p = conErp(List.of(linea(100, "7010", SKU, "")), List.of(cerrada(1, "7010", SKU, 1, null)), Map.of(100, 1), Set.of(),
                Set.of());
        assertTrue(p.emparejadas().isEmpty(), p.toString());
        assertEquals(1, p.insertar().size());
    }

    /** Dos filas de la hoja con marca hacia el mismo ID_FILA: se la queda la primera en el orden de la hoja (aunque sea de otro
     *  SKU que la segunda); la otra sigue los pasos de siempre. */
    @Test void dosMarcasHaciaElMismoIdSeLaQuedaLaPrimeraFilaDeLaHoja() {
        var p = conErp(List.of(linea(101, "7011", "i15-256-A", ""), linea(100, "7011", SKU, "")),
                List.of(viva(1, "7011", SKU, 1)), Map.of(101, 1, 100, 1), Set.of(), Set.of());
        assertEquals(Map.of(100, 1), p.emparejadas());
        assertEquals(List.of("i15-256-A"), p.insertar().stream().map(FilaPedido::sku).toList());
        assertTrue(p.cerrar().isEmpty(), p.toString());
    }

    /** Sin filas del ERP no hay nada en espera. */
    @Test void sinProtegidasNadaEnEspera() {
        var p = conErp(List.of(linea(100, "7004", SKU, "")), List.of(viva(1, "7004", SKU, 1)), Map.of(), Set.of(), Set.of());
        assertTrue(p.enEspera().isEmpty());
    }

    /** C-1: un pedido del ERP aun sin ninguna fila en la hoja (todas por crear) deja su Order id en espera, como un pedido
     *  cortado: las lineas de un script que han escrito ese mismo numero (otro SKU) no se dan de alta bajo el pedido del ERP ni
     *  se cierra nada suyo. Cuando el volcador lo renumere, el numero queda libre y esas lineas entran como un pedido aparte. */
    /** Important-1 (2.ª ronda): un pedido de la hoja que se queda sin dar de alta porque su número es el de un pedido del ERP aún sin
     *  escribir se apunta (para avisar); si sus líneas son las del ERP (con su marca), no. */
    @Test void unPedidoRetenidoPorUnPedidoDelErpPorEscribirSeApunta() {
        List<SincroSimulador.Linea> lineas = List.of(linea(100, "7020", "i15-256-A", ""), linea(101, "7021", SKU, ""));
        var p = SincroSimulador.de(lineas, List.of(), SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN,
                new SincroSimulador.DelErp(Map.of(), Set.of(), Set.of(), Set.of("7020")));
        assertEquals(List.of("7020"), p.retenidos());
        assertEquals(List.of("7021"), p.insertar().stream().map(FilaPedido::pedido).toList());
        // las líneas de la hoja con el 7020 son las del propio pedido del ERP (marcadas): no retiene nada ajeno
        var marcadas = SincroSimulador.de(List.of(linea(100, "7020", SKU, "")), List.of(viva(1, "7020", SKU, 1)),
                SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN,
                new SincroSimulador.DelErp(Map.of(100, 1), Set.of(), Set.of(1), Set.of("7020")));
        assertTrue(marcadas.retenidos().isEmpty(), marcadas.toString());
        // sin pedidos del ERP por escribir, nada
        assertTrue(SincroSimulador.de(lineas, List.of(), "Cli", HOY, 14).retenidos().isEmpty());
    }

    @Test void unPedidoDelErpPorEscribirDejaSuNumeroEnEspera() {
        List<SincroSimulador.Linea> lineas = List.of(linea(100, "7020", "i15-256-A", ""), linea(101, "7020", SKU, ""));
        List<FilaPedido> erp = List.of(viva(1, "7020", SKU, 1), viva(2, "7020", SKU, 2));
        var p = SincroSimulador.de(lineas, erp, SincroSimulador.FiltroClientes.uno("Cli"), HOY, 14, 0, LocalDate.MIN,
                new SincroSimulador.DelErp(Map.of(), Set.of(), Set.of(1, 2), Set.of("7020")));
        assertTrue(vacio(p), p.toString());
        assertTrue(p.enEspera().isEmpty(), p.toString());
        // sin dejarlo en espera, la linea de otro SKU se meteria bajo el pedido del ERP
        var sin = conErp(lineas, erp, Map.of(), Set.of(), Set.of(1, 2));
        assertEquals(List.of("i15-256-A"), sin.insertar().stream().map(FilaPedido::sku).toList());
    }
}
