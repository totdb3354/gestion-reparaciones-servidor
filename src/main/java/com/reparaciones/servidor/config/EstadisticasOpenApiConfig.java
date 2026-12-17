package com.reparaciones.servidor.config;

import com.reparaciones.servidor.estadisticas.Vistas;
import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;

/**
 * Nulabilidad de los esquemas de Estadísticas ({@code Est*} y {@code KpiEstadisticas}).
 *
 * <p>swagger-core aplica {@code @Schema(nullable = true)} de una propiedad que es un {@code $ref} al
 * <em>componente</em> referenciado, no a la propiedad: KpiEstadisticas, EstPeriodo y EstObjetivo salían
 * {@code nullable} y openapi-typescript los tipaba {@code X | null} en todas partes. Este customizer
 * quita ese {@code nullable} de esos tres componentes y envuelve solo las propiedades listadas en
 * {@link Vistas#REFERENCIAS_NULABLES} como {@code allOf:[{$ref}] + nullable:true}.
 *
 * <p>Acotado a esos esquemas: DiaHorario, DetalleAviso, DestinoPedido y demás de otros módulos conservan
 * su contrato actual, del que depende el código de la web.
 */
@Configuration
public class EstadisticasOpenApiConfig {

    private static boolean esDeEstadisticas(String nombre) {
        return nombre.matches("Est[A-Z].*") || nombre.equals("KpiEstadisticas");
    }

    @Bean
    OpenApiCustomizer nulabilidadEstadisticas() {
        return openApi -> {
            if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) return;
            Map<String, Schema> esquemas = openApi.getComponents().getSchemas();
            for (String clave : Vistas.REFERENCIAS_NULABLES.keySet()) {
                if (esquemas.get(clave) == null) {
                    throw new IllegalStateException("REFERENCIAS_NULABLES: el esquema " + clave + " no existe");
                }
            }
            for (Map.Entry<String, Schema> e : esquemas.entrySet()) {
                if (!esDeEstadisticas(e.getKey())) continue;
                Schema<?> esquema = e.getValue();
                esquema.setNullable(null);
                List<String> nulables = Vistas.REFERENCIAS_NULABLES.getOrDefault(e.getKey(), List.of());
                Map<String, Schema> propiedades = esquema.getProperties();
                if (propiedades == null) {
                    if (nulables.isEmpty()) continue;
                    throw new IllegalStateException("REFERENCIAS_NULABLES: " + e.getKey() + " no tiene propiedades");
                }
                for (String nombre : nulables) {
                    Schema<?> propiedad = propiedades.get(nombre);
                    if (propiedad == null || propiedad.get$ref() == null) {
                        throw new IllegalStateException("REFERENCIAS_NULABLES: " + e.getKey() + "." + nombre
                                + (propiedad == null ? " no existe" : " no es una referencia a otro esquema"));
                    }
                    ComposedSchema envuelta = new ComposedSchema();
                    envuelta.addAllOfItem(new Schema<>().$ref(propiedad.get$ref()));
                    envuelta.setNullable(true);
                    propiedades.put(nombre, envuelta);
                }
            }
        };
    }
}
