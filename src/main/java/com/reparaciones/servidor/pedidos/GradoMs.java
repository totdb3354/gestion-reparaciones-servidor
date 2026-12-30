package com.reparaciones.servidor.pedidos;

/** Grado Ms (30/12): la web lo vende aparte, con su propio SKU. Un pedido de Ms solo acepta un Ms (cualquiera: MsA, MsB, MsC…, que
 *  comparten SKU). Un Ms en un pedido que no es de Ms lo decide una persona (25/11): se avisa y nunca se reserva. */
final class GradoMs {

    private static final String MS = "ms";

    private GradoMs() {}

    /** ¿Es un Ms? El grado de NSYS empieza por «Ms», sin mirar mayúsculas («MsA», «MSC», «Ms»). */
    static boolean es(String grado) {
        return grado != null && grado.strip().regionMatches(true, 0, MS, 0, MS.length());
    }

    /** ¿Pide un Ms? Lo dice el SKU que compró el cliente, ya normalizado ({@link Textos#sku}): acaba en «Ms» («MsP» en Particulares).
     *  No vale mirar el grado de las filas del maestro: hay SKU de A de BackiPhone cuyas filas son todas Ms. */
    static boolean loPide(String skuNormalizado) {
        return skuNormalizado != null && (skuNormalizado.endsWith(MS) || skuNormalizado.endsWith(MS + "p"));
    }
}
