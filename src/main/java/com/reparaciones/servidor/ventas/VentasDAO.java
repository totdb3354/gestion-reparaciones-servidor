package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.pedidos.FilasDAO;
import com.reparaciones.servidor.pedidos.SincroSimulador;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/** Acceso a Venta_pedido, Venta_linea y Venta_complemento (Simulador fase 2). */
@Repository
public class VentasDAO {

    public record Cabecera(String orderId, String cliente, LocalDate fecha, String lineaFact, String formaPago,
                           String origen, String idMarketplace, LocalDate facturadoEn) {}
    public record Complemento(int orden, String sku, Integer cantidad, BigDecimal precio) {}
    public record LineaLeida(int idFila, String sku, int ordenSku, BigDecimal precio, String avisoPrecio) {}
    /** Una cabecera para la vista Simulador (con su espera y su nota). */
    public record PedidoAbierto(int idVenta, String orderId, String cliente, LocalDate fecha, String origen, String idMarketplace,
                                String lineaFact, String formaPago, LocalDate facturadoEn, LocalDateTime enEsperaEn, String nota,
                                String numeroCambiadoDe, boolean cancelado) {}
    /** Una linea para la vista Simulador: su estado frente a la hoja y lo que solo se enseña. */
    public record LineaAbierta(EstadoLinea estado, String ultimoError, String avisoPrecio, BigDecimal precio) {}
    /** Pedidos con sus lineas y complementos (por ID_VENTA, en el orden de la base). */
    public record Abiertos(List<PedidoAbierto> pedidos, Map<Integer, List<LineaAbierta>> lineas, Map<Integer, List<Complemento>> complementos) {}

    /** Intentos de volcar una linea antes de dejarla en error final (ya no se reintenta sola: espera a una persona). */
    public static final int MAX_INTENTOS = 10;
    /** Espera creciente tras cada fallo de una linea: 20 s, 40 s, 80 s... hasta 30 min. */
    static final int ESPERA_BASE_S = 20;
    static final int ESPERA_MAX_S = 1800;
    /** Anchos de las columnas (migracion-ventas-simulador.sql): lo leido de la hoja se recorta antes de guardarlo. */
    static final int ANCHO_ORDER_ID = 30, ANCHO_CLIENTE = 150, ANCHO_LINEA_FACT = 10, ANCHO_FORMA_PAGO = 40, ANCHO_ORIGEN = 12,
            ANCHO_ID_MARKETPLACE = 60, ANCHO_SKU = 60, ANCHO_L = 60, ANCHO_AVISO = 250;

    /** El cliente y la fecha de un pedido del ERP los pone el ERP (decision 5): la lectura no los pisa (C-1). */
    static final String SQL_CABECERA = "INSERT INTO Venta_pedido (ORDER_ID, CLIENTE, FECHA, LINEA_FACT, FORMA_PAGO, ORIGEN, ID_MARKETPLACE, FACTURADO_EN, VISTO_EN)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE CLIENTE = IF(ORIGEN = 'ERP', CLIENTE, VALUES(CLIENTE)),"
            + " FECHA = IF(ORIGEN = 'ERP', FECHA, VALUES(FECHA)),"
            + " LINEA_FACT = VALUES(LINEA_FACT), FORMA_PAGO = VALUES(FORMA_PAGO),"
            + " ORIGEN = IF(ORIGEN = 'ERP', ORIGEN, VALUES(ORIGEN)), ID_MARKETPLACE = VALUES(ID_MARKETPLACE),"
            + " FACTURADO_EN = VALUES(FACTURADO_EN), VISTO_EN = VALUES(VISTO_EN)";
    static final String SQL_ID_VENTA = "SELECT ID_VENTA FROM Venta_pedido WHERE ORDER_ID = ?";
    static final String SQL_BORRAR_COMPLEMENTOS = "DELETE FROM Venta_complemento WHERE ID_VENTA = ?";
    static final String SQL_COMPLEMENTO = "INSERT INTO Venta_complemento (ID_VENTA, ORDEN, SKU, CANTIDAD, PRECIO) VALUES (?, ?, ?, ?, ?)";
    static final String SQL_LINEA = "INSERT INTO Venta_linea (ID_FILA, ID_VENTA, SKU, ORDEN_SKU, L_HOJA, OK_HOJA, PRECIO, AVISO_PRECIO)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE ID_VENTA = VALUES(ID_VENTA), SKU = VALUES(SKU),"
            + " ORDEN_SKU = VALUES(ORDEN_SKU), PRECIO = VALUES(PRECIO), AVISO_PRECIO = VALUES(AVISO_PRECIO)";
    static final String SQL_ADOPTAR = "UPDATE Venta_linea SET L_HOJA = ?, OK_HOJA = ? WHERE ID_FILA = ?";
    static final String SQL_CONFLICTO = "UPDATE Venta_linea SET CONFLICTO_EN = ?, CONFLICTO_HOJA = ?, CONFLICTO_COL = ? WHERE ID_FILA = ? AND CONFLICTO_EN IS NULL";
    // Lo que quiere una persona (L, OK, quitar el IMEI) vuelve a intentarse desde cero, aunque la linea estuviera en error final.
    static final String SQL_QUERER_L = "UPDATE Venta_linea SET L_ERP = ?, INTENTOS = 0, ULTIMO_INTENTO = NULL,"
            + " PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?) WHERE ID_FILA = ?";
    static final String SQL_QUERER_OK = "UPDATE Venta_linea SET OK_ERP = ?, OK_EN = IF(? AND OK_EN IS NULL, ?, OK_EN), OK_USU = IF(?, ?, OK_USU),"
            + " INTENTOS = 0, ULTIMO_INTENTO = NULL, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?) WHERE ID_FILA = ?";
    /** Quitar el IMEI: la L vacia y, si la linea tenia el OK (del ERP o de la hoja), tambien sin OK; nunca queda un OK sin IMEI. */
    static final String SQL_QUITAR_IMEI = "UPDATE Venta_linea SET L_ERP = '', OK_ERP = IF(COALESCE(OK_ERP, OK_HOJA), 0, OK_ERP), INTENTOS = 0,"
            + " ULTIMO_INTENTO = NULL, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?) WHERE ID_FILA = ?";
    static final String SQL_VOLCADA = "UPDATE Venta_linea SET L_HOJA = ?, OK_HOJA = ?, INTENTOS = 0, ULTIMO_ERROR = NULL, ULTIMO_INTENTO = NULL,"
            + " PENDIENTE_DESDE = IF(L_ERP <=> ? AND OK_ERP <=> ?, NULL, PENDIENTE_DESDE) WHERE ID_FILA = ?";
    static final String SQL_FALLO = "UPDATE Venta_linea SET INTENTOS = INTENTOS + 1, ULTIMO_ERROR = ?, ULTIMO_INTENTO = ? WHERE ID_FILA = ?";
    static final String SQL_REINTENTAR = "UPDATE Venta_linea SET INTENTOS = 0, ULTIMO_INTENTO = NULL, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?)"
            + " WHERE ID_FILA = ?";
    // CONFLICTO_HOJA de la columna M guarda el texto crudo de la hoja; '= OK' depende de la collation insensible a mayusculas de MariaDB.
    // PENDIENTE_DESDE va primero: se decide con los valores de antes (la otra columna puede seguir pendiente de volcar).
    static final String SQL_RESOLVER_HOJA = "UPDATE Venta_linea SET PENDIENTE_DESDE = CASE"
            + " WHEN CONFLICTO_COL = 'L' AND OK_ERP IS NOT NULL AND OK_ERP <> OK_HOJA THEN PENDIENTE_DESDE"
            + " WHEN CONFLICTO_COL = 'M' AND L_ERP IS NOT NULL AND NOT (L_ERP <=> L_HOJA) THEN PENDIENTE_DESDE ELSE NULL END,"
            + " L_ERP = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_ERP END,"
            + " OK_ERP = CASE WHEN CONFLICTO_COL = 'M' THEN (CONFLICTO_HOJA = 'OK') ELSE OK_ERP END,"
            + " L_HOJA = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_HOJA END,"
            + " OK_HOJA = CASE WHEN CONFLICTO_COL = 'M' THEN (CONFLICTO_HOJA = 'OK') ELSE OK_HOJA END,"
            + " CONFLICTO_EN = NULL, CONFLICTO_HOJA = NULL, CONFLICTO_COL = NULL, INTENTOS = 0, ULTIMO_ERROR = NULL, ULTIMO_INTENTO = NULL"
            + " WHERE ID_FILA = ?";
    static final String SQL_RESOLVER_ERP = "UPDATE Venta_linea SET L_HOJA = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_HOJA END,"
            + " OK_HOJA = CASE WHEN CONFLICTO_COL = 'M' THEN (CONFLICTO_HOJA = 'OK') ELSE OK_HOJA END,"
            + " CONFLICTO_EN = NULL, CONFLICTO_HOJA = NULL, CONFLICTO_COL = NULL, INTENTOS = 0, ULTIMO_INTENTO = NULL,"
            + " PENDIENTE_DESDE = ? WHERE ID_FILA = ?";
    static final String SQL_ESTADOS = "SELECT l.ID_FILA, l.ID_VENTA, v.ORDER_ID, l.SKU, l.ORDEN_SKU, l.L_HOJA, l.OK_HOJA, l.L_ERP, l.OK_ERP, l.OK_EN,"
            + " l.PENDIENTE_DESDE, l.INTENTOS, l.CONFLICTO_EN, l.CONFLICTO_HOJA, l.CONFLICTO_COL FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA";
    /** Las que toca intentar ya: sin conflicto, sin error final y pasada la espera creciente desde el ultimo fallo. */
    /** Una linea cuya fila del ERP (Venta_fila) esta en conflicto no se escribe: su fila puede no ser la que dice el ERP (p. ej. la G
     *  cambiada a mano). Salvo un conflicto en la L o la M (un movil quitado con IMEI u OK): ahi la A y la G ya se comprobaron y la
     *  fila es la suya; sus celdas se escriben (si en el ERP se quita el IMEI o el OK, llega a la hoja y la linea se puede volver a
     *  quitar: Minor-1). */
    static final String SIN_FILA_EN_CONFLICTO = " AND NOT EXISTS (SELECT 1 FROM Venta_fila vf WHERE vf.ID_FILA = l.ID_FILA AND vf.CONFLICTO_EN IS NOT NULL"
            + " AND COALESCE(vf.CONFLICTO_COL, '') NOT IN ('L', 'M'))";
    static final String SQL_PENDIENTES = SQL_ESTADOS + " WHERE l.PENDIENTE_DESDE IS NOT NULL AND l.CONFLICTO_EN IS NULL AND l.INTENTOS < " + MAX_INTENTOS
            + SIN_FILA_EN_CONFLICTO + " AND " + espera("l")
            + " ORDER BY l.INTENTOS, l.PENDIENTE_DESDE LIMIT ?";
    /** Las lineas y las filas del ERP en la cola de volcado, sin conflicto ni error final. */
    static final String SQL_CONTAR_PENDIENTES = "SELECT (SELECT COUNT(*) FROM Venta_linea l WHERE l.PENDIENTE_DESDE IS NOT NULL AND l.CONFLICTO_EN IS NULL"
            + " AND l.INTENTOS < " + MAX_INTENTOS + SIN_FILA_EN_CONFLICTO + ")"
            + " + (SELECT COUNT(*) FROM Venta_fila f WHERE f.PENDIENTE_DESDE IS NOT NULL AND f.CONFLICTO_EN IS NULL AND f.INTENTOS < " + MAX_INTENTOS + ")";
    static final String SQL_ESPERA = "UPDATE Venta_pedido SET EN_ESPERA_EN = ?, EN_ESPERA_USU = ? WHERE ORDER_ID = ?";
    static final String SQL_NOTA = "UPDATE Venta_pedido SET NOTA = ? WHERE ORDER_ID = ?";
    static final String SQL_ID_VENTA_DE_FILA = "SELECT ID_VENTA FROM Venta_linea WHERE ID_FILA = ?";
    static final String SQL_FILAS_DE = "SELECT l.ID_FILA FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA"
            + " WHERE v.ORDER_ID = ? ORDER BY l.ORDEN_SKU, l.ID_FILA";

