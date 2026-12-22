package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.pedidos.LecturaSimulador;
import com.reparaciones.servidor.pedidos.SincroSimulador;
import com.reparaciones.servidor.pedidos.TablaHoja;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Qué operaciones de estructura hay que hacer en «Registro actividad» para llevar las filas del ERP ({@link VentaFila}) a su
 *  estado deseado, y las comprobaciones de después (fila insertada fuera de su pedido, Order id que choca). Puro: sin base de datos
 *  ni HTTP. Las filas son las reales de la hoja (1-based); la tabla es la ventana leída (las últimas filas, no la hoja entera). */
public final class PlanEstructura {

    static final String COL_A = "Order id";
    static final String COL_B = "Linea facturación";
    static final String COL_C = "Forma de pago";
    static final String COL_F = "Cliente";
    static final String COL_G = "SKU";
    static final String COL_H = "Cantidad";
    static final String COL_L = "IMEI";
    /** Un Order id numérico que cuenta para «el mayor» (como {@code VentasDAO.SQL_MAYOR_ORDER_ID}). */
    private static final Pattern NUMERO = Pattern.compile("[0-9]{1,9}");
    /** Cualquier Order id solo de cifras que cabe en un long: ocupa ese número. */
    private static final Pattern CIFRAS = Pattern.compile("[0-9]{1,18}");

    private PlanEstructura() {}

    public enum Motivo { INSERTAR, BORRAR, CAMBIAR, YA_ESTA, YA_NO_ESTA, ADOPTAR, CONFLICTO, ESPERAR, NO_ENCONTRADA }

    /** Lo decidido para una VentaFila: la operación (si hay), para CONFLICTO la columna («A», «G», «H») y el valor de la hoja, y
     *  para ADOPTAR (solo complementos) el SKU y la cantidad que tiene la hoja. */
    public record Paso(VentaFila fila, Motivo motivo, OpHoja op, String columna, String valorHoja, String skuLeido,
                       Integer cantidadLeida) {
        public Paso(VentaFila fila, Motivo motivo, OpHoja op, String columna, String valorHoja) {
            this(fila, motivo, op, columna, valorHoja, null, null);
        }
    }

    /** Números que no se ven en la hoja pero no se pueden dar al pedido {@code idVenta} (de otro pedido del ERP, o de un pedido
     *  viejo del Simulador en la base): lo dice quien llama, que tiene la base. */
    @FunctionalInterface
    public interface NumeroTomado {
        boolean tomado(String numero, int idVenta);

        NumeroTomado NINGUNO = (numero, idVenta) -> false;
    }

    /** Si el Order id del pedido está ocupado en la hoja por filas sin marca del ERP: el número libre siguiente. */
    public record Renumeracion(int idVenta, String anterior, String nuevo) {}

    /** {@code nuevos}: idVenta de los pedidos con todas sus filas aún por crear (ninguna escrita ni con la marca duplicada) que
     *  en esta pasada se insertan o se confirman (YA_ESTA): son los que pueden chocar con un Order id escrito a la vez. */
    public record Plan(List<Paso> pasos, List<Renumeracion> renumerar, Set<Integer> nuevos) {
        public Plan {
            pasos = List.copyOf(pasos);
            renumerar = List.copyOf(renumerar);
            nuevos = Set.copyOf(nuevos);
        }

        public Plan(List<Paso> pasos, List<Renumeracion> renumerar) {
            this(pasos, renumerar, Set.of());
        }

        /** Las operaciones no nulas de los pasos (cada una una vez: un Insertar lo comparten varias filas), de la fila mayor a la
         *  menor y, en la misma fila, primero lo que cambia la fila (Cambiar, Renumerar), luego Borrar y al final Insertar: así
         *  cada operación encuentra su fila donde estaba al leer ({@code HojaEstructura.aplicar} ordena de forma estable).
         *  En {@link #de} solo se renumeran pedidos sin filas marcadas (sus filas nuevas ya van con el número nuevo), así que no
         *  hay Renumerar aquí; para renumerar filas ya escritas está {@link #renumerarFilas}. */
        public List<OpHoja> ops() {
            Set<OpHoja> vistas = Collections.newSetFromMap(new IdentityHashMap<>());
            List<OpHoja> ops = new ArrayList<>();
            for (Paso p : pasos) if (p.op() != null && vistas.add(p.op())) ops.add(p.op());
            return ordenar(ops);
        }
    }

    /** Cliente, fecha y Order id actual de un pedido, para escribir sus filas nuevas. */
    public record CabeceraAlta(String orderId, String cliente, LocalDate fecha) {}

    /** De la fila mayor a la menor; en la misma fila: Cambiar/Renumerar, Borrar, Insertar. */
    public static List<OpHoja> ordenar(Collection<OpHoja> ops) {
        List<OpHoja> r = new ArrayList<>(ops);
        r.sort(Comparator.comparingInt(OpHoja::fila).reversed().thenComparingInt(PlanEstructura::rango));
        return r;
    }

