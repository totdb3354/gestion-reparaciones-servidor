package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.UsuarioDAO;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Gestión › Usuarios para RENDIMIENTO (spec 2026-12-17-carga-por-puntos §9.2 y §11.4): ve la lista, y nada más de
 *  /api/usuarios/** salvo el horario y los días que no viene. La lista dice quién no viene hoy y su próximo tramo (§17). */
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
class UsuariosRendimientoTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;
    @MockBean UsuariosDAO usuariosDao;
    @MockBean HorarioDAO horarioDao;
    @MockBean AusenciaDAO ausenciaDao;
    @MockBean CalendarioLaboral calendario;
    @MockBean LogDAO logDao;
    @MockBean RendimientoService rendimiento;
    @MockBean UsuarioDAO usuarioDao;
    @MockBean ReparacionDAO reparacionDao;

    static final LocalDate HOY = LocalDate.of(2026, 12, 18);   // viernes

    private String token(Set<Rol> roles) {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", roles, null, 0));
    }

    @BeforeEach void montar() {
        when(rendimiento.hoy()).thenReturn(HOY);
        when(calendario.festivos()).thenReturn(Set.of(LocalDate.of(2026, 12, 25), LocalDate.of(2027, 1, 1)));
    }

    private static UsuarioVista tecnico(int idUsu, String nombre, int idTec) {
        return new UsuarioVista(idUsu, nombre, "tecnico" + idUsu, List.of("TECNICO"), true, idTec, false, false, "TALLER",
                null, null, false, null, null);
    }

    @Test void rendimientoVeLaListaPeroNadaMas() throws Exception {
        when(usuariosDao.listar()).thenReturn(List.of());
        String t = token(Set.of(Rol.RENDIMIENTO));
        mvc.perform(get("/api/usuarios").header("Authorization", t)).andExpect(status().isOk());
        mvc.perform(put("/api/usuarios/5/roles").header("Authorization", t).contentType(MediaType.APPLICATION_JSON)
                .content("{\"roles\":[\"TECNICO\"]}")).andExpect(status().isForbidden());
        mvc.perform(put("/api/usuarios/5/papel-estadistica").header("Authorization", t).contentType(MediaType.APPLICATION_JSON)
                .content("{\"papel\":\"APOYO\"}")).andExpect(status().isForbidden());
        mvc.perform(patch("/api/usuarios/5/desactivar").header("Authorization", t)).andExpect(status().isForbidden());
        mvc.perform(delete("/api/usuarios/5").header("Authorization", t)).andExpect(status().isForbidden());
    }

    @Test void elRestoDeUsuariosSigueSiendoSoloDelAdmin() throws Exception {
        String t = token(Set.of(Rol.RENDIMIENTO));
        mvc.perform(post("/api/usuarios").header("Authorization", t).contentType(MediaType.APPLICATION_JSON)
                .content("{\"nombre\":\"Persona C\",\"nombreUsuario\":\"personac\",\"roles\":[\"TECNICO\"]}"))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/api/usuarios/5/activar").header("Authorization", t)).andExpect(status().isForbidden());
        mvc.perform(get("/api/usuarios/5/tiene-historial").header("Authorization", t)).andExpect(status().isForbidden());
        mvc.perform(post("/api/usuarios/5/password-temporal").header("Authorization", t)).andExpect(status().isForbidden());
        mvc.perform(get("/api/usuarios/tecnicos").header("Authorization", t)).andExpect(status().isForbidden());
        verify(usuariosDao, never()).estado(anyInt());
        verifyNoInteractions(usuarioDao, reparacionDao, logDao);
    }

    @Test void laListaDiceQuienNoVieneHoyYSuProximoTramo() throws Exception {
        when(rendimiento.hoy()).thenReturn(LocalDate.of(2026, 12, 18));
        when(usuariosDao.listar()).thenReturn(List.of(tecnico(11, "Técnico A", 21), tecnico(12, "Técnico B", 22)));
        when(ausenciaDao.entre(any(), any())).thenReturn(Map.of(
                21, Set.of(LocalDate.of(2026, 12, 18)),
                22, Set.of(LocalDate.of(2026, 12, 22), LocalDate.of(2026, 12, 23))));
        mvc.perform(get("/api/usuarios").header("Authorization", token(Set.of(Rol.ADMIN))))
                .andExpect(jsonPath("$[0].ausenteHoy").value(true))
                .andExpect(jsonPath("$[1].ausenteHoy").value(false))
                .andExpect(jsonPath("$[1].ausenciaDesde").value("2026-12-22"))
                .andExpect(jsonPath("$[1].ausenciaHasta").value("2026-12-23"));
    }

    @Test void quienYaNoEsTecnicoNoSaleAusenteAunqueConserveLaFicha() throws Exception {
        UsuarioVista exTecnico = new UsuarioVista(13, "Persona C", "personac", List.of("LOGISTICA"), true, 23, false, false,
                "TALLER", null, null, false, null, null);
        when(usuariosDao.listar()).thenReturn(List.of(exTecnico));
        when(ausenciaDao.entre(any(), any())).thenReturn(Map.of(23, Set.of(HOY)));
        mvc.perform(get("/api/usuarios").header("Authorization", token(Set.of(Rol.ADMIN))))
                .andExpect(jsonPath("$[0].ausenteHoy").value(false))
                .andExpect(jsonPath("$[0].ausenciaDesde").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test void siFallanLasAusenciasLaListaSaleIgual() throws Exception {
        when(usuariosDao.listar()).thenReturn(List.of(tecnico(11, "Técnico A", 21)));
        when(ausenciaDao.entre(any(), any())).thenThrow(new RuntimeException("sin base"));
        mvc.perform(get("/api/usuarios").header("Authorization", token(Set.of(Rol.ADMIN))))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].ausenteHoy").value(false));
    }
}
