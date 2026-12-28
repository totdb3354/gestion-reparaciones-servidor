package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Gestión › Usuarios es solo del ADMIN: ni el técnico ni logística (ni los dos juntos) llegan al DAO. */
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
class RolesUsuariosTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;
    @MockBean UsuariosDAO dao;
    @MockBean com.reparaciones.servidor.dao.HorarioDAO horarioDao;
    @MockBean com.reparaciones.servidor.dao.AusenciaDAO ausenciaDao;

    private String token(Set<Rol> roles, Integer idTec) {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "persona", "", roles, idTec, 0));
    }

    @Test void sinAdminEs403() throws Exception {
        for (String t : List.of(token(Set.of(Rol.TECNICO), 4), token(Set.of(Rol.LOGISTICA), null),
                token(Set.of(Rol.TECNICO, Rol.LOGISTICA), 4))) {
            mvc.perform(get("/api/usuarios").header("Authorization", t)).andExpect(status().isForbidden());
            mvc.perform(put("/api/usuarios/5/roles").header("Authorization", t)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"roles\":[\"ADMIN\"]}"))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(dao);
    }

    @Test void elAdminLista() throws Exception {
        when(dao.listar()).thenReturn(List.of());
        mvc.perform(get("/api/usuarios").header("Authorization", token(Set.of(Rol.ADMIN), null)))
                .andExpect(status().isOk());
    }
}
