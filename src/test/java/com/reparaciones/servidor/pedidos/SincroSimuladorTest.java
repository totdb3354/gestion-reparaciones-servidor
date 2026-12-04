package com.reparaciones.servidor.pedidos;

import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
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
        assertEquals(new SincroSimulador.Plan(List.of(), List.of(), List.of(), List.of(), List.of()), otra);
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
}
