package com.reparaciones.servidor.ventas;

import java.util.List;

/** GET /api/ventas/simulador/catalogo: lo que ofrece el formulario de un pedido del ERP (moviles recientes, complementos fijos, clientes). */
public record CatalogoVentas(List<String> moviles, List<String> complementos, List<String> clientes) {}
