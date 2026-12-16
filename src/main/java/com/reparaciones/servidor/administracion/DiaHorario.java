package com.reparaciones.servidor.administracion;

/** Un día de un horario propio (1.11.0): 1 = lunes … 7 = domingo, horas en "HH:mm". */
public record DiaHorario(int dia, String entrada, String salida) {}