    static final String SQL_PEDIDOS = "SELECT ID_VENTA, ORDER_ID, CLIENTE, FECHA, ORIGEN, ID_MARKETPLACE, LINEA_FACT, FORMA_PAGO,"
            + " FACTURADO_EN, EN_ESPERA_EN, NOTA, NUMERO_CAMBIADO_DE, CANCELADO_EN FROM Venta_pedido WHERE ";
    /** Los pedidos vivos (sin cancelar) sin facturar; {@link #pedido(String)} si devuelve los cancelados. */
    static final String SQL_ABIERTOS = "(CANCELADO_EN IS NULL AND FACTURADO_EN IS NULL AND (FECHA >= ? OR FECHA IS NULL OR ORIGEN = 'ERP'))";
    static final String SQL_SEGUIDAS = "SELECT l.ID_FILA FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA"
            + " WHERE v.FACTURADO_EN IS NULL AND l.ID_FILA IN (%s)";
    static final String SQL_FACTURADO_DE_FILA = "SELECT v.FACTURADO_EN FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA"
            + " WHERE l.ID_FILA = ?";
    static final String SQL_LINEAS_DE = "SELECT l.ID_FILA, l.ID_VENTA, v.ORDER_ID, l.SKU, l.ORDEN_SKU, l.L_HOJA, l.OK_HOJA, l.L_ERP, l.OK_ERP,"
            + " l.OK_EN, l.PENDIENTE_DESDE, l.INTENTOS, l.CONFLICTO_EN, l.CONFLICTO_HOJA, l.CONFLICTO_COL, l.ULTIMO_ERROR, l.AVISO_PRECIO, l.PRECIO"
            + " FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA WHERE l.ID_VENTA IN (%s) ORDER BY l.ID_VENTA, l.ID_FILA";
    static final String SQL_COMPLEMENTOS_DE = "SELECT ID_VENTA, ORDEN, SKU, CANTIDAD, PRECIO FROM Venta_complemento WHERE ID_VENTA IN (%s)"
            + " ORDER BY ID_VENTA, ORDEN";
    /** Las lineas y las filas del ERP (Venta_fila) en la cola desde antes de un limite, sin conflicto ni error final (como
     *  {@link #SQL_CONTAR_PENDIENTES}): una fila del ERP que no llega a la hoja tambien avisa (Minor-5). Dos parametros: el limite. */
    static final String SQL_PENDIENTES_VIEJAS = "SELECT (SELECT COUNT(*) FROM Venta_linea l WHERE l.PENDIENTE_DESDE IS NOT NULL"
            + " AND l.CONFLICTO_EN IS NULL AND l.INTENTOS < " + MAX_INTENTOS + SIN_FILA_EN_CONFLICTO + " AND l.PENDIENTE_DESDE < ?)"
            + " + (SELECT COUNT(*) FROM Venta_fila f WHERE f.PENDIENTE_DESDE IS NOT NULL AND f.CONFLICTO_EN IS NULL AND f.INTENTOS < "
            + MAX_INTENTOS + " AND f.PENDIENTE_DESDE < ?)";

