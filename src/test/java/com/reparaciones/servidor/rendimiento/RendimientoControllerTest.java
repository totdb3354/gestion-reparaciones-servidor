package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.dao.AusenciaDAO;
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

import java.util.List;
import java.util.Set;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /api/rendimiento con la cadena de seguridad real: solo RENDIMIENTO (y el ADMIN, que lo incluye). */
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
class RendimientoControllerTest {

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    @MockBean RendimientoService rendimiento;

    private String tecnico()      { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "tecnico_n", "", "TECNICO", 4)); }
    private String supertecnico() { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(7, "tecnico_f", "", "SUPERTECNICO", 3)); }
    private String admin()        { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null)); }
    private String logistica()    {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(10, "logistica_l", "", Set.of(Rol.LOGISTICA), null, 0));
    }
    private String rendimiento()  {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(9, "rendimiento_r", "", Set.of(Rol.RENDIMIENTO), null, 0));
    }

    @Test void soloRendimientoYAdmin() throws Exception {
        when(rendimiento.vistaTecnicos()).thenReturn(new VistaTecnicos(java.time.LocalDate.of(2026, 12, 15), null,
                new VistaTecnicos.Produccion(0, 0, 0, 0, 0, 0), null, null, null, null, null, null, List.of(), null, List.of()));
        mvc.perform(get("/api/rendimiento/tecnicos").header("Authorization", tecnico())).andExpect(status().isForbidden());
        mvc.perform(get("/api/rendimiento/tecnicos").header("Authorization", supertecnico())).andExpect(status().isForbidden());
        mvc.perform(get("/api/rendimiento/tecnicos").header("Authorization", admin())).andExpect(status().isOk());
        mvc.perform(get("/api/rendimiento/tecnicos").header("Authorization", rendimiento()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hasta").value("2026-12-15"));
    }

    @Test void elPutPasaQuienLoHace() throws Exception {
        mvc.perform(put("/api/rendimiento/puntos-fila").header("Authorization", rendimiento())
                        .contentType("application/json").content("[{\"clave\":\"otro\",\"puntos\":null}]"))
                .andExpect(status().isNoContent());
        verify(rendimiento).cambiarPuntos(List.of(new VistasRendimiento.CambioValor("otro", null)), 9);
    }

    @Test void ritmoSoloParaRendimientoYElMensajeDel422() throws Exception {
        var desde = java.time.LocalDate.of(2026, 11, 1);
        var hasta = java.time.LocalDate.of(2026, 11, 30);
        when(rendimiento.ritmo(desde, hasta, true)).thenReturn(List.of(
                new VistasRendimiento.RitmoTecnico(1, "Técnico A", "APOYO", 16.0, 1.0, 0, 0)));
        mvc.perform(get("/api/rendimiento/ritmo?desde=2026-11-01&hasta=2026-11-30&v7=true").header("Authorization", tecnico()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/rendimiento/ritmo?desde=2026-11-01&hasta=2026-11-30&v7=true").header("Authorization", rendimiento()))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].papel").value("APOYO")).andExpect(jsonPath("$[0].puntos").value(16.0));
        when(rendimiento.ritmo(hasta, desde, false)).thenThrow(new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY, "Rango de 1 a 400 días."));
        var res = mvc.perform(get("/api/rendimiento/ritmo?desde=2026-11-30&hasta=2026-11-01").header("Authorization", admin()))
                .andExpect(status().isUnprocessableEntity()).andReturn().getResponse();
        org.junit.jupiter.api.Assertions.assertEquals("Rango de 1 a 400 días.", res.getErrorMessage());
    }

    @Test void escalaDeGlassSoloParaRendimiento() throws Exception {
        var desde = java.time.LocalDate.of(2026, 11, 1);
        var hasta = java.time.LocalDate.of(2026, 11, 30);
        when(rendimiento.escalaGlass(desde, hasta, true)).thenReturn(new VistasRendimiento.EscalaGlass(16.4, 15.1, 20, 8, null));
        mvc.perform(get("/api/rendimiento/escala-glass?desde=2026-11-01&hasta=2026-11-30&v7=true").header("Authorization", rendimiento()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.r").value(16.4)).andExpect(jsonPath("$.diasG").value(8));
        mvc.perform(get("/api/rendimiento/escala-glass?desde=2026-11-01&hasta=2026-11-30&v7=true").header("Authorization", logistica()))
                .andExpect(status().isForbidden());
    }
}