    private static int rango(OpHoja op) {
        if (op instanceof OpHoja.Insertar) return 2;
        if (op instanceof OpHoja.Borrar) return 1;
        return 0;
    }

    /** {@code pendientes}: filas con PENDIENTE_DESDE (cualquier estado); {@code delPedido}: TODAS las VentaFila de los pedidos de los
     *  pendientes (para saber qué filas suyas están ya en la hoja); {@code marcas}: ID_VFILA → fila; {@code cabeceras}: idVenta →
     *  (orderId, cliente, fecha), obligatoria para todo pedido con filas por crear.
     *  @throws IllegalArgumentException si falta la cabecera de un pedido con filas por crear */
    public static Plan de(List<VentaFila> pendientes, List<VentaFila> delPedido, Map<Integer, Integer> marcas, TablaHoja t,
                          Map<Integer, CabeceraAlta> cabeceras) {
        return de(pendientes, delPedido, Marcas.unicas(marcas), t, cabeceras);
    }

    /** Como {@link #de(List, List, Map, TablaHoja, Map)} con marcas duplicadas: un ID_VFILA ambiguo nunca es «no está» (CREAR,
     *  EN_HOJA y BORRAR → NO_ENCONTRADA; BORRADA → ESPERAR), sus filas cuentan como marcadas (no ajenas) y su pedido nunca es
     *  nuevo ni se renumera. */
    public static Plan de(List<VentaFila> pendientes, List<VentaFila> delPedido, Marcas m, TablaHoja t,
                          Map<Integer, CabeceraAlta> cabeceras) {
        return de(pendientes, delPedido, m, t, cabeceras, NumeroTomado.NINGUNO);
    }

    /** Como {@link #de(List, List, Marcas, TablaHoja, Map)}; el número libre de un pedido que se renumera salta además los que
     *  {@code tomado} dice que no se le pueden dar. */
    public static Plan de(List<VentaFila> pendientes, List<VentaFila> delPedido, Marcas m, TablaHoja t,
                          Map<Integer, CabeceraAlta> cabeceras, NumeroTomado tomado) {
        return de(pendientes, delPedido, m, t, cabeceras, tomado, Map.of());
    }

