package com.reparaciones.servidor.config;

import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;

/**
 * Nulabilidad de las propiedades de Rendimiento que son un {@code $ref} a otro esquema (como
 * {@link EstadisticasOpenApiConfig} para Estadísticas): swagger-core pierde el {@code @Schema(nullable = true)} de
 * la propiedad o lo pasa al componente referenciado, según qué esquema resuelva primero. Aquí el componente queda sin
 * {@code nullable} (la pestaña Objetivos lo usa sin nulos) y la propiedad pasa a {@code allOf:[{$ref}] + nullable:true}.
 */
@Configuration
public class RendimientoOpenApiConfig {

    /** Esquema → propiedades que son un {@code $ref} y admiten null. */
    public static final Map<String, List<String>> REFERENCIAS_NULABLES = Map.of(
            "VistaTecnicos", List.of("parametros"));   // los parámetros con que se calculó el mes (null si no los tiene)

    @Bean
    OpenApiCustomizer nulabilidadRendimiento() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) return;
            Map<String, Schema> esquemas = openApi.getComponents().getSchemas();
            REFERENCIAS_NULABLES.forEach((clave, nulables) -> {
                Schema<?> esquema = esquemas.get(clave);
                if (esquema == null || esquema.getProperties() == null)
                    throw new IllegalStateException("REFERENCIAS_NULABLES: el esquema " + clave + " no existe o no tiene propiedades");
                Map<String, Schema> propiedades = esquema.getProperties();
                for (String nombre : nulables) {
                    Schema<?> propiedad = propiedades.get(nombre);
                    if (propiedad == null || propiedad.get$ref() == null)
                        throw new IllegalStateException("REFERENCIAS_NULABLES: " + clave + "." + nombre
                                + (propiedad == null ? " no existe" : " no es una referencia a otro esquema"));
                    String ref = propiedad.get$ref();
                    Schema<?> componente = esquemas.get(ref.substring(ref.lastIndexOf('/') + 1));
                    if (componente != null) componente.setNullable(null);
                    ComposedSchema envuelta = new ComposedSchema();
                    envuelta.addAllOfItem(new Schema<>().$ref(ref));
                    envuelta.setNullable(true);
                    propiedades.put(nombre, envuelta);
                }
            });
        };
    }
}
