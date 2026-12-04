package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.Normalizacion;

/** Grado ID (04/12, spec «Grado ID: solo con ID»): cuenta como stock, pero solo se vende a quien compró grado ID por la web. Un
 *  pedido de ID solo acepta un ID y un ID solo va a un pedido de ID. */
final class GradoId {

    static final String ID = "ID";

    private GradoId() {}

    /** ¿Es un ID? El grado que vale, sin el «Ms» delante, sin la batería y sin mirar mayúsculas («id», «MsID»). */
    static boolean es(String grado) {
        if (grado == null) return false;
        String g = grado.strip();
        if (g.length() >= 2 && g.substring(0, 2).equalsIgnoreCase("Ms")) g = g.substring(2);
        return Normalizacion.gradoSinBateria(g).strip().equalsIgnoreCase(ID);
    }
}
