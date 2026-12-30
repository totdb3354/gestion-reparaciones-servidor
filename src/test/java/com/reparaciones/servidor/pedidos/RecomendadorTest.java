package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.EstadoMovil;
import com.reparaciones.servidor.nsys.LoQueVale;
import com.reparaciones.servidor.nsys.MovilNsys;
import com.reparaciones.servidor.nsys.NsysDAO;
import com.reparaciones.servidor.nsys.TrabajoAbierto;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RecomendadorTest {

    private static final AceptaSku ACEPTA = new AceptaSku(List.of(
            AceptaSkuTest.producto("Azul", "A", "i13128AzulA", "i13128AzulA", null, null),
            AceptaSkuTest.producto("Azul", "MsA", "i13128AzulMs", "i13128AzulA", null, null),
            AceptaSkuTest.producto("Azul", "B", "i13128AzulB", "i13128AzulB", null, null)));
    private static final Aceptacion AMAZON_A = ACEPTA.para(Canal.AMAZON, "i13128AzulA");
    private static final Aceptacion WEB_A = ACEPTA.para(Canal.DISTRIBUIDORES, "i13128AzulA");
    private static final Map<String, List<TrabajoAbierto>> SIN_TRABAJOS = Map.of();
    private static final Set<String> NADIE = Set.of();

    private static MovilNsys movil(String imei, String grade, LocalDate recepcion, EstadoMovil estado) {
        return new MovilNsys(imei, "BT-9001", "Apple iPhone 13 128GB Blue", grade, "Available", "CAJA LISTOS",
                "Proveedor A", recepcion, null, "i13128AzulA", "13", "13", "128GB", "Azul", grade, false,
                "Listos", "Listos", estado, null, null);
    }

    private static MovilNsys movil(String imei, String grade, LocalDate recepcion) {
        return movil(imei, grade, recepcion, EstadoMovil.STOCK);
    }

    /** Lo que vale es lo que dice NSYS, con el SKU según el grado. */
    private static LoQueVale.Valor vale(MovilNsys m) {
        String sku = switch (m.grade()) {
            case "A" -> "i13128AzulA";
            case "MsA" -> "i13128AzulMs";
            case "B" -> "i13128AzulB";
            default -> null;
        };
        return new LoQueVale.Valor("Azul", m.grade(), sku, null, null, null, false);
    }

    private static List<Recomendador.Candidato> de(Aceptacion ac, Canal canal, List<MovilNsys> stock,
                                                    Map<String, List<TrabajoAbierto>> trabajos, Set<String> yaPuestos) {
        return Recomendador.de(ac, canal, stock, RecomendadorTest::vale, trabajos, yaPuestos);
    }

    private static List<String> imeis(List<Recomendador.Candidato> l) {
        return l.stream().map(Recomendador.Candidato::imei).toList();
    }

    private static final LocalDate D1 = LocalDate.of(2026, 9, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 9, 2);
    private static final LocalDate D3 = LocalDate.of(2026, 9, 3);

    @Test void entraElStockDelMismoModeloCapacidadYEsim() {
        MovilNsys bueno = movil("350000000000001", "A", D1);
        MovilNsys otroModelo = new MovilNsys("350000000000002", "BT-9001", "x", "A", "Available", "CAJA LISTOS", "P", D1, null,
                "i13128AzulA", "13", "13 mini", "128GB", "Azul", "A", false, "Listos", "Listos", EstadoMovil.STOCK, null, null);
        MovilNsys otraCapacidad = new MovilNsys("350000000000003", "BT-9001", "x", "A", "Available", "CAJA LISTOS", "P", D1, null,
                "i13256AzulA", "13", "13", "256GB", "Azul", "A", false, "Listos", "Listos", EstadoMovil.STOCK, null, null);
        MovilNsys esim = new MovilNsys("350000000000004", "BT-9001", "x", "A", "Available", "CAJA LISTOS", "P", D1, null,
                "i13128AzulA", "13", "13", "128GB", "Azul", "A", true, "Listos", "Listos", EstadoMovil.STOCK, null, null);
        // Como en el maestro y el espejo de verdad: el modelo de un eSIM es «13 eSIM». Tampoco se propone.
        MovilNsys esimDelMaestro = new MovilNsys("350000000000005", "BT-9001", "x", "A", "Available", "CAJA LISTOS", "P", D1, null,
                "i13eSIM128AzulA", "13", "13 eSIM", "128GB", "Azul", "A", true, "Listos", "Listos", EstadoMovil.STOCK, null, null);
        List<Recomendador.Candidato> r = de(AMAZON_A, Canal.AMAZON, List.of(bueno, otroModelo, otraCapacidad, esim, esimDelMaestro),
                SIN_TRABAJOS, NADIE);
        assertEquals(List.of(new Recomendador.Candidato("350000000000001", "i13128AzulA", "Listos", 1)), r);
    }

    @Test void unoYaPuestoEnOtraFilaNoEntra() {
        MovilNsys a = movil("350000000000001", "A", D1);
        MovilNsys b = movil("350000000000002", "A", D2);
        List<Recomendador.Candidato> r = de(AMAZON_A, Canal.AMAZON, List.of(a, b), SIN_TRABAJOS,
                Set.of(NsysDAO.claveCruce("350000000000001")));
        assertEquals(List.of("350000000000002"), imeis(r));
    }

    @Test void unoQueNoEsStockNoEntra() {
        MovilNsys noCuenta = movil("350000000000001", "A", D1, EstadoMovil.NO_CUENTA);
        MovilNsys dePedido = movil("350000000000002", "A", D1, EstadoMovil.DE_PEDIDO);
        MovilNsys bueno = movil("350000000000003", "A", D2);
        assertEquals(List.of("350000000000003"),
                imeis(de(AMAZON_A, Canal.AMAZON, List.of(noCuenta, dePedido, bueno), SIN_TRABAJOS, NADIE)));
    }

    @Test void losGradosNoVendiblesYElIdEnAmazonNoEntran() {
        MovilNsys f = movil("350000000000001", "F", D1);
        MovilNsys fd = movil("350000000000002", "FD", D1);
        MovilNsys rma = movil("350000000000003", "RMA", D1);
        MovilNsys id = movil("350000000000004", "ID", D1);
        assertEquals(List.of(), de(AMAZON_A, Canal.AMAZON, List.of(f, fd, rma, id), SIN_TRABAJOS, NADIE));
        // desde el 04/12 un ID tampoco entra en un pedido web sin ID (ID solo con ID); F, FD y RMA nunca
        assertEquals(List.of(), imeis(de(WEB_A, Canal.DISTRIBUIDORES, List.of(f, fd, rma, id), SIN_TRABAJOS, NADIE)));
    }

    @Test void losNivelesSegunElEstadoDeLaUnidad() {
        MovilNsys igual = movil("350000000000001", "A", D3);
        MovilNsys conAviso = movil("350000000000002", "MsA", D3);
        MovilNsys enTaller = movil("350000000000003", "A", D3);
        MovilNsys transformar = movil("350000000000004", "B", D3);
        MovilNsys cSinReparar = movil("350000000000005", "C", D3);
        TrabajoAbierto glass = new TrabajoAbierto("GLASS", "Técnico 1", LocalDateTime.of(2026, 11, 1, 9, 0), null);
        Map<String, List<TrabajoAbierto>> trabajos = Map.of(NsysDAO.claveCruce("350000000000003"), List.of(glass));
        List<Recomendador.Candidato> r = de(WEB_A, Canal.DISTRIBUIDORES,
                List.of(transformar, cSinReparar, enTaller, conAviso, igual), trabajos, NADIE);
        // el Ms (con aviso, nivel 1) va detrás de todos: es una decisión excepcional de una persona
        assertEquals(List.of("350000000000001", "350000000000003", "350000000000004", "350000000000005", "350000000000002"), imeis(r));
        assertEquals(List.of(1, 2, 3, 3, 1), r.stream().map(Recomendador.Candidato::nivel).toList());
    }

    @Test void unMsMasAntiguoVaDetrasDeUnAMasNuevoYDeLoQueHayQueTransformar() {
        MovilNsys msViejo = movil("350000000000001", "MsA", D1);
        MovilNsys msMayusculas = movil("350000000000002", "MSA", D1);
        MovilNsys aNuevo = movil("350000000000003", "A", D3);
        MovilNsys bViejo = movil("350000000000004", "B", D2);
        List<Recomendador.Candidato> r = de(WEB_A, Canal.DISTRIBUIDORES, List.of(msViejo, msMayusculas, aNuevo, bViejo),
                SIN_TRABAJOS, NADIE);
        assertEquals("350000000000003", r.get(0).imei());
        assertEquals("350000000000004", r.get(1).imei());
        assertTrue(r.indexOf(r.stream().filter(c -> c.imei().equals("350000000000001")).findFirst().orElseThrow()) >= 2);
        r.stream().filter(c -> c.imei().equals("350000000000002")).findFirst()
                .ifPresent(c -> assertTrue(r.indexOf(c) >= 2, "un MSA en mayúsculas también va detrás"));

        // solo con Ms, salen (alguien puede escogerlo a mano), en el orden de siempre
        assertEquals(List.of("350000000000001"), imeis(de(AMAZON_A, Canal.AMAZON, List.of(msViejo), SIN_TRABAJOS, NADIE)));
    }

    @Test void unoEnElTallerSinSkuAceptadoNoEntra() {
        // un B en el taller: su SKU (i13128AzulB) no lo acepta un pedido de A en la web
        MovilNsys enTaller = movil("350000000000001", "B", D1);
        TrabajoAbierto glass = new TrabajoAbierto("GLASS", "Técnico 1", LocalDateTime.of(2026, 11, 1, 9, 0), null);
        Map<String, List<TrabajoAbierto>> trabajos = Map.of(NsysDAO.claveCruce("350000000000001"), List.of(glass));
        assertEquals(List.of(), de(WEB_A, Canal.DISTRIBUIDORES, List.of(enTaller), trabajos, NADIE));
    }

    @Test void ordenPorNivelLuegoRecepcionAntiguaConNulosAlFinalYLuegoImei() {
        MovilNsys nuevo = movil("350000000000001", "A", D3);
        MovilNsys viejo = movil("350000000000002", "A", D1);
        MovilNsys sinFecha = movil("350000000000003", "A", null);
        MovilNsys empateB = movil("350000000000005", "A", D2);
        MovilNsys empateA = movil("350000000000004", "A", D2);
        MovilNsys nivel3 = movil("350000000000000", "B", D1);
        List<Recomendador.Candidato> r = de(WEB_A, Canal.DISTRIBUIDORES,
                List.of(nivel3, sinFecha, nuevo, empateB, viejo, empateA), SIN_TRABAJOS, NADIE);
        assertEquals(List.of("350000000000002", "350000000000004", "350000000000005", "350000000000001", "350000000000003"),
                imeis(r));
    }

    @Test void comoMuchoCincoYElSexto_queda_fuera() {
        List<MovilNsys> stock = new java.util.ArrayList<>();
        for (int i = 7; i >= 1; i--) stock.add(movil("35000000000000" + i, "A", LocalDate.of(2026, 9, i))); // fechas al reves: el tope va despues de ordenar
        List<Recomendador.Candidato> r = de(AMAZON_A, Canal.AMAZON, stock, SIN_TRABAJOS, NADIE);
        assertEquals(Recomendador.TOPE, r.size());
        assertEquals("350000000000001", r.get(0).imei());
        assertEquals("350000000000005", r.get(4).imei());
    }

    @Test void sinAceptacionNoHayCandidatos() {
        assertEquals(List.of(), de(null, Canal.AMAZON, List.of(movil("350000000000001", "A", D1)), SIN_TRABAJOS, NADIE));
    }

    @Test void unaSimDistintaNoSeProponeYUnNaEsHayQueTransformarlo() {
        MovilNsys esim = new MovilNsys("350000000000041", "BT-9001", "Apple iPhone 13 128GB Blue", "A", "Available", "CAJA LISTOS",
                "Proveedor A", D1, null, "i13128AzulA", "13", "13", "128GB", "Azul", "A", true, "Listos", "Listos", EstadoMovil.STOCK, null, null);
        MovilNsys na = movil("350000000000042", "n/a", D1);
        List<Recomendador.Candidato> l = de(AMAZON_A, Canal.AMAZON, List.of(esim, na), SIN_TRABAJOS, NADIE);
        assertEquals(List.of("350000000000042"), imeis(l));
        assertEquals(3, l.get(0).nivel());
    }

    @Test void elReservadoDeLaFilaVaElPrimeroMarcadoAunqueSeaMasNuevo() {
        MovilNsys viejo = movil("350000000000051", "A", D1);
        MovilNsys reservado = movil("350000000000052", "A", D3);
        List<Recomendador.Candidato> l = Recomendador.de(AMAZON_A, Canal.AMAZON, List.of(viejo, reservado), RecomendadorTest::vale,
                SIN_TRABAJOS, NADIE, NsysDAO.claveCruce("350000000000052"));
        assertEquals(List.of(new Recomendador.Candidato("350000000000052", "i13128AzulA", "Listos", 1, true),
                new Recomendador.Candidato("350000000000051", "i13128AzulA", "Listos", 1, false)), l);
    }

    @Test void conElReservadoSiguenSiendoComoMuchoCincoYSiOtraFilaLoTecleoNoSale() {
        List<MovilNsys> stock = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) stock.add(movil("35000000000006" + i, "A", D1));
        String res = NsysDAO.claveCruce("350000000000060");
        List<Recomendador.Candidato> l = Recomendador.de(AMAZON_A, Canal.AMAZON, stock, RecomendadorTest::vale, SIN_TRABAJOS, NADIE, res);
        assertEquals(Recomendador.TOPE, l.size());
        assertTrue(l.get(0).reservado());
        List<Recomendador.Candidato> tecleado = Recomendador.de(AMAZON_A, Canal.AMAZON, stock, RecomendadorTest::vale, SIN_TRABAJOS,
                Set.of(res), res);
        assertTrue(tecleado.stream().noneMatch(c -> c.imei().equals("350000000000060")));
    }

    @Test void elReservadoSaleAunqueElBotLoHayaDescontadoOSeaUnSustitutoQueNoSeRecomendaria() {
        // Con al-bot, el reservado está «de pedido» en Pedidos realizados; la reserva admite sustitutos eSIM que el recomendador no propone.
        MovilNsys descontado = movil("350000000000053", "A", D1, EstadoMovil.DE_PEDIDO);
        assertEquals(List.of("350000000000053"), imeis(Recomendador.de(AMAZON_A, Canal.AMAZON, List.of(descontado),
                RecomendadorTest::vale, SIN_TRABAJOS, NADIE, NsysDAO.claveCruce("350000000000053"))));
        MovilNsys esim = new MovilNsys("350000000000054", "BT-9001", "x", "A", "Available", "CAJA LISTOS", "P", D1, null,
                "i13128AzulA", "13", "13", "128GB", "Azul", "A", true, "Listos", "Listos", EstadoMovil.STOCK, null, null);
        List<Recomendador.Candidato> l = Recomendador.de(AMAZON_A, Canal.AMAZON, List.of(esim), RecomendadorTest::vale, SIN_TRABAJOS,
                NADIE, NsysDAO.claveCruce("350000000000054"));
        assertEquals(1, l.size());
        assertTrue(l.get(0).reservado());
        // Vendido o fuera de la empresa: no sale (la pasada de reservas lo soltará).
        MovilNsys vendido = movil("350000000000055", "A", D1, EstadoMovil.VENDIDO);
        assertEquals(List.of(), Recomendador.de(AMAZON_A, Canal.AMAZON, List.of(vendido), RecomendadorTest::vale, SIN_TRABAJOS, NADIE,
                NsysDAO.claveCruce("350000000000055")));
    }

    @Test void unPedidoDeMsSoloProponeMs() {
        Aceptacion webMs = ACEPTA.para(Canal.DISTRIBUIDORES, "i13128AzulMs");
        List<MovilNsys> stock = List.of(movil("350000000000071", "n/a", D1), movil("350000000000072", "A", D1),
                movil("350000000000073", "MsA", D2), movil("350000000000074", "B", D1));
        assertEquals(List.of("350000000000073"), imeis(de(webMs, Canal.DISTRIBUIDORES, stock, SIN_TRABAJOS, NADIE)));
    }

    @Test void unPedidoDeIdSoloProponeIdYUnoSinIdNuncaUnId() {
        Aceptacion webId = new AceptaSku(List.of(AceptaSkuTest.producto("Azul", "ID", "i13128AzulID", null, null, null)))
                .para(Canal.DISTRIBUIDORES, "i13128AzulID");
        List<MovilNsys> stock = List.of(movil("350000000000061", "ID", D1), movil("350000000000062", "A", D1),
                movil("350000000000063", "n/a", D1));
        assertEquals(List.of("350000000000061"), imeis(de(webId, Canal.DISTRIBUIDORES, stock, SIN_TRABAJOS, NADIE)));
        assertFalse(imeis(de(WEB_A, Canal.DISTRIBUIDORES, stock, SIN_TRABAJOS, NADIE)).contains("350000000000061"));
    }
}
