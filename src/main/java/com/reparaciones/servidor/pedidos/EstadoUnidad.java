package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.nsys.EstadoMovil;
import com.reparaciones.servidor.nsys.LoQueVale;
import com.reparaciones.servidor.nsys.MovilNsys;
import com.reparaciones.servidor.nsys.SkuNa;
import com.reparaciones.servidor.nsys.TrabajoAbierto;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Si el IMEI tecleado de una unidad cuadra con su pedido (spec pieza 2 §6.4.3), con lo que vale del taller (0.9.21). Es puro. */
public final class EstadoUnidad {

    /** estado y motivo como antes; sim: null, ESIM (el móvil es eSIM y el pedido no) o SIM_FISICA (al revés); na: el grado que
     *  cuenta es n/a; ms: es un Ms; dato: lo que es el móvil para el motivo (modelo, capacidad, color o grado), o null; color
     *  (1.5.5): el color del móvil cuando, además del motivo, tampoco es del color del pedido (hoy solo con un C sin reparar, que va
     *  antes que el color); null si no. */
    public record Resultado(String estado, String motivo, String sim, boolean na, boolean ms, String dato, String color) {
        public Resultado(String estado, String motivo) {
            this(estado, motivo, null, false, false, null, null);
        }

        public Resultado(String estado, String motivo, String sim, boolean na, boolean ms, String dato) {
            this(estado, motivo, sim, na, ms, dato, null);
        }
    }

    private static final Pattern C_DE_NSYS = Pattern.compile("(?i)(Ms)?C(100)?");

    private EstadoUnidad() {}

    /** Con un técnico (decisión de negocio, 24/11): se compara todo igual; si cuadra (o solo hay avisos), «EN_TALLER» con la SIM, el
     *  n/a y el Ms; si no cuadra, el motivo de verdad (la celda añade quién lo tiene, que va en el detalle del aviso). */
    public static Resultado de(Aceptacion ac, MovilNsys m, LoQueVale.Valor v, List<TrabajoAbierto> trabajos, Canal canal) {
        Resultado r = comparar(ac, m, v, canal);
        if (trabajos == null || trabajos.isEmpty()) return r;
        return switch (r.estado()) {
            case "CUADRA", "CON_AVISO" -> new Resultado("EN_TALLER", null, r.sim(), r.na(), r.ms(), null, null);
            default -> r;
        };
    }