    // ---- Entrega 2: filas que crea el ERP (Venta_fila) ----
    static final String SQL_CREAR_PEDIDO_ERP = "INSERT INTO Venta_pedido (ORDER_ID, CLIENTE, FECHA, ORIGEN, CREADO_USU, VISTO_EN)"
            + " VALUES (?, ?, ?, 'ERP', ?, ?)";
    static final String SQL_CREAR_FILA = "INSERT INTO Venta_fila (ID_VENTA, ID_FILA, SKU, CANTIDAD, ORDEN, ESTADO, PENDIENTE_DESDE, CREADO_EN, CREADO_USU)"
            + " VALUES (?, ?, ?, ?, ?, 'CREAR', ?, ?, ?)";
    static final String SQL_FILAS_VENTA = "SELECT f.ID_VFILA, f.ID_VENTA, v.ORDER_ID, f.ID_FILA, f.SKU, f.CANTIDAD, f.ORDEN, f.ESTADO, f.SKU_HOJA,"
            + " f.CANTIDAD_HOJA, f.PENDIENTE_DESDE, f.INTENTOS, f.CONFLICTO_EN, f.CONFLICTO_COL, f.CONFLICTO_HOJA, f.ULTIMO_ERROR,"
            + " f.FORZAR_BORRADO FROM Venta_fila f"
            + " JOIN Venta_pedido v ON v.ID_VENTA = f.ID_VENTA";
    static final String SQL_FILAS_DE_VENTA = SQL_FILAS_VENTA + " WHERE f.ID_VENTA = ? ORDER BY f.ORDEN, f.ID_VFILA";
    static final String SQL_ESTRUCTURA_PENDIENTE = SQL_FILAS_VENTA + " WHERE f.PENDIENTE_DESDE IS NOT NULL AND f.CONFLICTO_EN IS NULL AND f.INTENTOS < "
            + MAX_INTENTOS + " AND " + espera("f") + " ORDER BY f.ID_VENTA, f.ORDEN LIMIT ?";
    /** Pedidos del ERP con alguna fila por crear y ninguna escrita todavia en la hoja (EN_HOJA, o quitada despues de escribirla:
     *  con SKU_HOJA). */
    static final String SQL_PEDIDOS_ERP_POR_ESCRIBIR = "SELECT v.ORDER_ID FROM Venta_pedido v WHERE v.ORIGEN = 'ERP'"
            + " AND EXISTS (SELECT 1 FROM Venta_fila f WHERE f.ID_VENTA = v.ID_VENTA AND f.ESTADO = 'CREAR')"
            + " AND NOT EXISTS (SELECT 1 FROM Venta_fila f WHERE f.ID_VENTA = v.ID_VENTA AND (f.ESTADO = 'EN_HOJA' OR f.SKU_HOJA IS NOT NULL))";
    static final String SQL_HAY_FILAS_VIVAS = "SELECT 1 FROM Venta_fila WHERE ESTADO <> 'BORRADA' LIMIT 1";
    static final String SQL_FILAS_POR_CREAR = "SELECT ID_FILA FROM Venta_fila WHERE ESTADO = 'CREAR' AND ID_FILA IS NOT NULL";
    static final String SQL_IDFILAS_DEL_ERP = "SELECT DISTINCT ID_FILA FROM Venta_fila WHERE ID_FILA IN (%s)";
    static final String SQL_IDFILA_DE_VFILA = "SELECT ID_VFILA, ID_FILA FROM Venta_fila WHERE ID_FILA IS NOT NULL AND ID_VFILA IN (%s)";
    /** Lo que hay en la hoja se apunta siempre; el pendiente solo se quita si el ERP sigue queriendo eso mismo ({@link #enHoja}). */
    static final String SQL_EN_HOJA = "UPDATE Venta_fila SET ESTADO = 'EN_HOJA', SKU_HOJA = ?, CANTIDAD_HOJA = ? WHERE ID_VFILA = ?"
            + " AND ESTADO IN ('CREAR','EN_HOJA')";
    static final String SQL_EN_HOJA_HECHA = "UPDATE Venta_fila SET PENDIENTE_DESDE = NULL, INTENTOS = 0, ULTIMO_ERROR = NULL, ULTIMO_INTENTO = NULL"
            + " WHERE ID_VFILA = ? AND ESTADO = 'EN_HOJA' AND SKU <=> ? AND CANTIDAD <=> ?";
    static final String SQL_BORRADA = "UPDATE Venta_fila SET ESTADO = 'BORRADA', PENDIENTE_DESDE = NULL WHERE ID_VFILA = ?";
    /** Cierra la Pedido_fila de un movil quitado, sin tocar su IMEI (solo CERRADA_EN; solo una viva del Simulador). */
    static final String SQL_CERRAR_MOVIL_BORRADO = "UPDATE Pedido_fila SET CERRADA_EN = ? WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR' AND CERRADA_EN IS NULL"
            + " AND (IMEI IS NULL OR IMEI = '')";
    /** La Pedido_fila del movil tiene ya un IMEI (picado despues de quitarlo en el ERP). */
    static final String SQL_MOVIL_CON_IMEI = "SELECT COUNT(*) FROM Pedido_fila WHERE ID_FILA = ? AND IMEI IS NOT NULL AND IMEI <> ''";
    /** La linea de un movil borrado sale de la cola de volcado: su fila ya no esta en la hoja. */
    static final String SQL_LINEA_SIN_PENDIENTE = "UPDATE Venta_linea SET PENDIENTE_DESDE = NULL WHERE ID_FILA = ?";
    /** Lo que dice el ERP de unos móviles por borrar: el IMEI de su Pedido_fila y la L y el OK que quiere su Venta_linea. */
    static final String SQL_BLOQUEOS_DE_BORRAR = "SELECT p.ID_FILA, p.IMEI, l.L_ERP, l.OK_ERP FROM Pedido_fila p LEFT JOIN Venta_linea l"
            + " ON l.ID_FILA = p.ID_FILA WHERE p.ID_FILA IN (%s)";
    static final String SQL_IDFILAS_QUITADAS = "SELECT ID_FILA FROM Venta_fila WHERE ESTADO IN ('BORRAR', 'BORRADA') AND ID_FILA IN (%s)";
    static final String SQL_VFILAS_BORRADAS = "SELECT ID_VFILA FROM Venta_fila WHERE ESTADO = 'BORRADA' AND ID_VFILA IN (%s)";
    /** Las Venta_fila aún no BORRADA de un pedido cancelado que soltó su número (su ORDER_ID es la {@link #lapida}: acaba en
     *  «cancelado-ID_VENTA»). Plantilla para String.format: el %% es el comodín del LIKE. */
    static final String SQL_VFILAS_DE_LAPIDA = "SELECT f.ID_VFILA FROM Venta_fila f JOIN Venta_pedido v ON v.ID_VENTA = f.ID_VENTA"
            + " WHERE f.ESTADO <> 'BORRADA' AND v.CANCELADO_EN IS NOT NULL AND v.ORDER_ID LIKE CONCAT('%%cancelado-', v.ID_VENTA)"
            + " AND f.ID_VFILA IN (%s)";
    // Lo que pide una persona (quitar, cambiar) vuelve a intentarse desde cero: sin conflicto ni ultimo error.
    static final String SQL_QUERER_BORRAR = "UPDATE Venta_fila SET ESTADO = 'BORRAR', PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?),"
            + " INTENTOS = 0, ULTIMO_INTENTO = NULL, CONFLICTO_EN = NULL, CONFLICTO_HOJA = NULL, CONFLICTO_COL = NULL, ULTIMO_ERROR = NULL,"
            + " FORZAR_BORRADO = 0 WHERE ID_VFILA = ?";
    static final String SQL_QUERER_BORRAR_SIN_MARCA = SQL_QUERER_BORRAR.replace("FORZAR_BORRADO = 0", "FORZAR_BORRADO = 1");
    static final String SQL_QUERER_CAMBIAR = "UPDATE Venta_fila SET SKU = ?, CANTIDAD = ?, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?),"
            + " INTENTOS = 0, ULTIMO_INTENTO = NULL, CONFLICTO_EN = NULL, CONFLICTO_HOJA = NULL, CONFLICTO_COL = NULL, ULTIMO_ERROR = NULL"
            + " WHERE ID_VFILA = ?";
    static final String SQL_BORRAR_FILA = "DELETE FROM Venta_fila WHERE ID_VFILA = ? AND ESTADO = 'CREAR'";
    static final String SQL_HOJA_LEIDA = "UPDATE Venta_fila SET SKU_HOJA = ?, CANTIDAD_HOJA = ? WHERE ID_VFILA = ?";
    static final String SQL_ADOPTAR_HOJA = "UPDATE Venta_fila SET SKU = ?, CANTIDAD = ? WHERE ID_VFILA = ? AND SKU <=> ? AND CANTIDAD <=> ?";
    static final String SQL_FALLO_FILA = "UPDATE Venta_fila SET INTENTOS = INTENTOS + 1, ULTIMO_ERROR = ?, ULTIMO_INTENTO = ? WHERE ID_VFILA = ?";
    static final String SQL_CONFLICTO_FILA = "UPDATE Venta_fila SET CONFLICTO_EN = ?, CONFLICTO_HOJA = ?, CONFLICTO_COL = ? WHERE ID_VFILA = ?"
            + " AND CONFLICTO_EN IS NULL";
    static final String SQL_RENUMERAR_PEDIDO = "UPDATE Venta_pedido SET ORDER_ID = ?, NUMERO_CAMBIADO_DE = COALESCE(NUMERO_CAMBIADO_DE, ?)"
            + " WHERE ID_VENTA = ? AND ORDER_ID = ? AND CANCELADO_EN IS NULL";
    /** Deshace un renumerar: solo si el pedido sigue con el número puesto, y sin dejar un «número cambiado de» que ya no vale. */
    static final String SQL_DESHACER_RENUMERAR = "UPDATE Venta_pedido SET ORDER_ID = ?,"
            + " NUMERO_CAMBIADO_DE = CASE WHEN NUMERO_CAMBIADO_DE = ? THEN NULL ELSE NUMERO_CAMBIADO_DE END WHERE ID_VENTA = ? AND ORDER_ID = ?";
    static final String SQL_LIBERAR_NUMERO = "UPDATE Venta_pedido SET ORDER_ID = ?, NUMERO_CAMBIADO_DE = COALESCE(NUMERO_CAMBIADO_DE, ?)"
            + " WHERE ID_VENTA = ? AND ORDER_ID = ?";
    static final String SEPARADOR_LAPIDA = "-cancelado-";
    private static final java.util.regex.Pattern LAPIDA = java.util.regex.Pattern.compile("^([0-9]+)" + SEPARADOR_LAPIDA + "[0-9]+$");
    static final String SQL_RENUMERAR_FILAS = "UPDATE Pedido_fila SET PEDIDO = ? WHERE ID_FILA IN (SELECT ID_FILA FROM Venta_linea WHERE ID_VENTA = ?)";
    /** Un PEDIDO del Simulador en Pedido_fila (p. ej. un pedido viejo, que no está en Venta_pedido) con filas que no son de
     *  este pedido del ERP: ese número no se le puede dar (sus filas móviles chocarían con uq_fila_pedido o se mezclarían). */
    static final String SQL_PEDIDO_SIMULADOR_DE_OTRO = "SELECT COUNT(*) FROM Pedido_fila p WHERE p.CANAL = 'SIMULADOR' AND p.PEDIDO = ?"
            + " AND NOT EXISTS (SELECT 1 FROM Venta_linea l WHERE l.ID_FILA = p.ID_FILA AND l.ID_VENTA = ?)";
    static final String SQL_CANCELAR = "UPDATE Venta_pedido SET CANCELADO_EN = ? WHERE ID_VENTA = ?";
    static final String SQL_MAYOR_ORDER_ID = "SELECT MAX(CAST(ORDER_ID AS UNSIGNED)) FROM Venta_pedido WHERE ORDER_ID REGEXP '^[0-9]{1,9}$'";
    /** El mayor PEDIDO del Simulador en Pedido_fila formado solo por cifras (tambien de pedidos viejos que no estan en Venta_pedido). */
    static final String SQL_MAYOR_PEDIDO_SIMULADOR = "SELECT MAX(CAST(PEDIDO AS UNSIGNED)) FROM Pedido_fila WHERE CANAL = 'SIMULADOR'"
            + " AND PEDIDO REGEXP '^[0-9]{1,9}$'";
    /** Bloquea la cabecera hasta el final de la transaccion: dos ediciones del mismo pedido van una detras de otra. */
    static final String SQL_BLOQUEAR_PEDIDO = "SELECT ID_VENTA FROM Venta_pedido WHERE ID_VENTA = ? FOR UPDATE";
    static final String SQL_CLIENTES = "SELECT DISTINCT CLIENTE FROM Venta_pedido WHERE CLIENTE IS NOT NULL AND CLIENTE <> '' ORDER BY CLIENTE";
    static final String SQL_SKUS_RECIENTES = "SELECT DISTINCT SKU FROM Pedido_fila WHERE CANAL = 'SIMULADOR' AND SKU IS NOT NULL AND FECHA >= ? ORDER BY SKU";

