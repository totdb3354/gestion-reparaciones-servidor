package com.reparaciones.servidor.ventas;

import java.util.List;

/** GET /api/ventas/simulador/pedidos: el estado del volcado y los pedidos (el mas nuevo primero). */
public record ListaPedidosVenta(EstadoVolcadoVista estado, List<PedidoVentaVista> pedidos) {}
