package com.reparaciones.servidor.pedidos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** La pasada del Simulador dentro de la vuelta de lectura: lee la pestana «Registro actividad», saca el plan de
 *  {@link SincroSimulador} y lo aplica a la base. Apagada por defecto. Nunca se registran ids de hoja, clientes ni IMEIs:
 *  solo clases de excepcion y cantidades. Como ShippyPro ({@link LecturaFilas}), lo que se hace porque una linea ya no esta
 *  (cerrar sin IMEI una viva, quitar el IMEI a una cerrada) solo se aplica si faltaba tambien en la lectura buena anterior. */
@Component
public class LecturaSimulador {

    private static final Logger log = LoggerFactory.getLogger(LecturaSimulador.class);
    static final String AVISO = "No se pudo leer el Simulador";
    static final String AVISO_ALTA = "No se pudo dar de alta un pedido del Simulador";
    static final String NOTA_IMEI_REPETIDO = SincroSimulador.PREFIJO_NOTA + "IMEI repetido";
    static final String AVISO_IMEI_REPETIDO = "IMEI repetido en el Simulador";
    /** Columna M de «Registro actividad», donde se pone OK al enviar; una cancelacion ahi (el script de B2B escribe «cancelado»
     *  cuando el cliente quita el movil) cuenta como si la linea no estuviera (1.3.0). Opcional. */
    static final String COLUMNA_M = "Rectifica a factura (si procede)";
    static final FormatoHoja FORMATO = new FormatoHoja(List.of("Order id", "Fecha", "Cliente", "SKU", "IMEI"), List.of(COLUMNA_M));

    private final ClienteSheets sheets;
    private final FilasDAO dao;
    private final boolean activo;
    private final String hoja;
    private final String pestana;
    private final String cliente;
    private final int diasEntrada;
    private final int filas;
    /** Ids que la pasada buena anterior queria cerrar sin IMEI o quitarles el IMEI (solo en memoria: tras reiniciar, la primera
     *  pasada no aplica ninguno). Solo la usa la vuelta de lectura, que no corre dos veces a la vez. */
    private Set<Integer> desaparecidasAntes = Set.of();
    /** Si la ultima lectura buena traia la columna M (null: aun no hubo ninguna); solo para registrar los cambios. */
    private Boolean columnaMVista;

    public LecturaSimulador(ClienteSheets sheets, FilasDAO dao,
                            @Value("${pedidos.simulador.activo:false}") boolean activo,
                            @Value("${pedidos.simulador.hoja:}") String hoja,
                            @Value("${pedidos.simulador.pestana:Registro actividad}") String pestana,
                            @Value("${pedidos.simulador.cliente:}") String cliente,
                            @Value("${pedidos.simulador.dias-entrada:14}") int diasEntrada,
                            @Value("${pedidos.simulador.filas:5000}") int filas) {
        this.sheets = sheets;
        this.dao = dao;
        this.hoja = hoja;
        this.pestana = pestana;
        this.cliente = cliente;
        this.diasEntrada = diasEntrada;
        this.filas = filas;
        this.activo = activo && hoja != null && !hoja.isBlank() && cliente != null && !cliente.isBlank();
        log.info("Pedidos: lectura del Simulador {}", this.activo ? "activada" : "apagada");
    }

