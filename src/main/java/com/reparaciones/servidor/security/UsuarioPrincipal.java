package com.reparaciones.servidor.security;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Usuario de la petición. Lleva sus roles marcados y, de ellos, los efectivos ({@link RolesEfectivos}): una autoridad
 * {@code ROLE_<rol>} por cada efectivo, así que {@code hasRole}/{@code hasAnyRole} deciden sobre la suma de sus roles
 * (spec 2026-12-03 roles que se suman).
 */
public class UsuarioPrincipal implements UserDetails {

    private final int idUsu;
    private final String nombreUsuario;
    private final String password;
    private final Set<Rol> marcados;
    private final Set<Rol> efectivos;
    private final Integer idTec;
    private final int versionRoles;

    public UsuarioPrincipal(int idUsu, String nombreUsuario, String password, Set<Rol> marcados, Integer idTec,
                            int versionRoles) {
        this.idUsu         = idUsu;
        this.nombreUsuario = nombreUsuario;
        this.password      = password;
        this.marcados      = Collections.unmodifiableSet(marcados.isEmpty() ? EnumSet.noneOf(Rol.class) : EnumSet.copyOf(marcados));
        this.efectivos     = RolesEfectivos.efectivos(this.marcados);
        this.idTec         = idTec;
        this.versionRoles  = versionRoles;
    }

    /** Con el rol único de la 1.3.1 (TECNICO, SUPERTECNICO o ADMIN), traducido a sus roles marcados; versión 0.
     *  Lo usan las pruebas, que así siguen comprobando que para los usuarios de antes nada cambia. */
    public UsuarioPrincipal(int idUsu, String nombreUsuario, String password, String rolAntiguo, Integer idTec) {
        this(idUsu, nombreUsuario, password, RolesEfectivos.desdeAntiguo(rolAntiguo), idTec, 0);
    }

    public int      getIdUsu()        { return idUsu; }
    public Integer  getIdTec()        { return idTec; }
    public int      getVersionRoles() { return versionRoles; }
    /** Los roles que tiene marcados (lo que se guarda en Usuario_Rol). */
    public Set<Rol> getMarcados()     { return marcados; }
    /** Los roles con los que se decide (marcados + LOGISTICA y RENDIMIENTO si es ADMIN). */
    public Set<Rol> getRoles()        { return efectivos; }
    public boolean  tiene(Rol rol)    { return efectivos.contains(rol); }
    /** Equivalente en el rol único de la 1.3.1: claim «rol» del token y respuesta del login, para poder volver atrás. */
    public String   getRolAntiguo()   { return RolesEfectivos.haciaAntiguo(marcados); }

    @Override public String  getUsername()               { return nombreUsuario; }
    @Override public String  getPassword()               { return password; }
    @Override public boolean isEnabled()                 { return true; }
    @Override public boolean isAccountNonExpired()       { return true; }
    @Override public boolean isAccountNonLocked()        { return true; }
    @Override public boolean isCredentialsNonExpired()   { return true; }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return efectivos.stream().map(r -> new SimpleGrantedAuthority("ROLE_" + r.name())).toList();
    }
}
