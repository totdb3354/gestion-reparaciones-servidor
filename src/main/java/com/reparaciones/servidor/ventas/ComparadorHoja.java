package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.pedidos.SincroSimulador;

/** Sin Spring ni base de datos: decide, por linea, que ve el plan, si el ERP adopta la hoja y si hay conflicto.
 *  Regla: en una columna que el ERP ha tocado (L_ERP / OK_ERP no nulos), la hoja debe tener lo que quiere el ERP;
 *  si no, es conflicto. Un «cancel…» en la M siempre es de la hoja. Lo no tocado por el ERP se adopta. */
public final class ComparadorHoja {

    private ComparadorHoja() {}

    /** Lo que la hoja dice de una linea en esta lectura. */
    public record Vista(String l, String m) {}

    /** Decision: {@code lPlan}/{@code mPlan} = lo que debe ver el plan de Pedidos; {@code adoptar} = el ERP toma lo de la hoja
     *  como ultimo visto (L_HOJA/OK_HOJA); {@code conflicto} = columna en conflicto («L» o «M»), null si no hay. */
    public record Decision(String lPlan, String mPlan, boolean adoptar, String conflicto, String conflictoHoja) {}

    public static boolean esOk(String m) { return m != null && m.strip().equalsIgnoreCase("ok"); }

    static String norm(String s) { return s == null ? "" : s.strip(); }

    /** La L como la guarda el ERP (L_HOJA, CONFLICTO_HOJA: {@link VentasDAO#ANCHO_L} caracteres): un texto mas largo en la hoja se
     *  compara recortado, para que lo guardado y lo leido coincidan. */
    static String normL(String s) { return VentasDAO.corta(norm(s), VentasDAO.ANCHO_L); }

    public static Decision decidir(EstadoLinea e, Vista hoja) {
        String lH = normL(hoja.l());
        String mH = norm(hoja.m());
        boolean cancelM = SincroSimulador.esCancelacionEnM(mH);
        String lErp = e.lErp();
        String mErp = e.okErp() == null ? null : (e.okErp() ? "OK" : "");
        // Lo que ve el plan: en cada columna que el ERP toco, lo del ERP; si no, lo de la hoja. Un «cancel…» en la M siempre es de la hoja.
        String lPlan = lErp != null ? lErp : lH;
        String mPlan = cancelM ? mH : (mErp != null ? mErp : mH);
        if (e.pendiente() || e.enConflicto()) return new Decision(lPlan, mPlan, false, null, null);
        if (lErp != null && !lH.equals(norm(lErp))) return new Decision(lPlan, mPlan, false, "L", lH);
        if (e.okErp() != null && !cancelM && esOk(mH) != e.okErp()) return new Decision(lPlan, mPlan, false, "M", mH);
        return new Decision(lPlan, mPlan, true, null, null);
    }
}
