package com.reparaciones.servidor.posventa;

import com.reparaciones.servidor.security.EquivalenciaAutorizacionTest;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.RolesEfectivos;
import org.junit.jupiter.api.Test;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/** Las rutas de Incidencias (1.6.0): LOGISTICA y ADMIN sí, TECNICO no; y ninguna escribe. */
class IncidenciasAutorizacionTest {

    private static boolean puedeConRoles(Set<String> roles) {
        String expr = IncidenciasController.class.getAnnotation(PreAuthorize.class).value();
        var ctx = new StandardEvaluationContext(new EquivalenciaAutorizacionTest.Raiz(roles));
        return Boolean.TRUE.equals(new SpelExpressionParser().parseExpression(expr).getValue(ctx, Boolean.class));
    }

    private static boolean puede(String rolAntiguo) {
        return puedeConRoles(RolesEfectivos.efectivos(RolesEfectivos.desdeAntiguo(rolAntiguo)).stream()
                .map(Enum::name).collect(Collectors.toSet()));
    }

    @Test void soloLogisticaYAdmin() {
        assertTrue(puede("SUPERTECNICO"));
        assertTrue(puede("ADMIN"));
        assertFalse(puede("TECNICO"));
    }

    @Test void logisticaSolaPuede() {
        assertTrue(puedeConRoles(RolesEfectivos.efectivos(Set.of(Rol.LOGISTICA)).stream()
                .map(Enum::name).collect(Collectors.toSet())));
    }

    @Test void ningunMetodoTieneSuPropiaAutorizacionNiEscribe() {
        for (Method m : IncidenciasController.class.getDeclaredMethods()) {
            if (!Modifier.isPublic(m.getModifiers())) continue;
            assertNull(m.getAnnotation(PreAuthorize.class), m.getName() + " no debe tapar la de la clase");
            assertNotNull(m.getAnnotation(GetMapping.class), m.getName() + " solo GET");
        }
    }
}
