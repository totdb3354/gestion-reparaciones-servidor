package com.reparaciones.servidor.pedidos;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Plan puro (sin Spring ni base de datos) de la sincronizacion con la pestana «Registro actividad» del Simulador.
 *  Compara las lineas leidas del Sheet con las filas que el ERP ya tiene y dice que insertar, cerrar, marcar, corregir y a que
 *  filas cerradas quitar el IMEI. Manda el Simulador: la columna L siempre gana y el ERP la refleja. La identidad de una linea
 *  es pedido + SKU (sin distinguir mayusculas) + su orden entre las lineas del mismo pedido y SKU en el Sheet (nunca el numero
 *  de fila del Sheet); antes, cada fila cerrada con IMEI se empareja con la linea que tiene ese mismo IMEI.
 *  La columna L solo manda de tres formas: un IMEI (15 cifras) cierra la linea, una palabra de cancelacion
 *  ({@link #esCancelacion}) la marca CANCELADO y cualquier otro texto se trata exactamente como la L vacia: la linea sigue
 *  pendiente (y con su reserva) y no se marca; si traia una marca vieja de texto del Simulador, se le quita.
 *  Desde la 1.3.0, una linea cuya columna M («Rectifica a factura (si procede)») empieza por «cancel» (cancelado, cancelada...;
 *  «no» o «anul...» no cuentan ahi) cuenta como si no estuviera, sea lo que sea su L; su pedido sigue presente.
 *  Una linea sin fecha cuenta como de hoy: entra como reciente, con FECHA = hoy y FECHA_COMPRA = null.
 *  Solo se tocan las marcas del Simulador (nota que empieza por {@link #PREFIJO_NOTA}); una marca puesta a mano no se toca.
 *  Sin cliente (nulo o en blanco) el plan va vacio. Solo se leen las ultimas filas del Sheet: un pedido con una linea en la
 *  primera fila leida esta cortado y no se toca, y uno que ya no sale solo se da por desaparecido si es posterior a lo mas
 *  antiguo leido. */
public final class SincroSimulador {

    private static final Logger log = LoggerFactory.getLogger(SincroSimulador.class);

    public static final String ORIGEN = "SIMULADOR";
    public static final String PREFIJO_NOTA = "Simulador: ";

    private SincroSimulador() {}

    /** Una linea del Registro actividad, ya leida (fila real del Sheet solo para los mensajes). {@code m}: el texto de la columna
     *  «Rectifica a factura (si procede)» (null si esta vacia o la hoja no la tiene). */
    public record Linea(int fila, String orderId, LocalDate fecha, String cliente, String sku, String imeiOTexto, String m) {
        public Linea(int fila, String orderId, LocalDate fecha, String cliente, String sku, String imeiOTexto) {
            this(fila, orderId, fecha, cliente, sku, imeiOTexto, null);
        }

        /** La M empieza por «cancel» ({@link #esCancelacionEnM}): la linea cuenta como si ya no estuviera en el Sheet (1.3.0). */
        public boolean anuladaEnM() {
            return esCancelacionEnM(m);
        }
    }
    /** imei null = la linea ya no esta o cambio. */
    public record Cierre(int idFila, String imei) {}
    /** Marca CANCELADO (la planifica este plan) o EN_REVISION (solo la pone LecturaSimulador por un IMEI repetido); marca y nota
     *  null = quitar la marca. */
    public record Nota(int idFila, String marca, String nota) {}
    /** Fila cerrada: imei nuevo de la L, o null = reabrir sin IMEI. */
    public record Correccion(int idFila, String imei) {}
    /** {@code insertar}: filas nuevas; traen el IMEI si la L lo tiene (se cierran al insertarlas) y {@code marca}/{@code marcaNota}
     *  si la L es una cancelacion (se marcan al insertarlas). {@code quitarImei}: ids de filas cerradas con IMEI cuya linea ya no esta en
     *  el Sheet; el ERP les quita el IMEI y siguen cerradas. {@code retenidos}: pedidos de la hoja con lineas sin marca cuyo numero
     *  es el de un pedido del ERP aun sin escribir (C-1): no se dan de alta hasta que el ERP lo escriba o lo renumere; la lectura
     *  avisa de cuantos hay. */
    public record Plan(List<FilaPedido> insertar, List<Cierre> cerrar, List<Nota> notas, List<Correccion> corregir,
                       List<Integer> quitarImei, Map<Integer, Integer> emparejadas, Map<String, Integer> filaDeNueva,
                       List<Espera> enEspera, List<String> retenidos) {
        public Plan(List<FilaPedido> insertar, List<Cierre> cerrar, List<Nota> notas, List<Correccion> corregir,
                    List<Integer> quitarImei, Map<Integer, Integer> emparejadas, Map<String, Integer> filaDeNueva) {
            this(insertar, cerrar, notas, corregir, quitarImei, emparejadas, filaDeNueva, List.of(), List.of());
        }

        public Plan(List<FilaPedido> insertar, List<Cierre> cerrar, List<Nota> notas, List<Correccion> corregir,
                    List<Integer> quitarImei, Map<Integer, Integer> emparejadas, Map<String, Integer> filaDeNueva,
                    List<Espera> enEspera) {
            this(insertar, cerrar, notas, corregir, quitarImei, emparejadas, filaDeNueva, enEspera, List.of());
        }
    }

    /** Un pedido con {@code lineas} lineas sobrantes que no se dan de alta en esta lectura porque {@code protegidas} (filas del ERP
     *  por crear, de su mismo SKU) aun no tienen pareja. */
    public record Espera(String pedido, List<Integer> protegidas, int lineas) {}

    /** Las filas que crea el ERP (fase 2, entrega 2). {@code marcadas}: fila de la hoja → ID_FILA, por la marca oculta del ERP
     *  (solo marcas unicas de filas de movil). {@code filasAmbiguas}: filas de la hoja con una marca repetida (una fila copiada a
     *  mano la arrastra): no se emparejan ni entran como nuevas; las arregla una persona. {@code protegidas}: ID_FILA de las lineas
     *  del ERP que aun no estan en la hoja (por crear) o de una marca repetida: nunca se cierran ni se les quita el IMEI.
     *  {@code pedidosPorEscribir}: Order id de los pedidos del ERP sin ninguna fila en la hoja todavia: se dejan en espera como
     *  los pedidos cortados (C-1: un pedido de la hoja con el mismo numero no se funde con el del ERP). {@code ignoradas}: filas de
     *  la hoja con la marca de una fila del ERP de un pedido cancelado con lapida aun no BORRADA: sus lineas no se miran en ningun
     *  paso, como si no estuvieran (su A es la del numero soltado, que puede ser ya de un pedido de un script). */
    public record DelErp(Map<Integer, Integer> marcadas, Set<Integer> filasAmbiguas, Set<Integer> protegidas,
                         Set<String> pedidosPorEscribir, Set<Integer> ignoradas) {
        /** Sin filas del ERP: el plan de siempre. */
        public static final DelErp NADA = new DelErp(Map.of(), Set.of(), Set.of(), Set.of(), Set.of());

        public DelErp {
            marcadas = marcadas == null ? Map.of() : marcadas;
            filasAmbiguas = filasAmbiguas == null ? Set.of() : filasAmbiguas;
            protegidas = protegidas == null ? Set.of() : protegidas;
            pedidosPorEscribir = pedidosPorEscribir == null ? Set.of() : pedidosPorEscribir;
            ignoradas = ignoradas == null ? Set.of() : ignoradas;
        }

        /** Sin filas de pedidos con lapida. */
        public DelErp(Map<Integer, Integer> marcadas, Set<Integer> filasAmbiguas, Set<Integer> protegidas,
                      Set<String> pedidosPorEscribir) {
            this(marcadas, filasAmbiguas, protegidas, pedidosPorEscribir, Set.of());
        }

        /** Sin pedidos del ERP por escribir. */
        public DelErp(Map<Integer, Integer> marcadas, Set<Integer> filasAmbiguas, Set<Integer> protegidas) {
            this(marcadas, filasAmbiguas, protegidas, Set.of());
        }
    }

    /** Qué clientes del Registro entran. Sin mayusculas ni espacios alrededor. */
    public interface FiltroClientes {
        boolean incluye(String cliente);

        /** Solo ese cliente (fase 1). Nulo o en blanco: ninguno. */
        static FiltroClientes uno(String cliente) {
            if (cliente == null || cliente.isBlank()) return c -> false;
            String k = clave(cliente);
            return c -> c != null && clave(c).equals(k);
        }

        /** Todos menos esos (fase 2). Un cliente vacio nunca entra. */
        static FiltroClientes todosMenos(java.util.Collection<String> excluidos) {
            Set<String> fuera = new java.util.HashSet<>();
            for (String e : excluidos) if (e != null && !e.isBlank()) fuera.add(clave(e));
            return c -> c != null && !c.isBlank() && !fuera.contains(clave(c));
        }

        private static String clave(String c) {
            return c.strip().toLowerCase(Locale.ROOT);
        }
    }

    public static boolean esMovil(String sku) {
        return sku != null && sku.strip().matches("(?i)^i(\\d|air).*");
    }

    /** 15 cifras exactas. */
    public static boolean esImei(String texto) {
        return texto != null && texto.strip().matches("\\d{15}");
    }

    /** Palabra de cancelacion, sin distinguir mayusculas ni tildes: empieza por «cancel» (cancelar, cancelado, cancelada...) o por
     *  «anul» (anulado, anular...), o su primera palabra es exactamente «no» («no», «no se envia»; no «nota» ni «nd»). */
    public static boolean esCancelacion(String texto) {
        if (texto == null) return false;
        String t = normalizar(texto);
        if (t.startsWith("cancel") || t.startsWith("anul")) return true;
        return t.equals("no") || (t.startsWith("no") && Character.isWhitespace(t.charAt(2)));
    }

    /** Columna M: solo cuenta un texto que empieza por «cancel», sin distinguir mayusculas ni tildes («no» o «anul...» no cuentan). */
    public static boolean esCancelacionEnM(String texto) {
        return texto != null && normalizar(texto).startsWith("cancel");
    }

    private static String normalizar(String texto) {
        return Normalizer.normalize(texto.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    /** La L no dice nada que el ERP deba aplicar: vacia o cualquier texto que no sea IMEI ni cancelacion. */
    private static boolean pendiente(String t) {
        return !esImei(t) && !esCancelacion(t);
    }

    /** Como si se hubiera leido la hoja entera: ningun pedido cortado y cualquier pedido ausente se da por desaparecido. */
    public static Plan de(List<Linea> lineas, List<FilaPedido> existentes, String cliente, LocalDate hoy, int diasEntrada) {
        return de(lineas, existentes, cliente, hoy, diasEntrada, 0, LocalDate.MIN);
    }

    /** @param existentes      todas las filas SIMULADOR (vivas y cerradas) de los pedidos que salen en {@code lineas}
     *                         mas las vivas de cualquier pedido.
     *  @param primeraFila     la primera fila (la mas antigua) de lo leido; 0 = se leyo la hoja entera. El pedido que tiene una
     *                         linea en ella esta cortado (sus otras lineas pueden quedar por encima, sin leer): no se toca nada suyo.
     *  @param fechaMasAntigua la fecha mas antigua de lo leido ({@link LocalDate#MIN} con la hoja entera; null si no se leyo
     *                         ninguna). Un pedido que ya no sale solo se da por desaparecido si su FECHA es posterior: si no,
     *                         puede haber salido de la ventana por arriba y se deja como esta. */
    public static Plan de(List<Linea> lineas, List<FilaPedido> existentes, String cliente, LocalDate hoy, int diasEntrada,
                          int primeraFila, LocalDate fechaMasAntigua) {
        // Sin cliente no se sabe que lineas son nuestras: no se toca nada (tampoco se cierran pedidos).
        if (cliente == null || cliente.isBlank())
            return new Plan(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                    new LinkedHashMap<>(), new LinkedHashMap<>());
        return de(lineas, existentes, FiltroClientes.uno(cliente), hoy, diasEntrada, primeraFila, fechaMasAntigua);
    }

    /** Igual que la anterior pero con un filtro de clientes (uno solo, o todos menos los excluidos). */
    public static Plan de(List<Linea> lineas, List<FilaPedido> existentes, FiltroClientes filtro, LocalDate hoy, int diasEntrada,
                          int primeraFila, LocalDate fechaMasAntigua) {
        return de(lineas, existentes, filtro, hoy, diasEntrada, primeraFila, fechaMasAntigua, DelErp.NADA);
    }

    /** Con las filas marcadas por el ERP y las protegidas (sin marcas ambiguas). */
    public static Plan de(List<Linea> lineas, List<FilaPedido> existentes, FiltroClientes filtro, LocalDate hoy, int diasEntrada,
                          int primeraFila, LocalDate fechaMasAntigua, Map<Integer, Integer> marcadas, Set<Integer> protegidas) {
        return de(lineas, existentes, filtro, hoy, diasEntrada, primeraFila, fechaMasAntigua, new DelErp(marcadas, Set.of(), protegidas));
    }

    /** Con las filas del ERP ({@link DelErp}): paso 0, antes del A, cada linea de una fila marcada se empareja con su ID_FILA si es
     *  una fila del mismo pedido (viva o cerrada con IMEI); esa linea y esa fila ya no pasan por A, B ni C. Las lineas de filas
     *  ambiguas no se miran (su pedido sigue presente). Las protegidas sin pareja no van a C ni al paso 4 y hacen esperar a las
     *  lineas sobrantes de su mismo SKU (sin marca no se sabe si una de ellas es la protegida ya escrita). */
    public static Plan de(List<Linea> lineas, List<FilaPedido> existentes, FiltroClientes filtro, LocalDate hoy, int diasEntrada,
                          int primeraFila, LocalDate fechaMasAntigua, DelErp delErp) {
        if (delErp == null) delErp = DelErp.NADA;
        Map<Integer, Integer> marcadas = delErp.marcadas();
        Set<Integer> filasAmbiguas = delErp.filasAmbiguas();
        Set<Integer> protegidas = delErp.protegidas();
        List<FilaPedido> insertar = new ArrayList<>();
        List<Cierre> cerrar = new ArrayList<>();
        List<Nota> notas = new ArrayList<>();
        List<Correccion> corregir = new ArrayList<>();
        List<Integer> quitarImei = new ArrayList<>();
        Map<Integer, Integer> emparejadas = new LinkedHashMap<>();
        Map<String, Integer> filaDeNueva = new LinkedHashMap<>();
        List<Espera> enEspera = new ArrayList<>();

        // 1. Lineas del cliente, de movil y con pedido, agrupadas por pedido y SKU en el orden del Sheet. Las de un pedido del ERP
        // cancelado con lapida (aun en la hoja hasta que el volcador las borre) no se miran: ni hacen presente su pedido.
        Set<Integer> ignoradas = delErp.ignoradas();
        Map<String, Map<String, List<Linea>>> porPedido = new LinkedHashMap<>();
        for (Linea l : lineas) {
            if (ignoradas.contains(l.fila())) continue;
            if (!filtro.incluye(l.cliente())) continue;
            if (!esMovil(l.sku())) continue;
            if (l.orderId() == null || l.orderId().isBlank()) continue;
            Map<String, List<Linea>> porSku = porPedido.computeIfAbsent(l.orderId().strip(), k -> new LinkedHashMap<>());
            // Anulada en la M (1.3.0): como si no estuviera, pero su pedido sigue presente (sus filas se miran en el paso 3,
            // no en el 4, que no las tocaria fuera de la ventana de fechas).
            if (l.anuladaEnM()) continue;
            // Con una marca repetida (fila copiada a mano): tampoco se mira; su pedido sigue presente.
            if (filasAmbiguas.contains(l.fila())) continue;
            porSku.computeIfAbsent(claveSku(l.sku()), k -> new ArrayList<>()).add(l);
        }

        // Pedidos cortados por la ventana: los de la primera fila leida (de cualquier cliente o SKU, que el pedido es el mismo).
        Set<String> cortados = new LinkedHashSet<>();
        if (primeraFila > 0)
            for (Linea l : lineas)
                if (l.fila() == primeraFila && l.orderId() != null && !l.orderId().isBlank()) cortados.add(l.orderId().strip());
        // Un pedido del ERP sin ninguna fila en la hoja todavia: su numero espera como un pedido cortado. Si la hoja ya tiene ese
        // numero (un script lo escribio a la vez), sus lineas no se meten bajo el pedido del ERP; cuando el volcador lo renumere,
        // el numero queda libre y entran como un pedido aparte.
        Set<String> porVentana = Set.copyOf(cortados);
        List<String> retenidos = new ArrayList<>();
        for (String p : delErp.pedidosPorEscribir()) {
            if (p == null || p.isBlank()) continue;
            String pedido = p.strip();
            cortados.add(pedido);
            // Retenido: la hoja tiene lineas de ese numero sin marca del ERP (las de un script) y no esta cortado por la ventana.
            Map<String, List<Linea>> suyas = porPedido.get(pedido);
            if (suyas != null && !porVentana.contains(pedido) && !retenidos.contains(pedido)
                    && suyas.values().stream().flatMap(List::stream).anyMatch(l -> !marcadas.containsKey(l.fila())))
                retenidos.add(pedido);
        }

        Map<String, List<FilaPedido>> erpPorPedido = new LinkedHashMap<>();
        for (FilaPedido f : existentes) {
            if (f.pedido() != null) erpPorPedido.computeIfAbsent(f.pedido().strip(), k -> new ArrayList<>()).add(f);
        }

        for (var entrada : porPedido.entrySet()) {
            String pedido = entrada.getKey();
            if (cortados.contains(pedido)) continue;
            Map<String, List<Linea>> porSku = entrada.getValue();
            List<FilaPedido> erp = erpPorPedido.get(pedido);

            if (erp == null || erp.isEmpty()) {
                // 2. Pedido nuevo: entra si alguna linea esta pendiente y es reciente (sin fecha cuenta como de hoy). Una linea con
                // marca del ERP es de una fila del ERP que ya existe (p. ej. la de un pedido cancelado que soltó su número, aún en la
                // hoja hasta que el volcador la borre): nunca abre ni se une a un pedido nuevo; aqui no se mira.
                List<Linea> sinMarca = porSku.values().stream().flatMap(List::stream)
                        .filter(l -> !marcadas.containsKey(l.fila())).toList();
                boolean entra = sinMarca.stream().anyMatch(l -> {
                    LocalDate f = l.fecha() != null ? l.fecha() : hoy;
                    return pendiente(texto(l)) && !f.isBefore(hoy.minusDays(diasEntrada));
                });
                if (!entra) continue;
                // POSICION en el orden del Sheet entre todas las lineas del pedido.
                List<Linea> enOrden = sinMarca.stream().sorted(Comparator.comparingInt(Linea::fila)).toList();
                int pos = 1;
                for (Linea l : enOrden) {
                    insertar.add(nueva(l, pedido, pos, hoy));
                    filaDeNueva.put(pedido + "#" + pos, l.fila());
                    pos++;
                }
                continue;
            }

            // 3. Pedido que ya existe. Las lineas anadidas entran detras de la mayor POSICION del pedido entero.
            int maxPos = erp.stream().map(FilaPedido::posicion).filter(p -> p != null).mapToInt(Integer::intValue).max().orElse(0);
            // 0. Por la marca del ERP: la linea de una fila marcada se queda con su ID_FILA si es de este pedido (en el orden de la
            // hoja: si dos lineas marcan la misma fila, la primera).
            Set<Integer> yaEmparejadas = new HashSet<>();
            if (!marcadas.isEmpty()) {
                Map<Integer, FilaPedido> erpPorId = new LinkedHashMap<>();
                for (FilaPedido f : erp) erpPorId.put(f.id(), f);
                List<Linea> enOrden = porSku.values().stream().flatMap(List::stream).sorted(Comparator.comparingInt(Linea::fila)).toList();
                Set<Integer> filasEmparejadas = new HashSet<>();
                for (Linea l : enOrden) {
                    Integer id = marcadas.get(l.fila());
                    if (id == null) continue;
                    FilaPedido f = erpPorId.get(id);
                    if (!emparejablePorMarca(f) || yaEmparejadas.contains(id)) {
                        if (f == null) log.debug("Pedidos: la marca del ERP de una linea apunta a la fila {} de otro pedido", id);
                        continue;
                    }
                    emparejadas.put(l.fila(), id);
                    emparejar(l, f, cerrar, notas, corregir);
                    yaEmparejadas.add(id);
                    filasEmparejadas.add(l.fila());
                }
                for (List<Linea> deUnSku : porSku.values()) deUnSku.removeIf(l -> filasEmparejadas.contains(l.fila()));
            }
            // Las cerradas sin IMEI no se emparejan: solo vienen de una linea que ya desaparecio. Las protegidas tampoco (aun no
            // estan en la hoja, o su marca esta repetida): no se emparejan por huella ni se cierran.
            Map<String, List<FilaPedido>> erpPorSku = new LinkedHashMap<>();
            Map<String, List<Integer>> protegidasPorSku = new LinkedHashMap<>();
            for (FilaPedido f : erp) {
                if (yaEmparejadas.contains(f.id())) continue;
                if (!f.viva() && f.imei() == null) continue;
                if (protegidas.contains(f.id())) {
                    protegidasPorSku.computeIfAbsent(claveSku(f.sku()), k -> new ArrayList<>()).add(f.id());
                    continue;
                }
                erpPorSku.computeIfAbsent(claveSku(f.sku()), k -> new ArrayList<>()).add(f);
            }
            for (List<FilaPedido> g : erpPorSku.values()) {
                g.sort(Comparator.comparing(FilaPedido::posicion, Comparator.nullsLast(Comparator.naturalOrder())));
            }
            Set<String> skus = new LinkedHashSet<>(porSku.keySet());
            skus.addAll(erpPorSku.keySet());
            List<Integer> esperanA = new ArrayList<>();
            int lineasEnEspera = 0;
            for (String sku : skus) {
                List<Linea> sheet = new ArrayList<>(porSku.getOrDefault(sku, List.of()));
                List<FilaPedido> filas = new ArrayList<>(erpPorSku.getOrDefault(sku, List.of()));
                // A. Cada fila con IMEI se queda con la linea que tiene ese mismo IMEI: la cerrada no tiene nada que hacer; la viva
                // (fase 2: el IMEI lo pico logistica en el ERP) se cierra con el. Asi, picar una de varias lineas del mismo SKU nunca
                // empareja su IMEI con otra fila (que lo daria por repetido) ni cambia las parejas de una lectura a otra.
                for (var it = filas.iterator(); it.hasNext(); ) {
                    FilaPedido f = it.next();
                    if (f.imei() == null || f.imei().isBlank()) continue;
                    for (int i = 0; i < sheet.size(); i++) {
                        if (texto(sheet.get(i)).equals(f.imei().strip())) {
                            emparejadas.put(sheet.get(i).fila(), f.id());
                            if (f.viva()) emparejar(sheet.get(i), f, cerrar, notas, corregir);
                            sheet.remove(i);
                            it.remove();
                            break;
                        }
                    }
                }
                // B. El resto, por orden (filas del ERP por POSICION y lineas en el orden del Sheet): primero las lineas con IMEI
                // con las cerradas y las vacias o con otro texto con las vivas; despues, lo que sobre de cada lado entre si. Asi, borrar
                // una linea no reabre una cerrada a la vez que cierra una viva.
                List<Linea> conImei = new ArrayList<>();
                List<Linea> sinImei = new ArrayList<>();
                for (Linea l : sheet) (esImei(texto(l)) ? conImei : sinImei).add(l);
                List<FilaPedido> cerradas = new ArrayList<>();
                List<FilaPedido> vivas = new ArrayList<>();
                for (FilaPedido f : filas) (f.viva() ? vivas : cerradas).add(f);
                emparejarEnOrden(conImei, cerradas, cerrar, notas, corregir, emparejadas);
                emparejarEnOrden(sinImei, vivas, cerrar, notas, corregir, emparejadas);
                emparejarEnOrden(conImei, vivas, cerrar, notas, corregir, emparejadas);
                emparejarEnOrden(sinImei, cerradas, cerrar, notas, corregir, emparejadas);
                // C. Filas sin pareja (la viva se cierra sin IMEI, a la cerrada se le quita) y lineas sobrantes (entran detras).
                List<FilaPedido> sobrantes = new ArrayList<>(vivas);
                sobrantes.addAll(cerradas);
                sobrantes.sort(Comparator.comparing(FilaPedido::posicion, Comparator.nullsLast(Comparator.naturalOrder())));
                for (FilaPedido f : sobrantes) sinLinea(f, cerrar, quitarImei);
                List<Linea> nuevas = new ArrayList<>(conImei);
                nuevas.addAll(sinImei);
                // Con una protegida sin pareja de este SKU, una sobrante podria ser ella (escrita, con la marca sin encontrar):
                // no se da de alta otra fila (reservaria otro movil); entra en una lectura posterior si sigue sobrando.
                if (protegidasPorSku.containsKey(sku)) {
                    if (!nuevas.isEmpty()) {
                        esperanA.addAll(protegidasPorSku.get(sku));
                        lineasEnEspera += nuevas.size();
                    }
                    continue;
                }
                nuevas.sort(Comparator.comparingInt(Linea::fila));
                for (Linea l : nuevas) {
                    insertar.add(nueva(l, pedido, ++maxPos, hoy));
                    filaDeNueva.put(pedido + "#" + maxPos, l.fila());
                }
            }
            if (lineasEnEspera > 0) {
                Collections.sort(esperanA);
                enEspera.add(new Espera(pedido, List.copyOf(esperanA), lineasEnEspera));
            }
        }

        // 4. Pedidos que ya no salen en las lineas: cada fila es una fila sin pareja, pero solo si deberia estar dentro de lo leido
        // (su FECHA es posterior a la mas antigua leida). Un pedido cortado tampoco se toca aqui.
        for (var e : erpPorPedido.entrySet()) {
            if (porPedido.containsKey(e.getKey()) || cortados.contains(e.getKey())) continue;
            for (FilaPedido f : e.getValue())
                if (!protegidas.contains(f.id()) && dentroDeLaVentana(f, fechaMasAntigua)) sinLinea(f, cerrar, quitarImei);
        }
        return new Plan(insertar, cerrar, notas, corregir, quitarImei, emparejadas, filaDeNueva, enEspera, retenidos);
    }

    /** Una fila del pedido a la que puede ir una linea por su marca: viva o cerrada con IMEI (las cerradas sin IMEI no se emparejan,
     *  como en los pasos de siempre). */
    public static boolean emparejablePorMarca(FilaPedido f) {
        return f != null && (f.viva() || f.imei() != null);
    }

    /** Si la fila deberia salir en lo leido: con la hoja entera ({@link LocalDate#MIN}) siempre; sin ninguna fecha leida (null),
     *  nunca; si no, solo con FECHA posterior a la mas antigua leida (la del mismo dia puede estar justo por encima). */
    private static boolean dentroDeLaVentana(FilaPedido f, LocalDate fechaMasAntigua) {
        if (fechaMasAntigua == null) return false;
        if (fechaMasAntigua.equals(LocalDate.MIN)) return true;
        return f.fecha() != null && f.fecha().isAfter(fechaMasAntigua);
    }

    /** Empareja por orden la primera linea con la primera fila, y asi; las emparejadas salen de las dos listas. */
    private static void emparejarEnOrden(List<Linea> sheet, List<FilaPedido> filas, List<Cierre> cerrar, List<Nota> notas,
                                         List<Correccion> corregir, Map<Integer, Integer> emparejadas) {
        while (!sheet.isEmpty() && !filas.isEmpty()) {
            Linea l = sheet.remove(0);
            FilaPedido f = filas.remove(0);
            emparejadas.put(l.fila(), f.id());
            emparejar(l, f, cerrar, notas, corregir);
        }
    }

    /** Fila del ERP cuya linea ya no esta en el Sheet. Una cerrada sin IMEI ya esta como debe. */
    private static void sinLinea(FilaPedido f, List<Cierre> cerrar, List<Integer> quitarImei) {
        if (f.viva()) cerrar.add(new Cierre(f.id(), null));
        else if (f.imei() != null) quitarImei.add(f.id());
    }

    private static void emparejar(Linea l, FilaPedido f, List<Cierre> cerrar, List<Nota> notas, List<Correccion> corregir) {
        String t = texto(l);
        if (f.viva()) {
            boolean marcaDelSimulador = f.marcaNota() != null && f.marcaNota().startsWith(PREFIJO_NOTA);
            // Una marca puesta a mano no la toca el Simulador: ni la quita ni la cambia.
            boolean marcaAjena = f.marca() != null && !marcaDelSimulador;
            if (esImei(t)) {
                cerrar.add(new Cierre(f.id(), t));
                // Al cerrar con el IMEI se quita la marca que puso el Simulador.
                if (marcaDelSimulador) notas.add(new Nota(f.id(), null, null));
            } else if (!esCancelacion(t)) {
                // Vacia o con otro texto: sigue pendiente; se quita la marca que puso el Simulador (de texto, de cancelacion o la
                // de IMEI repetido, que ya no tiene su IMEI en la L).
                if (marcaDelSimulador) notas.add(new Nota(f.id(), null, null));
            } else if (!marcaAjena) {
                String nota = PREFIJO_NOTA + t;
                if (!("CANCELADO".equals(f.marca()) && nota.equals(f.marcaNota()))) notas.add(new Nota(f.id(), "CANCELADO", nota));
            }
        } else if (f.imei() != null) {
            // Manda el Simulador tambien despues de cerrar.
            if (esImei(t)) {
                if (!t.equals(f.imei())) corregir.add(new Correccion(f.id(), t));
            } else if (pendiente(t)) {
                corregir.add(new Correccion(f.id(), null));
            }
        }
    }

    /** Clave del SKU para agrupar y emparejar: sin espacios alrededor y sin distinguir mayusculas. */
    private static String claveSku(String sku) {
        return sku == null ? "" : sku.strip().toUpperCase(Locale.ROOT);
    }

    private static String texto(Linea l) {
        return l.imeiOTexto() == null ? "" : l.imeiOTexto().strip();
    }

    /** Fila nueva con el SKU tal como viene. Con IMEI en la L lo trae puesto; con una cancelacion, trae la marca CANCELADO. */
    private static FilaPedido nueva(Linea l, String pedido, int pos, LocalDate hoy) {
        String t = texto(l);
        boolean cancelada = esCancelacion(t);
        return new FilaPedido(0, l.fecha() != null ? l.fecha() : hoy, l.cliente(), l.sku().strip(), esImei(t) ? t : null, pedido,
                l.fecha(), ORIGEN, Canal.SIMULADOR, pos, null, null, null, null, null, null, null, null, null,
                cancelada ? "CANCELADO" : null, cancelada ? PREFIJO_NOTA + t : null, null, null);
    }
}
