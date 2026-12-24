package com.reparaciones.servidor.model;

import java.time.LocalDateTime;

/** Una fila de {@code Pantalla_rota} de un IMEI con los nombres ya resueltos, para el Rastro del teléfono (1.18.3).
 *  {@code estado}: ABIERTA, CERRADA o QUITADA. Los nombres son null si no hay técnico/usuario (o se borró). */
public record PantallaRotaHistorial(int idPr, PantallaRota tipo, String tecnicoCargado, String usuarioPuesta,
                                    LocalDateTime puestaAt, String estado, String idRepCierre, LocalDateTime cerradaAt,
                                    String usuarioQuitada, LocalDateTime quitadaAt) {}
