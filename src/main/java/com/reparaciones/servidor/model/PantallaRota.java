package com.reparaciones.servidor.model;

/** Cómo se rompió la pantalla, según el técnico de glass (spec 2026-12-21-captura-taller). Se guarda en la asignación de
 *  glass (Reparacion.PANTALLA_ROTA de la fila AG…). GLASS se carga a quien hace el glass; ABRIR, a quien se lo entregó. */
public enum PantallaRota { GLASS, ABRIR }
