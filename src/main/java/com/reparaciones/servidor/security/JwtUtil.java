package com.reparaciones.servidor.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

@Component
public class JwtUtil {

    private final SecretKey key;
    private final long      expiration;

    public JwtUtil(@Value("${jwt.secret}") String secret,
                   @Value("${jwt.expiration}") long expiration) {
        this.key        = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expiration = expiration;
    }

    /** Claims de la 1.4.0: {@code roles} (efectivos), {@code vr} (versión de los roles, para cerrar la sesión si
     *  cambian) y {@code rol} (equivalente de la 1.3.1, para que el token valga si hay que volver a ella). */
    public String generateToken(UsuarioPrincipal principal) {
        var builder = Jwts.builder()
                .subject(principal.getUsername())
                .claim("idUsu", principal.getIdUsu())
                .claim("roles", principal.getRoles().stream().map(Enum::name).toList())
                .claim("vr",    principal.getVersionRoles())
                .claim("rol",   principal.getRolAntiguo())
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(key);
        if (principal.getIdTec() != null) {
            builder.claim("idTec", principal.getIdTec());
        }
        return builder.compact();
    }

    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public boolean isValid(String token) {
        try {
            parseToken(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            return false;
        }
    }
}
