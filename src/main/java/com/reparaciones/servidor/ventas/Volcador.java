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
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Vuelca a «Registro actividad» lo que el ERP quiere en la L y la M (cola = Venta_linea con PENDIENTE_DESDE): lee la ventana,
 *  planifica con {@link PlanVolcado} (comprobando antes que la hoja tiene lo ultimo visto), escribe todo en una peticion y relee
 *  para confirmar. Con la fase 2 apagada no hace nada. Nunca lanza. En el log solo van clases de excepcion y cantidades.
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
    private final int filas;
    private final CerrojoSimulador cerrojo;

    private volatile Estado estado = new Estado(null, null, null, 0);
    /** Pausa del volcador entero tras un fallo de Google; {@code paradasSeguidas} la hace crecer. Solo los toca la pasada. */
    private LocalDateTime pausaHasta;
    private int paradasSeguidas;

    @Autowired
    public Volcador(AjustesVentas ajustes, VentasDAO dao, ClienteSheets sheets, HojaEscritura hoja,
                    @Value("${pedidos.simulador.filas:5000}") int filas, CerrojoSimulador cerrojo) {
        this.ajustes = ajustes;
        this.dao = dao;
        this.sheets = sheets;
        this.hoja = hoja;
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

    /** Pide el sheetId de la pestaña (en cada pasada: si alguien borra y rehace la pestaña, cambia), lee la ventana, planifica y
     *  escribe en seguida (sin tocar la base de datos entre la lectura y la escritura, para que el hueco sea minimo); despues apunta
     *  conflictos, fallos y lo ya volcado, y relee para confirmar. */
    private void pasadaConCerrojo(LocalDateTime ahora) {
        try {
            List<EstadoLinea> p = dao.pendientes(TOPE, ahora);
            estado = new Estado(ahora, estado.ultimaBuena(), estado.ultimoError(), dao.contarPendientes());
            if (p.isEmpty()) {
                paradasSeguidas = 0;
                pausaHasta = null;
                bien(ahora);
                return;
            }
            String ahoraTexto = ahora.format(FORMATO_R);
            int idPestana = google(() -> hoja.idPestana(ajustes.hoja(), ajustes.pestana()), true);
            TablaHoja t = google(this::leer, false);
            if (!PlanVolcado.columnasEnSuSitio(t)) throw new Parada(MSG_COLUMNAS);
            if (!PlanVolcado.rSinCabecera(t)) throw new Parada(MSG_COLUMNA_R);
            List<PlanVolcado.Paso> pasos = PlanVolcado.de(p, t, ahoraTexto);
            List<PlanVolcado.Paso> escribir = new ArrayList<>();
            List<PlanVolcado.Celda> celdas = new ArrayList<>();
            for (PlanVolcado.Paso paso : pasos) {
                if (paso.motivo() != PlanVolcado.Motivo.ESCRIBIR) continue;
                escribir.add(paso);
                celdas.addAll(paso.celdas());
            }
            // escribir justo tras leer: nada de base de datos entre medias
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
                // releer: cada linea escrita debe salir ya como NADA (la hoja tiene lo que quiere el ERP)
                TablaHoja despues = google(this::leer, false);
                List<EstadoLinea> vistas = escritas.stream().map(x -> comoEscrita(x.linea())).toList();
                Map<Integer, Integer> filaEscrita = new HashMap<>();
                for (PlanVolcado.Paso x : escritas) filaEscrita.put(x.linea().idFila(), x.celdas().get(0).fila());
                for (PlanVolcado.Paso paso : PlanVolcado.de(vistas, despues, ahoraTexto)) {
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