    /** Como {@link #de(List, List, Marcas, TablaHoja, Map, NumeroTomado)}; {@code bloqueadas} (ID_VFILA → «L» o «M»): móviles por
     *  borrar que el ERP no deja quitar de la hoja (IMEI u OK puestos en el ERP después de quitarlos, aún sin escribir en la hoja):
     *  con su fila marcada son CONFLICTO en esa columna, sin operación (Important-3). */
    public static Plan de(List<VentaFila> pendientes, List<VentaFila> delPedido, Marcas m, TablaHoja t,
                          Map<Integer, CabeceraAlta> cabeceras, NumeroTomado tomado, Map<Integer, String> bloqueadas) {
        Map<Integer, String> bloqueos = bloqueadas == null ? Map.of() : bloqueadas;
        Map<Integer, Integer> marcas = m.filas();
        Ventana v = new Ventana(t, m);
        Map<Integer, Paso> decididos = new HashMap<>();
        Map<Integer, List<VentaFila>> porCrear = new TreeMap<>();
        for (VentaFila p : pendientes) {
            Integer fila = marcas.get(p.idVFila());
            if (m.ambiguas().containsKey(p.idVFila())) {
                // marca copiada: la fila está (quizá dos veces), pero no se sabe cuál es la suya
                Motivo motivo = p.estado() == VentaFila.EstadoFila.BORRADA ? Motivo.ESPERAR : Motivo.NO_ENCONTRADA;
                decididos.put(p.idVFila(), new Paso(p, motivo, null, null, null));
            } else if (p.estado() == VentaFila.EstadoFila.CREAR) {
                if (fila == null) porCrear.computeIfAbsent(p.idVenta(), k -> new ArrayList<>()).add(p);
                else if (v.ambigua(fila)) decididos.put(p.idVFila(), new Paso(p, Motivo.NO_ENCONTRADA, null, null, null));
                else decididos.put(p.idVFila(), new Paso(p, Motivo.YA_ESTA, null, null, null));
            } else if (p.estado() == VentaFila.EstadoFila.BORRADA) {
                decididos.put(p.idVFila(), new Paso(p, fila == null ? Motivo.YA_NO_ESTA : Motivo.ESPERAR, null, null, null));
            } else {
                decididos.put(p.idVFila(), marcada(p, fila, v, bloqueos.get(p.idVFila())));
            }
        }

        // Todas las filas conocidas de cada pedido (delPedido y, por si acaso, los pendientes).
        Map<Integer, VentaFila> todas = new LinkedHashMap<>();
        for (VentaFila f : delPedido) todas.put(f.idVFila(), f);
        for (VentaFila f : pendientes) todas.putIfAbsent(f.idVFila(), f);

        Set<Long> ocupados = new HashSet<>(v.numerosEnA());
        for (CabeceraAlta c : cabeceras.values()) ocupar(ocupados, c.orderId());
        for (VentaFila f : todas.values()) ocupar(ocupados, f.orderId());

        List<Grupo> grupos = new ArrayList<>();
        List<Renumeracion> renumerar = new ArrayList<>();
        Set<Integer> nuevos = new HashSet<>();
        for (Map.Entry<Integer, List<VentaFila>> e : porCrear.entrySet()) {
            int idVenta = e.getKey();
            List<VentaFila> nuevas = new ArrayList<>(e.getValue());
            nuevas.sort(Comparator.comparingInt(VentaFila::orden).thenComparingInt(VentaFila::idVFila));
            CabeceraAlta cab = cabeceras.get(idVenta);
            if (cab == null) throw new IllegalArgumentException("Falta la cabecera del pedido " + idVenta);
            String orderId = cab.orderId() != null ? cab.orderId().strip() : nuevas.get(0).orderId().strip();
            List<Integer> filasMarcadas = todas.values().stream()
                    .filter(f -> f.idVenta() == idVenta && marcas.containsKey(f.idVFila()))
                    .map(f -> marcas.get(f.idVFila())).toList();

            if (filasMarcadas.isEmpty() && todas.values().stream()
                    .anyMatch(f -> f.idVenta() == idVenta && (escrita(f) || m.ambiguas().containsKey(f.idVFila())))) {
                // Ya tiene filas escritas en la hoja pero ninguna marca única (perdidas o copiadas): ni pedido nuevo ni
                // renumeración.
                for (VentaFila n : nuevas) decididos.put(n.idVFila(), new Paso(n, Motivo.NO_ENCONTRADA, null, null, null));
                continue;
            }
            if (filasMarcadas.isEmpty()) {
                // Pedido nuevo (reglas 2 y 3): debajo de la última fila con datos, con el número libre si el suyo está ocupado.
                String escrito = orderId;
                if (v.ocupadoSinMarca(orderId) && NUMERO.matcher(orderId).matches()) {
                    escrito = siguienteLibre(orderId, v.mayorNumeroEnA(), ocupados, idVenta, tomado);
                    renumerar.add(new Renumeracion(idVenta, orderId, escrito));
                }
                String[] bc = v.byCDelCliente(cab.cliente());
                grupos.add(new Grupo(v.ultimaConDatos() + 1, Grupo.NUEVO, idVenta, filasNuevas(nuevas, escrito, bc, cab), nuevas));
                continue;
            }

            // Línea añadida a un pedido ya en la hoja (regla 4).
            if (filasMarcadas.stream().anyMatch(f -> v.fila(f) == null)) {
                for (VentaFila n : nuevas) decididos.put(n.idVFila(), new Paso(n, Motivo.ESPERAR, null, null, null));
                continue;
            }
            List<VentaFila> propias = todas.values().stream()
                    .filter(f -> f.idVenta() == idVenta && marcas.containsKey(f.idVFila()))
                    .filter(f -> !v.ambigua(marcas.get(f.idVFila())))
                    .filter(f -> mismoPedido(v.a(marcas.get(f.idVFila())), orderId)).toList();
            if (propias.isEmpty()) {
                for (VentaFila n : nuevas) decididos.put(n.idVFila(), new Paso(n, Motivo.ESPERAR, null, null, null));
                continue;
            }
            Integer primerComplemento = propias.stream()
                    .filter(f -> SincroVentas.esComplemento(f.skuHoja() != null ? f.skuHoja() : f.sku()))
                    .map(f -> marcas.get(f.idVFila())).min(Integer::compare).orElse(null);
            int ultima = propias.stream().mapToInt(f -> marcas.get(f.idVFila())).max().orElseThrow();
            String[] bc = v.byCDelPedido(orderId);
            if (bc == null) bc = v.byCDelCliente(cab.cliente());
            List<OpHoja.FilaNueva> filas = filasNuevas(nuevas, orderId, bc, cab);
            grupos.add(primerComplemento != null
                    ? new Grupo(primerComplemento, Grupo.ANTES, idVenta, filas, nuevas)
                    : new Grupo(ultima + 1, Grupo.DESPUES, idVenta, filas, nuevas));
        }

        // Un solo Insertar por fila: primero lo que va detrás de su pedido (pegado a la fila de encima), luego lo que va antes de
        // un complemento (pegado a la de debajo) y al final los pedidos nuevos, por pedido.
        grupos.sort(Comparator.comparingInt(Grupo::fila).thenComparingInt(Grupo::tipo).thenComparingInt(Grupo::idVenta));
        Map<Integer, List<Grupo>> porFila = new LinkedHashMap<>();
        for (Grupo g : grupos) porFila.computeIfAbsent(g.fila(), k -> new ArrayList<>()).add(g);
        for (Map.Entry<Integer, List<Grupo>> e : porFila.entrySet()) {
            List<OpHoja.FilaNueva> filas = new ArrayList<>();
            for (Grupo g : e.getValue()) filas.addAll(g.filas());
            OpHoja.Insertar ins = new OpHoja.Insertar(e.getKey(), List.copyOf(filas));
            for (Grupo g : e.getValue()) {
                for (VentaFila n : g.ventaFilas()) decididos.put(n.idVFila(), new Paso(n, Motivo.INSERTAR, ins, null, null));
            }
        }

        List<Paso> pasos = new ArrayList<>();
        for (VentaFila p : pendientes) pasos.add(decididos.get(p.idVFila()));
        // Pedido nuevo por su estado: filas que se crean ahora o ya marcadas sin confirmar (INSERTAR, o YA_ESTA de una CREAR), y
        // ninguna fila del pedido escrita (EN_HOJA, BORRAR) ni con la marca duplicada. Tiene que pasar por los choques.
        for (Paso paso : pasos) {
            VentaFila f = paso.fila();
            boolean creada = paso.motivo() == Motivo.INSERTAR
                    || paso.motivo() == Motivo.YA_ESTA && f.estado() == VentaFila.EstadoFila.CREAR;
            if (!creada || nuevos.contains(f.idVenta())) continue;
            boolean todasPorCrear = todas.values().stream().filter(x -> x.idVenta() == f.idVenta())
                    .noneMatch(x -> escrita(x) || m.ambiguas().containsKey(x.idVFila()));
            if (todasPorCrear) nuevos.add(f.idVenta());
        }
        return new Plan(pasos, renumerar, nuevos);
    }

