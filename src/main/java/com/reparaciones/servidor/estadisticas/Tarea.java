package com.reparaciones.servidor.estadisticas;

import java.util.List;

/**
 * Las tareas que puntúan o cuentan como trabajo (spec §5.2). La categoría es la de «De dónde salen los puntos»
 * (programa externo, indicadores.categoria): la tapa trasera cae en «Tareas con comentario», como allí.
 */
public enum Tarea {
    BATERIA("bateria", "Batería", true),
    CHASIS("chasis", "Chasis", true),
    PANTALLA("pantalla", "Pantalla", true),
    PUERTO_CARGA("puerto_carga", "Otras piezas", true),
    CAMARA("camara", "Otras piezas", true),
    FACE_ID("face_id", "Otras piezas", true),
    DIGITALIZADOR("digitalizador", "Otras piezas", true),
    TAPA("tapa", "Tareas con comentario", true),
    GLASS("glass", "Cristal", false),
    MARCO("marco", "Cristal", false),
    PULIDO("pulido", "Pulido", false),
    LASER("laser", "Láser", false),
    ABRIR("abrir", "Abrir y cerrar", false),
    CERRAR("cerrar", "Abrir y cerrar", false),
    ABRIR_CERRAR(null, "Abrir y cerrar", false),
    /** «otro» con texto (lavado, altavoz…) o una pieza desconocida: el detalle dice cuál. Tiene tope por reparación. */
    OTRO("otro", "Tareas con comentario", false),
    /** «otro» sin texto: vale como «otro», pero sin tope (como el programa externo). */
    SIN_COMENTARIO("otro", "Tareas con comentario", false),
    /** «otro» de glass que no es láser, abrir ni cerrar: 0 puntos, pero el teléfono cuenta como trabajado. */
    OTRO_REFURBISH(null, "Láser", false),
    /** «pulir» escrito en una reparación: pasa a PULIDO en la limpieza (o se quita si ese día hay un P). */
    PULIR("pulido", "Pulido", false);

    /** Orden de las barras de «De dónde salen los puntos». */
    public static final List<String> CATEGORIAS = List.of("Chasis", "Batería", "Cristal", "Pantalla", "Otras piezas",
            "Tareas con comentario", "Pulido", "Abrir y cerrar", "Láser");

    private final String clave;
    private final String categoria;
    private final boolean principal;

    Tarea(String clave, String categoria, boolean principal) {
        this.clave = clave;
        this.categoria = categoria;
        this.principal = principal;
    }

    public String categoria() { return categoria; }

    /** Las «principales» de la combinación: la de más valor entera y las demás a la mitad. */
    public boolean principal() { return principal; }

    /** Puntos antes de las reglas. Abrir y cerrar empiezan en 0: los paga Puntos si la reparación no tiene otro trabajo. */
    public double valorBase(Valores v) {
        return switch (this) {
            case ABRIR, CERRAR, ABRIR_CERRAR, OTRO_REFURBISH -> 0.0;
            default -> v.de(clave);
        };
    }
}
