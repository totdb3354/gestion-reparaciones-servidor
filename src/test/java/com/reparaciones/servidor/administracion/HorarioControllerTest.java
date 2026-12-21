package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** /api/usuarios/{idUsu}/horario (1.11.0): ADMIN y, desde la carga por puntos, RENDIMIENTO; leer, guardar (crear o sustituir) y borrar periodos, con su log. */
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
class HorarioControllerTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;
    @MockBean UsuariosDAO usuariosDao;
    @MockBean HorarioDAO horarioDao;
    @MockBean LogDAO logDao;
    @MockBean AusenciaDAO ausenciaDao;
    @MockBean EstadisticasService estadisticas;

    private static final LocalDate SEP = LocalDate.of(2026, 9, 1);
    private static final String CUERPO_MANANA = """
            {"taller":false,"dias":[{"dia":1,"entrada":"08:30","salida":"14:30"},{"dia":2,"entrada":"08:30","salida":"14:30"}]}""";

    private String token(Set<Rol> roles) {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", roles, null, 0));
    }
    private String admin() { return token(Set.of(Rol.ADMIN)); }

    private void tecnico(int idUsu, Integer idTec, Set<Rol> roles) {
        when(usuariosDao.estado(idUsu)).thenReturn(Optional.of(new UsuariosDAO.Estado(idUsu, "Técnico 3", roles, true, idTec)));
    }
    private static Horario manana() {
        Map<DayOfWeek, Horario.Franja> m = new java.util.EnumMap<>(DayOfWeek.class);
        for (int d = 1; d <= 5; d++) m.put(DayOfWeek.of(d), new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30)));
        return new Horario(m, true);
    }

    @Test void sinAdminEs403YNoTocaNada() throws Exception {
        for (String t : List.of(token(Set.of(Rol.TECNICO)), token(Set.of(Rol.LOGISTICA)), token(Set.of(Rol.TECNICO, Rol.LOGISTICA)))) {
            mvc.perform(get("/api/usuarios/5/horario").header("Authorization", t)).andExpect(status().isForbidden());
            mvc.perform(put("/api/usuarios/5/horario/2026-09-01").header("Authorization", t)
                    .contentType(MediaType.APPLICATION_JSON).content(CUERPO_MANANA)).andExpect(status().isForbidden());
            mvc.perform(delete("/api/usuarios/5/horario/2026-09-01").header("Authorization", t)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(horarioDao, logDao);
    }

    @Test void rendimientoTambienVeYCambiaElHorario() throws Exception {
        tecnico(5, 21, Set.of(Rol.TECNICO));
        when(horarioDao.periodos(21)).thenReturn(new Periodos(List.of()));
        mvc.perform(get("/api/usuarios/5/horario").header("Authorization", token(Set.of(Rol.RENDIMIENTO)))).andExpect(status().isOk());
    }

    @Test void rendimientoGuardaYBorraUnPeriodoConSuLog() throws Exception {
        tecnico(5, 21, Set.of(Rol.TECNICO));
        when(horarioDao.periodos(21)).thenReturn(new Periodos(List.of(new Periodos.Periodo(SEP, manana()))));
        when(horarioDao.borrar(21, SEP)).thenReturn(true);
        String t = token(Set.of(Rol.RENDIMIENTO));
        mvc.perform(put("/api/usuarios/5/horario/2026-11-01").header("Authorization", t)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"taller\":true,\"dias\":null}"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/usuarios/5/horario/2026-09-01").header("Authorization", t)).andExpect(status().isNoContent());
        verify(horarioDao).guardar(21, LocalDate.of(2026, 11, 1), null);
        verify(horarioDao).borrar(21, SEP);
        verify(logDao).insertar(eq(1), eq("CAMBIAR_HORARIO"), anyString());
        verify(logDao).insertar(eq(1), eq("BORRAR_HORARIO"), anyString());
    }

    @Test void leeLosPeriodosDelMasNuevoAlMasViejoConSuHasta() throws Exception {
        tecnico(5, 21, Set.of(Rol.TECNICO));
        when(horarioDao.periodos(21)).thenReturn(new Periodos(List.of(
                new Periodos.Periodo(SEP, manana()), new Periodos.Periodo(LocalDate.of(2026, 11, 1), Horario.TALLER))));
        mvc.perform(get("/api/usuarios/5/horario").header("Authorization", admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].desde").value("2026-11-01"))
                .andExpect(jsonPath("$[0].hasta").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$[0].taller").value(true))
                .andExpect(jsonPath("$[0].dias.length()").value(0))
                .andExpect(jsonPath("$[1].desde").value("2026-09-01"))
                .andExpect(jsonPath("$[1].hasta").value("2026-10-31"))
                .andExpect(jsonPath("$[1].dias[0].dia").value(1))
                .andExpect(jsonPath("$[1].dias[0].entrada").value("08:30"))
                .andExpect(jsonPath("$[1].dias[0].salida").value("14:30"));
    }

    @Test void sinFichaDeTecnicoLeeUnaListaVacia() throws Exception {
        tecnico(6, null, Set.of(Rol.LOGISTICA));
        mvc.perform(get("/api/usuarios/6/horario").header("Authorization", admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        verifyNoInteractions(horarioDao);
    }

    @Test void guardaUnPeriodoPropioYLoApuntaEnElLog() throws Exception {
        tecnico(5, 21, Set.of(Rol.TECNICO));
        when(horarioDao.periodos(21)).thenReturn(new Periodos(List.of()));
        mvc.perform(put("/api/usuarios/5/horario/2026-09-01").header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON).content(CUERPO_MANANA))
                .andExpect(status().isOk());
        verify(horarioDao).guardar(eq(21), eq(SEP), argThat(m -> m.size() == 2 && m.containsKey(DayOfWeek.TUESDAY)));
        verify(logDao).insertar(1, "CAMBIAR_HORARIO", "Técnico 3, desde el 01/09/2026: L–M 8:30–14:30 (antes: como el taller)");
        verify(estadisticas).invalidar();
    }

    @Test void comoElTallerGuardaSinDias() throws Exception {
        tecnico(5, 21, Set.of(Rol.TECNICO));
        when(horarioDao.periodos(21)).thenReturn(new Periodos(List.of(new Periodos.Periodo(SEP, manana()))));
        mvc.perform(put("/api/usuarios/5/horario/2026-11-01").header("Authorization", admin())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"taller\":true,\"dias\":null}"))
                .andExpect(status().isOk());
        verify(horarioDao).guardar(21, LocalDate.of(2026, 11, 1), null);
        verify(logDao).insertar(1, "CAMBIAR_HORARIO", "Técnico 3, desde el 01/11/2026: como el taller (antes: L–V 8:30–14:30)");
    }

    @Test void losRechazos() throws Exception {
        tecnico(5, 21, Set.of(Rol.TECNICO));
        mvc.perform(put("/api/usuarios/5/horario/2026-13-01").header("Authorization", admin())
                .contentType(MediaType.APPLICATION_JSON).content(CUERPO_MANANA)).andExpect(status().isUnprocessableEntity());
        mvc.perform(put("/api/usuarios/5/horario/2026-09-01").header("Authorization", admin())
                .contentType(MediaType.APPLICATION_JSON).content("{\"taller\":false,\"dias\":[]}")).andExpect(status().isUnprocessableEntity());
        when(usuariosDao.estado(9)).thenReturn(Optional.empty());
        mvc.perform(put("/api/usuarios/9/horario/2026-09-01").header("Authorization", admin())
                .contentType(MediaType.APPLICATION_JSON).content(CUERPO_MANANA)).andExpect(status().isNotFound());
        tecnico(6, null, Set.of(Rol.LOGISTICA));
        mvc.perform(put("/api/usuarios/6/horario/2026-09-01").header("Authorization", admin())
                .contentType(MediaType.APPLICATION_JSON).content(CUERPO_MANANA)).andExpect(status().isConflict());
        tecnico(7, 23, Set.of(Rol.LOGISTICA));   // ficha de técnico pero ya sin el rol
        mvc.perform(put("/api/usuarios/7/horario/2026-09-01").header("Authorization", admin())
                .contentType(MediaType.APPLICATION_JSON).content(CUERPO_MANANA)).andExpect(status().isConflict());
        verify(horarioDao, never()).guardar(anyInt(), any(), any());
        verifyNoInteractions(logDao);
    }

    @Test void borraUnPeriodoYSiNoExisteEs404() throws Exception {
        tecnico(5, 21, Set.of(Rol.TECNICO));
        when(horarioDao.periodos(21)).thenReturn(new Periodos(List.of(new Periodos.Periodo(SEP, manana()))));
        when(horarioDao.borrar(21, SEP)).thenReturn(true);
        mvc.perform(delete("/api/usuarios/5/horario/2026-09-01").header("Authorization", admin())).andExpect(status().isNoContent());
        verify(logDao).insertar(1, "BORRAR_HORARIO", "Técnico 3: borrado el periodo desde el 01/09/2026 (L–V 8:30–14:30)");
        verify(estadisticas).invalidar();
        mvc.perform(delete("/api/usuarios/5/horario/2026-10-01").header("Authorization", admin())).andExpect(status().isNotFound());
        verify(logDao, times(1)).insertar(anyInt(), anyString(), anyString());
    }

    @Test void borrarConFechaMalaEs422YSinFichaEs404() throws Exception {
        tecnico(5, 21, Set.of(Rol.TECNICO));
        mvc.perform(delete("/api/usuarios/5/horario/2026-13-01").header("Authorization", admin())).andExpect(status().isUnprocessableEntity());
        tecnico(6, null, Set.of(Rol.LOGISTICA));
        mvc.perform(delete("/api/usuarios/6/horario/2026-09-01").header("Authorization", admin())).andExpect(status().isNotFound());
        verify(horarioDao, never()).borrar(anyInt(), any());
        verifyNoInteractions(logDao);
    }
}
