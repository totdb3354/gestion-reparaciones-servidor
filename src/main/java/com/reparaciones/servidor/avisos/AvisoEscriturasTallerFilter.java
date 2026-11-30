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

/** Spec avisos en directo §3.3: toda escritura que termina bien en una ruta del taller avisa a los canales abiertos. Un
 *  único punto, así ni hay que tocar cada endpoint ni acordarse en los nuevos. Las escrituras que solo calculan (p. ej.
 *  POST /api/glass/prediccion) avisan de más: es una recarga de más, sin efecto visible. */
@Component
public class AvisoEscriturasTallerFilter extends OncePerRequestFilter {

    static final Set<String> METODOS = Set.of("POST", "PUT", "PATCH", "DELETE");
    static final List<String> RUTAS = List.of("/api/reparaciones", "/api/glass", "/api/pulidos", "/api/asignaciones",
            "/api/solicitudes", "/api/solicitudes-stock", "/api/reparacion-componentes", "/api/telefonos", "/api/tecnicos");

    private final AvisosTaller avisos;

    public AvisoEscriturasTallerFilter(AvisosTaller avisos) {
        this.avisos = avisos;
    }

    static boolean esEscrituraDelTaller(String metodo, String ruta) {
        return METODOS.contains(metodo) && RUTAS.stream().anyMatch(r -> ruta.equals(r) || ruta.startsWith(r + "/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain cadena)
            throws ServletException, IOException {
        cadena.doFilter(req, res);
        int estado = res.getStatus();
        if (estado >= 200 && estado < 300 && esEscrituraDelTaller(req.getMethod(), req.getRequestURI())) avisos.avisarCambio();
    }
}