    /** Una fila BORRAR o EN_HOJA, con o sin marca. {@code bloqueo}: «L» o «M» si el ERP no deja quitar este móvil (ver
     *  {@link #de(List, List, Marcas, TablaHoja, Map, NumeroTomado, Map)}); null si nada lo impide. */
    private static Paso marcada(VentaFila p, Integer fila, Ventana v, String bloqueo) {
        if (fila == null) {
            if (p.estado() != VentaFila.EstadoFila.BORRAR) return new Paso(p, Motivo.NO_ENCONTRADA, null, null, null);
            // Sin marca solo se da por borrada si no queda una fila sin marca de su pedido y su SKU: la marca se pudo perder
            // con la fila aun ahi (copiar y pegar la fila entera, borrar la marca a mano). Si una persona la volvio a quitar tras
            // el error final (Minor-6: esa fila es de otro), se da por borrada sin tocarla.
            if (p.forzarBorrado()) return new Paso(p, Motivo.YA_NO_ESTA, null, null, null);
            String skuVisto = p.skuHoja() != null ? p.skuHoja() : p.sku();
            return new Paso(p, v.filaSinMarca(p.orderId(), skuVisto) ? Motivo.NO_ENCONTRADA : Motivo.YA_NO_ESTA, null, null, null);
        }
        if (v.ambigua(fila)) return new Paso(p, Motivo.NO_ENCONTRADA, null, null, null);
        if (v.fila(fila) == null) return new Paso(p, Motivo.ESPERAR, null, null, null);
        String a = v.a(fila);
        // Una quitada de un pedido cancelado con el número ya soltado (lápida) que el volcador llegó a escribir lleva en la A el
        // número de antes: es suya (Important-2).
        boolean deAntes = p.estado() == VentaFila.EstadoFila.BORRAR && mismoPedido(a, VentasDAO.numeroDeLapida(p.orderId()));
        if (!mismoPedido(a, p.orderId()) && !deAntes) return new Paso(p, Motivo.CONFLICTO, null, "A", a);
        String g = v.texto(fila, COL_G);
        String skuVisto = p.skuHoja() != null ? p.skuHoja() : p.sku();
        if (p.estado() == VentaFila.EstadoFila.BORRAR) {
            if (!mismoSku(g, skuVisto)) return new Paso(p, Motivo.CONFLICTO, null, "G", g);
            // Un movil quitado en el ERP cuya fila ya tiene IMEI en la L o el OK en la M (picado o enviado despues de quitarlo)
            // no se borra: lo resuelve una persona. Un complemento puede llevar el OK del envio: ese si se borra.
            if (p.esMovil()) {
                String l = v.texto(fila, COL_L);
                if (SincroSimulador.esImei(l)) return new Paso(p, Motivo.CONFLICTO, null, "L", l);
                String m = v.texto(fila, LecturaSimulador.COLUMNA_M);
                if (ComparadorHoja.esOk(m)) return new Paso(p, Motivo.CONFLICTO, null, "M", m);
                // la hoja aún no lo tiene pero el ERP sí (picado o con el OK después de quitarlo): tampoco se borra
                if ("L".equals(bloqueo)) return new Paso(p, Motivo.CONFLICTO, null, "L", l == null ? "" : l);
                if ("M".equals(bloqueo)) return new Paso(p, Motivo.CONFLICTO, null, "M", m == null ? "" : m);
            }
            return new Paso(p, Motivo.BORRAR, new OpHoja.Borrar(fila), null, null);
        }
        String hTexto = v.texto(fila, COL_H);
        Integer h = entero(hTexto);
        int cantidadVista = p.cantidadHoja() != null ? p.cantidadHoja() : p.cantidad();
        boolean gComoLaVio = mismoSku(g, skuVisto);
        boolean hComoLaVio = h != null && h == cantidadVista;
        boolean quiereCambio = !mismoSku(p.sku(), skuVisto) || p.cantidad() != cantidadVista;
        if (quiereCambio) {
            // Alguien ya hizo a mano el mismo cambio: nada que escribir ni conflicto.
            if (mismoSku(g, p.sku()) && h != null && h == p.cantidad()) return new Paso(p, Motivo.YA_ESTA, null, null, null);
            if (!gComoLaVio) return new Paso(p, Motivo.CONFLICTO, null, "G", g);
            if (!hComoLaVio) return new Paso(p, Motivo.CONFLICTO, null, "H", hTexto);
            return new Paso(p, Motivo.CAMBIAR, new OpHoja.Cambiar(fila, p.sku(), p.cantidad()), null, null);
        }
        if (gComoLaVio && hComoLaVio) return new Paso(p, Motivo.YA_ESTA, null, null, null);
        // Un móvil no se adopta: su SKU solo cambia quitando y añadiendo (para que la reserva se mueva) y el lector empareja sus
        // filas por la marca con el SKU de antes; adoptarlo en silencio descuadraría. Lo resuelve una persona.
        if (p.esMovil()) {
            if (!gComoLaVio) return new Paso(p, Motivo.CONFLICTO, null, "G", g);
            return new Paso(p, Motivo.CONFLICTO, null, "H", hTexto);
        }
        // La hoja manda si el ERP no quería nada, pero solo si lo que tiene se puede guardar.
        if (g == null) return new Paso(p, Motivo.CONFLICTO, null, "G", null);
        if (h == null || h <= 0) return new Paso(p, Motivo.CONFLICTO, null, "H", hTexto);
        return new Paso(p, Motivo.ADOPTAR, null, null, null, g, h);
    }

