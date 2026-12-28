package com.reparaciones.servidor.model;

import io.swagger.v3.oas.annotations.media.Schema;

/** La marca «Pantalla rota» abierta de un IMEI (tabla Pantalla_rota; spec 2026-12-23-pantalla-rota-etiqueta).
 *  {@code idTecCargado}: a quién se carga la rotura, o null si nadie. */
public record MarcaPantalla(int idPr, String imei, PantallaRota tipo, @Schema(nullable = true) Integer idTecCargado) {}
