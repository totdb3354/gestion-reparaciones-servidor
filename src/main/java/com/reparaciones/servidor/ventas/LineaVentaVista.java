package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.pedidos.FilaVista;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Una linea de movil de un pedido del Simulador: la fila de Pedidos (con su aviso) y lo que el ERP sabe frente a la hoja.
 *  {@code nota}: lo que hay en la L si no es un IMEI (la del ERP si la ha tocado; si no, la de la hoja). {@code ok}: el OK que quiere
 *  el ERP o, si no lo ha tocado, el de la hoja. {@code pendiente}: falta volcarla a la hoja. Conflicto (las tres nulas si no hay):
 *  columna L o M, lo que hay en la hoja y lo que quiere el ERP (en la M, «OK» o «»). {@code errorVolcado}: agoto los intentos de
 *  volcarla ({@link VentasDAO#MAX_INTENTOS}); ya no se reintenta sola hasta «Volver a escribir lo del ERP».
 *  {@code idVFila}: su fila del ERP (nulo si el pedido no es del ERP); {@code porCrear}: aun no esta en la hoja; {@code porBorrar}:
 *  se ha quitado y el volcador aun no la ha borrado de la hoja. {@code avisoHoja}: texto corto si su fila del ERP esta en conflicto
 *  con la hoja o no se ha podido escribir (se reintenta o agoto los intentos); nulo si no hay nada que avisar. */
public record LineaVentaVista(FilaVista fila, @Schema(nullable = true) String nota, boolean ok, @Schema(nullable = true) LocalDateTime okEn,
                              boolean pendiente, @Schema(nullable = true) LocalDateTime pendienteDesde, int intentos,
                              @Schema(nullable = true) String ultimoError, @Schema(nullable = true) String conflictoColumna,
                              @Schema(nullable = true) String conflictoHoja, @Schema(nullable = true) String conflictoErp,
                              @Schema(nullable = true) String avisoPrecio, @Schema(nullable = true) BigDecimal precio,
                              boolean errorVolcado, @Schema(nullable = true) Integer idVFila, boolean porCrear, boolean porBorrar,
                              @Schema(nullable = true) String avisoHoja) {}
