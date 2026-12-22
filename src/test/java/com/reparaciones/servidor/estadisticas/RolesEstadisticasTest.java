package com.reparaciones.servidor.estadisticas;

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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Estadísticas: solo ADMIN, comprobado en el servidor (spec D3). En esta versión tampoco las ve quien solo tiene
 *  RENDIMIENTO (Imad, 21/12): la carga por puntos tiene su propia pantalla. */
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
class RolesEstadisticasTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;
    @MockBean EstadisticasService servicio;

    static final List<String> RUTAS = List.of("/api/estadisticas/periodos", "/api/estadisticas/dia",
            "/api/estadisticas/equipo?periodo=ult7", "/api/estadisticas/productividad?periodo=ult7", "/api/estadisticas/metodo");

    private String token(Set<Rol> roles, Integer idTec) {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "persona", "", roles, idTec, 0));
    }

    @Test void sinAdminEs403() throws Exception {
        for (String t : List.of(token(Set.of(Rol.TECNICO), 4), token(Set.of(Rol.LOGISTICA), null),
                token(Set.of(Rol.TECNICO, Rol.LOGISTICA), 4)))
            for (String r : RUTAS) mvc.perform(get(r).header("Authorization", t)).andExpect(status().isForbidden());
        verifyNoInteractions(servicio);
    }

    @Test void soloRendimientoTambienEs403() throws Exception {
        String t = token(Set.of(Rol.RENDIMIENTO), null);
        for (String r : RUTAS) mvc.perform(get(r).header("Authorization", t)).andExpect(status().isForbidden());
        verifyNoInteractions(servicio);
    }

    @Test void elAdminVeTodo() throws Exception {
        Foto f = Foto.construir(LocalDateTime.of(2026, 12, 15, 12, 0), List.of(), List.of(), Map.of(), Map.of(), Valores.v7());
        when(servicio.foto()).thenReturn(f);
        String admin = token(Set.of(Rol.ADMIN), null);
        for (String r : RUTAS) mvc.perform(get(r).header("Authorization", admin)).andExpect(status().isOk());
        mvc.perform(get("/api/estadisticas/equipo?periodo=nada").header("Authorization", admin)).andExpect(status().isNotFound());
        mvc.perform(get("/api/estadisticas/equipo?periodo=ult7&agrupacion=anio").header("Authorization", admin))
                .andExpect(status().isBadRequest());
    }
}