    private static final RowMapper<EstadoLinea> ESTADO = VentasDAO::estado;
    private static final RowMapper<VentaFila> FILA = VentasDAO::fila;

    private final JdbcTemplate jdbc;

    public VentasDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static EstadoLinea estado(ResultSet rs, int n) throws SQLException {
        return new EstadoLinea(rs.getInt("ID_FILA"), rs.getInt("ID_VENTA"), rs.getString("ORDER_ID"), rs.getString("SKU"),
                rs.getInt("ORDEN_SKU"), rs.getString("L_HOJA"), rs.getBoolean("OK_HOJA"), rs.getString("L_ERP"),
                rs.getObject("OK_ERP") == null ? null : rs.getBoolean("OK_ERP"), dt(rs.getTimestamp("OK_EN")),
                dt(rs.getTimestamp("PENDIENTE_DESDE")), rs.getInt("INTENTOS"), dt(rs.getTimestamp("CONFLICTO_EN")),
                rs.getString("CONFLICTO_HOJA"), rs.getString("CONFLICTO_COL"));
    }

    /** Espera creciente tras cada fallo (20 s, 40 s... hasta 30 min) para la tabla con alias {@code a}; un parametro: la hora de ahora. */
    static String espera(String a) {
        return "(" + a + ".ULTIMO_INTENTO IS NULL OR " + a + ".ULTIMO_INTENTO <= TIMESTAMPADD(SECOND, -LEAST(" + ESPERA_BASE_S
                + " << LEAST(GREATEST(" + a + ".INTENTOS - 1, 0), 7), " + ESPERA_MAX_S + "), ?))";
    }

