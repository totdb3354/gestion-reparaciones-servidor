package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.pedidos.TablaHoja;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Fase de estructura del {@link Volcador}: crea, inserta, borra y cambia las filas de los pedidos del ERP (cola = Venta_fila con
 *  PENDIENTE_DESDE). Decide con {@link PlanEstructura} sobre la hoja recién leída (ventana + marcas), escribe en una petición,
 *  relee y solo da por hecho lo que la relectura confirma. Si hace falta arreglar lo escrito (fila nueva fuera de su pedido, fila
 *  huérfana, Order id que choca), lo hace en una segunda petición que también se comprueba releyendo. Un fallo de Google es
 *  {@link Volcador.Parada} (lo trata el volcador); un 4xx por el contenido es fallo de las filas afectadas. En el log solo van
 *  ids del ERP y cantidades. */
final class FaseEstructura {

    private static final Logger log = LoggerFactory.getLogger(FaseEstructura.class);

    /** Lo leído de la hoja: la ventana y las marcas del ERP. */
    record Lectura(TablaHoja t, Marcas marcas) {}

    /** Lo que hace falta de la base, cargado antes de leer la hoja: las pendientes (sin las de pedidos que ya no están), todas
     *  las filas de sus pedidos, la cabecera de los que tienen filas por crear y los móviles por borrar que el ERP no deja quitar
     *  ({@code bloqueadas}: ID_VFILA → «L» o «M», Important-3). */
    record Datos(List<VentaFila> pendientes, List<VentaFila> delPedido, Map<Integer, PlanEstructura.CabeceraAlta> cabeceras,
                 Map<Integer, String> bloqueadas) {
        Datos(List<VentaFila> pendientes, List<VentaFila> delPedido, Map<Integer, PlanEstructura.CabeceraAlta> cabeceras) {
            this(pendientes, delPedido, cabeceras, Map.of());
        }
    }

    /** La hoja tal como queda tras la fase y si se ha renumerado algún pedido en la base (las líneas pendientes llevan el Order id). */
    record Resultado(Lectura lectura, boolean renumerado) {}

    /** Vuelve a leer la hoja y las marcas (con las comprobaciones de columnas del volcador). */
    interface Lector {
        Lectura leer() throws Volcador.Parada, InterruptedException;
    }

    private final VentasDAO dao;
    private final HojaEstructura hojaEstructura;
    private final AjustesVentas ajustes;
    /** Un número que no se ve en la hoja pero no se puede dar a un pedido: de otro pedido del ERP o de un pedido viejo del
     *  Simulador (Pedido_fila). */
    private final PlanEstructura.NumeroTomado tomado;

    FaseEstructura(VentasDAO dao, HojaEstructura hojaEstructura, AjustesVentas ajustes) {
        this.dao = dao;
        this.hojaEstructura = hojaEstructura;
        this.ajustes = ajustes;
        this.tomado = (numero, idVenta) -> dao.idVentaDe(numero).filter(otro -> otro != idVenta).isPresent()
                || dao.pedidoSimuladorDeOtro(numero, idVenta);
    }

