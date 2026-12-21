package com.reparaciones.servidor.estadisticas;

/**
 * Un técnico para las estadísticas: su nombre, su papel (Tecnico.PAPEL_ESTADISTICA) y si sigue en activo.
 * {@code Tecnico.ACTIVO} vale 1 solo si la persona está activa y conserva el rol TECNICO (UsuariosDAO), así que
 * «inactivo» cubre también a quien perdió el rol. Su trabajo pasado sigue contando en los totales y en su fila; lo que
 * no se hace es esperar que trabaje (avisos de «sin trabajo», objetivos sin datos, control de días de la semana).
 * Como el programa externo: quien se va sale de {@code tecnicos.informe} pero su historial se queda en el taller.
 */
public record TecnicoEst(int idTec, String nombre, Papel papel, boolean activo) {
    public TecnicoEst(int idTec, String nombre, Papel papel) { this(idTec, nombre, papel, true); }
}
