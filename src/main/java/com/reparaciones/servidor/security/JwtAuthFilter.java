package com.reparaciones.servidor.security;

import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@Component
public class JwtAuthFilter extends OncePerRequestFilter {

    /** Texto del 401 cuando al usuario le han cambiado los roles con la sesión abierta. La web lo enseña en la pantalla de
     *  entrada (spec 2026-12-03 §5.4). */
    public static final String MSG_ROLES_CAMBIADOS = "Tus permisos han cambiado; vuelve a entrar.";

    /**
     * Texto de ese 403. **La web lo reconoce por este texto** para llevar a la pantalla de cambio obligatorio en vez de
     * enseñar "no tienes permisos" en bucle (MSG_403_PASSWORD_TEMPORAL en gestion-reparaciones-web/src/shared/api/errors.ts).
     * Cambiarlo aquí sin cambiarlo allí devuelve a la web al mensaje genérico. Un test fija el texto en cada lado.
     */
    public static final String MSG_PASSWORD_TEMPORAL = "Tienes que cambiar la contraseña antes de seguir.";

    private final JwtUtil jwtUtil;
    private final EstadoUsuarioService estadoUsuario;

    public JwtAuthFilter(JwtUtil jwtUtil, EstadoUsuarioService estadoUsuario) {
        this.jwtUtil       = jwtUtil;
        this.estadoUsuario = estadoUsuario;
    }

    /** El login decide sus propias credenciales; un token que la petición traiga de paso no debe condicionarlo
     *  (spec sp7b, arreglo E3-1). */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Las rutas de maquina solo admiten su clave (ClaveVendidosFilter y las que heredan de el): un token de usuario no cuenta
        // para ellas. De /api/pedidos/asociaciones solo el POST es de maquina; el GET es de usuario. Y /api/bot/**.
        return ("POST".equals(request.getMethod()) && "/api/auth/login".equals(request.getRequestURI()))
                || ClaveVendidosFilter.RUTA.equals(request.getRequestURI())
                || ClaveSincronizadosFilter.RUTA.equals(request.getRequestURI())
                || ClaveAsociacionesFilter.esDeMaquina(request)
                || ClaveBotFilter.esDeMaquina(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            chain.doFilter(request, response);
            return;
        }

        String token = header.substring(7);
        Claims   claims;
        String   username;
        Set<Rol> marcados;
        Integer  idUsu;
        Integer  idTec;
        int      versionRoles;
        try {
            claims   = jwtUtil.parseToken(token);
            username = claims.getSubject();
            idUsu    = claims.get("idUsu", Integer.class);
            idTec    = claims.get("idTec", Integer.class);
            marcados = marcadosDelToken(claims);
            Integer vr = claims.get("vr", Integer.class);
            versionRoles = vr != null ? vr : 0;
        } catch (RuntimeException e) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Token inválido o expirado");
            return;
        }

        // Un token bien firmado pero sin los datos del usuario no identifica a nadie: 401,
        // y sin autoridad de rol (spec sp7b §4.5).
        if (idUsu == null || username == null || marcados == null || marcados.isEmpty()) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Token inválido o expirado");
            return;
        }

        // El token puede ser válido y el usuario ya no: desactivado o borrado. 401 y no 403,
        // porque es lo único que devuelve al usuario a la pantalla de entrada en los dos clientes (spec sp7b D4).
        if (!estadoUsuario.estaOperativo(idUsu)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Token inválido o expirado");
            return;
        }

        // Le han cambiado los roles con la sesión abierta: el token lleva los de antes. 401 para que vuelva a entrar
        // con los nuevos (spec 2026-12-03 §5.4). -1 = no se pudo consultar: se deja pasar, como estaOperativo.
        int versionActual = estadoUsuario.versionRoles(idUsu);
        if (versionActual >= 0 && versionActual != versionRoles) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, MSG_ROLES_CAMBIADOS);
            return;
        }

        // Con la contraseña marcada como temporal solo se puede cambiarla (y pedir la nota de la nueva para la barra):
        // el resto de rutas responden 403, no 401, porque la sesión sigue siendo válida y solo falta ese paso
        // (spec sp7b §5.4, arreglo E3-2).
        String ruta = request.getRequestURI();
        boolean permitidaConTemporal =
                ("PATCH".equals(request.getMethod()) && "/api/auth/cambiar-password".equals(ruta))
                || ("POST".equals(request.getMethod()) && "/api/auth/evaluar-password".equals(ruta));
        if (!permitidaConTemporal && estadoUsuario.tienePasswordTemporal(idUsu)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, MSG_PASSWORD_TEMPORAL);
            return;
        }

        var principal = new UsuarioPrincipal(idUsu, username, "", marcados, idTec, versionRoles);
        var auth = new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
        SecurityContextHolder.getContext().setAuthentication(auth);

        chain.doFilter(request, response);
    }

    /**
     * Roles marcados del token. Uno de la 1.4.0 trae {@code roles} (los efectivos: si viene ADMIN, LOGISTICA y
     * RENDIMIENTO van incluidas y se quitan para reconstruir los marcados); uno de la 1.3.1 solo trae {@code rol}, que se traduce
     * ({@link RolesEfectivos#desdeAntiguo}), así que nadie tiene que volver a entrar al desplegar. Sin ninguno de los
     * dos, null. Un nombre desconocido lanza, y el llamante responde 401.
     */
    static Set<Rol> marcadosDelToken(Claims claims) {
        Object roles = claims.get("roles");
        if (roles instanceof List<?> lista && !lista.isEmpty()) {
            Set<Rol> r = EnumSet.copyOf(RolesEfectivos.desdeTextos(lista.stream().map(String::valueOf).toList()));
            if (r.contains(Rol.ADMIN)) {
                r.remove(Rol.LOGISTICA);
                r.remove(Rol.RENDIMIENTO);
            }
            return r;
        }
        String rol = claims.get("rol", String.class);
        if (rol == null || rol.isBlank()) return null;
        return RolesEfectivos.desdeAntiguo(rol);
    }
}
