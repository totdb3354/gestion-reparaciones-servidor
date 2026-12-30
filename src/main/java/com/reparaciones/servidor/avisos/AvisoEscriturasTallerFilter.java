package com.reparaciones.servidor.avisos;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Spec avisos en directo §3.3: toda escritura que termina bien en una ruta del taller avisa a los canales abiertos. Un
 *  único punto, así ni hay que tocar cada endpoint ni acordarse en los nuevos. No avisan las que no cambian nada que vean
 *  los demás: el borrador del formulario (se guarda solo cada pocos segundos) y las que solo calculan. Cada aviso hace que todas
 *  las pestañas vuelvan a pedir sus listas, historiales incluidos. */
@Component
public class AvisoEscriturasTallerFilter extends OncePerRequestFilter {

    static final Set<String> METODOS = Set.of("POST", "PUT", "PATCH", "DELETE");
    static final List<String> RUTAS = List.of("/api/reparaciones", "/api/glass", "/api/pulidos", "/api/asignaciones",
            "/api/solicitudes", "/api/solicitudes-stock", "/api/reparacion-componentes", "/api/telefonos", "/api/tecnicos");
    /** Fuera del taller, las que cambian el % del panel de carga y el de la barra del técnico: su horario, los días que no viene, su
     *  grupo, lo que vale cada trabajo y lo que se estima de cada asignación. Los objetivos no: sus parámetros entran el día 1. */
    private static final Pattern CAMBIAN_EL_PORCENTAJE = Pattern.compile(
            "/api/usuarios/\\d+/(ausencias|horario(/[^/]+)?|papel-estadistica)"
                    + "|/api/rendimiento/(puntos-fila|estimacion)|/api/valores-dificultad");

    private static final String BORRADOR = "/borrador";
    private static final String PREDICCION_GLASS = "/api/glass/prediccion";

    private final AvisosTaller avisos;

    public AvisoEscriturasTallerFilter(AvisosTaller avisos) {
        this.avisos = avisos;
    }

    static boolean esEscrituraDelTaller(String metodo, String ruta) {
        if (ruta.endsWith(BORRADOR) || ruta.equals(PREDICCION_GLASS)) return false;
        return METODOS.contains(metodo) && (RUTAS.stream().anyMatch(r -> ruta.equals(r) || ruta.startsWith(r + "/"))
                || CAMBIAN_EL_PORCENTAJE.matcher(ruta).matches());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena)
            throws ServletException, IOException {
        cadena.doFilter(req, res);
        int estado = res.getStatus();
        if (estado >= 200 && estado < 300 && esEscrituraDelTaller(req.getMethod(), req.getRequestURI())) avisos.avisarCambio();
    }
}
