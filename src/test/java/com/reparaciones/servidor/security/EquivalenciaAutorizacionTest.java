package com.reparaciones.servidor.security;

import org.junit.jupiter.api.Test;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.security.access.prepost.PreAuthorize;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Roles que se suman (spec 2026-12-03 §7.1): para los usuarios de la 1.3.1 la autorización no cambia, salvo que el
 * ADMIN gana lo que antes era del SUPERTECNICO (porque ahora incluye LOGISTICA, D5).
 *
 * {@code autorizacion-1.3.1.txt} es la instantánea de las {@code @PreAuthorize} de la 1.3.1 (método o, si no tiene,
 * la de su clase), una línea por método público de controlador: {@code firma<TAB>expresión}. Cada expresión antigua
 * se evalúa con el rol único de entonces y la actual con los roles efectivos equivalentes.
 */
public class EquivalenciaAutorizacionTest {

    private static final Path INSTANTANEA = Path.of("src/test/resources/autorizacion-1.3.1.txt");
    private static final List<String> ROLES_ANTIGUOS = List.of("TECNICO", "SUPERTECNICO", "ADMIN");

    /** Raíz de la expresión: solo lo que usan las {@code @PreAuthorize} del servidor. */
    public static final class Raiz {
        private final Set<String> roles;
        public Raiz(Set<String> roles) { this.roles = roles; }
        public boolean hasRole(String r) { return roles.contains(r); }
        public boolean hasAnyRole(String... rs) { return Arrays.stream(rs).anyMatch(roles::contains); }
        public boolean isAuthenticated() { return true; }
    }

    static String firma(Method m) {
        return m.getDeclaringClass().getName() + "#" + m.getName() + "("
                + Arrays.stream(m.getParameterTypes()).map(Class::getSimpleName).collect(Collectors.joining(",")) + ")";
    }

    private static boolean evaluar(String expresion, Set<String> roles) {
        var ctx = new StandardEvaluationContext(new Raiz(roles));
        Boolean r = new SpelExpressionParser().parseExpression(expresion).getValue(ctx, Boolean.class);
        return Boolean.TRUE.equals(r);
    }

    private static Set<String> efectivosDe(String rolAntiguo) {
        return RolesEfectivos.efectivos(RolesEfectivos.desdeAntiguo(rolAntiguo)).stream()
                .map(Enum::name).collect(Collectors.toSet());
    }

    private static String expresionActual(String firma) throws ClassNotFoundException {
        String clase = firma.substring(0, firma.indexOf('#'));
        Class<?> c = Class.forName(clase);
        for (Method m : c.getDeclaredMethods()) {
            if (firma(m).equals(firma)) {
                PreAuthorize p = m.getAnnotation(PreAuthorize.class);
                if (p == null) p = c.getAnnotation(PreAuthorize.class);
                return p == null ? null : p.value();
            }
        }
        return null;
    }

    @Test
    void paraLosUsuariosDeAntesNadaCambiaSalvoLoQueGanaElAdmin() throws Exception {
        List<String> lineas = Files.readAllLines(INSTANTANEA, StandardCharsets.UTF_8);
        assertTrue(lineas.size() > 100, "instantánea incompleta: " + lineas.size());
        List<String> fallos = new ArrayList<>();
        int ganaAdmin = 0;
        for (String linea : lineas) {
            String[] partes = linea.split("\t", 2);
            String firma = partes[0];
            String antigua = partes[1];
            String actual = expresionActual(firma);
            if (actual == null) {
                fallos.add(firma + ": ya no existe o perdió su @PreAuthorize");
                continue;
            }
            boolean superAntes = evaluar(antigua, Set.of("SUPERTECNICO"));
            for (String rol : ROLES_ANTIGUOS) {
                boolean antes = evaluar(antigua, Set.of(rol));
                boolean ahora = evaluar(actual, efectivosDe(rol));
                if (antes == ahora) continue;
                if (rol.equals("ADMIN") && !antes && ahora && superAntes) {
                    ganaAdmin++;
                    continue;
                }
                fallos.add(firma + " [" + rol + "] antes=" + antes + " ahora=" + ahora
                        + " | «" + antigua + "» → «" + actual + "»");
            }
        }
        if (!fallos.isEmpty()) fail("Cambios de autorización no permitidos:\n" + String.join("\n", fallos));
        System.out.println("Rutas que gana el ADMIN (antes solo SUPERTECNICO): " + ganaAdmin);
    }

    @Test
    void ningunaAutorizacionNombraAlSupertecnico() throws Exception {
        List<String> malas = new ArrayList<>();
        for (String linea : Files.readAllLines(INSTANTANEA, StandardCharsets.UTF_8)) {
            String firma = linea.split("\t", 2)[0];
            String actual = expresionActual(firma);
            if (actual != null && actual.contains("SUPERTECNICO")) malas.add(firma + ": " + actual);
        }
        assertTrue(malas.isEmpty(), "Quedan comprobaciones con SUPERTECNICO:\n" + String.join("\n", malas));
    }

    /** SUPERTECNICO ya no es un rol: solo puede aparecer como texto en la traducción de la 1.3.1. */
    @Test
    void elCodigoNoUsaElLiteralSupertecnico() throws IOException {
        List<String> malas;
        try (Stream<Path> ficheros = Files.walk(Path.of("src/main/java"))) {
            malas = ficheros.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> !p.getFileName().toString().equals("RolesEfectivos.java"))
                    .filter(p -> {
                        try {
                            return Files.readString(p, StandardCharsets.UTF_8).contains("\"SUPERTECNICO\"")
                                    || Files.readString(p, StandardCharsets.UTF_8).contains("'SUPERTECNICO'");
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    })
                    .map(Path::toString).toList();
        }
        assertTrue(malas.isEmpty(), "Ficheros con el literal SUPERTECNICO:\n" + String.join("\n", malas));
    }
}
