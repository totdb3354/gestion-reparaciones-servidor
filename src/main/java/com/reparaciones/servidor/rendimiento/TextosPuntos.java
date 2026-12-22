package com.reparaciones.servidor.rendimiento;

import java.util.LinkedHashMap;
import java.util.Map;

/** Nombres y «cómo la reconoce el ERP» de la tabla de puntos por fila (spec 2026-12-17-carga-por-puntos §5.1). En el orden
 *  de la tabla: principales primero, de más a menos valor v7. */
public final class TextosPuntos {

    private TextosPuntos() {}

    public record Texto(String nombre, String reconoce, boolean principal) {}

    public static final Map<String, Texto> TAREAS;
    public static final Map<String, String[]> REGLAS;
    static {
        LinkedHashMap<String, Texto> t = new LinkedHashMap<>();
        t.put("chasis", new Texto("Chasis", "Pieza «cha…»", true));
        t.put("pantalla", new Texto("Pantalla", "Pieza «lcd…» (también las acabadas en «ic»)", true));
        t.put("puerto_carga", new Texto("Puerto de carga", "Pieza «carg…», u «otro» que dice «puerto» o «carga» (no «puerto sim»)", true));
        t.put("bateria", new Texto("Batería", "Pieza «bat…»", true));
        t.put("tapa", new Texto("Tapa trasera", "Pieza «tapa…», o «otro» que dice «tapa»; con un chasis no suma", true));
        t.put("face_id", new Texto("Face ID", "Pieza «face…»", true));
        t.put("digitalizador", new Texto("Digitalizador", "Pieza «dg…»", true));
        t.put("camara", new Texto("Cámara", "Pieza «cam…» o «flexcam…», u «otro» que dice «cámara» o «cam frontal» (no «lente»)", true));
        t.put("otro", new Texto("Otro", "«Otro» con cualquier otro texto: lavado, altavoz, botonera, vibrador… (máximo 1,5 por teléfono)", false));
        t.put("pulido", new Texto("Pulido", "Trabajo de pulido, u «otro» que dice «pulir»", false));
        t.put("glass", new Texto("Glass", "Pieza «gi…» o «gix…» en un trabajo de glass", false));
        t.put("marco", new Texto("Marco", "Pieza «mc…» en un trabajo de glass", false));
        t.put("abrir", new Texto("Abrir", "«Otro» que dice «abrir»; solo si el teléfono no lleva otro trabajo con puntos ni pantalla", false));
        t.put("cerrar", new Texto("Cerrar", "«Otro» que dice «cerrar»; igual que abrir", false));
        t.put("laser", new Texto("Láser", "«Otro» que dice «laser»", false));
        TAREAS = java.util.Collections.unmodifiableMap(t);

        LinkedHashMap<String, String[]> r = new LinkedHashMap<>();
        r.put("comb_segunda", new String[]{"Segunda principal y siguientes",
                "La principal de más puntos cuenta entera; las demás, por este factor (0,5 = la mitad)."});
        r.put("comb_bateria_chasis", new String[]{"Batería con chasis", "Lo que vale la batería si va con un chasis (la tapa con chasis no suma)."});
        r.put("comb_tope_otro", new String[]{"Máximo de «otro» por teléfono", "Si los «otro» pasan de aquí, se reducen en proporción."});
        r.put("comb_tope_telefono", new String[]{"Máximo por teléfono", "Si un teléfono pasa de aquí, todas sus líneas se reducen en proporción."});
        r.put("union_dias", new String[]{"Días para juntar una reparación",
                "Lo del mismo técnico al mismo IMEI con huecos de hasta estos días es una sola reparación."});
        REGLAS = java.util.Collections.unmodifiableMap(r);
    }
}