    private static VentaFila fila(ResultSet rs, int n) throws SQLException {
        return new VentaFila(rs.getInt("ID_VFILA"), rs.getInt("ID_VENTA"), rs.getString("ORDER_ID"),
                rs.getObject("ID_FILA") == null ? null : rs.getInt("ID_FILA"), rs.getString("SKU"), rs.getInt("CANTIDAD"), rs.getInt("ORDEN"),
                VentaFila.EstadoFila.valueOf(rs.getString("ESTADO")), rs.getString("SKU_HOJA"),
                rs.getObject("CANTIDAD_HOJA") == null ? null : rs.getInt("CANTIDAD_HOJA"), dt(rs.getTimestamp("PENDIENTE_DESDE")),
                rs.getInt("INTENTOS"), dt(rs.getTimestamp("CONFLICTO_EN")), rs.getString("CONFLICTO_COL"), rs.getString("CONFLICTO_HOJA"),
                rs.getString("ULTIMO_ERROR"), rs.getBoolean("FORZAR_BORRADO"));
    }

    private static LocalDateTime dt(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }

    private static Timestamp ts(LocalDateTime d) {
        return d == null ? null : Timestamp.valueOf(d);
    }

    /** Recorta al ancho de la columna (null sigue null): una celda larga de la hoja no debe romper la lectura. */
    static String corta(String s, int ancho) {
        return s == null || s.length() <= ancho ? s : s.substring(0, ancho);
    }

    private static Date fecha(LocalDate d) {
        return d == null ? null : Date.valueOf(d);
    }

    /** Inserta o actualiza la cabecera por ORDER_ID (no toca EN_ESPERA_*, NOTA); devuelve ID_VENTA. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int guardarCabecera(Cabecera c, LocalDateTime ahora) {
        String orderId = corta(c.orderId(), ANCHO_ORDER_ID);
        jdbc.update(SQL_CABECERA, orderId, corta(c.cliente(), ANCHO_CLIENTE), fecha(c.fecha()), corta(c.lineaFact(), ANCHO_LINEA_FACT),
                corta(c.formaPago(), ANCHO_FORMA_PAGO), corta(c.origen(), ANCHO_ORIGEN), corta(c.idMarketplace(), ANCHO_ID_MARKETPLACE),
                fecha(c.facturadoEn()), ts(ahora));
        return jdbc.queryForObject(SQL_ID_VENTA, Integer.class, orderId);
    }

    /** Reescribe los complementos del pedido. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void guardarComplementos(int idVenta, List<Complemento> lista) {
        jdbc.update(SQL_BORRAR_COMPLEMENTOS, idVenta);
        if (lista.isEmpty()) return;
        List<Object[]> lote = new ArrayList<>();
        for (Complemento c : lista) lote.add(new Object[]{idVenta, c.orden(), corta(c.sku(), ANCHO_SKU), c.cantidad(), c.precio()});
        jdbc.batchUpdate(SQL_COMPLEMENTO, lote);
    }

    /** Inserta la linea si no existe (L_HOJA/OK_HOJA = lo leido) o pone al dia SKU, ORDEN_SKU, PRECIO, AVISO_PRECIO. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void guardarLinea(int idVenta, LineaLeida l, String lHoja, boolean okHoja) {
        jdbc.update(SQL_LINEA, l.idFila(), idVenta, corta(l.sku(), ANCHO_SKU), l.ordenSku(), corta(lHoja, ANCHO_L), okHoja, l.precio(),
                corta(l.avisoPrecio(), ANCHO_AVISO));
    }

    /** El ERP adopta lo de la hoja como ultimo visto. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void adoptar(int idFila, String lHoja, boolean okHoja) {
        jdbc.update(SQL_ADOPTAR, corta(lHoja, ANCHO_L), okHoja, idFila);
    }

    /** Apunta un conflicto (si no hay otro abierto). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void conflicto(int idFila, String columna, String valorHoja, LocalDateTime ahora) {
        jdbc.update(SQL_CONFLICTO, ts(ahora), corta(valorHoja, ANCHO_L), columna, idFila);
    }

    public Map<Integer, EstadoLinea> estados(Collection<Integer> idFilas) {
        Map<Integer, EstadoLinea> r = new LinkedHashMap<>();
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idFilas))))
            for (EstadoLinea e : jdbc.query(SQL_ESTADOS + " WHERE l.ID_FILA IN (" + FilasDAO.marcas(tanda.size()) + ")", ESTADO, tanda.toArray()))
                r.put(e.idFila(), e);
        return r;
    }

    public List<EstadoLinea> estadosDePedidos(Collection<String> orderIds) {
        List<EstadoLinea> r = new ArrayList<>();
        for (List<String> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(orderIds))))
            r.addAll(jdbc.query(SQL_ESTADOS + " WHERE v.ORDER_ID IN (" + FilasDAO.marcas(tanda.size()) + ")", ESTADO, tanda.toArray()));
        return r;
    }

    /** Las que toca intentar a {@code ahora}: PENDIENTE_DESDE no nulo, sin conflicto, sin error final ({@link #MAX_INTENTOS}) y pasada
     *  su espera creciente desde el ultimo fallo; las que menos han fallado y mas antiguas primero. */
    public List<EstadoLinea> pendientes(int tope, LocalDateTime ahora) {
        return jdbc.query(SQL_PENDIENTES, ESTADO, ts(ahora), tope);
    }

    /** Lineas y filas del ERP en la cola de volcado (esperando o no), sin las de conflicto ni las de error final. */
    public int contarPendientes() {
        Integer n = jdbc.queryForObject(SQL_CONTAR_PENDIENTES, Integer.class);
        return n == null ? 0 : n;
    }

