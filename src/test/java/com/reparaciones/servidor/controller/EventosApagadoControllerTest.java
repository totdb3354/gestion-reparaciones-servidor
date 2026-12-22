package com.reparaciones.servidor.controller;

import org.springframework.boot.test.mock.mockito.MockBean;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Spec avisos en directo §3.1: con el interruptor apagado el canal responde 204. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(UsuariosOperativosTestConfig.class)
@TestPropertySource(properties = {
        "spring.sql.init.mode=never",
        "spring.datasource.url=jdbc:mariadb://localhost:3306/reparaciones",
        "spring.datasource.hikari.initialization-fail-timeout=-1",
        "jwt.secret=secreto-solo-para-tests-de-32-caracteres-o-mas",
        "jwt.expiration=86400000",
        "avisos.en-directo.activo=false",
        "springdoc.api-docs.enabled=true"
})
class EventosApagadoControllerTest {

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    private String tecnico() {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(42, "tecnico_j", "", "TECNICO", 7));
    }

    @Test void apagadoRespondeSinContenido() throws Exception {
        mvc.perform(get("/api/eventos").header("Authorization", tecnico()))
                .andExpect(status().isNoContent());
    }
}
