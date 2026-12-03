package com.reparaciones.servidor.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.Arrays;

@Service
public class UserDetailsServiceImpl implements UserDetailsService {

    private final JdbcTemplate jdbc;

    public UserDetailsServiceImpl(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Desde la 1.3.0 (spec 2026-12-03 §5.3): puede entrar quien tiene {@code Usuario.ACTIVO = 1} (antes, su ficha de
     *  técnico activa) y sus roles son los marcados en {@code Usuario_Rol}. Sin ningún rol no entra. */
    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        String sql = """
                SELECT u.ID_USU, u.NOMBRE_USUARIO, u.PASSWORD, u.ID_TEC, u.VERSION_ROLES,
                       (SELECT GROUP_CONCAT(r.ROL) FROM Usuario_Rol r WHERE r.ID_USU = u.ID_USU) AS ROLES
                FROM Usuario u
                WHERE u.NOMBRE_USUARIO = ?
                  AND u.ACTIVO = 1
                """;

        return jdbc.query(sql, rs -> {
            if (!rs.next()) throw new UsernameNotFoundException("Usuario no encontrado: " + username);
            String roles = rs.getString("ROLES");
            if (roles == null || roles.isBlank()) throw new UsernameNotFoundException("Usuario sin roles: " + username);
            int     idUsu         = rs.getInt("ID_USU");
            String  nombreUsuario = rs.getString("NOMBRE_USUARIO");
            String  password      = rs.getString("PASSWORD");
            int     idTecRaw      = rs.getInt("ID_TEC");
            Integer idTec         = rs.wasNull() ? null : idTecRaw;
            int     versionRoles  = rs.getInt("VERSION_ROLES");
            return new UsuarioPrincipal(idUsu, nombreUsuario, password,
                    RolesEfectivos.desdeTextos(Arrays.asList(roles.split(","))), idTec, versionRoles);
        }, username);
    }
}