    private static List<OpHoja.FilaNueva> filasNuevas(List<VentaFila> nuevas, String orderId, String[] bc, CabeceraAlta cab) {
        List<OpHoja.FilaNueva> r = new ArrayList<>();
        for (VentaFila n : nuevas) {
            r.add(new OpHoja.FilaNueva(n.idVFila(), orderId, bc[0], bc[1], cab.fecha(), cab.cliente(), n.sku(), n.cantidad()));
        }
        return r;
    }

    /** Tras aplicar y releer: ids de VentaFila insertadas que han quedado fuera de su pedido → se borrarán y se reintentarán.
     *  Un bloque de filas insertadas del mismo pedido está bien si la fila de encima o la de debajo del bloque tiene su Order id
     *  (las insertadas no se avalan entre ellas). No se comprueban los pedidos nuevos (sin más filas marcadas que las insertadas
     *  y sin ninguna otra escrita en la hoja, EN_HOJA o BORRAR; una BORRADA ya no está), como los decide {@link #de}, ni las
     *  insertadas sin marca o fuera de la ventana. El orderId de cada VentaFila es el actual. */
    public static List<Integer> malColocadas(List<VentaFila> insertadas, List<VentaFila> delPedido, Map<Integer, Integer> marcas,
                                             TablaHoja t) {
        return malColocadas(insertadas, delPedido, Marcas.unicas(marcas), t);
    }

    /** Con marcas duplicadas: un pedido con alguna marca ambigua no es nuevo (se comprueba). */
    public static List<Integer> malColocadas(List<VentaFila> insertadas, List<VentaFila> delPedido, Marcas m, TablaHoja t) {
        Map<Integer, Integer> marcas = m.filas();
        Ventana v = new Ventana(t, m);
        Set<Integer> idsInsertadas = new HashSet<>();
        Map<Integer, Set<Integer>> filasInsertadasDe = new HashMap<>();
        for (VentaFila f : insertadas) {
            idsInsertadas.add(f.idVFila());
            Integer fila = marcas.get(f.idVFila());
            if (fila != null) filasInsertadasDe.computeIfAbsent(f.idVenta(), k -> new HashSet<>()).add(fila);
        }
        Set<Integer> conOtrasMarcadas = new HashSet<>();
        for (VentaFila f : delPedido) {
            if (!idsInsertadas.contains(f.idVFila()) && (m.presente(f.idVFila()) || escrita(f))) {
                conOtrasMarcadas.add(f.idVenta());
            }
        }
        List<Integer> mal = new ArrayList<>();
        for (VentaFila f : insertadas) {
            Integer fila = marcas.get(f.idVFila());
            if (fila == null || !conOtrasMarcadas.contains(f.idVenta()) || v.fila(fila) == null) continue;
            Set<Integer> bloque = filasInsertadasDe.get(f.idVenta());
            int encima = fila - 1;
            while (bloque.contains(encima)) encima--;
            int debajo = fila + 1;
            while (bloque.contains(debajo)) debajo++;
            if (!mismoPedido(v.a(encima), f.orderId()) && !mismoPedido(v.a(debajo), f.orderId())) mal.add(f.idVFila());
        }
        return mal;
    }

