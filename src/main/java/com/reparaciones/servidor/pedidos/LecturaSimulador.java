package com.reparaciones.servidor.pedidos;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
    static final String AVISO_VENTAS = "No se pudo poner al dia Ventas";
    static final String AVISO_ALTA = "No se pudo dar de alta un pedido del Simulador";
    static final String NOTA_IMEI_REPETIDO = SincroSimulador.PREFIJO_NOTA + "IMEI repetido";
    static final String AVISO_IMEI_REPETIDO = "IMEI repetido en el Simulador";
    /** C-1 (fase 2): pedidos de la hoja con el numero de un pedido del ERP aun sin escribir; solo el recuento, nunca el pedido. */
    static final String AVISO_RETENIDOS = "%d pedido(s) del Simulador sin dar de alta: su número es el de un pedido del ERP aún sin escribir";
    /** Columna M de «Registro actividad», donde se pone OK al enviar; una cancelacion ahi (el script de B2B escribe «cancelado»
     *  cuando el cliente quita el movil) cuenta como si la linea no estuviera (1.3.0). Opcional. */
    public static final String COLUMNA_M = "Rectifica a factura (si procede)";
    /** Formato de la 1.5.5 (fase 2 apagada): las mismas columnas que antes, hasta la M. */
    static final FormatoHoja FORMATO = new FormatoHoja(List.of("Order id", "Fecha", "Cliente", "SKU", "IMEI"),
            List.of(COLUMNA_M), 0);
    /** Formato con la fase 2 encendida: suma las columnas de ventas, opcionales. */
    public static final FormatoHoja FORMATO_FASE2 = new FormatoHoja(List.of("Order id", "Fecha", "Cliente", "SKU", "IMEI"),
            List.of(COLUMNA_M, "Linea facturación", "Forma de pago", "Fecha factura", "Cantidad", "Precio", "IVA", "IMPORTE ADEUDADO"),
            18); // la S (indice 18, solicitud web) no tiene cabecera: ventas la lee por posicion

    private final ClienteSheets sheets;
    private final FilasDAO dao;
    private final boolean activo;
    private final String hoja;
    private final String pestana;
    private final String cliente;
    private final int diasEntrada;
    private final int filas;
    private final ParticipanteSimulador participante;
    /** Ids que la pasada buena anterior queria cerrar sin IMEI o quitarles el IMEI (solo en memoria: tras reiniciar, la primera
     *  pasada no aplica ninguno). Solo la usa la vuelta de lectura, que no corre dos veces a la vez. */
    private Set<Integer> desaparecidasAntes = Set.of();
    /** Si la ultima lectura buena traia la columna M (null: aun no hubo ninguna); solo para registrar los cambios. */
    private Boolean columnaMVista;
    /** Pedidos cuyas lineas esperaban a una fila del ERP por crear en la ultima pasada planificada (para avisar una vez). */
    private Set<String> pedidosEnEspera = Set.of();
    /** Pedidos retenidos por un pedido del ERP aun sin escribir en la ultima pasada planificada (para avisar una vez por cambio). */
    private Set<String> retenidosAntes = Set.of();

    @Autowired
    public LecturaSimulador(ClienteSheets sheets, FilasDAO dao,
                            @Value("${pedidos.simulador.activo:false}") boolean activo,
                            @Value("${pedidos.simulador.hoja:}") String hoja,
                            @Value("${pedidos.simulador.pestana:Registro actividad}") String pestana,
                            @Value("${pedidos.simulador.cliente:}") String cliente,
                            @Value("${pedidos.simulador.dias-entrada:14}") int diasEntrada,
                            @Value("${pedidos.simulador.filas:5000}") int filas,
                            ObjectProvider<ParticipanteSimulador> participante) {
        this(sheets, dao, activo, hoja, pestana, cliente, diasEntrada, filas,
                participante.getIfAvailable(() -> ParticipanteSimulador.NINGUNO));
    }

    /** Sin participante (Pedidos solo, como la 1.5.5). */
    LecturaSimulador(ClienteSheets sheets, FilasDAO dao, boolean activo, String hoja, String pestana, String cliente,
                     int diasEntrada, int filas) {
        this(sheets, dao, activo, hoja, pestana, cliente, diasEntrada, filas, ParticipanteSimulador.NINGUNO);
    }

    LecturaSimulador(ClienteSheets sheets, FilasDAO dao, boolean activo, String hoja, String pestana, String cliente,
                     int diasEntrada, int filas, ParticipanteSimulador participante) {
        this.participante = participante;
        this.sheets = sheets;
        this.dao = dao;
        this.hoja = hoja;
        this.pestana = pestana;
        this.cliente = cliente;
        this.diasEntrada = diasEntrada;
        this.filas = filas;
        boolean hayHoja = hoja != null && !hoja.isBlank();
        this.activo = activo && hayHoja && (participante.fase2() || (cliente != null && !cliente.isBlank()));
        log.info("Pedidos: lectura del Simulador {}", this.activo ? "activada" : "apagada");
    }

    /** Lee, planifica y aplica. Devuelve null si fue bien o esta apagada; el texto del aviso si fallo (la vuelta sigue). */
    public String pasada(LocalDateTime ahora) {
        if (!activo) return null;
        // Fase 2: toda la pasada (leer la hoja, comparar con ventas, aplicar) sin que el volcador escriba entre medias.
        if (participante.fase2()) return participante.enExclusiva(() -> leerYAplicar(ahora, true));
        return leerYAplicar(ahora, false);
    }

    private String leerYAplicar(LocalDateTime ahora, boolean f2) {
        // I-4: las filas del ERP (marcas, protegidas, pedidos por escribir) se respetan con la fase 2 y tambien con ella apagada
        // mientras quede alguna viva; escribir (ventas, volcador) sigue solo con la fase 2.
        boolean filasDelErp;
        try {
            filasDelErp = f2 || participante.respetaFilasDelErp();
        } catch (RuntimeException e) {
            log.warn("Pedidos: fallo de ventas al mirar si hay filas del ERP en el Simulador: {}", e.getClass().getSimpleName());
            desaparecidasAntes = Set.of();
            return AVISO;
        }
        List<SincroSimulador.Linea> lineas = new ArrayList<>();
        int primeraFila = 0;
        LocalDate fechaMasAntigua = LocalDate.MIN;
        SincroSimulador.DelErp delErp = SincroSimulador.DelErp.NADA;
        TablaHoja t;
        try {
            t = sheets.leerUltimas(hoja, pestana, f2 ? FORMATO_FASE2 : FORMATO, filas);
            boolean conM = t.columnas().containsKey(COLUMNA_M);
            if (columnaMVista == null || columnaMVista != conM) {
                columnaMVista = conM;
                log.info("Pedidos: columna «{}» del Simulador {}", COLUMNA_M, conM ? "encontrada" : "no encontrada: solo se lee la L");
            }
            for (TablaHoja.Fila f : t.filas()) lineas.add(linea(t, f));
            if (f2) {
                try {
                    lineas = new ArrayList<>(participante.antesDePlanificar(lineas, t, ahora));
                } catch (RuntimeException e) {
                    // Sin lo que quiere el ERP el plan podria deshacer sus cambios: mejor no planificar esta pasada.
                    log.warn("Pedidos: fallo de ventas antes de planificar el Simulador: {}", e.getClass().getSimpleName());
                    desaparecidasAntes = Set.of();
                    return AVISO;
                }
            }
            if (filasDelErp) {
                // Las marcas del ERP, con la misma tabla y dentro de la misma exclusiva (una busqueda por pasada). Sin ellas no se
                // sabe que fila de la hoja es cada linea del ERP: la pasada para, como el volcador.
                try {
                    delErp = new SincroSimulador.DelErp(participante.filasMarcadas(t), participante.filasAmbiguas(t), Set.of(),
                            Set.of(), participante.filasIgnoradas(t));
                } catch (RuntimeException e) {
                    log.warn("Pedidos: fallo de ventas al buscar sus marcas en el Simulador: {}", e.getClass().getSimpleName());
                    desaparecidasAntes = Set.of();
                    return AVISO;
                }
            }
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
            return aplicar(lineas, t, f2, filasDelErp, primeraFila, fechaMasAntigua, delErp, ahora);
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

    private String aplicar(List<SincroSimulador.Linea> lineas, TablaHoja t, boolean f2, boolean filasDelErp, int primeraFila,
                           LocalDate fechaMasAntigua, SincroSimulador.DelErp delErp, LocalDateTime ahora) {
        // Solo los pedidos de los clientes que entran (los demas no se planifican: no hace falta pedir sus filas).
        SincroSimulador.FiltroClientes filtro = f2 ? SincroSimulador.FiltroClientes.todosMenos(participante.excluidos())
                : SincroSimulador.FiltroClientes.uno(cliente);
        Set<String> pedidos = new LinkedHashSet<>();
        for (SincroSimulador.Linea l : lineas)
            if (l.orderId() != null && !l.orderId().isBlank() && filtro.incluye(l.cliente()) && !delErp.ignoradas().contains(l.fila()))
                pedidos.add(l.orderId().strip());
        List<FilaPedido> existentes = dao.deSimulador(pedidos);
        if (filasDelErp) {
            // Las lineas por crear, despues de las filas existentes (una creada entre medias sale en las dos). Sin saber cuales son,
            // el plan podria cerrarlas: mejor no planificar esta pasada.
            try {
                delErp = new SincroSimulador.DelErp(delErp.marcadas(), delErp.filasAmbiguas(), participante.protegidas(),
                        participante.pedidosPorEscribir(), delErp.ignoradas());
            } catch (RuntimeException e) {
                log.warn("Pedidos: fallo de ventas al buscar sus filas por crear en el Simulador: {}", e.getClass().getSimpleName());
                desaparecidasAntes = Set.of();
                return AVISO;
            }
        }
        SincroSimulador.Plan plan = SincroSimulador.de(lineas, existentes, filtro, ahora.toLocalDate(), diasEntrada, primeraFila,
                fechaMasAntigua, delErp);
        avisarEsperas(plan.enEspera());
        Map<Integer, FilaPedido> porId = new HashMap<>();
        for (FilaPedido f : existentes) porId.put(f.id(), f);
        List<String> avisos = new ArrayList<>();
        avisarRetenidos(plan.retenidos(), avisos);
        LocalDate desde = ahora.toLocalDate().minusDays(VistaFilas.DIAS_PUESTOS);

        // Lo que se hace porque una linea ya no esta, solo si faltaba tambien en la pasada buena anterior.
        Set<Integer> desaparecidas = new HashSet<>(plan.quitarImei());
        for (SincroSimulador.Cierre c : plan.cerrar()) if (c.imei() == null) desaparecidas.add(c.idFila());
        Set<Integer> confirmadas = new HashSet<>(desaparecidas);
        confirmadas.retainAll(desaparecidasAntes);

        Map<String, Integer> ids = new HashMap<>();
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
        if (f2) {
            Map<Integer, Integer> filaAId = new HashMap<>(plan.emparejadas());
            for (var e : plan.filaDeNueva().entrySet()) {
                Integer id = ids.get(e.getKey());
                if (id != null) filaAId.put(e.getValue(), id);
            }
            try {
                participante.despuesDeAplicar(lineas, filaAId, t, ahora);
            } catch (RuntimeException e) {
                log.warn("Pedidos: fallo de ventas tras leer el Simulador: {}", e.getClass().getSimpleName());
                avisos.add(AVISO_VENTAS);
            }
        }
        return avisos.isEmpty() ? null : String.join("; ", avisos);
    }

    /** C-1 (fase 2): un pedido de la hoja con el numero de un pedido del ERP aun sin escribir no entra hasta que el ERP lo escriba o
     *  lo renumere. No en silencio: el registro lo dice cuando cambia (solo el recuento) y el aviso de la lectura en cada pasada. */
    private void avisarRetenidos(List<String> retenidos, List<String> avisos) {
        Set<String> ahora = new HashSet<>(retenidos);
        if (!ahora.isEmpty()) {
            if (!ahora.equals(retenidosAntes))
                log.warn("Pedidos: {} pedido(s) del Simulador con el número de un pedido del ERP aún sin escribir: no se dan de alta "
                        + "hasta que el ERP lo escriba o lo renumere", ahora.size());
            avisos.add(String.format(AVISO_RETENIDOS, ahora.size()));
        }
        retenidosAntes = ahora;
    }

    /** Una vez por pedido mientras siga esperando (sin el pedido en el registro: solo ids de fila del ERP y cantidades). */
    private void avisarEsperas(List<SincroSimulador.Espera> esperas) {
        Set<String> ahoraEsperan = new HashSet<>();
        for (SincroSimulador.Espera e : esperas) {
            ahoraEsperan.add(e.pedido());
            if (!pedidosEnEspera.contains(e.pedido()))
                log.info("Pedidos: {} linea(s) del Simulador esperan a las filas del ERP por crear {}; no se dan de alta todavia",
                        e.lineas(), e.protegidas());
        }
        pedidosEnEspera = ahoraEsperan;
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