    /** Lee, planifica y aplica. Devuelve null si fue bien o esta apagada; el texto del aviso si fallo (la vuelta sigue). */
    public String pasada(LocalDateTime ahora) {
        if (!activo) return null;
        List<SincroSimulador.Linea> lineas = new ArrayList<>();
        int primeraFila = 0;
        LocalDate fechaMasAntigua = LocalDate.MIN;
        try {
            TablaHoja t = sheets.leerUltimas(hoja, pestana, FORMATO, filas);
            boolean conM = t.columnas().containsKey(COLUMNA_M);
            if (columnaMVista == null || columnaMVista != conM) {
                columnaMVista = conM;
                log.info("Pedidos: columna «{}» del Simulador {}", COLUMNA_M, conM ? "encontrada" : "no encontrada: solo se lee la L");
            }
            for (TablaHoja.Fila f : t.filas()) lineas.add(linea(t, f));
            // La fila 2 es la primera de datos: si se leyo, se leyo la hoja entera y no hay ventana. Sin ninguna fila no se sabe
            // que hay en la hoja: sin fecha, no se da por desaparecido ningun pedido.
            int primera = lineas.stream().mapToInt(SincroSimulador.Linea::fila).min().orElse(0);
            if (primera > 2 || lineas.isEmpty()) {
                primeraFila = primera;
                fechaMasAntigua = lineas.stream().map(SincroSimulador.Linea::fecha).filter(Objects::nonNull)
                        .min(Comparator.naturalOrder()).orElse(null);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            desaparecidasAntes = Set.of();
            return AVISO;
        } catch (IOException | RuntimeException e) {
            log.warn("Pedidos: no se pudo leer el Simulador: {}", e.getClass().getSimpleName());
            desaparecidasAntes = Set.of(); // una lectura fallida no es una lectura buena: la siguiente no cuenta como «seguida»
            return AVISO;
        }
        try {
            return aplicar(lineas, primeraFila, fechaMasAntigua, ahora);
        } catch (RuntimeException e) {
            log.warn("Pedidos: no se pudo aplicar el Simulador: {}", e.getClass().getSimpleName());
            desaparecidasAntes = Set.of();
            return AVISO;
        }
    }

    private static SincroSimulador.Linea linea(TablaHoja t, TablaHoja.Fila f) {
        // TablaHoja.texto ya da un numero entero sin decimales ni notacion cientifica (356001112223331.0 -> «356001112223331»)
        String imeiTexto = Objects.requireNonNullElse(TablaHoja.texto(t.celda(f, "IMEI")), "");
        LocalDateTime fecha = TablaHoja.fecha(t.celda(f, "Fecha"));
        return new SincroSimulador.Linea(f.numero(), TablaHoja.texto(t.celda(f, "Order id")),
                fecha == null ? null : fecha.toLocalDate(), TablaHoja.texto(t.celda(f, "Cliente")),
                TablaHoja.texto(t.celda(f, "SKU")), imeiTexto, TablaHoja.texto(t.celda(f, COLUMNA_M)));
    }

    private String aplicar(List<SincroSimulador.Linea> lineas, int primeraFila, LocalDate fechaMasAntigua, LocalDateTime ahora) {
        // Solo los pedidos del cliente del ajuste (los demas no se planifican: no hace falta pedir sus filas).
        Set<String> pedidos = new LinkedHashSet<>();
        String cli = cliente.strip();
        for (SincroSimulador.Linea l : lineas)
            if (l.orderId() != null && !l.orderId().isBlank() && l.cliente() != null && l.cliente().strip().equalsIgnoreCase(cli))
                pedidos.add(l.orderId().strip());
        List<FilaPedido> existentes = dao.deSimulador(pedidos);
        SincroSimulador.Plan plan = SincroSimulador.de(lineas, existentes, cliente, ahora.toLocalDate(), diasEntrada, primeraFila,
                fechaMasAntigua);
        Map<Integer, FilaPedido> porId = new HashMap<>();
        for (FilaPedido f : existentes) porId.put(f.id(), f);
        List<String> avisos = new ArrayList<>();
        LocalDate desde = ahora.toLocalDate().minusDays(VistaFilas.DIAS_PUESTOS);

        // Lo que se hace porque una linea ya no esta, solo si faltaba tambien en la pasada buena anterior.
        Set<Integer> desaparecidas = new HashSet<>(plan.quitarImei());
        for (SincroSimulador.Cierre c : plan.cerrar()) if (c.imei() == null) desaparecidas.add(c.idFila());
        Set<Integer> confirmadas = new HashSet<>(desaparecidas);
        confirmadas.retainAll(desaparecidasAntes);

        // 1. Filas nuevas SIN IMEI (SQL_INSERTAR lo escribiria antes de poder comprobar si esta repetido), pedido a pedido: uno que
        // falla no frena a los demas; 2. las que traen IMEI o marca se completan despues, con la comprobacion hecha.
        if (!plan.insertar().isEmpty()) {
            Map<String, List<FilaPedido>> porPedido = new LinkedHashMap<>();
            for (FilaPedido f : plan.insertar()) porPedido.computeIfAbsent(f.pedido(), k -> new ArrayList<>()).add(f);
            Set<String> nuevos = new LinkedHashSet<>();
            for (var e : porPedido.entrySet()) {
                try {
                    dao.insertar(e.getValue().stream().map(LecturaSimulador::sinImei).toList());
                    nuevos.add(e.getKey());
                } catch (DataAccessException ex) {
                    log.warn("Pedidos: no se pudo dar de alta un pedido del Simulador: {}", ex.getClass().getSimpleName());
                    if (!avisos.contains(AVISO_ALTA)) avisos.add(AVISO_ALTA);
                }
            }
            Map<String, Integer> ids = new HashMap<>();
            if (!nuevos.isEmpty())
                for (FilaPedido f : dao.deSimulador(nuevos)) ids.putIfAbsent(f.pedido() + "#" + f.posicion(), f.id());
            for (FilaPedido f : plan.insertar()) {
                if (!nuevos.contains(f.pedido())) continue;
                Integer id = ids.get(f.pedido() + "#" + f.posicion());
                if (id == null) continue;
                // la primera con un IMEI ya esta guardada cuando se comprueba la segunda: la repetida se rechaza y se marca
                if (f.imei() != null && !f.imei().isBlank()) {
                    if (imeiLibre(f.imei(), id, desde, avisos)) dao.cerrarSimulador(id, f.imei(), ahora);
                    else marcarRepetido(id, null, ahora);
                }
                if (f.marca() != null) dao.notaSimulador(id, f.marca(), f.marcaNota(), ahora);
            }
        }
        // 3. Primero se sueltan los IMEI (uno que cambio de linea) y despues se ponen.
        for (Integer id : plan.quitarImei()) if (confirmadas.contains(id)) dao.quitarImeiSimulador(id, ahora);
        Set<Integer> rechazadas = new HashSet<>();
        for (SincroSimulador.Correccion c : plan.corregir()) {
            if (c.imei() == null || imeiLibre(c.imei(), c.idFila(), desde, avisos)) dao.corregirSimulador(c.idFila(), c.imei(), ahora);
            else rechazadas.add(c.idFila());
        }
        // 4. Cierres. Uno con un IMEI repetido no se hace: la fila queda En revision para no reservarle otro movil.
        for (SincroSimulador.Cierre c : plan.cerrar()) {
            if (c.imei() == null) {
                if (confirmadas.contains(c.idFila())) dao.cerrarSimulador(c.idFila(), null, ahora);
            } else if (imeiLibre(c.imei(), c.idFila(), desde, avisos)) dao.cerrarSimulador(c.idFila(), c.imei(), ahora);
            else {
                rechazadas.add(c.idFila());
                marcarRepetido(c.idFila(), porId.get(c.idFila()), ahora);
            }
        }
        // 5. Notas, al final. La que quita la marca y iba con un cierre rechazado se salta: la fila sigue abierta.
        for (SincroSimulador.Nota n : plan.notas()) {
            if (n.marca() == null && rechazadas.contains(n.idFila())) continue;
            dao.notaSimulador(n.idFila(), n.marca(), n.nota(), ahora);
        }
        desaparecidasAntes = desaparecidas;
        return avisos.isEmpty() ? null : String.join("; ", avisos);
    }

    /** Marca En revision «IMEI repetido» (si no la tiene ya: no se apunta otra vez en cada pasada). Una marca puesta a mano no se
     *  toca. */
    private void marcarRepetido(int id, FilaPedido actual, LocalDateTime ahora) {
        if (actual != null && actual.marca() != null) {
            boolean delSimulador = actual.marcaNota() != null && actual.marcaNota().startsWith(SincroSimulador.PREFIJO_NOTA);
            if (!delSimulador) return;
            if (Marca.EN_REVISION.name().equals(actual.marca()) && NOTA_IMEI_REPETIDO.equals(actual.marcaNota())) return;
        }
        dao.notaSimulador(id, Marca.EN_REVISION.name(), NOTA_IMEI_REPETIDO, ahora);
    }

    /** La misma fila sin IMEI, para insertarla sin comprobar nada todavia. */
    private static FilaPedido sinImei(FilaPedido f) {
        return new FilaPedido(f.id(), f.fecha(), f.plataforma(), f.sku(), null, f.pedido(), f.fechaCompra(), f.origen(),
                f.canal(), f.posicion(), f.cerradaEn(), f.envioFecha(), f.transportista(), f.seguimiento(), f.reabiertaEn(),
                f.envioId(), f.impresaEn(), f.faltaEnviarEn(), f.sincronizadaEn(), f.marca(), f.marcaNota(), f.marcaEn(),
                f.marcaPor(), f.asociadaEn(), f.asociadaOrigen(), f.validadaImei(), f.validadaEn(), f.validadaPor(),
                f.fechaSalida(), f.pais(), f.imeiReservado(), f.reservadaEn(), f.sinStockEn());
    }

    /** false (y aviso) si otra fila del Simulador abierta, o cerrada con FECHA desde {@code desde}, ya tiene ese IMEI; el IMEI no
     *  va al registro. */
    private boolean imeiLibre(String imei, int idFila, LocalDate desde, List<String> avisos) {
        if (!dao.imeiEnOtraFilaSimulador(imei, idFila, desde)) return true;
        log.warn("Pedidos: IMEI repetido en el Simulador, no se pone en la fila {}", idFila);
        if (!avisos.contains(AVISO_IMEI_REPETIDO)) avisos.add(AVISO_IMEI_REPETIDO);
        return false;
    }
}
