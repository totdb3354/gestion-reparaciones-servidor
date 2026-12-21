package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.pedidos.ClienteSheets;
import com.reparaciones.servidor.pedidos.LecturaSimulador;
import com.reparaciones.servidor.pedidos.TablaHoja;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Vuelca a «Registro actividad» lo que quiere el ERP, en dos fases por pasada:
 *  <ol>
 *  <li><b>Estructura</b> (cola = Venta_fila con PENDIENTE_DESDE): crea, inserta, borra y cambia las filas de los pedidos del ERP.
 *  Decide con {@link PlanEstructura} sobre la hoja recien leida (ventana + marcas ocultas), escribe en una peticion
 *  ({@link HojaEstructura#aplicar}), relee y solo da por hecho lo que la relectura confirma.</li>
 *  <li><b>Celdas</b> (cola = Venta_linea con PENDIENTE_DESDE): la L, la M y la R, con {@link PlanVolcado} (comprobando antes que la
 *  hoja tiene lo ultimo visto); las filas del ERP se buscan por su marca, las demas por huella. Escribe en una peticion y relee.</li>
 *  </ol>
 *  Con la fase 2 apagada no hace nada. Nunca lanza. En el log solo van clases de excepcion, ids del ERP y cantidades.
 *  <p>Reintentos: una linea que falla por si misma (sin fila, IMEI en otra fila, no se confirma, celda rechazada) espera cada vez
 *  mas antes del siguiente intento (20 s, 40 s... hasta 30 min, en {@link VentasDAO#pendientes}) y tras
 *  {@link VentasDAO#MAX_INTENTOS} queda en error final hasta que una persona la vuelve a mandar. Un fallo de Google o de la hoja
 *  entera (429, 5xx, sin permiso, sin respuesta, columnas movidas) no es de ninguna linea: no les cuenta intento y para todo el
 *  volcador un rato (1 min, 2 min... hasta 30 min). Un 400 del lote (una celda mala) se reintenta linea a linea. La pasada va con
 *  el {@link CerrojoSimulador} de la lectura: si la lectura esta en marcha, no hace nada. */
@Component
public class Volcador {

    private static final Logger log = LoggerFactory.getLogger(Volcador.class);

    static final int TOPE = 200;
    /** Como mucho, cuantas lineas se reintentan una a una tras un 400 del lote (cada una es una peticion a Google). */
    static final int TOPE_UNA_A_UNA = 20;
    static final Duration PAUSA_BASE = Duration.ofMinutes(1);
    static final Duration PAUSA_MAX = Duration.ofMinutes(30);
    static final String MSG_NO_ENCONTRADA = "No se encuentra la fila en el Simulador";
    static final String MSG_NO_CONFIRMA = "Escrito pero no se confirma";
    static final String MSG_SIN_PERMISO = "El ERP no puede escribir en el Simulador";
    static final String MSG_NO_LEE = "No se pudo leer el Simulador para volcar";
    static final String MSG_COLUMNA_R = "Las columnas del Simulador han cambiado: no se escribe";
    static final String MSG_FILA_MOVIDA = "Se escribió en una fila que se movió: revisar la fila ";
    static final String MSG_COLUMNAS = "Las columnas del Simulador no están donde se esperan (L = IMEI, M = Rectifica)";
    static final String MSG_IMEI_EN_OTRA_FILA = "El IMEI ya está en otra fila del Simulador: no se escribe";
    static final String MSG_MAL_COLOCADA = "La fila nueva no quedó junto a su pedido: se reintenta";
    static final String MSG_MARCA_PERDIDA = "No se encuentra la marca de esta fila en el Simulador (¿copiada o movida a mano?)";
    static final String MSG_FUERA_DE_VENTANA = "El pedido está más arriba de las filas que lee el ERP: no se puede tocar esta línea";
    static final String MSG_COLUMNAS_ESTRUCTURA = "Las columnas del Simulador no están donde se esperan (A = Order id, B, C, D = Fecha,"
            + " F = Cliente, G = SKU, H = Cantidad)";
    static final String MSG_SIN_PEDIDO = "No se encuentra el pedido de esta fila en el ERP";
    /** Cabecera que tiene que estar en cada columna que escribe {@link HojaEstructura} (letra de {@code COLUMNAS_FILA_NUEVA}). */
    static final Map<String, String> CABECERA_DE_COLUMNA = Map.of("A", PlanEstructura.COL_A, "B", PlanEstructura.COL_B,
            "C", PlanEstructura.COL_C, "D", "Fecha", "F", PlanEstructura.COL_F, "G", PlanEstructura.COL_G, "H", PlanEstructura.COL_H);
    private static final DateTimeFormatter FORMATO_R = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");
    private static final Pattern CODIGO = Pattern.compile("respondió (\\d{3})");

    public record Estado(LocalDateTime ultimaPasada, LocalDateTime ultimaBuena, String ultimoError, int pendientes) {}

    /** Fallo de Google o de la hoja entera: para el volcador, sin contar intento a las lineas. */
    private static final class Parada extends Exception {
        Parada(String mensaje) { super(mensaje, null, false, false); }
    }

    private final AjustesVentas ajustes;
    private final VentasDAO dao;
    private final ClienteSheets sheets;
    private final HojaEscritura hoja;
    private final HojaEstructura hojaEstructura;
    private final int filas;
    private final CerrojoSimulador cerrojo;

    private volatile Estado estado = new Estado(null, null, null, 0);
    /** Pausa del volcador entero tras un fallo de Google; {@code paradasSeguidas} la hace crecer. Solo los toca la pasada. */
    private LocalDateTime pausaHasta;
    private int paradasSeguidas;

    @Autowired
    public Volcador(AjustesVentas ajustes, VentasDAO dao, ClienteSheets sheets, HojaEscritura hoja, HojaEstructura hojaEstructura,
                    @Value("${pedidos.simulador.filas:5000}") int filas, CerrojoSimulador cerrojo) {
        this.ajustes = ajustes;
        this.dao = dao;
        this.sheets = sheets;
        this.hoja = hoja;
        this.hojaEstructura = hojaEstructura;
        this.filas = filas;
        this.cerrojo = cerrojo;
    }

    public Estado estado() {
        return estado;
    }

    /** Una pasada, si la lectura del Simulador no esta en marcha y el volcador no esta en pausa. Apagado (fase 2 off) o sin nada
     *  que toque intentar, no lee la hoja. Nunca lanza. */
    public synchronized void pasada(LocalDateTime ahora) {
        if (!ajustes.escribir()) return;
        if (pausaHasta != null && ahora.isBefore(pausaHasta)) return;
        if (!cerrojo.siEstaLibre(() -> pasadaConCerrojo(ahora)))
            log.debug("Ventas: lectura del Simulador en marcha; el volcado espera a la pasada siguiente");
    }

    /** Lo leido de la hoja: la ventana y las marcas del ERP (ID_VFILA → fila). */
    private record Lectura(TablaHoja t, Map<Integer, Integer> marcas) {}

    /** Lo que la fase de estructura necesita de la base, cargado antes de leer la hoja: las pendientes (sin las de pedidos que ya
     *  no estan), todas las filas de sus pedidos y la cabecera de los que tienen filas por crear. */
    private record DatosEstructura(List<VentaFila> pendientes, List<VentaFila> delPedido,
                                   Map<Integer, PlanEstructura.CabeceraAlta> cabeceras) {}

    /** Pide el sheetId de la pestaña (en cada pasada: si alguien borra y rehace la pestaña, cambia), lee la ventana y las marcas,
     *  hace la fase de estructura (si hay) y luego la de celdas sobre la hoja ya releida. */
    private void pasadaConCerrojo(LocalDateTime ahora) {
        try {
            List<VentaFila> estructura = dao.estructuraPendiente(TOPE, ahora);
            List<EstadoLinea> p = dao.pendientes(TOPE, ahora);
            estado = new Estado(ahora, estado.ultimaBuena(), estado.ultimoError(), dao.contarPendientes());
            if (estructura.isEmpty() && p.isEmpty()) {
                sinNada(ahora);
                return;
            }
            DatosEstructura datos = estructura.isEmpty() ? null : datosEstructura(estructura, ahora);
            boolean conEstructura = datos != null && !datos.pendientes().isEmpty();
            if (!conEstructura && p.isEmpty()) {
                sinNada(ahora);
                return;
            }
            int idPestana = google(() -> hoja.idPestana(ajustes.hoja(), ajustes.pestana()), true);
            Lectura l = leerTodo(idPestana, conEstructura);
            if (conEstructura) l = estructura(idPestana, datos, l, ahora, !p.isEmpty());
            String movida = p.isEmpty() ? null : celdas(idPestana, p, l, ahora);
            paradasSeguidas = 0;
            pausaHasta = null;
            if (movida != null) mal(ahora, movida);
            else bien(ahora);
        } catch (Parada e) {
            parar(ahora, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            mal(ahora, "Fallo inesperado al volcar al Simulador");
            log.warn("Ventas: volcado al Simulador con error inesperado ({})", e.getClass().getSimpleName());
        }
    }

    /** Nada que intentar: no se lee la hoja, y se olvida la pausa acumulada. */
    private void sinNada(LocalDateTime ahora) {
        paradasSeguidas = 0;
        pausaHasta = null;
        bien(ahora);
    }

    /** Lee la ventana y las marcas y comprueba las columnas (las de la L y la M siempre; las que escribe la estructura, si toca). */
    private Lectura leerTodo(int idPestana, boolean conEstructura) throws Parada, InterruptedException {
        TablaHoja t = google(this::leer, false);
        if (!PlanVolcado.columnasEnSuSitio(t)) throw new Parada(MSG_COLUMNAS);
        if (!PlanVolcado.rSinCabecera(t)) throw new Parada(MSG_COLUMNA_R);
        if (conEstructura && !columnasEstructuraEnSuSitio(t)) throw new Parada(MSG_COLUMNAS_ESTRUCTURA);
        Map<Integer, Integer> marcas = google(() -> hojaEstructura.marcas(ajustes.hoja(), idPestana), false);
        return new Lectura(t, marcas);
    }

    /** Cada columna que escribe {@link HojaEstructura} (A, B, C, D, F, G, H) tiene su cabecera: si alguien mete o quita una columna,
     *  no se inserta ni se cambia nada. */
    static boolean columnasEstructuraEnSuSitio(TablaHoja t) {
        for (Map.Entry<String, Integer> c : HojaEstructura.COLUMNAS_FILA_NUEVA.entrySet()) {
            String cabecera = CABECERA_DE_COLUMNA.get(c.getKey());
            if (cabecera == null || !c.getValue().equals(t.columnas().get(cabecera))) return false;
        }
        return true;
    }

    // ---- Fase de estructura ----

    /** Carga de la base (antes de leer la hoja, para que el hueco entre lectura y escritura sea minimo) las filas de los pedidos y
     *  las cabeceras. Una fila por crear de un pedido que ya no se encuentra no entra (fallo, para que espere y no se lea la hoja
     *  cada 20 s por ella). */
    private DatosEstructura datosEstructura(List<VentaFila> estructura, LocalDateTime ahora) {
        Set<Integer> ventas = new LinkedHashSet<>();
        for (VentaFila f : estructura) ventas.add(f.idVenta());
        Map<Integer, PlanEstructura.CabeceraAlta> cabeceras = new HashMap<>();
        Set<Integer> sinCabecera = new HashSet<>();
        for (VentaFila f : estructura) {
            if (f.estado() != VentaFila.EstadoFila.CREAR || cabeceras.containsKey(f.idVenta()) || sinCabecera.contains(f.idVenta())) continue;
            PlanEstructura.CabeceraAlta c = cabecera(f);
            if (c == null) sinCabecera.add(f.idVenta());
            else cabeceras.put(f.idVenta(), c);
        }
        List<VentaFila> pendientes = new ArrayList<>();
        for (VentaFila f : estructura) {
            if (f.estado() == VentaFila.EstadoFila.CREAR && sinCabecera.contains(f.idVenta())) {
                dao.falloFila(f.idVFila(), MSG_SIN_PEDIDO, ahora);
                log.warn("Ventas: la fila {} del ERP no tiene pedido; no se crea", f.idVFila());
            } else {
                pendientes.add(f);
            }
        }
        List<VentaFila> delPedido = new ArrayList<>();
        for (int idVenta : ventas) delPedido.addAll(dao.filasDeVenta(idVenta));
        return new DatosEstructura(pendientes, delPedido, cabeceras);
    }

    private PlanEstructura.CabeceraAlta cabecera(VentaFila f) {
        if (f.orderId() == null) return null;
        for (VentasDAO.PedidoAbierto p : dao.pedido(f.orderId()).pedidos()) {
            if (p.idVenta() == f.idVenta()) return new PlanEstructura.CabeceraAlta(p.orderId(), p.cliente(), p.fecha());
        }
        return null;
    }

    /** Planifica sobre la hoja recien leida, renumera en la base lo que choca, escribe todo en una peticion, apunta lo que no
     *  necesitaba escribir y, si se escribio, relee para confirmar (y borra las filas nuevas que quedaron fuera de su pedido, y
     *  renumera los pedidos nuevos que chocan con un Order id escrito a la vez). Devuelve la hoja tal como queda (releida si hace
     *  falta para las celdas). Un fallo de Google es {@link Parada}; un 4xx por el contenido es fallo de las filas con operacion. */
    private Lectura estructura(int idPestana, DatosEstructura d, Lectura l, LocalDateTime ahora, boolean conCeldas)
            throws Parada, InterruptedException {
        PlanEstructura.Plan plan = PlanEstructura.de(d.pendientes(), d.delPedido(), l.marcas(), l.t(), d.cabeceras());
        // Una fila por crear que ya tiene marca la inserto una pasada que no llego a confirmarla: si esta fuera de su pedido, no
        // se da por buena; se borra y se vuelve a insertar.
        List<VentaFila> creadasConMarca = new ArrayList<>();
        for (PlanEstructura.Paso paso : plan.pasos()) {
            if (paso.motivo() == PlanEstructura.Motivo.YA_ESTA && paso.fila().estado() == VentaFila.EstadoFila.CREAR) {
                creadasConMarca.add(paso.fila());
            }
        }
        Set<Integer> malAntes = creadasConMarca.isEmpty() ? Set.of()
                : new HashSet<>(PlanEstructura.malColocadas(creadasConMarca, d.delPedido(), l.marcas(), l.t()));
        List<OpHoja> ops = new ArrayList<>(plan.ops());
        for (int id : malAntes) ops.add(new OpHoja.Borrar(l.marcas().get(id)));
        ops = PlanEstructura.ordenar(ops);

        // La base antes que la hoja: si la escritura falla, la pasada siguiente ya parte del numero nuevo.
        for (PlanEstructura.Renumeracion r : plan.renumerar()) dao.renumerar(r.idVenta(), r.nuevo(), r.anterior());
        boolean escrito = false;
        if (!ops.isEmpty()) {
            try {
                hojaEstructura.aplicar(ajustes.hoja(), idPestana, ops);
                escrito = true;
            } catch (IOException e) {
                if (!delContenido(e)) throw parada(e, true);
                log.warn("Ventas: Google rechazo las operaciones de estructura ({} operaciones)", ops.size());
                for (PlanEstructura.Paso paso : plan.pasos()) {
                    if (paso.op() != null) dao.falloFila(paso.fila().idVFila(), mensaje(e), ahora);
                }
            }
        }

        int apuntadas = 0;
        for (PlanEstructura.Paso paso : plan.pasos()) {
            if (paso.op() == null && apuntar(paso, malAntes, ahora)) apuntadas++;
        }
        boolean porConfirmar = escrito && plan.pasos().stream().anyMatch(x -> x.op() != null);
        if (!porConfirmar) {
            if (!ops.isEmpty() || apuntadas > 0) log.info("Ventas: estructura del Simulador: {} operaciones ({}), {} filas apuntadas",
                    ops.size(), escrito ? "escritas" : "sin escribir", apuntadas);
            return escrito && conCeldas ? leerTodo(idPestana, true) : l;
        }
        return confirmar(idPestana, plan, ops.size(), ahora, conCeldas);
    }

    /** Apunta un paso sin operacion. Devuelve si habia algo que apuntar. */
    private boolean apuntar(PlanEstructura.Paso paso, Set<Integer> malAntes, LocalDateTime ahora) {
        VentaFila f = paso.fila();
        switch (paso.motivo()) {
            case YA_ESTA -> {
                if (malAntes.contains(f.idVFila())) dao.falloFila(f.idVFila(), MSG_MAL_COLOCADA, ahora);
                else dao.enHoja(f.idVFila(), f.sku(), f.cantidad());
            }
            case YA_NO_ESTA -> dao.borrada(f.idVFila());
            case ADOPTAR -> dao.adoptarHoja(f.idVFila(), paso.skuLeido(), paso.cantidadLeida());
            case CONFLICTO -> dao.conflictoFila(f.idVFila(), paso.columna(), paso.valorHoja(), ahora);
            case NO_ENCONTRADA -> dao.falloFila(f.idVFila(), MSG_MARCA_PERDIDA, ahora);
            case ESPERAR -> dao.falloFila(f.idVFila(), MSG_FUERA_DE_VENTANA, ahora);
            default -> {
                return false;
            }
        }
        return true;
    }

    /** Tras escribir: relee la hoja y las marcas y solo da por hecho lo que se ve. Una fila insertada fuera de su pedido se borra
     *  (sigue por crear); un pedido nuevo cuyo Order id ha aparecido a la vez en otra fila se renumera (base y hoja). */
    private Lectura confirmar(int idPestana, PlanEstructura.Plan plan, int escritas, LocalDateTime ahora,
                              boolean conCeldas) throws Parada, InterruptedException {
        // las VentaFila de los pedidos con filas insertadas, ya con el Order id actual (pudo renumerarse antes de escribir)
        Set<Integer> ventasInsertadas = new LinkedHashSet<>();
        List<Integer> idsInsertadas = new ArrayList<>();
        for (PlanEstructura.Paso paso : plan.pasos()) {
            if (paso.motivo() != PlanEstructura.Motivo.INSERTAR) continue;
            ventasInsertadas.add(paso.fila().idVenta());
            idsInsertadas.add(paso.fila().idVFila());
        }
        List<VentaFila> delPedido = new ArrayList<>();
        for (int idVenta : ventasInsertadas) delPedido.addAll(dao.filasDeVenta(idVenta));
        Map<Integer, VentaFila> actual = new LinkedHashMap<>();
        for (VentaFila f : delPedido) actual.put(f.idVFila(), f);
        List<VentaFila> insertadas = new ArrayList<>();
        for (int id : idsInsertadas) if (actual.containsKey(id)) insertadas.add(actual.get(id));

        Lectura despues = leerTodo(idPestana, true);
        Map<Integer, Integer> marcas = despues.marcas();
        Set<Integer> mal = new HashSet<>(PlanEstructura.malColocadas(insertadas, delPedido, marcas, despues.t()));
        List<PlanEstructura.Renumeracion> choques = PlanEstructura.choques(delPedido, marcas, despues.t());
        // una fila que el ERP quito mientras se insertaba (ya no esta en Venta_fila): no se deja en la hoja sin dueño
        Set<Integer> huerfanas = new HashSet<>();
        for (int id : idsInsertadas) if (!actual.containsKey(id) && marcas.containsKey(id)) huerfanas.add(id);
        List<OpHoja> segunda = new ArrayList<>();
        for (int id : mal) segunda.add(new OpHoja.Borrar(marcas.get(id)));
        for (int id : huerfanas) segunda.add(new OpHoja.Borrar(marcas.get(id)));
        for (PlanEstructura.Renumeracion r : choques) {
            dao.renumerar(r.idVenta(), r.nuevo(), r.anterior());
            segunda.addAll(PlanEstructura.renumerarFilas(r, delPedido, marcas, despues.t()));
            log.warn("Ventas: el Order id del pedido {} del ERP ha aparecido a la vez en otra fila: se renumera", r.idVenta());
        }
        boolean segundaEscrita = false;
        if (!segunda.isEmpty()) {
            try {
                hojaEstructura.aplicar(ajustes.hoja(), idPestana, PlanEstructura.ordenar(segunda));
                segundaEscrita = true;
            } catch (IOException e) {
                if (!delContenido(e)) throw parada(e, true);
                log.warn("Ventas: Google rechazo el arreglo de filas nuevas ({} operaciones)", segunda.size());
            }
        }

        int confirmadas = 0, sinConfirmar = 0;
        for (PlanEstructura.Paso paso : plan.pasos()) {
            if (paso.op() == null) continue;
            VentaFila f = paso.fila();
            int id = f.idVFila();
            if (huerfanas.contains(id)) continue;
            Integer fila = marcas.get(id);
            boolean hecha = switch (paso.motivo()) {
                case INSERTAR -> fila != null && !mal.contains(id);
                case BORRAR -> fila == null;
                case CAMBIAR -> fila != null && gyH(despues.t(), fila, f.sku(), f.cantidad());
                default -> false;
            };
            if (hecha) {
                if (paso.motivo() == PlanEstructura.Motivo.BORRAR) dao.borrada(id);
                else dao.enHoja(id, f.sku(), f.cantidad());
                confirmadas++;
            } else {
                dao.falloFila(id, paso.motivo() == PlanEstructura.Motivo.INSERTAR && mal.contains(id) ? MSG_MAL_COLOCADA : MSG_NO_CONFIRMA,
                        ahora);
                sinConfirmar++;
            }
        }
        log.info("Ventas: estructura del Simulador: {} operaciones escritas, {} filas confirmadas, {} sin confirmar, {} mal colocadas,"
                + " {} renumeradas, {} quitadas", escritas, confirmadas, sinConfirmar, mal.size(), choques.size(), huerfanas.size());
        return segundaEscrita && conCeldas ? leerTodo(idPestana, true) : despues;
    }

    /** La fila tiene en la G y la H el SKU (sin mayusculas ni espacios) y la cantidad que quiere el ERP. */
    private static boolean gyH(TablaHoja t, int fila, String sku, int cantidad) {
        for (TablaHoja.Fila f : t.filas()) {
            if (f.numero() != fila) continue;
            String g = TablaHoja.texto(t.celda(f, PlanEstructura.COL_G));
            String h = TablaHoja.texto(t.celda(f, PlanEstructura.COL_H));
            if (g == null || sku == null || !g.strip().equalsIgnoreCase(sku.strip()) || h == null) return false;
            try {
                return Integer.parseInt(h.strip()) == cantidad;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return false;
    }

    // ---- Fase de celdas ----

    /** ID_FILA → fila de su marca (solo las filas moviles del ERP). Dos marcas con el mismo ID_FILA: fila 0 (no existe; no se
     *  escribe en ninguna). */
    private Map<Integer, Integer> filaDeIdFila(Map<Integer, Integer> marcas) {
        if (marcas.isEmpty()) return Map.of();
        Map<Integer, Integer> r = new HashMap<>();
        for (Map.Entry<Integer, Integer> e : dao.idFilaDeVFila(marcas.keySet()).entrySet()) {
            Integer fila = marcas.get(e.getKey());
            if (fila == null) continue;
            if (r.putIfAbsent(e.getValue(), fila) != null) r.put(e.getValue(), 0);
        }
        return r;
    }

    /** Planifica las celdas sobre la hoja leida, escribe en seguida, apunta conflictos, fallos y lo ya volcado, y relee para
     *  confirmar. Devuelve el aviso de fila movida, si lo hay. */
    private String celdas(int idPestana, List<EstadoLinea> p, Lectura l, LocalDateTime ahora) throws Parada, InterruptedException {
        String ahoraTexto = ahora.format(FORMATO_R);
        Map<Integer, Integer> filaDeIdFila = filaDeIdFila(l.marcas());
        TablaHoja t = l.t();
        List<PlanVolcado.Paso> pasos = PlanVolcado.de(p, t, ahoraTexto, filaDeIdFila);
        List<PlanVolcado.Paso> escribir = new ArrayList<>();
        List<PlanVolcado.Celda> celdas = new ArrayList<>();
        for (PlanVolcado.Paso paso : pasos) {
            if (paso.motivo() != PlanVolcado.Motivo.ESCRIBIR) continue;
            escribir.add(paso);
            celdas.addAll(paso.celdas());
        }
        // escribir justo tras planificar: nada de base de datos entre medias
        List<PlanVolcado.Paso> escritas = escribir.isEmpty() ? List.of() : escribirLote(idPestana, escribir, celdas, ahora);
        int conflictos = 0, perdidas = 0, hechas = 0;
        for (PlanVolcado.Paso paso : pasos) {
            EstadoLinea e = paso.linea();
            switch (paso.motivo()) {
                case CONFLICTO -> {
                    dao.conflicto(e.idFila(), paso.columnaConflicto(), paso.valorHoja(), ahora);
                    conflictos++;
                }
                case NO_ENCONTRADA, AMBIGUA -> {
                    dao.fallo(e.idFila(), MSG_NO_ENCONTRADA, ahora);
                    perdidas++;
                }
                case IMEI_EN_OTRA_FILA -> {
                    dao.fallo(e.idFila(), MSG_IMEI_EN_OTRA_FILA, ahora);
                    perdidas++;
                    log.warn("Ventas: no se vuelca la fila {}: su IMEI ya esta en otra fila del Simulador", e.idFila());
                }
                case NADA -> {
                    volcada(e);
                    hechas++;
                }
                case ESCRIBIR -> { }
            }
        }
        int confirmadas = 0;
        String movida = null;
        if (!escritas.isEmpty()) {
            // releer: cada linea escrita debe salir ya como NADA (la hoja tiene lo que quiere el ERP), buscada igual que antes
            TablaHoja despues = google(this::leer, false);
            List<EstadoLinea> vistas = escritas.stream().map(x -> comoEscrita(x.linea())).toList();
            Map<Integer, Integer> filaEscrita = new HashMap<>();
            for (PlanVolcado.Paso x : escritas) filaEscrita.put(x.linea().idFila(), x.celdas().get(0).fila());
            for (PlanVolcado.Paso paso : PlanVolcado.de(vistas, despues, ahoraTexto, filaDeIdFila)) {
                EstadoLinea e = paso.linea();
                if (paso.motivo() == PlanVolcado.Motivo.NADA) {
                    volcada(e);
                    confirmadas++;
                    continue;
                }
                Integer fila = filaEscrita.get(e.idFila());
                if (fila != null && otraLineaEn(despues, fila, e)) {
                    movida = MSG_FILA_MOVIDA + fila;
                    dao.fallo(e.idFila(), movida, ahora);
                    log.warn("Ventas: posible escritura en una fila que se movio (fila {})", fila);
                } else {
                    dao.fallo(e.idFila(), MSG_NO_CONFIRMA, ahora);
                }
            }
        }
        if (!escribir.isEmpty() || hechas > 0 || conflictos > 0 || perdidas > 0)
            log.info("Ventas: volcado al Simulador: {} por escribir ({} escritas, {} confirmadas), {} ya estaban, {} en conflicto,"
                    + " {} sin escribir", escribir.size(), escritas.size(), confirmadas, hechas, conflictos, perdidas);
        return movida;
    }

    /** El lote en una peticion. Si Google lo rechaza por el contenido (un 4xx que no es 403 ni 429: una celda mala hace fallar el
     *  lote entero), se reintenta linea a linea y solo falla la mala (como mucho {@link #TOPE_UNA_A_UNA}; las demas, en la pasada
     *  siguiente). Devuelve los pasos escritos. */
    private List<PlanVolcado.Paso> escribirLote(int idPestana, List<PlanVolcado.Paso> escribir, List<PlanVolcado.Celda> celdas,
                                                LocalDateTime ahora) throws Parada, InterruptedException {
        try {
            hoja.escribir(ajustes.hoja(), idPestana, celdas);
            return escribir;
        } catch (IOException e) {
            if (!delContenido(e)) throw parada(e, true);
            if (escribir.size() == 1) {
                dao.fallo(escribir.get(0).linea().idFila(), mensaje(e), ahora);
                return List.of();
            }
        }
        log.warn("Ventas: el lote de volcado fue rechazado; se reintenta linea a linea ({} lineas)", escribir.size());
        List<PlanVolcado.Paso> escritas = new ArrayList<>();
        for (PlanVolcado.Paso paso : escribir.subList(0, Math.min(escribir.size(), TOPE_UNA_A_UNA))) {
            try {
                hoja.escribir(ajustes.hoja(), idPestana, paso.celdas());
                escritas.add(paso);
            } catch (IOException e) {
                if (!delContenido(e)) {
                    // Google deja de responder a medias: lo escrito se confirma en la pasada siguiente (saldra ya como NADA)
                    log.warn("Ventas: volcado linea a linea cortado ({})", e.getClass().getSimpleName());
                    throw parada(e, true);
                }
                dao.fallo(paso.linea().idFila(), mensaje(e), ahora);
            }
        }
        return escritas;
    }

    private interface Llamada<T> {
        T hacer() throws IOException, InterruptedException;
    }

    /** Una llamada a Google: cualquier fallo para el volcador ({@code escribiendo}: un 403 es «sin permiso»). */
    private static <T> T google(Llamada<T> llamada, boolean escribiendo) throws Parada, InterruptedException {
        try {
            return llamada.hacer();
        } catch (IOException e) {
            throw parada(e, escribiendo);
        }
    }

    private static Parada parada(IOException e, boolean escribiendo) {
        int c = codigo(e);
        if (escribiendo && c == 403) return new Parada(MSG_SIN_PERMISO);
        if (!escribiendo) return new Parada(MSG_NO_LEE);
        return new Parada(mensaje(e));
    }

    /** El codigo HTTP de «Google Sheets respondió NNN»; -1 si no lo hay (sin respuesta, red). */
    static int codigo(IOException e) {
        Matcher m = CODIGO.matcher(e.getMessage() == null ? "" : e.getMessage());
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /** Google rechazo la peticion por lo que llevaba (4xx salvo 403 sin permiso y 429 demasiadas peticiones). */
    private static boolean delContenido(IOException e) {
        int c = codigo(e);
        return c >= 400 && c < 500 && c != 403 && c != 429;
    }

    private static String mensaje(IOException e) {
        return e.getMessage() == null ? "Fallo al escribir en el Simulador" : e.getMessage();
    }

    /** Fallo de Google o de la hoja entera: pausa creciente (1 min, 2 min... hasta 30 min), sin intento en las lineas. */
    private void parar(LocalDateTime ahora, String msg) {
        paradasSeguidas++;
        long segundos = Math.min(PAUSA_BASE.getSeconds() << Math.min(paradasSeguidas - 1, 10), PAUSA_MAX.getSeconds());
        pausaHasta = ahora.plusSeconds(segundos);
        mal(ahora, msg);
        log.warn("Ventas: volcado al Simulador parado {} s ({} fallo(s) seguidos de Google o de la hoja)", segundos, paradasSeguidas);
    }

    /** La fila escrita ya no es la de la linea (otro Order id o SKU): alguien la ha movido entre la lectura y la escritura. */
    private static boolean otraLineaEn(TablaHoja t, int fila, EstadoLinea e) {
        for (TablaHoja.Fila f : t.filas()) {
            if (f.numero() != fila) continue;
            String orderId = TablaHoja.texto(t.celda(f, "Order id"));
            String sku = TablaHoja.texto(t.celda(f, "SKU"));
            return !igual(orderId, e.orderId()) || !(sku != null && e.sku() != null && sku.strip().equalsIgnoreCase(e.sku().strip()));
        }
        return false;
    }

    private static boolean igual(String a, String b) {
        return a != null && b != null && a.strip().equals(b.strip());
    }

    private TablaHoja leer() throws IOException, InterruptedException {
        return sheets.leerUltimas(ajustes.hoja(), ajustes.pestana(), LecturaSimulador.FORMATO_FASE2, filas);
    }

    /** La linea como si lo escrito ya fuera lo ultimo visto: si la hoja lo tiene, el plan sale NADA. */
    private static EstadoLinea comoEscrita(EstadoLinea e) {
        return new EstadoLinea(e.idFila(), e.idVenta(), e.orderId(), e.sku(), e.ordenSku(),
                e.lErp() != null ? e.lErp() : e.lHoja(), e.okErp() != null ? e.okErp() : e.okHoja(), e.lErp(), e.okErp(), e.okEn(),
                e.pendienteDesde(), e.intentos(), e.conflictoEn(), e.conflictoHoja(), e.conflictoCol());
    }

    /** Con lo que queria el ERP al empezar la pasada: si entretanto alguien ha cambiado L_ERP/OK_ERP, sigue pendiente. */
    private void volcada(EstadoLinea e) {
        dao.volcada(e.idFila(), e.lErp() != null ? e.lErp() : e.lHoja(), e.okErp() != null ? e.okErp() : e.okHoja(),
                e.lErp(), e.okErp());
    }

    private void bien(LocalDateTime ahora) {
        Estado s = estado;
        estado = new Estado(ahora, ahora, null, s.pendientes());
    }

    private void mal(LocalDateTime ahora, String error) {
        Estado s = estado;
        estado = new Estado(ahora, s.ultimaBuena(), error, s.pendientes());
    }
}