    /** Tras aplicar y releer: pedidos cuyo Order id tiene en la hoja filas SIN marca del ERP (choque en el mismo momento), con el
     *  número libre siguiente. Llamar solo con las VentaFila (todas) de los pedidos con filas insertadas en esta pasada. El orderId
     *  de cada VentaFila es el actual. No se renumeran los Order id que no son solo cifras ni los pedidos con alguna fila escrita
     *  (EN_HOJA, BORRAR) sin marca: sus propias filas sin marca no se distinguen de las ajenas. */
    public static List<Renumeracion> choques(List<VentaFila> filas, Map<Integer, Integer> marcas, TablaHoja t) {
        return choques(filas, Marcas.unicas(marcas), t);
    }

    /** Con marcas duplicadas: un pedido con alguna marca ambigua nunca se renumera, y las filas de una marca ambigua no son
     *  ajenas. */
    public static List<Renumeracion> choques(List<VentaFila> filas, Marcas m, TablaHoja t) {
        return choques(filas, m, t, NumeroTomado.NINGUNO);
    }

    /** Como {@link #choques(List, Marcas, TablaHoja)}; el número libre salta además los que {@code tomado} no deja dar. */
    public static List<Renumeracion> choques(List<VentaFila> filas, Marcas m, TablaHoja t, NumeroTomado tomado) {
        Ventana v = new Ventana(t, m);
        Set<Integer> sinJuzgar = new HashSet<>();
        for (VentaFila f : filas) {
            boolean escritaSinMarca = escrita(f) && !m.filas().containsKey(f.idVFila());
            if (escritaSinMarca || m.ambiguas().containsKey(f.idVFila())) sinJuzgar.add(f.idVenta());
        }
        Map<Integer, String> orderIdDe = new LinkedHashMap<>();
        for (VentaFila f : filas) {
            if (f.orderId() != null && !sinJuzgar.contains(f.idVenta())) orderIdDe.putIfAbsent(f.idVenta(), f.orderId().strip());
        }
        Set<Long> ocupados = new HashSet<>(v.numerosEnA());
        for (String o : orderIdDe.values()) ocupar(ocupados, o);
        List<Renumeracion> r = new ArrayList<>();
        for (Map.Entry<Integer, String> e : orderIdDe.entrySet()) {
            String orderId = e.getValue();
            if (!NUMERO.matcher(orderId).matches() || !v.ocupadoSinMarca(orderId)) continue;
            r.add(new Renumeracion(e.getKey(), orderId, siguienteLibre(orderId, v.mayorNumeroEnA(), ocupados, e.getKey(), tomado)));
        }
        return r;
    }

    /** Un pedido nuevo cuyas filas marcadas de la ventana no tienen en la A su Order id de la base: {@code numeroHoja} es el que
     *  tienen (el primero distinto si no todas tienen el mismo) y {@code adoptable} dice si el ERP puede quedárselo (todas el mismo,
     *  solo cifras, en ninguna fila sin marca y ninguna fila del pedido en conflicto). Que no sea de otro pedido (del ERP o viejo
     *  del Simulador) lo comprueba quien llama. */
    public record ADistinta(int idVenta, String numeroBase, String numeroHoja, boolean adoptable) {}