    /** Lo que quiere el ERP; marca pendiente (PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ahora)). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quererL(int idFila, String l, LocalDateTime ahora) {
        jdbc.update(SQL_QUERER_L, corta(l, ANCHO_L), ts(ahora), idFila);
    }

    /** Se quito el IMEI de la fila: la L vacia y, si tenia el OK, tambien sin OK (van juntas a la hoja). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quitarImei(int idFila, LocalDateTime ahora) {
        jdbc.update(SQL_QUITAR_IMEI, ts(ahora), idFila);
    }

    /** Una persona pide volver a escribir una linea en error final: vuelve a la cola desde cero. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reintentar(int idFila, LocalDateTime ahora) {
        jdbc.update(SQL_REINTENTAR, ts(ahora), idFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quererOk(int idFila, boolean ok, Integer idUsu, LocalDateTime ahora) {
        jdbc.update(SQL_QUERER_OK, ok, ok, ts(ahora), ok, idUsu, ts(ahora), idFila);
    }

    /** Volcado hecho: L_HOJA/OK_HOJA = lo escrito. Quita el pendiente solo si L_ERP/OK_ERP siguen como se vieron al empezar la
     *  pasada ({@code lErpVisto}/{@code okErpVisto}); si logistica cambio algo durante el volcado, sigue pendiente. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void volcada(int idFila, String l, boolean ok, String lErpVisto, Boolean okErpVisto) {
        jdbc.update(SQL_VOLCADA, l, ok, lErpVisto, okErpVisto, idFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void fallo(int idFila, String error, LocalDateTime ahora) {
        jdbc.update(SQL_FALLO, corta(error, 200), ts(ahora), idFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void resolver(int idFila, boolean quedarseHoja, LocalDateTime ahora) {
        if (quedarseHoja) jdbc.update(SQL_RESOLVER_HOJA, idFila);
        else jdbc.update(SQL_RESOLVER_ERP, ts(ahora), idFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void espera(String orderId, boolean enEspera, Integer idUsu, LocalDateTime ahora) {
        jdbc.update(SQL_ESPERA, enEspera ? ts(ahora) : null, enEspera ? idUsu : null, orderId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void notaPedido(String orderId, String nota) {
        jdbc.update(SQL_NOTA, nota, orderId);
    }

    public Optional<Integer> idVentaDeFila(int idFila) {
        return jdbc.queryForList(SQL_ID_VENTA_DE_FILA, Integer.class, idFila).stream().findFirst();
    }

    public List<Integer> filasDe(String orderId) {
        return jdbc.queryForList(SQL_FILAS_DE, Integer.class, orderId);
    }

    /** De esas filas, las que tienen linea en un pedido sin facturar (las que el ERP sigue y deja editar). Sin ids, sin consulta. */
    public Set<Integer> seguidas(Collection<Integer> idFilas) {
        Set<Integer> r = new LinkedHashSet<>();
        if (idFilas == null || idFilas.isEmpty()) return r;
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idFilas))))
            r.addAll(jdbc.queryForList(String.format(SQL_SEGUIDAS, FilasDAO.marcas(tanda.size())), Integer.class, tanda.toArray()));
        return r;
    }

    /** Si el pedido de la linea de esa fila esta facturado (solo la cabecera); false si la fila no tiene linea. */
    public boolean facturadoDeFila(int idFila) {
        List<Date> f = jdbc.queryForList(SQL_FACTURADO_DE_FILA, Date.class, idFila);
        return !f.isEmpty() && f.get(0) != null;
    }

    public boolean existePedido(String orderId) {
        return !jdbc.queryForList(SQL_ID_VENTA, Integer.class, orderId).isEmpty();
    }

    /** Vista Simulador: los pedidos sin facturar con FECHA desde hace {@code dias} dias y todos los del ERP sin facturar; con
     *  {@code conCerrados}, tambien los facturados desde hace {@code dias} dias. Con sus lineas y complementos. */
    public Abiertos abiertos(int dias, boolean conCerrados, LocalDate hoy) {
        Date desde = fecha(hoy.minusDays(dias));
        if (conCerrados) return cargar(SQL_PEDIDOS + SQL_ABIERTOS + " OR (CANCELADO_EN IS NULL AND FACTURADO_EN >= ?)", desde, desde);
        return cargar(SQL_PEDIDOS + SQL_ABIERTOS, desde);
    }

    /** Un pedido (facturado, cancelado o no) con sus lineas y complementos; sin pedidos si no existe. */
    public Abiertos pedido(String orderId) {
        return cargar(SQL_PEDIDOS + "ORDER_ID = ?", orderId);
    }

    /** Un pedido por su ID_VENTA (no cambia al renumerar), con sus lineas y complementos; sin pedidos si no existe. */
    public Abiertos pedidoPorId(int idVenta) {
        return cargar(SQL_PEDIDOS + "ID_VENTA = ?", idVenta);
    }

    /** Lineas y filas del ERP pendientes de llevar a la hoja (sin conflicto ni error final) desde antes de {@code limite}. */
    public int pendientesViejas(LocalDateTime limite) {
        Integer n = jdbc.queryForObject(SQL_PENDIENTES_VIEJAS, Integer.class, ts(limite), ts(limite));
        return n == null ? 0 : n;
    }

    // ---- Entrega 2: el ERP crea y edita pedidos y filas ----

    private int insertarConId(String sql, String columnaId, Object... args) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            java.sql.PreparedStatement ps = con.prepareStatement(sql, new String[]{columnaId});
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            return ps;
        }, kh);
        Number k = kh.getKey();
        if (k == null) throw new IllegalStateException("La base no devolvio el id de " + columnaId);
        return k.intValue();
    }

    /** Alta de un pedido del ERP (ORIGEN = 'ERP'); devuelve ID_VENTA. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int crearPedidoErp(String orderId, String cliente, LocalDate fecha, Integer idUsu, LocalDateTime ahora) {
        return insertarConId(SQL_CREAR_PEDIDO_ERP, "ID_VENTA", corta(orderId, ANCHO_ORDER_ID), corta(cliente, ANCHO_CLIENTE), fecha(fecha),
                idUsu, ts(ahora));
    }

    /** Una fila nueva por crear en la hoja (ESTADO = CREAR, pendiente desde ahora); devuelve ID_VFILA. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int crearFila(int idVenta, Integer idFila, String sku, int cantidad, int orden, Integer idUsu, LocalDateTime ahora) {
        return insertarConId(SQL_CREAR_FILA, "ID_VFILA", idVenta, idFila, corta(sku, ANCHO_SKU), cantidad, orden, ts(ahora), ts(ahora), idUsu);
    }

    public List<VentaFila> filasDeVenta(int idVenta) {
        return jdbc.query(SQL_FILAS_DE_VENTA, FILA, idVenta);
    }

    /** Filas por llevar a la hoja: mismas reglas que {@link #pendientes} (sin conflicto, sin error final, pasada la espera). */
    public List<VentaFila> estructuraPendiente(int tope, LocalDateTime ahora) {
        return jdbc.query(SQL_ESTRUCTURA_PENDIENTE, FILA, ts(ahora), tope);
    }

    /** ID_FILA de las filas que el ERP aun tiene por crear en la hoja. */
    public Set<Integer> filasPorCrear() {
        return new LinkedHashSet<>(jdbc.queryForList(SQL_FILAS_POR_CREAR, Integer.class));
    }

    /** Si queda alguna fila del ERP viva (no BORRADA): mientras la haya, la lectura respeta sus marcas y sus protegidas aunque el
     *  interruptor de escribir este apagado (I-4). */
    public boolean hayFilasDelErpVivas() {
        return !jdbc.queryForList(SQL_HAY_FILAS_VIVAS, Integer.class).isEmpty();
    }

    /** Order id (sin espacios alrededor) de los pedidos del ERP con filas por crear y ninguna escrita todavia en la hoja: la
     *  lectura los deja en espera (C-1). */
    public Set<String> pedidosErpPorEscribir() {
        Set<String> r = new LinkedHashSet<>();
        for (String o : jdbc.queryForList(SQL_PEDIDOS_ERP_POR_ESCRIBIR, String.class)) if (o != null && !o.isBlank()) r.add(o.strip());
        return r;
    }

    /** ID_VFILA a ID_FILA, solo de las filas moviles. */
    public Map<Integer, Integer> idFilaDeVFila(Collection<Integer> idsVFila) {
        Map<Integer, Integer> r = new LinkedHashMap<>();
        if (idsVFila == null || idsVFila.isEmpty()) return r;
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idsVFila)))) {
            Map<Integer, Integer> parte = jdbc.query(String.format(SQL_IDFILA_DE_VFILA, FilasDAO.marcas(tanda.size())), rs -> {
                Map<Integer, Integer> m = new LinkedHashMap<>();
                while (rs.next()) m.put(rs.getInt("ID_VFILA"), rs.getInt("ID_FILA"));
                return m;
            }, tanda.toArray());
            if (parte != null) r.putAll(parte);
        }
        return r;
    }

    /** De esos ID_FILA, los que son filas del ERP (tienen Venta_fila). */
    public Set<Integer> idFilasDelErp(Collection<Integer> idFilas) {
        Set<Integer> r = new LinkedHashSet<>();
        if (idFilas == null || idFilas.isEmpty()) return r;
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idFilas)))) {
            r.addAll(jdbc.queryForList(String.format(SQL_IDFILAS_DEL_ERP, FilasDAO.marcas(tanda.size())), Integer.class, tanda.toArray()));
        }
        return r;
    }

    /** La fila esta en la hoja con ese SKU y esa cantidad: se apunta siempre (EN_HOJA, SKU_HOJA, CANTIDAD_HOJA); el pendiente solo se
     *  quita si el ERP sigue queriendo eso mismo (si entretanto se pidio otro cambio, sigue pendiente y la pasada siguiente lo
     *  escribe). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void enHoja(int idVFila, String sku, int cantidad) {
        String skuCorto = corta(sku, ANCHO_SKU);
        jdbc.update(SQL_EN_HOJA, skuCorto, cantidad, idVFila);
        jdbc.update(SQL_EN_HOJA_HECHA, idVFila, skuCorto, cantidad);
    }

    /** La fila ya no esta en la hoja: BORRADA, sin pendiente. Si es un movil ({@code idFila} no nulo), en la misma transaccion su
     *  Pedido_fila se cierra (si sigue viva y sin IMEI: solo CERRADA_EN; la pasada de reservas suelta su reserva, CANCELADA) y su
     *  Venta_linea sale de la cola de volcado. Si su Pedido_fila tiene ya un IMEI (picado despues de quitarlo en el ERP) no se
     *  toca nada y devuelve false: lo resuelve una persona (el volcador lo deja en conflicto). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean borrada(int idVFila, Integer idFila, LocalDateTime ahora) {
        if (idFila != null && jdbc.update(SQL_CERRAR_MOVIL_BORRADO, ts(ahora), idFila) == 0) {
            Integer conImei = jdbc.queryForObject(SQL_MOVIL_CON_IMEI, Integer.class, idFila);
            if (conImei != null && conImei > 0) return false;
        }
        jdbc.update(SQL_BORRADA, idVFila);
        if (idFila != null) jdbc.update(SQL_LINEA_SIN_PENDIENTE, idFila);
        return true;
    }

    /** De esos ID_FILA, los de moviles quitados (Venta_fila en BORRAR o BORRADA): la hoja ya no los cuenta (o dejara de contarlos)
     *  y la lectura no los empareja por huella. Sin ids, sin consulta. */
    public Set<Integer> idFilasQuitadas(Collection<Integer> idFilas) {
        Set<Integer> r = new LinkedHashSet<>();
        if (idFilas == null || idFilas.isEmpty()) return r;
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idFilas))))
            r.addAll(jdbc.queryForList(String.format(SQL_IDFILAS_QUITADAS, FilasDAO.marcas(tanda.size())), Integer.class, tanda.toArray()));
        return r;
    }

    /** De esos ID_VFILA, los de filas ya BORRADA (sus marcas en la hoja son de copias: la lectura las salta). Sin ids, sin consulta. */
    public Set<Integer> vfilasBorradas(Collection<Integer> idsVFila) {
        Set<Integer> r = new LinkedHashSet<>();
        if (idsVFila == null || idsVFila.isEmpty()) return r;
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idsVFila))))
            r.addAll(jdbc.queryForList(String.format(SQL_VFILAS_BORRADAS, FilasDAO.marcas(tanda.size())), Integer.class, tanda.toArray()));
        return r;
    }

    /** De esos ID_VFILA, los de un pedido cancelado con lápida (soltó su número) que aún no están BORRADA: sus filas siguen en la
     *  hoja con la A del número soltado hasta que el volcador las borre, y la lectura no las mira (ni móviles ni complementos).
     *  Sin ids, sin consulta. */
    public Set<Integer> vfilasDeLapida(Collection<Integer> idsVFila) {
        Set<Integer> r = new LinkedHashSet<>();
        if (idsVFila == null || idsVFila.isEmpty()) return r;
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idsVFila))))
            r.addAll(jdbc.queryForList(String.format(SQL_VFILAS_DE_LAPIDA, FilasDAO.marcas(tanda.size())), Integer.class, tanda.toArray()));
        return r;
    }

    /** De esos ID_FILA (móviles por borrar), los que no se pueden quitar de la hoja por lo que dice el ERP: «L» si tienen IMEI
     *  (picado en su Pedido_fila o pedido en la L de su Venta_linea), «M» si solo tienen el OK pedido en el ERP. Sin ids, sin
     *  consulta. */
    public Map<Integer, String> bloqueosDeBorrar(Collection<Integer> idFilas) {
        Map<Integer, String> r = new LinkedHashMap<>();
        if (idFilas == null || idFilas.isEmpty()) return r;
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(new LinkedHashSet<>(idFilas)))) {
            for (Map<String, Object> f : jdbc.queryForList(String.format(SQL_BLOQUEOS_DE_BORRAR, FilasDAO.marcas(tanda.size())),
                    tanda.toArray())) {
                int idFila = ((Number) f.get("ID_FILA")).intValue();
                Object imei = f.get("IMEI");
                Object lErp = f.get("L_ERP");
                Object okErp = f.get("OK_ERP");
                boolean picado = imei != null && !imei.toString().isBlank();
                if (picado || SincroSimulador.esImei(lErp == null ? null : lErp.toString())) r.put(idFila, "L");
                else if (verdadero(okErp)) r.put(idFila, "M");
            }
        }
        return r;
    }

    /** TINYINT(1) leído como Boolean o como número. */
    private static boolean verdadero(Object o) {
        if (o instanceof Boolean b) return b;
        return o instanceof Number n && n.intValue() != 0;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quererBorrar(int idVFila, LocalDateTime ahora) {
        jdbc.update(SQL_QUERER_BORRAR, ts(ahora), idVFila);
    }

    /** Como {@link #quererBorrar}, pero si su marca sigue sin aparecer el volcador la da por borrada (Minor-6). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quererBorrarSinMarca(int idVFila, LocalDateTime ahora) {
        jdbc.update(SQL_QUERER_BORRAR_SIN_MARCA, ts(ahora), idVFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void quererCambiar(int idVFila, String sku, int cantidad, LocalDateTime ahora) {
        jdbc.update(SQL_QUERER_CAMBIAR, corta(sku, ANCHO_SKU), cantidad, ts(ahora), idVFila);
    }

    /** Quita una fila que aun no se ha creado en la hoja (ESTADO = CREAR). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void borrarFila(int idVFila) {
        jdbc.update(SQL_BORRAR_FILA, idVFila);
    }

    /** Alguien toco a mano una fila sin cambio pendiente: lo de la hoja se apunta siempre y el ERP lo adopta solo si sigue queriendo
     *  lo que vio el plan ({@code skuVisto}, {@code cantidadVista}); si entretanto alguien pidio otro cambio, ese manda. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void adoptarHoja(int idVFila, String skuHoja, Integer cantidadHoja, String skuVisto, int cantidadVista) {
        String sku = corta(skuHoja, ANCHO_SKU);
        jdbc.update(SQL_HOJA_LEIDA, sku, cantidadHoja, idVFila);
        jdbc.update(SQL_ADOPTAR_HOJA, sku, cantidadHoja, idVFila, corta(skuVisto, ANCHO_SKU), cantidadVista);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void falloFila(int idVFila, String error, LocalDateTime ahora) {
        jdbc.update(SQL_FALLO_FILA, corta(error, 200), ts(ahora), idVFila);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void conflictoFila(int idVFila, String columna, String valorHoja, LocalDateTime ahora) {
        jdbc.update(SQL_CONFLICTO_FILA, ts(ahora), corta(valorHoja, ANCHO_SKU), columna, idVFila);
    }

    /** Cambia el numero del pedido (y el PEDIDO de sus filas moviles); recuerda el primero que tuvo. Solo si el pedido sigue con el
     *  número {@code anterior} que vio el plan y no está cancelado (si no, su lápida se quedaría pisada por un número): si no, no
     *  cambia nada y lanza {@link ConcurrencyFailureException} (el volcador lo trata como un fallo de la base: se reintenta). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void renumerar(int idVenta, String nuevo, String anterior) {
        if (jdbc.update(SQL_RENUMERAR_PEDIDO, nuevo, anterior, idVenta, anterior) == 0) {
            throw new ConcurrencyFailureException("El pedido " + idVenta + " ya no tiene el número " + anterior + " o está cancelado");
        }
        jdbc.update(SQL_RENUMERAR_FILAS, nuevo, idVenta);
    }

    /** Vuelve al número {@code anterior} un pedido que se renumeró a {@code nuevo} (si sigue con {@code nuevo}), con el PEDIDO de
     *  sus filas móviles, y borra el «número cambiado de» si era {@code anterior} (lo puso ese renumerar). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deshacerRenumerar(int idVenta, String anterior, String nuevo) {
        if (jdbc.update(SQL_DESHACER_RENUMERAR, anterior, anterior, idVenta, nuevo) > 0) jdbc.update(SQL_RENUMERAR_FILAS, anterior, idVenta);
    }

    /** El ORDER_ID de un pedido del ERP cancelado sin llegar a la hoja, para soltar su número (Important-2): {@code N-cancelado-ID},
     *  o {@code cancelado-ID} si no cabe en la columna. Nunca es un número (no cuenta para numerar ni lo escribe un script) y es
     *  único por su ID_VENTA (no choca con uk_venta_pedido_order). */
    public static String lapida(String numero, int idVenta) {
        String n = numero == null ? "" : numero.strip();
        String l = n + SEPARADOR_LAPIDA + idVenta;
        return n.isEmpty() || l.length() > ANCHO_ORDER_ID ? "cancelado-" + idVenta : l;
    }

    /** El número que tenía un pedido con {@code orderId} = {@link #lapida}; null si no es una lápida con su número. */
    public static String numeroDeLapida(String orderId) {
        if (orderId == null) return null;
        java.util.regex.Matcher m = LAPIDA.matcher(orderId.strip());
        return m.matches() ? m.group(1) : null;
    }

    /** Suelta el número {@code orderId} de un pedido del ERP cancelado sin llegar a la hoja: su ORDER_ID y el PEDIDO de sus filas
     *  móviles pasan a la {@link #lapida} y NUMERO_CAMBIADO_DE recuerda el número (si no tenía ya otro). Solo si el pedido sigue con
     *  ese número. Devuelve la lápida, o null si no se cambió. Así un pedido de un script con ese número entra como uno suyo, con su
     *  cliente, en vez de fundirse con la cabecera cancelada del ERP. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public String liberarNumero(int idVenta, String orderId) {
        String l = lapida(orderId, idVenta);
        if (jdbc.update(SQL_LIBERAR_NUMERO, l, orderId, idVenta, orderId) == 0) return null;
        jdbc.update(SQL_RENUMERAR_FILAS, l, idVenta);
        return l;
    }

    /** Si el número {@code pedido} ya lo tienen en Pedido_fila (canal Simulador) filas que no son del pedido {@code idVenta}. */
    public boolean pedidoSimuladorDeOtro(String pedido, int idVenta) {
        Integer n = jdbc.queryForObject(SQL_PEDIDO_SIMULADOR_DE_OTRO, Integer.class, pedido, idVenta);
        return n != null && n > 0;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cancelar(int idVenta, LocalDateTime ahora) {
        jdbc.update(SQL_CANCELAR, ts(ahora), idVenta);
    }

    /** El mayor ORDER_ID formado solo por cifras (los demas no cuentan). */
    public OptionalInt mayorOrderIdNumerico() {
        Integer n = jdbc.queryForObject(SQL_MAYOR_ORDER_ID, Integer.class);
        return n == null ? OptionalInt.empty() : OptionalInt.of(n);
    }

    /** El mayor PEDIDO del Simulador (Pedido_fila) formado solo por cifras, de 1 a 9 (los demas no cuentan). */
    public OptionalInt mayorPedidoSimuladorNumerico() {
        Integer n = jdbc.queryForObject(SQL_MAYOR_PEDIDO_SIMULADOR, Integer.class);
        return n == null ? OptionalInt.empty() : OptionalInt.of(n);
    }

    /** SELECT ... FOR UPDATE de la cabecera: solo vale dentro de una transaccion (la de quien llama). */
    public void bloquearPedido(int idVenta) {
        jdbc.queryForList(SQL_BLOQUEAR_PEDIDO, Integer.class, idVenta);
    }

    public Optional<Integer> idVentaDe(String orderId) {
        return jdbc.queryForList(SQL_ID_VENTA, Integer.class, orderId).stream().findFirst();
    }

    /** Clientes de los pedidos, ordenados, sin los excluidos (mismo criterio que el filtro del Simulador: sin mayusculas ni espacios). */
    public List<String> clientes(Collection<String> excluidos) {
        SincroSimulador.FiltroClientes filtro = SincroSimulador.FiltroClientes.todosMenos(excluidos == null ? List.of() : excluidos);
        List<String> r = new ArrayList<>();
        for (String c : jdbc.queryForList(SQL_CLIENTES, String.class)) if (filtro.incluye(c)) r.add(c);
        return r;
    }

    /** SKUs distintos de las filas del Simulador desde esa fecha, ordenados. */
    public List<String> skusRecientes(LocalDate desde) {
        return jdbc.queryForList(SQL_SKUS_RECIENTES, String.class, fecha(desde));
    }

    private record ComplementoDe(int idVenta, Complemento complemento) {}

    private Abiertos cargar(String sql, Object... args) {
        List<PedidoAbierto> pedidos = jdbc.query(sql, VentasDAO::pedidoAbierto, args);
        if (pedidos.isEmpty()) return new Abiertos(List.of(), Map.of(), Map.of());
        List<Integer> ids = pedidos.stream().map(PedidoAbierto::idVenta).toList();
        Map<Integer, List<LineaAbierta>> lineas = new LinkedHashMap<>();
        Map<Integer, List<Complemento>> complementos = new LinkedHashMap<>();
        for (List<Integer> tanda : FilasDAO.trozos(new ArrayList<>(ids))) {
            String marcas = FilasDAO.marcas(tanda.size());
            for (LineaAbierta l : jdbc.query(String.format(SQL_LINEAS_DE, marcas), (rs, n) -> new LineaAbierta(estado(rs, n),
                    rs.getString("ULTIMO_ERROR"), rs.getString("AVISO_PRECIO"), rs.getBigDecimal("PRECIO")), tanda.toArray()))
                lineas.computeIfAbsent(l.estado().idVenta(), k -> new ArrayList<>()).add(l);
            for (ComplementoDe c : jdbc.query(String.format(SQL_COMPLEMENTOS_DE, marcas), (rs, n) -> new ComplementoDe(rs.getInt("ID_VENTA"),
                    new Complemento(rs.getInt("ORDEN"), rs.getString("SKU"), rs.getObject("CANTIDAD") == null ? null : rs.getInt("CANTIDAD"),
                            rs.getBigDecimal("PRECIO"))), tanda.toArray()))
                complementos.computeIfAbsent(c.idVenta(), k -> new ArrayList<>()).add(c.complemento());
        }
        return new Abiertos(pedidos, lineas, complementos);
    }

    private static PedidoAbierto pedidoAbierto(ResultSet rs, int n) throws SQLException {
        Date f = rs.getDate("FECHA"), fact = rs.getDate("FACTURADO_EN");
        return new PedidoAbierto(rs.getInt("ID_VENTA"), rs.getString("ORDER_ID"), rs.getString("CLIENTE"), f == null ? null : f.toLocalDate(),
                rs.getString("ORIGEN"), rs.getString("ID_MARKETPLACE"), rs.getString("LINEA_FACT"), rs.getString("FORMA_PAGO"),
                fact == null ? null : fact.toLocalDate(), dt(rs.getTimestamp("EN_ESPERA_EN")), rs.getString("NOTA"),
                rs.getString("NUMERO_CAMBIADO_DE"), rs.getTimestamp("CANCELADO_EN") != null);
    }
}
