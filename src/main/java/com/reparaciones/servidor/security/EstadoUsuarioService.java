package com.reparaciones.servidor.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * ¿El usuario del token sigue existiendo y puede operar? Misma condición que aplica el inicio de sesión
 * (UserDetailsServiceImpl): {@code Usuario.ACTIVO = 1} (desde la 1.3.0, de la persona; antes era el de su ficha de
 * técnico). Con esto, desactivar o borrar a alguien surte efecto sin esperar a que caduque su token (spec sp7b §5.1).
 * También da la versión de sus roles ({@code Usuario.VERSION_ROLES}): si no coincide con la del token, le han cambiado
 * los roles y el filtro le pide volver a entrar (spec 2026-12-03 §5.4).
 *
 * También dice si el usuario tiene la contraseña marcada como temporal (spec sp7b §5.4), reutilizando la misma
 * consulta y la misma caché.
 *
 * La respuesta se cachea {@link #TTL_MS}: la web sondea cada minuto y cada pestaña abierta multiplica las
 * peticiones, así que consultar en cada una sería un coste por nada. Ese tiempo es también el techo de retardo
 * aceptado si un cambio no avisa. Los cambios que pasan por la aplicación sí avisan: cambiar la propia
 * contraseña, y activar, desactivar, eliminar o entregar una contraseña temporal desde la administración de
 * usuarios llaman a {@link #invalidar(int)}, que retira la entrada al momento en vez de esperar a que caduque.
 *
 * Si la consulta falla, se deja pasar: una caída de la base de datos no debe expulsar al taller entero.
 */
@Component
public class EstadoUsuarioService {

    private static final Logger log = LoggerFactory.getLogger(EstadoUsuarioService.class);

    public static final long TTL_MS = 30_000L;

    private static final String SQL = """
            SELECT u.PASSWORD_TEMPORAL, u.VERSION_ROLES
            FROM Usuario u
            WHERE u.ID_USU = ?
              AND u.ACTIVO = 1
            """;

    private record Entrada(boolean operativo, boolean passwordTemporal, int versionRoles, long hasta) {}

    private final Map<Integer, Entrada> cache = new ConcurrentHashMap<>();
    private final JdbcTemplate jdbc;
    private final Supplier<Long> reloj;

    @Autowired
    public EstadoUsuarioService(JdbcTemplate jdbc) {
        this(jdbc, System::currentTimeMillis);
    }

    /** Para tests: reloj inyectable. */
    public EstadoUsuarioService(JdbcTemplate jdbc, Supplier<Long> reloj) {
        this.jdbc  = jdbc;
        this.reloj = reloj;
    }

    public boolean estaOperativo(int idUsu) {
        return entrada(idUsu).operativo();
    }

    public boolean tienePasswordTemporal(int idUsu) {
        return entrada(idUsu).passwordTemporal();
    }

    /** Versión de los roles del usuario, o -1 si no está operativo o no se pudo consultar (entonces no se compara). */
    public int versionRoles(int idUsu) {
        return entrada(idUsu).versionRoles();
    }

    /** Retira la entrada cacheada de un usuario, para que un cambio recién escrito en él (su contraseña, su
     *  estado activo, su borrado) surta efecto en su siguiente petición sin esperar hasta {@link #TTL_MS}. Se
     *  llama después de la escritura. */
    public void invalidar(int idUsu) {
        cache.remove(idUsu);
    }

    private Entrada entrada(int idUsu) {
        long ahora = reloj.get();
        Entrada e = cache.get(idUsu);
        if (e != null && ahora < e.hasta()) return e;
        Entrada nueva;
        try {
            List<Map<String, Object>> filas = jdbc.queryForList(SQL, idUsu);
            boolean operativo = !filas.isEmpty();
            boolean passwordTemporal = operativo && esVerdadero(filas.get(0).get("PASSWORD_TEMPORAL"));
            int versionRoles = operativo && filas.get(0).get("VERSION_ROLES") instanceof Number n ? n.intValue() : -1;
            nueva = new Entrada(operativo, passwordTemporal, versionRoles, ahora + TTL_MS);
        } catch (DataAccessException ex) {
            log.warn("No se pudo comprobar el estado del usuario {}: {}", idUsu, ex.toString());
            return new Entrada(true, false, -1, ahora);
        }
        cache.put(idUsu, nueva);
        return nueva;
    }

    /** TINYINT(1) llega como Boolean o como número según el driver. */
    private static boolean esVerdadero(Object v) {
        return v instanceof Boolean b ? b : v instanceof Number n && n.intValue() != 0;
    }
}