    /** Carga de la base las filas de los pedidos y las cabeceras. Una fila por crear de un pedido que ya no se encuentra no entra
     *  (fallo, para que espere y no se lea la hoja cada 20 s por ella). */
    Datos datos(List<VentaFila> estructura, LocalDateTime ahora) {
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
                dao.falloFila(f.idVFila(), Volcador.MSG_SIN_PEDIDO, ahora);
                log.warn("Ventas: la fila {} del ERP no tiene pedido; no se crea", f.idVFila());
            } else {
                pendientes.add(f);
            }
        }
        List<VentaFila> delPedido = new ArrayList<>();
        for (int idVenta : ventas) delPedido.addAll(dao.filasDeVenta(idVenta));
        return new Datos(pendientes, delPedido, cabeceras, bloqueadas(pendientes));
    }

    /** Los móviles por borrar con IMEI u OK puestos en el ERP (después de quitarlos): no se quitan de la hoja (Important-3). */
    private Map<Integer, String> bloqueadas(List<VentaFila> pendientes) {
        Map<Integer, Integer> vfilaDe = new HashMap<>();
        for (VentaFila f : pendientes) if (f.estado() == VentaFila.EstadoFila.BORRAR && f.esMovil()) vfilaDe.put(f.idFila(), f.idVFila());
        if (vfilaDe.isEmpty()) return Map.of();
        Map<Integer, String> r = new HashMap<>();
        for (Map.Entry<Integer, String> e : dao.bloqueosDeBorrar(vfilaDe.keySet()).entrySet()) {
            Integer id = vfilaDe.get(e.getKey());
            if (id != null) r.put(id, e.getValue());
        }
        return r;
    }

    private PlanEstructura.CabeceraAlta cabecera(VentaFila f) {
        if (f.orderId() == null) return null;
        for (VentasDAO.PedidoAbierto p : dao.pedido(f.orderId()).pedidos()) {
            if (p.idVenta() == f.idVenta()) return new PlanEstructura.CabeceraAlta(p.orderId(), p.cliente(), p.fecha());
        }
        return null;
    }

    /** Planifica sobre la hoja recién leída, renumera en la base lo que choca, escribe todo en una petición, apunta lo que no
     *  necesitaba escribir y, si se escribió, relee para confirmar. */
    Resultado pasar(int idPestana, Datos d, Lectura l, LocalDateTime ahora, Lector lector) throws Volcador.Parada, InterruptedException {
        Marcas m = l.marcas();
        int antesDeAdoptar = d.pendientes().size();
        Map<Integer, String> adoptados = new HashMap<>();
        d = numeroDeLaHoja(d, l, ahora, adoptados);
        if (d.pendientes().isEmpty()) {
            log.info("Ventas: estructura del Simulador: {} filas con otro Order id en la hoja", antesDeAdoptar);
            return new Resultado(l, !adoptados.isEmpty());
        }
        // La base antes que la hoja: si la escritura falla, la pasada siguiente ya parte del número nuevo. Si la base no deja
        // renumerar un pedido, ese pedido falla y se vuelve a planificar sin él (los ya renumerados, con su número nuevo).
        Map<Integer, String> renumerados = new HashMap<>();
        PlanEstructura.Plan plan;
        while (true) {
            plan = PlanEstructura.de(d.pendientes(), d.delPedido(), m, l.t(), d.cabeceras(), tomado, d.bloqueadas());
            Integer fallido = null;
            for (PlanEstructura.Renumeracion r : plan.renumerar()) {
                if (!renumerar(r.idVenta(), r.nuevo(), r.anterior())) {
                    fallido = r.idVenta();
                    break;
                }
                renumerados.put(r.idVenta(), r.nuevo());
            }
            if (fallido == null) break;
            List<VentaFila> resto = new ArrayList<>();
            for (VentaFila f : d.pendientes()) {
                if (f.idVenta() == fallido) dao.falloFila(f.idVFila(), Volcador.MSG_NUMERO_NO_GUARDADO, ahora);
                else resto.add(f);
            }
            d = conNumeros(new Datos(resto, d.delPedido(), d.cabeceras(), d.bloqueadas()), renumerados);
            if (d.pendientes().isEmpty()) return new Resultado(l, !renumerados.isEmpty() || !adoptados.isEmpty());
        }
        // Una fila por crear que ya tiene marca la insertó una pasada que no llegó a confirmarla: si está fuera de su pedido, no
        // se da por buena; se borra y se vuelve a insertar.
        List<VentaFila> creadasConMarca = new ArrayList<>();
        for (PlanEstructura.Paso paso : plan.pasos()) {
            if (paso.motivo() == PlanEstructura.Motivo.YA_ESTA && paso.fila().estado() == VentaFila.EstadoFila.CREAR) {
                creadasConMarca.add(paso.fila());
            }
        }
        Set<Integer> malAntes = creadasConMarca.isEmpty() ? Set.of()
                : new HashSet<>(PlanEstructura.malColocadas(creadasConMarca, d.delPedido(), m, l.t()));
        List<OpHoja> ops = new ArrayList<>(plan.ops());
        for (int id : malAntes) ops.add(new OpHoja.Borrar(m.filas().get(id)));
        ops = PlanEstructura.ordenar(ops);

        boolean renumerado = !renumerados.isEmpty() || !adoptados.isEmpty();
        boolean escrito = false;
        // Borrar y cambiar van por número de fila: justo antes de escribir se vuelven a buscar las marcas y no se escribe la
        // operación de una fila que se ha movido desde la lectura (se reintenta en la pasada siguiente).
        Set<Integer> movidas = new HashSet<>();
        if (!ops.isEmpty()) {
            try {
                ops = sinFilasMovidas(idPestana, ops, m, movidas);
            } catch (IOException e) {
                throw Volcador.parada(e, false);
            }
            if (!movidas.isEmpty()) {
                log.warn("Ventas: {} filas del ERP se han movido en el Simulador antes de escribir: se reintentan", movidas.size());
                for (int id : movidas) dao.falloFila(id, Volcador.MSG_MOVIDA_ANTES, ahora);
            }
        }
        if (!ops.isEmpty()) {
            try {
                hojaEstructura.aplicar(ajustes.hoja(), idPestana, ops);
                escrito = true;
            } catch (IOException e) {
                if (!Volcador.delContenido(e)) throw Volcador.parada(e, true);
                log.warn("Ventas: Google rechazo las operaciones de estructura ({} operaciones)", ops.size());
                for (PlanEstructura.Paso paso : plan.pasos()) {
                    if (paso.op() != null && !movidas.contains(paso.fila().idVFila())) {
                        dao.falloFila(paso.fila().idVFila(), Volcador.mensaje(e), ahora);
                    }
                }
                for (int id : malAntes) if (!movidas.contains(id)) dao.falloFila(id, Volcador.mensaje(e), ahora);
            }
        }

        // Las filas ya marcadas de un pedido nuevo (insertadas en una pasada que no llegó a confirmarlas) no se dan por buenas sin
        // comprobar antes que su Order id no choca: se confirman como las insertadas.
        Set<Integer> yaEsta = new HashSet<>();
        for (PlanEstructura.Paso paso : plan.pasos()) {
            VentaFila f = paso.fila();
            if (paso.motivo() == PlanEstructura.Motivo.YA_ESTA && f.estado() == VentaFila.EstadoFila.CREAR
                    && plan.nuevos().contains(f.idVenta()) && !malAntes.contains(f.idVFila())) yaEsta.add(f.idVFila());
        }
        int apuntadas = 0;
        for (PlanEstructura.Paso paso : plan.pasos()) {
            int id = paso.fila().idVFila();
            if (paso.op() == null && !malAntes.contains(id) && !yaEsta.contains(id) && apuntar(paso, l, ahora)) apuntadas++;
        }
        if (!escrito && yaEsta.isEmpty()) {
            if (!ops.isEmpty() || apuntadas > 0) log.info("Ventas: estructura del Simulador: {} operaciones sin escribir, {} filas apuntadas",
                    ops.size(), apuntadas);
            return new Resultado(l, renumerado);
        }
        Resultado r = confirmar(idPestana, plan, malAntes, yaEsta, movidas, escrito, l, ops.size(), ahora, lector);
        return new Resultado(r.lectura(), renumerado || r.renumerado());
    }

    /** Un pedido nuevo cuyas filas marcadas tienen en la A otro número que el de la base (p. ej. una renumeración que llegó a la
     *  hoja pero se deshizo en la base, o una A cambiada a mano): si es un número libre (solo cifras, en ninguna fila sin marca y
     *  de ningún otro pedido de la base), el ERP lo adopta (base primero) y sigue (si la base no lo deja, sus filas fallan y se
     *  reintenta); si no, sus filas marcadas quedan en conflicto en la A (lo resuelve una persona) y las demás fallan. Devuelve los datos con los números adoptados y sin esos pedidos. */
    private Datos numeroDeLaHoja(Datos d, Lectura l, LocalDateTime ahora, Map<Integer, String> adoptados) {
        List<PlanEstructura.ADistinta> distintas = PlanEstructura.aDistinta(d.pendientes(), d.delPedido(), l.marcas(), l.t());
        if (distintas.isEmpty()) return d;
        Map<Integer, String> enConflicto = new HashMap<>();
        Set<Integer> sinGuardar = new HashSet<>();
        for (PlanEstructura.ADistinta a : distintas) {
            if (a.adoptable() && !tomado.tomado(a.numeroHoja(), a.idVenta())) {
                if (renumerar(a.idVenta(), a.numeroHoja(), a.numeroBase())) {
                    adoptados.put(a.idVenta(), a.numeroHoja());
                    log.warn("Ventas: el pedido {} del ERP tiene otro Order id en el Simulador (libre): se adopta", a.idVenta());
                } else {
                    // un error de la base no es un conflicto: sus filas fallan y la pasada siguiente lo vuelve a intentar
                    sinGuardar.add(a.idVenta());
                }
            } else {
                enConflicto.put(a.idVenta(), a.numeroHoja());
                log.warn("Ventas: el pedido {} del ERP tiene otro Order id en el Simulador: conflicto en la A", a.idVenta());
            }
        }
        List<VentaFila> pendientes = new ArrayList<>();
        for (VentaFila f : d.pendientes()) {
            String hoja = enConflicto.get(f.idVenta());
            if (sinGuardar.contains(f.idVenta())) {
                dao.falloFila(f.idVFila(), Volcador.MSG_NUMERO_NO_GUARDADO, ahora);
            } else if (hoja == null) {
                pendientes.add(f);
            } else if (f.estado() == VentaFila.EstadoFila.CREAR && l.marcas().filas().containsKey(f.idVFila())) {
                dao.conflictoFila(f.idVFila(), "A", hoja, ahora);
            } else {
                dao.falloFila(f.idVFila(), Volcador.MSG_ORDER_ID_DISTINTO, ahora);
            }
        }
        return conNumeros(new Datos(pendientes, d.delPedido(), d.cabeceras(), d.bloqueadas()), adoptados);
    }

    /** Renumera en la base. Si la base no lo deja (p. ej. uq_fila_pedido), no ha cambiado nada (una transacción) y devuelve false:
     *  falla ese pedido, no la pasada. */
    private boolean renumerar(int idVenta, String nuevo, String anterior) {
        try {
            dao.renumerar(idVenta, nuevo, anterior);
            return true;
        } catch (DataAccessException e) {
            log.warn("Ventas: la base no deja cambiar el Order id del pedido {} del ERP ({})", idVenta, e.getClass().getSimpleName());
            return false;
        }
    }

    /** Los datos con el Order id nuevo de los pedidos renumerados (filas y cabecera). */
    private static Datos conNumeros(Datos d, Map<Integer, String> numeros) {
        if (numeros.isEmpty()) return d;
        List<VentaFila> pendientes = d.pendientes().stream().map(f -> conNumero(f, numeros)).toList();
        List<VentaFila> delPedido = d.delPedido().stream().map(f -> conNumero(f, numeros)).toList();
        Map<Integer, PlanEstructura.CabeceraAlta> cabeceras = new HashMap<>(d.cabeceras());
        for (Map.Entry<Integer, String> e : numeros.entrySet()) {
            PlanEstructura.CabeceraAlta c = cabeceras.get(e.getKey());
            if (c != null) cabeceras.put(e.getKey(), new PlanEstructura.CabeceraAlta(e.getValue(), c.cliente(), c.fecha()));
        }
        return new Datos(pendientes, delPedido, cabeceras, d.bloqueadas());
    }

    private static VentaFila conNumero(VentaFila f, Map<Integer, String> numeros) {
        String n = numeros.get(f.idVenta());
        if (n == null) return f;
        return new VentaFila(f.idVFila(), f.idVenta(), n, f.idFila(), f.sku(), f.cantidad(), f.orden(), f.estado(), f.skuHoja(),
                f.cantidadHoja(), f.pendienteDesde(), f.intentos(), f.conflictoEn(), f.conflictoCol(), f.conflictoHoja(), f.ultimoError());
    }

    /** Apunta un paso sin operación. Una fila por crear ya marcada solo se da por buena con su Order id en la A (si no, conflicto
     *  en la A; fuera de la ventana, espera). Devuelve si había algo que apuntar. */
    private boolean apuntar(PlanEstructura.Paso paso, Lectura l, LocalDateTime ahora) {
        VentaFila f = paso.fila();
        switch (paso.motivo()) {
            case YA_ESTA -> {
                Integer fila = l.marcas().filas().get(f.idVFila());
                if (f.estado() != VentaFila.EstadoFila.CREAR) {
                    dao.enHoja(f.idVFila(), f.sku(), f.cantidad());
                } else if (fila == null || !enVentana(l.t(), fila)) {
                    dao.falloFila(f.idVFila(), Volcador.MSG_FUERA_DE_VENTANA, ahora);
                } else if (!mismoNumero(columnaA(l.t(), fila), f.orderId())) {
                    dao.conflictoFila(f.idVFila(), "A", columnaA(l.t(), fila), ahora);
                } else {
                    apuntarCreada(f, l.t(), fila, ahora);
                }
            }
            case YA_NO_ESTA -> borrada(f, ahora);
            case ADOPTAR -> dao.adoptarHoja(f.idVFila(), paso.skuLeido(), paso.cantidadLeida(), f.sku(), f.cantidad());
            case CONFLICTO -> dao.conflictoFila(f.idVFila(), paso.columna(), paso.valorHoja(), ahora);
            case NO_ENCONTRADA -> dao.falloFila(f.idVFila(), Volcador.MSG_MARCA_PERDIDA, ahora);
            case ESPERAR -> dao.falloFila(f.idVFila(), f.estado() == VentaFila.EstadoFila.BORRADA
                    ? Volcador.MSG_MARCA_REAPARECE : Volcador.MSG_FUERA_DE_VENTANA, ahora);
            default -> {
                return false;
            }
        }
        return true;
    }

    /** Da la fila por borrada. Si la base no la deja (su móvil tiene ya un IMEI picado en el ERP después de quitarlo), queda en
     *  conflicto en la L: lo resuelve una persona. */
    private void borrada(VentaFila f, LocalDateTime ahora) {
        if (!dao.borrada(f.idVFila(), f.idFila(), ahora)) {
            log.warn("Ventas: la fila {} quitada en el ERP tiene un IMEI picado: conflicto en la L", f.idVFila());
            dao.conflictoFila(f.idVFila(), "L", null, ahora);
        }
    }

    /** Tras escribir: relee y arregla en una segunda petición lo que haga falta (fila nueva fuera de su pedido o huérfana → Borrar;
     *  pedido nuevo cuyo Order id ha aparecido a la vez en otra fila → renumerar en la base y en la hoja). Si la segunda petición
     *  falla, deshace la renumeración en la base y no confirma las filas de esos pedidos; si llega, vuelve a releer. Solo da por
     *  hecho lo que se ve en la última lectura: Insertar con marca única (y, si su pedido se renumeró, con el número nuevo en la
     *  A), Borrar sin marca (ni única ni duplicada), Cambiar con la G y la H como las quiere el ERP. */
    private Resultado confirmar(int idPestana, PlanEstructura.Plan plan, Set<Integer> malAntes, Set<Integer> yaEsta,
                                Set<Integer> movidas, boolean escrito, Lectura antes, int escritas, LocalDateTime ahora, Lector lector)
            throws Volcador.Parada, InterruptedException {
        // las VentaFila de los pedidos con filas insertadas o por confirmar, ya con el Order id actual (pudo renumerarse antes de
        // escribir)
        Set<Integer> ventasAJuzgar = new LinkedHashSet<>();
        List<Integer> idsInsertadas = new ArrayList<>();
        for (PlanEstructura.Paso paso : plan.pasos()) {
            if (escrito && paso.motivo() == PlanEstructura.Motivo.INSERTAR) {
                ventasAJuzgar.add(paso.fila().idVenta());
                idsInsertadas.add(paso.fila().idVFila());
            } else if (yaEsta.contains(paso.fila().idVFila())) {
                ventasAJuzgar.add(paso.fila().idVenta());
            }
        }
        List<VentaFila> delPedido = new ArrayList<>();
        for (int idVenta : ventasAJuzgar) delPedido.addAll(dao.filasDeVenta(idVenta));
        Map<Integer, VentaFila> actual = new LinkedHashMap<>();
        for (VentaFila f : delPedido) actual.put(f.idVFila(), f);
        List<VentaFila> insertadas = new ArrayList<>();
        for (int id : idsInsertadas) if (actual.containsKey(id)) insertadas.add(actual.get(id));

        // sin nada escrito (solo filas por confirmar), la hoja recién leída vale
        Lectura despues = escrito ? lector.leer() : antes;
        Marcas m = despues.marcas();
        Set<Integer> mal = new HashSet<>(PlanEstructura.malColocadas(insertadas, delPedido, m, despues.t()));
        // una fila que el ERP quitó mientras se insertaba (ya no está en Venta_fila): no se deja en la hoja sin dueño
        Set<Integer> huerfanas = new HashSet<>();
        for (int id : idsInsertadas) if (!actual.containsKey(id) && m.filas().containsKey(id)) huerfanas.add(id);
        // choque en el mismo momento: solo los pedidos que se han creado enteros en esta pasada
        List<VentaFila> deNuevos = delPedido.stream().filter(f -> plan.nuevos().contains(f.idVenta())).toList();
        List<PlanEstructura.Renumeracion> choques = deNuevos.isEmpty() ? List.of() : PlanEstructura.choques(deNuevos, m, despues.t(), tomado);

        List<OpHoja> segunda = new ArrayList<>();
        for (int id : mal) segunda.add(new OpHoja.Borrar(m.filas().get(id)));
        for (int id : huerfanas) segunda.add(new OpHoja.Borrar(m.filas().get(id)));
        Map<Integer, String> numeroNuevo = new HashMap<>();
        Set<Integer> sinNumero = new HashSet<>();
        List<PlanEstructura.Renumeracion> aplicadas = new ArrayList<>();
        for (PlanEstructura.Renumeracion r : choques) {
            List<OpHoja> suyas = PlanEstructura.renumerarFilas(r, deNuevos, m, despues.t());
            if (suyas.isEmpty()) {
                // ninguna fila suya en la ventana con el número anterior (A cambiada a mano o fuera): no se cambia la base; sus
                // filas no se confirman (la A no es su número) y la pasada siguiente decide
                log.warn("Ventas: el pedido {} del ERP choca pero no tiene filas que renumerar: no se renumera", r.idVenta());
                continue;
            }
            if (!renumerar(r.idVenta(), r.nuevo(), r.anterior())) {
                // sigue chocando y la base no deja darle el número nuevo: sus filas no se confirman; la pasada siguiente reintenta
                sinNumero.add(r.idVenta());
                continue;
            }
            numeroNuevo.put(r.idVenta(), r.nuevo());
            aplicadas.add(r);
            segunda.addAll(suyas);
            log.warn("Ventas: el Order id del pedido {} del ERP ha aparecido a la vez en otra fila: se renumera", r.idVenta());
        }
        boolean segundaEscrita = false;
        IOException fallo = null;
        IOException falloAlBuscar = null;
        if (!segunda.isEmpty()) {
            // también va por número de fila: si alguna se ha movido desde la relectura, no se arregla nada en esta pasada
            List<OpHoja> ordenada = PlanEstructura.ordenar(segunda);
            Set<Integer> movidasSegunda = new HashSet<>();
            try {
                ordenada = sinFilasMovidas(idPestana, ordenada, m, movidasSegunda);
            } catch (IOException e) {
                falloAlBuscar = e;
            }
            if (falloAlBuscar != null || !movidasSegunda.isEmpty()) {
                log.warn("Ventas: {} filas del ERP se han movido en el Simulador antes de arreglar lo escrito; no se arregla y se"
                        + " deshacen {} renumeraciones", movidasSegunda.size(), aplicadas.size());
                deshacer(aplicadas);
            } else {
                try {
                    hojaEstructura.aplicar(ajustes.hoja(), idPestana, ordenada);
                    segundaEscrita = true;
                } catch (IOException e) {
                    fallo = e;
                    log.warn("Ventas: no se pudo arreglar lo escrito ({} operaciones); se deshacen {} renumeraciones",
                            segunda.size(), aplicadas.size());
                    deshacer(aplicadas);
                }
            }
        }
        Lectura fin = segundaEscrita ? lector.leer() : despues;
        Marcas mf = fin.marcas();

        int confirmadas = 0, sinConfirmar = 0;
        for (PlanEstructura.Paso paso : plan.pasos()) {
            VentaFila y = paso.fila();
            if (!yaEsta.contains(y.idVFila())) continue;
            String porQue = sinNumero.contains(y.idVenta()) ? Volcador.MSG_NUMERO_NO_GUARDADO
                    : porQueNoConSuNumero(y, actual, numeroNuevo, segundaEscrita, fin);
            if (porQue == null && apuntarCreada(y, fin.t(), mf.filas().get(y.idVFila()), ahora)) {
                confirmadas++;
            } else if (porQue == null) {
                sinConfirmar++;
            } else {
                dao.falloFila(y.idVFila(), porQue, ahora);
                sinConfirmar++;
            }
        }
        int equivocadas = 0;
        for (PlanEstructura.Paso paso : plan.pasos()) {
            // con la primera petición rechazada, sus filas ya tienen su fallo; las movidas antes de escribir, también
            if (paso.op() == null || !escrito) continue;
            VentaFila f = paso.fila();
            int id = f.idVFila();
            if (huerfanas.contains(id) || movidas.contains(id)) continue;
            Integer fila = mf.filas().get(id);
            String msg = Volcador.MSG_NO_CONFIRMA;
            boolean hecha;
            // la operación se escribió sin error pero la relectura dice que cayó en otra fila: lo mira una persona (con la fila
            // que se escribió de verdad y la de su marca ahora)
            Integer equivocada = null;
            Integer escrita = filaObjetivo(paso.op());
            switch (paso.motivo()) {
                case INSERTAR -> {
                    if (mal.contains(id)) {
                        hecha = false;
                        if (!mf.presente(id)) msg = Volcador.MSG_MAL_COLOCADA;
                        else if (segundaEscrita) equivocada = filaDe(mf, id);
                    } else {
                        String porQue = sinNumero.contains(f.idVenta()) ? Volcador.MSG_NUMERO_NO_GUARDADO
                                : porQueNoConSuNumero(f, actual, numeroNuevo, segundaEscrita, fin);
                        hecha = porQue == null;
                        if (porQue != null) msg = porQue;
                    }
                }
                case BORRAR -> {
                    hecha = !mf.presente(id);
                    if (!hecha) equivocada = filaDe(mf, id);
                }
                case CAMBIAR -> {
                    hecha = fila != null && gyH(fin.t(), fila, f.sku(), f.cantidad());
                    if (!hecha && fila != null && enVentana(fin.t(), fila)) equivocada = fila;
                }
                default -> hecha = false;
            }
            if (hecha) {
                if (paso.motivo() == PlanEstructura.Motivo.BORRAR) {
                    borrada(f, ahora);
                } else if (paso.motivo() == PlanEstructura.Motivo.INSERTAR) {
                    if (!apuntarCreada(f, fin.t(), fila, ahora)) {
                        sinConfirmar++;
                        continue;
                    }
                } else {
                    dao.enHoja(id, f.sku(), f.cantidad());
                }
                confirmadas++;
            } else if (equivocada != null) {
                filaEquivocada(id, equivocada, escrita, ahora);
                equivocadas++;
            } else {
                dao.falloFila(id, msg, ahora);
                sinConfirmar++;
            }
        }
        if (escrito) {
            for (int id : malAntes) {
                if (movidas.contains(id)) continue;
                if (mf.presente(id)) {
                    filaEquivocada(id, filaDe(mf, id), antes.marcas().filas().get(id), ahora);
                    equivocadas++;
                } else {
                    dao.falloFila(id, Volcador.MSG_MAL_COLOCADA, ahora);
                }
            }
        }
        for (int id : huerfanas) {
            if (segundaEscrita && mf.presente(id)) {
                log.error("Ventas: posible fila equivocada {}: la fila {} quitada en el ERP sigue en el Simulador tras borrarla",
                        filaDe(mf, id), id);
            }
        }
        log.info("Ventas: estructura del Simulador: {} operaciones escritas, {} filas confirmadas, {} sin confirmar, {} mal colocadas,"
                + " {} renumeradas, {} quitadas, {} posibles filas equivocadas", escritas, confirmadas, sinConfirmar,
                mal.size() + malAntes.size(), aplicadas.size(), huerfanas.size(), equivocadas);
        if (falloAlBuscar != null) throw Volcador.parada(falloAlBuscar, false);
        if (fallo != null && !Volcador.delContenido(fallo)) throw Volcador.parada(fallo, true);
        return new Resultado(fin, !aplicadas.isEmpty());
    }

    /** Deshace en la base las renumeraciones que no llegaron a la hoja. */
    private void deshacer(List<PlanEstructura.Renumeracion> aplicadas) {
        for (PlanEstructura.Renumeracion r : aplicadas) {
            try {
                dao.deshacerRenumerar(r.idVenta(), r.anterior(), r.nuevo());
            } catch (DataAccessException d) {
                // la base se queda con el número nuevo y la hoja con el viejo: sus filas no se confirman y la pasada
                // siguiente lo ve como una A distinta (se adopta si está libre; si no, conflicto en la A)
                log.warn("Ventas: no se pudo deshacer el cambio de Order id del pedido {} del ERP ({})", r.idVenta(),
                        d.getClass().getSimpleName());
            }
        }
    }

    /** Las operaciones que van a una fila marcada (Borrar, Cambiar, Renumerar) cuya marca sigue en la misma fila: vuelve a buscar
     *  las marcas justo antes de escribir y quita las de las filas que se han movido desde {@code leidas} (sus ids van a
     *  {@code movidas}). Sin ninguna de esas operaciones, no busca. Insertar no se comprueba: si cae fuera de su pedido, lo ve la
     *  relectura. */
    private List<OpHoja> sinFilasMovidas(int idPestana, List<OpHoja> ops, Marcas leidas, Set<Integer> movidas)
            throws IOException, InterruptedException {
        if (ops.stream().noneMatch(op -> filaObjetivo(op) != null)) return ops;
        Map<Integer, Integer> idEnFila = new HashMap<>();
        Set<Integer> repetidas = new HashSet<>();
        for (Map.Entry<Integer, Integer> e : leidas.filas().entrySet()) {
            if (idEnFila.put(e.getValue(), e.getKey()) != null) repetidas.add(e.getValue());
        }
        Marcas ahora = hojaEstructura.marcas(ajustes.hoja(), idPestana);
        List<OpHoja> r = new ArrayList<>();
        for (OpHoja op : ops) {
            Integer fila = filaObjetivo(op);
            Integer id = fila == null || repetidas.contains(fila) ? null : idEnFila.get(fila);
            if (id != null && !fila.equals(ahora.filas().get(id))) {
                movidas.add(id);
                continue;
            }
            r.add(op);
        }
        return r;
    }

    private static Integer filaObjetivo(OpHoja op) {
        if (op instanceof OpHoja.Borrar b) return b.fila();
        if (op instanceof OpHoja.Cambiar c) return c.fila();
        if (op instanceof OpHoja.Renumerar n) return n.fila();
        return null;
    }

    /** La fila de una marca (la primera si está duplicada); null si no está. */
    private static Integer filaDe(Marcas m, int id) {
        Integer fila = m.filas().get(id);
        if (fila != null) return fila;
        List<Integer> varias = m.ambiguas().get(id);
        return varias == null || varias.isEmpty() ? null : varias.get(0);
    }

    /** La relectura dice que una operación escrita sin error cayó en otra fila: conflicto (no se reintenta sola) y ERROR en el
     *  log con el id, la fila que se escribió de verdad ({@code escrita}: la de la operación) y la de su marca ahora ({@code fila}).
     *  En CONFLICTO_HOJA va «escrita/marca» si son distintas; si no, la única que se sabe. */
    private void filaEquivocada(int id, Integer fila, Integer escrita, LocalDateTime ahora) {
        log.error("Ventas: posible fila equivocada {}: la fila {} del ERP no quedó como se escribió (su marca está ahora en la {});"
                + " revisar a mano", escrita != null ? escrita : fila, id, fila);
        String donde;
        if (escrita != null && fila != null && !escrita.equals(fila)) donde = escrita + "/" + fila;
        else if (fila != null) donde = String.valueOf(fila);
        else donde = escrita == null ? null : String.valueOf(escrita);
        dao.conflictoFila(id, "*", donde, ahora);
    }

    /** Una fila por crear se da por buena (null) si tiene marca única en la última lectura, dentro de la ventana, y en su A el
     *  Order id actual del pedido: el nuevo si se renumeró en esta pasada (y la hoja lo recibió), si no el de la base. Si no, el
     *  porqué. */
    private static String porQueNoConSuNumero(VentaFila f, Map<Integer, VentaFila> actual, Map<Integer, String> numeroNuevo,
                                              boolean segundaEscrita, Lectura fin) {
        Integer fila = fin.marcas().filas().get(f.idVFila());
        if (fila == null) return Volcador.MSG_NO_CONFIRMA;
        if (!enVentana(fin.t(), fila)) return Volcador.MSG_FUERA_DE_VENTANA;
        String nuevo = numeroNuevo.get(f.idVenta());
        if (nuevo != null && !segundaEscrita) return Volcador.MSG_NO_CONFIRMA;
        VentaFila deBase = actual.getOrDefault(f.idVFila(), f);
        return mismoNumero(columnaA(fin.t(), fila), nuevo != null ? nuevo : deBase.orderId()) ? null : Volcador.MSG_NO_CONFIRMA;
    }

    private static boolean mismoNumero(String a, String orderId) {
        return a != null && orderId != null && a.equals(orderId.strip());
    }

    private static boolean enVentana(TablaHoja t, int fila) {
        for (TablaHoja.Fila f : t.filas()) if (f.numero() == fila) return true;
        return false;
    }

    private static String columnaA(TablaHoja t, int fila) {
        for (TablaHoja.Fila f : t.filas()) {
            if (f.numero() != fila) continue;
            String a = TablaHoja.texto(t.celda(f, PlanEstructura.COL_A));
            return a == null ? null : a.strip();
        }
        return null;
    }

    /** Una fila por crear con su marca en {@code fila} se da por escrita con la G y la H que tiene la hoja: las del ERP si coinciden;
     *  si no (alguien la cambió), lo que hay en la hoja (sigue pendiente y la pasada siguiente la cambia). Sin una G y una
     *  cantidad que se puedan leer, no se confirma (fallo, se reintenta). Devuelve si la apuntó. */
    private boolean apuntarCreada(VentaFila f, TablaHoja t, Integer fila, LocalDateTime ahora) {
        String g = fila == null ? null : celda(t, fila, PlanEstructura.COL_G);
        Integer h = fila == null ? null : entero(celda(t, fila, PlanEstructura.COL_H));
        if (g == null || h == null || h <= 0) {
            dao.falloFila(f.idVFila(), Volcador.MSG_NO_CONFIRMA, ahora);
            return false;
        }
        if (gyH(t, fila, f.sku(), f.cantidad())) dao.enHoja(f.idVFila(), f.sku(), f.cantidad());
        else dao.enHoja(f.idVFila(), g, h);
        return true;
    }

    private static String celda(TablaHoja t, int fila, String columna) {
        for (TablaHoja.Fila f : t.filas()) {
            if (f.numero() != fila) continue;
            String v = TablaHoja.texto(t.celda(f, columna));
            return v == null ? null : v.strip();
        }
        return null;
    }

    private static Integer entero(String s) {
        if (s == null) return null;
        try {
            return Integer.valueOf(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** La fila tiene en la G y la H el SKU (sin mayúsculas ni espacios) y la cantidad que quiere el ERP. */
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
}
