package com.reparaciones.servidor.bot;

import com.reparaciones.servidor.bot.ReglaDevoluciones.*;
import com.reparaciones.servidor.nsys.Normalizacion;
import com.reparaciones.servidor.nsys.UbicacionNsys;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 0.9.53: el cliente devuelve el movil (venta deshecha en NSYS) y el bot lo vuelve a descontar porque el ERP aun daba vendida la fila
 *  de antes. Caso real del 30/11 (IMEI inventado): puesto en la fila de Amazon el 24/11, enviado, vendido en NSYS el 27/11, devuelto el
 *  30/11 a las 13:59 y descontado por el bot a las 13:59:20. */
class ReglaDevolucionesClienteTest {

    private static final LocalDateTime PUESTO = LocalDateTime.of(2026, 11, 24, 8, 36);
    private static final LocalDateTime ENVIO = LocalDateTime.of(2026, 11, 24, 16, 1);
    private static final LocalDateTime CERRADA = LocalDateTime.of(2026, 11, 24, 16, 6);
    private static final LocalDateTime VENTA = LocalDateTime.of(2026, 11, 27, 10, 18);
    private static final LocalDateTime DEVOLUCION = LocalDateTime.of(2026, 11, 30, 13, 59);
    private static final LocalDateTime BOT = LocalDateTime.of(2026, 11, 30, 13, 59, 20);
    private static final Map<String, UbicacionNsys> UBICACIONES = Map.of(
            "CAJA LISTOS", new UbicacionNsys("CAJA LISTOS", "Caja · Listos", true, false),
            "Pedidos realizados", new UbicacionNsys("Pedidos realizados", "Pedidos realizados", true, true));

    private static FilaConImei amazon(LocalDateTime puesto) {
        return new FilaConImei(29144, CERRADA, ENVIO, ENVIO, null, false, null, null, puesto, false);
    }

    private static Datos datos(String origenBot, List<FilaConImei> filas, List<LocalDateTime> ventas) {
        return new Datos("350000000000001", List.of(new Paso("DESCONTADO", "OK", origenBot, BOT)), null, List.of(PUESTO), "DE_PEDIDO",
                "Pedidos realizados", "A-", BOT, List.of(), filas, List.of(DEVOLUCION), null, List.of(DEVOLUCION), ventas);
    }

    private static Veredicto evaluar(Datos d) {
        return ReglaDevoluciones.evaluar(d, UBICACIONES);
    }

    @Test void elDescuentoTrasLaDevolucionSinCajaVaASinLocalizacionYSeApuntaEnLaFilaDeAntes() {
        Veredicto v = evaluar(datos("", List.of(amazon(PUESTO)), List.of(VENTA)));
        assertEquals(Tipo.DEVOLVER, v.tipo());
        assertEquals(Normalizacion.SIN_LOCALIZACION, v.destino());
        assertEquals(new Salida(29144, DEVOLUCION, ReglaDevoluciones.QUIEN_DEVOLUCION, ReglaDevoluciones.SALIDA_DEVOLUCION), v.salida());
    }

    @Test void conCajaVuelveASuCaja() {
        Veredicto v = evaluar(datos("CAJA LISTOS", List.of(amazon(PUESTO)), List.of(VENTA)));
        assertEquals(Tipo.DEVOLVER, v.tipo());
        assertEquals("CAJA LISTOS", v.destino());
    }

    @Test void unaVentaDespuesDeLaDevolucionEsUnReenvioYNoSeDevuelve() {
        assertEquals(Tipo.NADA, evaluar(datos("", List.of(amazon(PUESTO)), List.of(VENTA, DEVOLUCION.plusHours(2)))).tipo());
    }

    @Test void unaFilaConElImeiPuestoDespuesDeLaDevolucionEsUnaVentaNuevaYNoSeDevuelve() {
        FilaConImei simulador = new FilaConImei(29873, DEVOLUCION.plusHours(20), null, null, null, false, null, null,
                DEVOLUCION.plusHours(20), true);
        assertEquals(Tipo.NADA, evaluar(datos("", List.of(amazon(PUESTO), simulador), List.of(VENTA))).tipo());
    }

    @Test void unDescuentoAnteriorALaDevolucionEsElDeLaVentaYNoSeDevuelve() {
        Datos d = datos("", List.of(amazon(PUESTO)), List.of(VENTA));
        Datos antes = new Datos(d.imei(), List.of(new Paso("DESCONTADO", "OK", "CAJA LISTOS", PUESTO.plusMinutes(1))), null, d.puestos(),
                d.estadoEspejo(), d.cajaEspejo(), d.grado(), PUESTO.plusMinutes(1), d.trabajos(), d.filas(), d.vueltas(), null,
                d.devoluciones(), d.ventas());
        assertEquals(Tipo.NADA, evaluar(antes).tipo());
    }

    @Test void sinDevolucionEnNsysNadaCambia() {
        Datos d = datos("", List.of(amazon(PUESTO)), List.of(VENTA));
        Datos sin = new Datos(d.imei(), d.pasos(), null, d.puestos(), d.estadoEspejo(), d.cajaEspejo(), d.grado(), d.entradaPedidos(),
                d.trabajos(), d.filas(), d.vueltas(), null);
        assertEquals(Tipo.NADA, evaluar(sin).tipo());
    }

    @Test void sinVentaEnNsysEntreElImeiYLaDevolucionNoSeDevuelve() {
        // Revision 0.9.53: sin la prueba de que la venta se hizo y se deshizo (p. ej. una correccion en NSYS), nada.
        assertEquals(Tipo.NADA, evaluar(datos("", List.of(amazon(PUESTO)), List.of())).tipo());
        assertEquals(Tipo.NADA, evaluar(datos("", List.of(amazon(PUESTO)), List.of(PUESTO.minusDays(3)))).tipo(), "una venta anterior al IMEI no vale");
    }

    @Test void sinFilaDeLaVentaDeAntesNoSeDevuelve() {
        assertEquals(Tipo.NADA, evaluar(datos("", List.of(), List.of(VENTA))).tipo());
        assertNull(ReglaDevoluciones.devolucionYDescuentoDespues(datos("", List.of(amazon(null)), List.of(VENTA)), BOT));
    }

    @Test void siYaNoEstaEnPedidosRealizadosNoSeDevuelve() {
        Datos d = datos("", List.of(amazon(PUESTO)), List.of(VENTA));
        Datos fuera = new Datos(d.imei(), d.pasos(), null, d.puestos(), "STOCK", "CAJA LISTOS", d.grado(), d.entradaPedidos(),
                d.trabajos(), d.filas(), d.vueltas(), null, d.devoluciones(), d.ventas());
        assertEquals(Tipo.NADA, evaluar(fuera).tipo());
    }
}
