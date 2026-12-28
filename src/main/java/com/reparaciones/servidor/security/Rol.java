package com.reparaciones.servidor.security;

/**
 * Roles que se guardan en {@code Usuario_Rol} (spec 2026-12-03, roles que se suman). Se suman: lo que puede hacer alguien
 * es la unión de lo que da cada uno. TECNICO repara y recibe trabajo; LOGISTICA gestiona (asignar, corregir, pedidos,
 * stock, compras, proveedores); ADMIN administra e incluye LOGISTICA y RENDIMIENTO ({@link RolesEfectivos}); RENDIMIENTO
 * ve los puntos y la vista de Rendimiento (spec 2026-12-17-carga-por-puntos §9), nunca junto a TECNICO.
 */
public enum Rol { TECNICO, LOGISTICA, ADMIN, RENDIMIENTO }