    /** Los pedidos nuevos por estado (todas sus filas por crear, ninguna con la marca duplicada) con alguna fila pendiente y alguna
     *  fila por crear marcada (pendiente o ya en conflicto) cuya A no es su Order id. Las filas marcadas fuera de la ventana no
     *  cuentan (si no queda ninguna dentro, no se juzga). */
    public static List<ADistinta> aDistinta(List<VentaFila> pendientes, List<VentaFila> delPedido, Marcas m, TablaHoja t) {
        Ventana v = new Ventana(t, m);
        Map<Integer, VentaFila> todas = new LinkedHashMap<>();
        for (VentaFila f : delPedido) todas.put(f.idVFila(), f);
        for (VentaFila f : pendientes) todas.putIfAbsent(f.idVFila(), f);
        Set<Integer> conPendientes = new HashSet<>();
        for (VentaFila p : pendientes) conPendientes.add(p.idVenta());
        Set<Integer> ventas = new java.util.LinkedHashSet<>();
        for (VentaFila f : todas.values()) {
            if (conPendientes.contains(f.idVenta()) && f.estado() == VentaFila.EstadoFila.CREAR && m.filas().containsKey(f.idVFila())) {
                ventas.add(f.idVenta());
            }
        }
        List<ADistinta> r = new ArrayList<>();
        for (int idVenta : ventas) {
            List<VentaFila> delMismo = todas.values().stream().filter(f -> f.idVenta() == idVenta).toList();
            if (delMismo.stream().anyMatch(f -> escrita(f) || m.ambiguas().containsKey(f.idVFila()))) continue;
            String base = delMismo.get(0).orderId() == null ? "" : delMismo.get(0).orderId().strip();
            List<String> enA = new ArrayList<>();
            for (VentaFila f : delMismo) {
                Integer fila = m.filas().get(f.idVFila());
                if (fila == null || v.fila(fila) == null) continue;
                String a = v.a(fila);
                enA.add(a == null ? "" : a);
            }
            if (enA.isEmpty() || enA.stream().allMatch(base::equals)) continue;
            String distinto = enA.stream().filter(a -> !a.equals(base)).findFirst().orElseThrow();
            boolean adoptable = enA.stream().allMatch(distinto::equals) && NUMERO.matcher(distinto).matches()
                    && !v.ocupadoSinMarca(distinto) && delMismo.stream().noneMatch(f -> f.conflictoEn() != null);
            r.add(new ADistinta(idVenta, base, distinto, adoptable));
        }
        return r;
    }

    /** Renumerar de las filas marcadas del pedido {@code r} que la hoja aún tiene con el número anterior (las de fuera de la
     *  ventana o con otro Order id no se tocan). */
    public static List<OpHoja> renumerarFilas(Renumeracion r, List<VentaFila> filas, Map<Integer, Integer> marcas, TablaHoja t) {
        return renumerarFilas(r, filas, Marcas.unicas(marcas), t);
    }

    public static List<OpHoja> renumerarFilas(Renumeracion r, List<VentaFila> filas, Marcas m, TablaHoja t) {
        Map<Integer, Integer> marcas = m.filas();
        Ventana v = new Ventana(t, m);
        List<OpHoja> ops = new ArrayList<>();
        for (VentaFila f : filas) {
            Integer fila = marcas.get(f.idVFila());
            if (f.idVenta() != r.idVenta() || fila == null || v.ambigua(fila) || v.fila(fila) == null) continue;
            if (mismoPedido(v.a(fila), r.anterior())) ops.add(new OpHoja.Renumerar(fila, r.nuevo()));
        }
        return ordenar(ops);
    }

    /** max(mayor Order id numérico de la tabla, el propio) + 1, saltando los ocupados y los tomados; lo apunta como ocupado. */
    private static String siguienteLibre(String propio, long mayorEnA, Set<Long> ocupados, int idVenta, NumeroTomado tomado) {
        long n = Math.max(mayorEnA, Long.parseLong(propio)) + 1;
        while (ocupados.contains(n) || tomado.tomado(String.valueOf(n), idVenta)) n++;
        ocupados.add(n);
        return String.valueOf(n);
    }

    private static void ocupar(Set<Long> ocupados, String orderId) {
        if (orderId == null) return;
        String s = orderId.strip();
        if (CIFRAS.matcher(s).matches()) ocupados.add(Long.parseLong(s));
    }

    /** La fila está (o debería estar) escrita en la hoja: EN_HOJA o BORRAR. Una BORRADA ya no está; una CREAR aún no. */
    private static boolean escrita(VentaFila f) {
        return f.estado() == VentaFila.EstadoFila.EN_HOJA || f.estado() == VentaFila.EstadoFila.BORRAR;
    }

    private static boolean mismoPedido(String a, String orderId) {
        return a != null && orderId != null && a.equals(orderId.strip());
    }

    private static boolean mismoSku(String a, String b) {
        return a != null && b != null && a.strip().equalsIgnoreCase(b.strip());
    }

    private static String normal(String s) {
        return s == null ? "" : s.strip().toLowerCase(Locale.ROOT);
    }

