package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.pedidos.FilasDAO;
import com.reparaciones.servidor.pedidos.VistaFilas;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.ventas.VentasDAO;
import com.reparaciones.servidor.ventas.Volcador;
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
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Ventas · Simulador fase 2: LOGISTICA (y el ADMIN, que la incluye); el TECNICO recibe 403 sin llegar al DAO. */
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
class RolesVentasTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;
    @MockBean VentasDAO dao;
    @MockBean FilasDAO filasDao;
    @MockBean VistaFilas vista;
    @MockBean Volcador volcador;

    private String tecnico()   { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "tecnico2", "", "TECNICO", 4)); }
    private String logistica() { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(7, "tecnico1", "", "SUPERTECNICO", 3)); }
    private String admin()     { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null)); }

    @Test void elTecnicoRecibe403SinLlegarAlDao() throws Exception {
        mvc.perform(get("/api/ventas/simulador/pedidos").header("Authorization", tecnico())).andExpect(status().isForbidden());
        mvc.perform(put("/api/ventas/simulador/lineas/7/ok").header("Authorization", tecnico())
                .contentType(MediaType.APPLICATION_JSON).content("{\"ok\":true}")).andExpect(status().isForbidden());
        verifyNoInteractions(dao, filasDao, volcador);
    }

    @Test void logisticaYAdminVenLaLista() throws Exception {
        when(dao.abiertos(anyInt(), anyBoolean(), any())).thenReturn(new VentasDAO.Abiertos(List.of(), Map.of(), Map.of()));
        when(volcador.estado()).thenReturn(new Volcador.Estado(null, null, null, 0));
        for (String token : List.of(logistica(), admin()))
            mvc.perform(get("/api/ventas/simulador/pedidos").header("Authorization", token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.estado.escribir").value(false))
                    .andExpect(jsonPath("$.pedidos").isArray());
    }

    @Test void conLaFase2ApagadaUnaEscrituraEs409() throws Exception {
        mvc.perform(put("/api/ventas/simulador/lineas/7/ok").header("Authorization", logistica())
                .contentType(MediaType.APPLICATION_JSON).content("{\"ok\":true}")).andExpect(status().isConflict());
        verifyNoInteractions(dao);
    }
}