    private static Resultado comparar(Aceptacion ac, MovilNsys m, LoQueVale.Valor v, Canal canal) {
        if (m == null) return new Resultado("NO_EN_NSYS", null);
        if (ac == null) return new Resultado("NO_CUADRA", "SKU_DESCONOCIDO");
        Atributos pide = ac.pide();
        String sim = pide.esEsim() == m.esEsim() ? null : m.esEsim() ? "ESIM" : "SIM_FISICA";
        // El maestro y el espejo llaman al modelo de un eSIM «14 eSIM»: la SIM ya va en sim, el modelo se compara sin ella.
        if (!igual(sinEsim(pide.modelo()), sinEsim(m.modeloMaestro())))
            return new Resultado("NO_CUADRA", "MODELO", sim, false, false, sinEsim(m.modeloMaestro()));
        if (!igual(pide.capacidad(), m.capacidad())) return new Resultado("NO_CUADRA", "CAPACIDAD", sim, false, false, m.capacidad());
        String original = v.grade() == null ? "" : v.grade().strip();
        String grado = original.toUpperCase(Locale.ROOT);
        if (EstadoMovil.NO_VENDIBLES.contains(grado) || (canal.esAmazon() && grado.equals("ID")))
            return new Resultado("NO_CUADRA", "GRADO_NO_VENDIBLE", sim, false, false, original);
        // 04/12: ID solo con ID. A un pedido de ID solo un ID, y un ID solo a un pedido de ID (en Amazon ya es GRADO_NO_VENDIBLE).
        if (GradoId.es(original) != ac.pideId())
            return new Resultado("NO_CUADRA", "GRADO_ID", sim, false, false, SkuNa.esNa(v.grade()) ? "n/a" : original);
        boolean ms = GradoMs.es(grado);
        if (ac.pideMs()) return deMs(ac, v, sim, ms);
        // 1.5.5: el C va antes que el color, pero si además es de otro color se dice también (pedido Blanco, móvil Negro C: «grado: C
        // · color: Negro»), para que el chasis que le ponga el taller sea el del pedido.
        if (cSinReparar(v)) {
            String color = v.color() == null || v.color().isBlank() || ac.aceptaColor(v.color()) ? null : v.color().strip();
            return new Resultado("NECESITA_TALLER", "GRADO", sim, false, ms, "C", color);
        }
        if (SkuNa.esNa(v.grade())) {
            // Si el pedido acepta ese n/a (fila n/a), es lo pedido: cuadra.
            if ((v.sku() != null && ac.acepta(v.sku())) || ac.aceptaColorYGrado(v.color(), v.grade()))
                return sim != null ? new Resultado("CON_AVISO", null, sim, false, false, null) : new Resultado("CUADRA", null);
            // Sin grado: solo se puede comprobar el color.
            if (ac.aceptaColor(v.color())) return new Resultado("CON_AVISO", null, sim, true, false, null);
            return new Resultado("NECESITA_TALLER", "COLOR", sim, true, false, v.color());
        }
        String base = ms ? original.substring(2) : original;
        // El SKU que vale o, si no está entre los del pedido, el color y el grado: desde la 0.9.29 un n/a lleva SKU (el «SKU sin
        // grado» + «NA»), que no es el SKU web de ninguna fila del maestro.
        boolean aceptado = (v.sku() != null && ac.acepta(v.sku())) || ac.aceptaColorYGrado(v.color(), v.grade())
                || (ms && ac.aceptaColorYGrado(v.color(), base));
        if (aceptado) return ms || sim != null ? new Resultado("CON_AVISO", null, sim, false, ms, null) : new Resultado("CUADRA", null);
        if (v.sku() != null && ac.aceptaBporA(v.sku())) return new Resultado("CON_AVISO", "B_POR_A", sim, false, ms, null);
        boolean colorVale = ac.aceptaColor(v.color());
        boolean gradoVale = ac.aceptaGrado(base);
        if (colorVale && gradoVale) return new Resultado("NECESITA_TALLER", "COLOR_O_GRADO", sim, false, ms, null);
        return colorVale ? new Resultado("NECESITA_TALLER", "GRADO", sim, false, ms, base)
                : new Resultado("NECESITA_TALLER", "COLOR", sim, false, ms, v.color());
    }

    /** 30/12: un pedido de Ms. Solo vale un Ms, y es justo lo pedido: cuadra sin el aviso de Ms, y un MsC no necesita el taller (el
     *  SKU Ms no distingue la letra). Lo que no es Ms, tampoco un n/a, no cuadra. */
    private static Resultado deMs(Aceptacion ac, LoQueVale.Valor v, String sim, boolean ms) {
        if (!ms) return new Resultado("NO_CUADRA", "GRADO", sim, false, false, SkuNa.esNa(v.grade()) ? "n/a" : v.grade().strip());
        if ((v.sku() == null || !ac.acepta(v.sku())) && !ac.aceptaColor(v.color()))
            return new Resultado("NECESITA_TALLER", "COLOR", sim, false, false, v.color());
        return sim != null ? new Resultado("CON_AVISO", null, sim, false, false, null) : new Resultado("CUADRA", null);
    }

    /** Un C (con o sin Ms, con o sin «100») que el taller no ha convertido en A: solo el chasis lo hace A, la bateria nueva solo añade «100». Mira el grado que cuenta ahora. */
    static boolean cSinReparar(LoQueVale.Valor v) {
        return v.grade() != null && C_DE_NSYS.matcher(v.grade().strip()).matches();
    }

    private static final Pattern ESIM = Pattern.compile("(?i)\\s*\\besim\\b\\s*");

    /** El modelo sin «eSIM» («14 eSIM» → «14», «16e eSIM» → «16e»); null sigue null. */
    static String sinEsim(String modelo) {
        return modelo == null ? null : ESIM.matcher(modelo).replaceAll(" ").strip();
    }

    private static boolean igual(String a, String b) {
        return (a == null ? "" : a.strip()).equalsIgnoreCase(b == null ? "" : b.strip());
    }
}