    private static Integer entero(String s) {
        if (s == null) return null;
        try {
            return Integer.valueOf(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Filas nuevas de un pedido que van juntas a una fila. {@code tipo}: DESPUES (detrás de su pedido), ANTES (antes de un
     *  complemento suyo), NUEVO (pedido nuevo, debajo de la última fila con datos). */
    private record Grupo(int fila, int tipo, int idVenta, List<OpHoja.FilaNueva> filas, List<VentaFila> ventaFilas) {
        static final int DESPUES = 0;
        static final int ANTES = 1;
        static final int NUEVO = 2;
    }

    /** La tabla leída por número de fila, con las marcas. */
    private static final class Ventana {
        private final TablaHoja t;
        private final Map<Integer, TablaHoja.Fila> porNumero = new HashMap<>();
        private final Set<Integer> filasMarcadas;
        private final Map<Integer, Integer> marcasPorFila = new HashMap<>();
        private final int primera;
        private final int ultimaConDatos;

        /** Las filas de las marcas ambiguas cuentan como marcadas (no son ajenas) y, si comparten fila con otra, la hacen ambigua. */
        Ventana(TablaHoja t, Marcas marcas) {
            this.t = t;
            int min = Integer.MAX_VALUE;
            int ultima = -1;
            for (TablaHoja.Fila f : t.filas()) {
                porNumero.put(f.numero(), f);
                min = Math.min(min, f.numero());
                if (f.celdas().stream().anyMatch(c -> TablaHoja.texto(c) != null)) ultima = Math.max(ultima, f.numero());
            }
            primera = t.filas().isEmpty() ? 2 : min;
            ultimaConDatos = ultima >= 0 ? ultima : primera - 1;
            List<Integer> todas = marcas.todasLasFilas();
            filasMarcadas = new HashSet<>(todas);
            for (Integer fila : todas) marcasPorFila.merge(fila, 1, Integer::sum);
        }

        /** La fila de la ventana; null si está por encima de su primera fila o no está en la tabla. */
        TablaHoja.Fila fila(int numero) {
            return numero < primera ? null : porNumero.get(numero);
        }

        /** Más de una VentaFila con marca en esa fila: no se sabe de cuál es. */
        boolean ambigua(int numero) {
            return marcasPorFila.getOrDefault(numero, 0) > 1;
        }

        int ultimaConDatos() {
            return ultimaConDatos;
        }

        String texto(int numero, String columna) {
            TablaHoja.Fila f = fila(numero);
            return f == null ? null : TablaHoja.texto(t.celda(f, columna));
        }

        String a(int numero) {
            return texto(numero, COL_A);
        }

        /** El Order id está en la columna A en alguna fila sin marca del ERP. */
        boolean ocupadoSinMarca(String orderId) {
            for (TablaHoja.Fila f : t.filas()) {
                if (!filasMarcadas.contains(f.numero()) && mismoPedido(TablaHoja.texto(t.celda(f, COL_A)), orderId)) return true;
            }
            return false;
        }

        /** Hay una fila sin marca del ERP con ese Order id en la A y ese SKU en la G (sin distinguir mayusculas ni espacios). */
        boolean filaSinMarca(String orderId, String sku) {
            for (TablaHoja.Fila f : t.filas()) {
                if (filasMarcadas.contains(f.numero()) || f.numero() < primera) continue;
                if (mismoPedido(TablaHoja.texto(t.celda(f, COL_A)), orderId) && mismoSku(TablaHoja.texto(t.celda(f, COL_G)), sku)) {
                    return true;
                }
            }
            return false;
        }

        Set<Long> numerosEnA() {
            Set<Long> r = new HashSet<>();
            for (TablaHoja.Fila f : t.filas()) ocupar(r, TablaHoja.texto(t.celda(f, COL_A)));
            return r;
        }

        long mayorNumeroEnA() {
            long mayor = 0;
            for (TablaHoja.Fila f : t.filas()) {
                String a = TablaHoja.texto(t.celda(f, COL_A));
                if (a != null && NUMERO.matcher(a).matches()) mayor = Math.max(mayor, Long.parseLong(a));
            }
            return mayor;
        }

        /** B y C de la última fila (mayor número) con B o C cuyo cliente (F) es ese; vacías si no hay. */
        String[] byCDelCliente(String cliente) {
            String buscado = normal(cliente);
            return byCDeLaUltima(f -> !buscado.isEmpty() && buscado.equals(normal(TablaHoja.texto(t.celda(f, COL_F)))),
                    new String[] {"", ""});
        }

        /** B y C de la última fila del pedido con B o C; null si no hay ninguna en la ventana. */
        String[] byCDelPedido(String orderId) {
            return byCDeLaUltima(f -> mismoPedido(TablaHoja.texto(t.celda(f, COL_A)), orderId), null);
        }

        /** La última fila que cumple y tiene B o C (una fila con las dos vacías no dice nada). */
        private String[] byCDeLaUltima(java.util.function.Predicate<TablaHoja.Fila> cumple, String[] siNo) {
            TablaHoja.Fila mejor = null;
            for (TablaHoja.Fila f : t.filas()) {
                boolean conByC = TablaHoja.texto(t.celda(f, COL_B)) != null || TablaHoja.texto(t.celda(f, COL_C)) != null;
                if (conByC && cumple.test(f) && (mejor == null || f.numero() > mejor.numero())) mejor = f;
            }
            if (mejor == null) return siNo;
            return new String[] {Objects.requireNonNullElse(TablaHoja.texto(t.celda(mejor, COL_B)), ""),
                    Objects.requireNonNullElse(TablaHoja.texto(t.celda(mejor, COL_C)), "")};
        }
    }
}
