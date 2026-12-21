package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.RolesEfectivos;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Personas y sus roles (spec 2026-12-03 §3 y §5.5). Mantiene el invariante: {@code Tecnico.ACTIVO = 1} si y solo si la
 * persona está activa y tiene TECNICO, y la columna antigua {@code Usuario.ROL} al día para poder volver a la 1.3.1.
 */
@Repository
public class UsuariosDAO {

    /** Estado de una persona para decidir un cambio. */
    public record Estado(int idUsu, String nombre, Set<Rol> marcados, boolean activo, Integer idTec) {}

    private static final String SELECT_VISTA = """
            SELECT u.ID_USU, u.NOMBRE, u.NOMBRE_USUARIO, u.ACTIVO, u.ID_TEC, t.ES_GLASS, t.PAPEL_ESTADISTICA,
                   (SELECT GROUP_CONCAT(r.ROL) FROM Usuario_Rol r WHERE r.ID_USU = u.ID_USU) AS ROLES
            FROM Usuario u
            LEFT JOIN Tecnico t ON t.ID_TEC = u.ID_TEC
            """;

    private final JdbcTemplate jdbc;

    public UsuariosDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Las personas de Gestión › Usuarios: todas salvo los administradores, que se gestionan fuera de la aplicación. */
    public List<UsuarioVista> listar() {
        return jdbc.query(SELECT_VISTA + """
                 WHERE NOT EXISTS (SELECT 1 FROM Usuario_Rol a WHERE a.ID_USU = u.ID_USU AND a.ROL = 'ADMIN')
                 ORDER BY u.NOMBRE""", (rs, i) -> {
            int idTecRaw = rs.getInt("ID_TEC");
            Integer idTec = rs.wasNull() ? null : idTecRaw;
            Set<Rol> roles = marcados(rs.getString("ROLES"));
            // El papel solo se puede cambiar con el rol Técnico (el PUT da 422 sin él): sin el rol no se muestra.
            return new UsuarioVista(rs.getInt("ID_USU"), rs.getString("NOMBRE"), rs.getString("NOMBRE_USUARIO"),
                    textos(roles), rs.getBoolean("ACTIVO"), idTec,
                    idTec == null ? null : rs.getBoolean("ES_GLASS"),
                    idTec == null || !roles.contains(Rol.TECNICO) ? null : rs.getString("PAPEL_ESTADISTICA"), null, null,
                    false, null, null);
        });
    }

    public String papel(int idTec) {
        return jdbc.queryForObject("SELECT PAPEL_ESTADISTICA FROM Tecnico WHERE ID_TEC = ?", String.class, idTec);
    }

    public void cambiarPapel(int idTec, com.reparaciones.servidor.estadisticas.Papel papel) {
        jdbc.update("UPDATE Tecnico SET PAPEL_ESTADISTICA = ? WHERE ID_TEC = ?", papel.name(), idTec);
    }

    public Optional<Estado> estado(int idUsu) {
        return jdbc.query(SELECT_VISTA + " WHERE u.ID_USU = ?", (rs, i) -> {
            int idTecRaw = rs.getInt("ID_TEC");
            return new Estado(rs.getInt("ID_USU"), rs.getString("NOMBRE"), marcados(rs.getString("ROLES")),
                    rs.getBoolean("ACTIVO"), rs.wasNull() ? null : idTecRaw);
        }, idUsu).stream().findFirst();
    }

