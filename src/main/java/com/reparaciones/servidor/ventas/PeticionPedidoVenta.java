package com.reparaciones.servidor.ventas;

import java.util.List;

/** Cuerpo de crear o editar un pedido del ERP: el cliente (solo al crear; al editar se ignora) y las lineas del formulario. */
public record PeticionPedidoVenta(String cliente, List<LineaPedidoVenta> lineas) {}
