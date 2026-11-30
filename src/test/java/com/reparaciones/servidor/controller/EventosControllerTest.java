package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.avisos.AvisoEscriturasTallerFilter;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
/** Spec avisos en directo §3.1: el canal exige sesión y abre un flujo asíncrono. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(UsuariosOperativosTestConfig.class)
@TestPropertySource(properties = {
        "spring.sql.init.mode=never",
        "spring.datasource.url=jdbc:mariadb://localhost:3306/reparaciones",
        "spring.datasource.hikari.initialization-fail-timeout=-1",
        "jwt.secret=secreto-solo-para-tests-de-32-caracteres-o-mas",
        "jwt.expiration=86400000",
        "springdoc.api-docs.enabled=true"
})
class EventosControllerTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;
    @Autowired AvisoEscriturasTallerFilter filtro;
    @Autowired EventosController controlador;

    private String tecnico() {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(42, "tecnico_j", "", "TECNICO", 7));
    }

    @Test void conSesionAbreElFlujo() throws Exception {
        mvc.perform(get("/api/eventos").header("Authorization", tecnico()))
                .andExpect(request().asyncStarted());
    }

    /** Las cabeceras de un ResponseEntity<SseEmitter> no llegan a la respuesta de MockMvc hasta el primer evento
     *  (Tomcat las manda en esa primera escritura), así que se comprueban sobre la entidad del controlador. */
    @Test void lasCabecerasEvitanElBufferDeNginx() {
        var r = controlador.eventos();
        assertEquals("no", r.getHeaders().getFirst("X-Accel-Buffering"));
        assertEquals("no-cache", r.getHeaders().getCacheControl());
    }

    @Test void sinSesionNoEntra() throws Exception {
        mvc.perform(get("/api/eventos")).andExpect(status().isForbidden());
        mvc.perform(get("/api/eventos").header("Authorization", "Bearer no-vale")).andExpect(status().isUnauthorized());
    }

    @Test void elFiltroDeEscriturasEstaRegistrado() {
        assertNotNull(filtro);
    }
}