    /** Alta: la persona, sus roles y, si tiene TECNICO, su ficha de técnico. Contraseña ya cifrada y temporal. */
    @Transactional
    public int alta(String nombre, String nombreUsuario, String hashPassword, Set<Rol> roles) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO Usuario (NOMBRE_USUARIO, NOMBRE, ACTIVO, PASSWORD, ROL, PASSWORD_TEMPORAL)"
                            + " VALUES (?, ?, 1, ?, ?, 1)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, nombreUsuario);
            ps.setString(2, nombre);
            ps.setString(3, hashPassword);
            ps.setString(4, RolesEfectivos.haciaAntiguo(roles));
            return ps;
        }, kh);
        int idUsu = kh.getKey().intValue();
        escribirRoles(idUsu, roles);
        if (roles.contains(Rol.TECNICO)) crearFicha(idUsu, nombre);
        return idUsu;
    }

    /**
     * Cambia los roles marcados: sube VERSION_ROLES (las sesiones abiertas con los de antes tendrán que volver a
     * entrar), rellena ROL y ajusta la ficha de técnico: al dar TECNICO, se crea o se reactiva (si la persona está
     * activa); al quitarlo, se desactiva y conserva su historial.
     */
    @Transactional
    public void cambiarRoles(int idUsu, Set<Rol> roles) {
        Estado e = estado(idUsu).orElseThrow();
        jdbc.update("DELETE FROM Usuario_Rol WHERE ID_USU = ?", idUsu);
        escribirRoles(idUsu, roles);
        jdbc.update("UPDATE Usuario SET ROL = ?, VERSION_ROLES = VERSION_ROLES + 1 WHERE ID_USU = ?",
                RolesEfectivos.haciaAntiguo(roles), idUsu);
        if (roles.contains(Rol.TECNICO)) {
            if (e.idTec() == null) {
                if (e.activo()) crearFicha(idUsu, e.nombre());
            } else {
                jdbc.update("UPDATE Tecnico SET ACTIVO = ? WHERE ID_TEC = ?", e.activo() ? 1 : 0, e.idTec());
            }
        } else if (e.idTec() != null) {
            jdbc.update("UPDATE Tecnico SET ACTIVO = 0 WHERE ID_TEC = ?", e.idTec());
        }
    }

    /** Activa o desactiva a la persona y, si tiene TECNICO, también su ficha. Al activar a quien tiene TECNICO y aún no
     *  tiene ficha (se le dio el rol estando desactivado), se le crea. */
    @Transactional
    public void activar(int idUsu, boolean activo) {
        Estado e = estado(idUsu).orElseThrow();
        jdbc.update("UPDATE Usuario SET ACTIVO = ? WHERE ID_USU = ?", activo ? 1 : 0, idUsu);
        if (!e.marcados().contains(Rol.TECNICO)) return;
        if (e.idTec() != null) {
            jdbc.update("UPDATE Tecnico SET ACTIVO = ? WHERE ID_TEC = ?", activo ? 1 : 0, e.idTec());
        } else if (activo) {
            crearFicha(idUsu, e.nombre());
        }
    }

    public boolean existeNombre(String nombre) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Usuario WHERE LOWER(TRIM(NOMBRE)) = LOWER(TRIM(?))", Integer.class, nombre);
        return n != null && n > 0;
    }

    /** Borra a la persona (sus roles se van en cascada) y su ficha de técnico. Quien llama comprueba antes que no tenga
     *  historial. Su registro de actividad se queda (la FK lo pone a nulo; spec sp7b §5.6). */
    @Transactional
    public void eliminar(int idUsu, Integer idTec) {
        jdbc.update("DELETE FROM Usuario WHERE ID_USU = ?", idUsu);
        if (idTec != null) jdbc.update("DELETE FROM Tecnico WHERE ID_TEC = ?", idTec);
    }

    private void escribirRoles(int idUsu, Set<Rol> roles) {
        for (Rol r : roles) {
            jdbc.update("INSERT INTO Usuario_Rol (ID_USU, ROL) VALUES (?, ?)", idUsu, r.name());
        }
    }

    private void crearFicha(int idUsu, String nombre) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO Tecnico (NOMBRE, ACTIVO) VALUES (?, 1)", Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, nombre);
            return ps;
        }, kh);
        jdbc.update("UPDATE Usuario SET ID_TEC = ? WHERE ID_USU = ?", kh.getKey().intValue(), idUsu);
    }

    private static Set<Rol> marcados(String roles) {
        if (roles == null || roles.isBlank()) return EnumSet.noneOf(Rol.class);
        return RolesEfectivos.desdeTextos(Arrays.asList(roles.split(",")));
    }

    private static List<String> textos(Set<Rol> roles) {
        return roles.stream().map(Enum::name).toList();
    }
}
