package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.model.Usuario;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.RolesEfectivos;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Set;

@Repository
public class UsuarioDAO {

    private final JdbcTemplate    jdbc;
    private final PasswordEncoder passwordEncoder;

    // Usuario.ID_TEC es la FK → Tecnico. ACTIVO está solo en Tecnico.
    private static final RowMapper<Usuario> MAPPER = (rs, row) -> {
        int     idUsu         = rs.getInt("ID_USU");
        String  nombreUsuario = rs.getString("NOMBRE_USUARIO");
        String  rol           = rs.getString("ROL");
        int     idTecRaw      = rs.getInt("ID_TEC");
        Integer idTec         = rs.wasNull() ? null : idTecRaw;
        String  nombreTecnico = rs.getString("NOMBRE_TECNICO");
        boolean activo        = rs.getBoolean("ACTIVO");
        return new Usuario(idUsu, nombreUsuario, rol, idTec, nombreTecnico, activo);
    };

    public UsuarioDAO(JdbcTemplate jdbc, PasswordEncoder passwordEncoder) {
        this.jdbc            = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    public List<Usuario> getUsuariosTecnicos() {
        String sql = """
                SELECT u.ID_USU, u.NOMBRE_USUARIO, u.ROL,
                       u.ID_TEC, t.NOMBRE AS NOMBRE_TECNICO, t.ACTIVO
                FROM Usuario u
                JOIN Tecnico t ON u.ID_TEC = t.ID_TEC
                WHERE EXISTS (SELECT 1 FROM Usuario_Rol r WHERE r.ID_USU = u.ID_USU AND r.ROL = 'TECNICO')
                ORDER BY t.NOMBRE
                """;
        return jdbc.query(sql, MAPPER);
    }

    /** Alta de la pantalla de Técnicos (rol de la 1.3.1: técnico o supertécnico). Desde la 1.4.0 deja también el nombre y
     *  los roles de la persona (técnico → TECNICO; supertécnico → TECNICO + LOGISTICA), como Gestión › Usuarios. */
    @Transactional
    public void registrarTecnico(String nombreTecnico, String nombreUsuario, String password, String rol) {
        Set<Rol> roles = RolesEfectivos.desdeAntiguo(rol);
        if (roles.contains(Rol.ADMIN)) throw new IllegalArgumentException("Rol no permitido: " + rol);
        KeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO Tecnico (NOMBRE, ACTIVO) VALUES (?, 1)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, nombreTecnico);
            return ps;
        }, kh);
        int    idTec = kh.getKey().intValue();
        String hash  = passwordEncoder.encode(password);
        // La contraseña que elige el administrador queda marcada como temporal, igual que un restablecimiento
        // (spec sp7b §5.4): quien la recibe tiene que cambiarla al entrar.
        KeyHolder khUsu = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO Usuario (NOMBRE_USUARIO, NOMBRE, ACTIVO, PASSWORD, ROL, ID_TEC, PASSWORD_TEMPORAL)"
                            + " VALUES (?, ?, 1, ?, ?, ?, 1)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, nombreUsuario);
            ps.setString(2, nombreTecnico);
            ps.setString(3, hash);
            ps.setString(4, RolesEfectivos.haciaAntiguo(roles));
            ps.setInt(5, idTec);
            return ps;
        }, khUsu);
        int idUsu = khUsu.getKey().intValue();
        for (Rol r : roles) {
            jdbc.update("INSERT INTO Usuario_Rol (ID_USU, ROL) VALUES (?, ?)", idUsu, r.name());
        }
    }

    // 1.4.0: la persona (Usuario.ACTIVO) y su ficha de técnico (Tecnico.ACTIVO) van juntas.
    @Transactional
    public void activarTecnico(int idTec) {
        jdbc.update("UPDATE Tecnico SET ACTIVO = 1 WHERE ID_TEC = ?", idTec);
        jdbc.update("UPDATE Usuario SET ACTIVO = 1 WHERE ID_TEC = ?", idTec);
    }

    @Transactional
    public void desactivarTecnico(int idTec) {
        jdbc.update("UPDATE Tecnico SET ACTIVO = 0 WHERE ID_TEC = ?", idTec);
        jdbc.update("UPDATE Usuario SET ACTIVO = 0 WHERE ID_TEC = ?", idTec);
    }

    // Solo actualiza Tecnico.ES_ESTADISTICA — espejo de activar/desactivar
    public void excluirEstadisticas(int idTec) {
        jdbc.update("UPDATE Tecnico SET ES_ESTADISTICA = 0 WHERE ID_TEC = ?", idTec);
    }

    public void incluirEstadisticas(int idTec) {
        jdbc.update("UPDATE Tecnico SET ES_ESTADISTICA = 1 WHERE ID_TEC = ?", idTec);
    }

    /** Las columnas que apuntan a Tecnico.ID_TEC con FK (sql/crear_bd.sql :180-183). */
    static final List<String> REFERENCIAS_TECNICO = List.of(
            "SELECT EXISTS(SELECT 1 FROM Reparacion WHERE ID_TEC = ?)",
            "SELECT EXISTS(SELECT 1 FROM Reparacion WHERE ID_TEC_ASIGNA = ?)",
            "SELECT EXISTS(SELECT 1 FROM Reparacion WHERE ENTREGADO_POR = ?)");

    /** Las columnas que apuntan a Usuario.ID_USU con FK (sql/crear_bd.sql :130-131, :144, :160, :316, :346).
     *  Log_Actividad no está: su columna ID_USU admite nulo y eliminarTecnico deja su registro de actividad
     *  en su sitio (spec sp7b §5.6). */
    static final List<String> REFERENCIAS_USUARIO = List.of(
            "SELECT EXISTS(SELECT 1 FROM Revision WHERE EST_ID_USU = ?)",
            "SELECT EXISTS(SELECT 1 FROM Revision WHERE FUN_ID_USU = ?)",
            "SELECT EXISTS(SELECT 1 FROM Envio WHERE ID_USU = ?)",
            "SELECT EXISTS(SELECT 1 FROM Envio_Telefono WHERE ID_USU_DEVOLUCION = ?)",
            "SELECT EXISTS(SELECT 1 FROM Solicitud_Stock WHERE ID_USU = ?)",
            "SELECT EXISTS(SELECT 1 FROM Movimiento_telefono WHERE ID_USU = ?)");

    public boolean existeTecnico(int idTec) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM Tecnico WHERE ID_TEC = ?", Integer.class, idTec);
        return n != null && n > 0;
    }

    /** El usuario de un técnico, o null si el técnico no tiene fila en Usuario. */
    public Integer getIdUsuByIdTec(int idTec) {
        List<Integer> ids = jdbc.queryForList("SELECT ID_USU FROM Usuario WHERE ID_TEC = ?", Integer.class, idTec);
        return ids.isEmpty() ? null : ids.get(0);
    }

    /** true si el técnico o su usuario aparecen en cualquiera de las nueve columnas con FK hacia ellos (spec 6 §4.2):
     *  lo que haría fallar el borrado por integridad. Una consulta por referencia, parando en la primera que exista. */
    public boolean tieneReferencias(int idTec) {
        for (String sql : REFERENCIAS_TECNICO) {
            if (existe(sql, idTec)) return true;
        }
        Integer idUsu = getIdUsuByIdTec(idTec);
        if (idUsu == null) return false;
        for (String sql : REFERENCIAS_USUARIO) {
            if (existe(sql, idUsu)) return true;
        }
        return false;
    }

    /** true si el usuario (sin mirar su ficha de técnico) aparece en alguna columna con FK hacia él (1.4.0: personas sin
     *  ficha, como alguien solo de logística). */
    public boolean tieneReferenciasDeUsuario(int idUsu) {
        for (String sql : REFERENCIAS_USUARIO) {
            if (existe(sql, idUsu)) return true;
        }
        return false;
    }

    private boolean existe(String sql, int id) {
        Integer n = jdbc.queryForObject(sql, Integer.class, id);
        return n != null && n > 0;
    }

    /** Se conserva por compatibilidad: desde el sub-proyecto 6 mira todas las referencias, no solo Reparacion.ID_TEC. */
    public boolean tieneReparaciones(int idTec) {
        return tieneReferencias(idTec);
    }

    /**
     * Borra al usuario y a su técnico, y deja su registro de actividad en su sitio: la clave ajena lo pone a nulo
     * y el nombre ya está guardado en cada línea, así que la auditoría sigue siendo legible (spec sp7b §5.6).
     */
    @Transactional
    public void eliminarTecnico(int idTec, int idUsu) {
        jdbc.update("DELETE FROM Usuario WHERE ID_USU = ?", idUsu);
        jdbc.update("DELETE FROM Tecnico WHERE ID_TEC = ?", idTec);
    }

    @Transactional
    public void cambiarPassword(int idUsu, String passwordActual, String passwordNueva) {
        String hashActual;
        try {
            hashActual = jdbc.queryForObject(
                    "SELECT PASSWORD FROM Usuario WHERE ID_USU = ?", String.class, idUsu);
        } catch (org.springframework.dao.EmptyResultDataAccessException e) {
            // Mismo mensaje que contraseña incorrecta para no revelar si el usuario existe
            throw new IllegalArgumentException("Contraseña actual incorrecta.");
        }
        if (!passwordEncoder.matches(passwordActual, hashActual))
            throw new IllegalArgumentException("Contraseña actual incorrecta.");
        String hashNuevo = passwordEncoder.encode(passwordNueva);
        jdbc.update("UPDATE Usuario SET PASSWORD = ?, PASSWORD_TEMPORAL = 0 WHERE ID_USU = ?", hashNuevo, idUsu);
    }

    /**
     * Deja una contraseña entregada por el administrador y marca al usuario para que tenga que cambiarla al
     * entrar (spec sp7b §5.4). El administrador nunca fija una contraseña definitiva ajena.
     *
     * @return filas afectadas: 0 si ese usuario no existe, para que el controlador responda 404 sin entregar
     *         ni registrar nada.
     */
    public int fijarPasswordTemporal(int idUsu, String password) {
        return jdbc.update("UPDATE Usuario SET PASSWORD = ?, PASSWORD_TEMPORAL = 1 WHERE ID_USU = ?",
                passwordEncoder.encode(password), idUsu);
    }

    /** Nombre visible de la persona (Usuario.NOMBRE, 1.4.0); null si no existe. */
    public String getNombre(int idUsu) {
        List<String> n = jdbc.queryForList(
                "SELECT COALESCE(NOMBRE, NOMBRE_USUARIO) FROM Usuario WHERE ID_USU = ?", String.class, idUsu);
        return n.isEmpty() ? null : n.get(0);
    }

    /** Color de la cuenta (Usuario.COLOR, spec 2026-12-18-color-cuenta); null si no ha elegido (azul) o no existe. */
    public String getColor(int idUsu) {
        List<String> c = jdbc.queryForList("SELECT COLOR FROM Usuario WHERE ID_USU = ?", String.class, idUsu);
        return c.isEmpty() ? null : c.get(0);
    }

    /** Guarda el color de la cuenta; null = azul. Devuelve las filas tocadas. */
    public int guardarColor(int idUsu, String color) {
        return jdbc.update("UPDATE Usuario SET COLOR = ? WHERE ID_USU = ?", color, idUsu);
    }

    public boolean tienePasswordTemporal(int idUsu) {
        Boolean b = jdbc.queryForObject(
                "SELECT PASSWORD_TEMPORAL FROM Usuario WHERE ID_USU = ?", Boolean.class, idUsu);
        return Boolean.TRUE.equals(b);
    }

    public String getNombreByIdTec(int idTec) {
        return jdbc.queryForObject(
                "SELECT NOMBRE FROM Tecnico WHERE ID_TEC = ?", String.class, idTec);
    }

    public boolean existeNombreTecnico(String nombre) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Tecnico WHERE LOWER(TRIM(NOMBRE)) = LOWER(TRIM(?))",
                Integer.class, nombre);
        return n != null && n > 0;
    }

    public boolean existeNombreUsuario(String nombreUsuario) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM Usuario WHERE LOWER(TRIM(NOMBRE_USUARIO)) = LOWER(TRIM(?))",
                Integer.class, nombreUsuario);
        return n != null && n > 0;
    }
}
