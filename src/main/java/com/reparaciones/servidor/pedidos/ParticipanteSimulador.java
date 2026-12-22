package com.reparaciones.servidor.pedidos;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Quien trabaja las lineas del Simulador ademas de Pedidos (fase 2: el modulo de ventas). Pedidos no conoce a ventas: solo esta
 *  interfaz. Sin implementacion (o con {@link #fase2()} false) la lectura hace lo de la 1.5.5. */
public interface ParticipanteSimulador {

    /** Fase 2 encendida: lectura de todos los clientes menos {@link #excluidos()} y lineas editables desde el ERP. */
    boolean fase2();

    /** Clientes que no entran en fase 2 (reventa). */
    List<String> excluidos();

    /** Antes de planificar: devuelve las lineas como debe verlas el plan (las pendientes de volcar o en conflicto llevan en la L y
     *  la M lo que quiere el ERP, para que el plan no deshaga su cambio). Apunta los conflictos que vea. */
    List<SincroSimulador.Linea> antesDePlanificar(List<SincroSimulador.Linea> lineas, TablaHoja tabla, LocalDateTime ahora);

    /** Despues de aplicar: {@code filaAId} = fila de la hoja → ID_FILA (emparejadas e insertadas). Pone al dia cabeceras y lineas.
     *  {@code lineas} son las lineas tal como las vio el plan (ya pasadas por {@link #antesDePlanificar}); los valores que la hoja
     *  trajo de verdad hay que leerlos de {@code tabla}. */
    void despuesDeAplicar(List<SincroSimulador.Linea> lineas, Map<Integer, Integer> filaAId, TablaHoja tabla, LocalDateTime ahora);

    /** Una persona puso o quito el IMEI de una fila del Simulador desde el ERP (ya guardado). */
    void imeiPuesto(int idFila, String imei, Integer idUsu, LocalDateTime ahora);

    /** De esas filas del Simulador, las que el ERP sigue y puede editar (lineas de un pedido que el ERP lleva y sin facturar). Las
     *  demas (pedidos fuera de la ventana de lectura, clientes excluidos, facturados) solo se cambian en la hoja: un IMEI puesto en
     *  ellas desde el ERP no se volcaria y la siguiente lectura lo quitaria. Sin fase 2, ninguna. */
    Set<Integer> seguidas(Collection<Integer> idsFila);

    /** Fila de la hoja → ID_FILA de las filas de movil con marca del ERP (solo marcas unicas). Se busca una vez por pasada, con
     *  la tabla leida y dentro de {@link #enExclusiva}. Vacio si no {@link #respetaFilasDelErp()}. Si falla la busqueda lanza una
     *  RuntimeException: la lectura para esa pasada (sin marcas no sabe que fila de la hoja es cada linea del ERP). */
    default Map<Integer, Integer> filasMarcadas(TablaHoja tabla) {
        return Map.of();
    }

    /** Filas de la hoja con una marca del ERP repetida (una fila copiada a mano la arrastra): la lectura no las empareja ni las da
     *  de alta. De la misma busqueda que {@link #filasMarcadas} (si falla, lanza igual). Vacio si no {@link #respetaFilasDelErp()}. */
    default Set<Integer> filasAmbiguas(TablaHoja tabla) {
        return Set.of();
    }

    /** Filas de la hoja con la marca de una fila del ERP de un pedido cancelado con lápida (soltó su número) aún no BORRADA (moviles
     *  y complementos): siguen en la hoja con la A del número soltado hasta que el volcador las borre y no son del pedido que hoy
     *  tiene ese número. La lectura no las mira en ningun paso. De la misma busqueda que {@link #filasMarcadas} (si falla, lanza
     *  igual). Vacio si no {@link #respetaFilasDelErp()}. */
    default Set<Integer> filasIgnoradas(TablaHoja tabla) {
        return Set.of();
    }

    /** ID_FILA de las lineas del ERP que aun no estan en la hoja (por crear) y de las de una marca repetida: no se emparejan por
     *  huella ni se cierran. Se pide despues de {@link #filasMarcadas} y de leer las filas existentes, en la misma pasada. Vacio si no
     *  {@link #respetaFilasDelErp()}. */
    default Set<Integer> protegidas() {
        return Set.of();
    }

    /** Si la lectura respeta las filas del ERP ({@link #filasMarcadas}, {@link #filasAmbiguas}, {@link #protegidas} y
     *  {@link #pedidosPorEscribir}): con la fase 2 siempre y, con ella apagada, mientras quede alguna fila del ERP viva (se apago
     *  con la cola sin vaciar: apagar el interruptor no debe cerrar sus filas ni dejar de emparejarlas por la marca). Si falla,
     *  lanza una RuntimeException: la lectura para esa pasada. Por defecto (sin modulo de ventas), nunca. */
    default boolean respetaFilasDelErp() {
        return false;
    }

    /** Order id de los pedidos del ERP que aun no tienen ninguna fila en la hoja (todas por crear): la lectura los deja en espera,
     *  como un pedido cortado (ni alta, ni cierre, ni ventas), para no fundir con ellos un pedido de la hoja con el mismo numero.
     *  Se pide con {@link #protegidas()}. Vacio si no {@link #respetaFilasDelErp()}. */
    default Set<String> pedidosPorEscribir() {
        return Set.of();
    }

    /** La lectura con la fase 2 corre entera aqui dentro: ventas la hace exclusiva frente a su volcador (que escribe en la misma
     *  hoja), para no comparar con una foto de la hoja anterior a una escritura. Por defecto, sin cerrojo. */
    default <T> T enExclusiva(java.util.function.Supplier<T> lectura) {
        return lectura.get();
    }

    /** Sin modulo de ventas: nada cambia. */
    ParticipanteSimulador NINGUNO = new ParticipanteSimulador() {
        @Override public boolean fase2() { return false; }
        @Override public List<String> excluidos() { return List.of(); }
        @Override public List<SincroSimulador.Linea> antesDePlanificar(List<SincroSimulador.Linea> l, TablaHoja t, LocalDateTime a) { return l; }
        @Override public void despuesDeAplicar(List<SincroSimulador.Linea> l, Map<Integer, Integer> f, TablaHoja t, LocalDateTime a) {}
        @Override public void imeiPuesto(int idFila, String imei, Integer idUsu, LocalDateTime ahora) {}
        @Override public Set<Integer> seguidas(Collection<Integer> idsFila) { return Set.of(); }
    };
}
