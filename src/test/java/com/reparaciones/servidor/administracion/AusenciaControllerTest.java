package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.util.Periodos;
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
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /api/usuarios/{idUsu}/ausencias (spec 2026-12-17-carga-por-puntos §17): ADMIN y RENDIMIENTO; calendario, reglas del PUT,
 *  Log y rehacer el mes. */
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
class AusenciaControllerTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;
    @MockBean UsuariosDAO usuariosDao;
    @MockBean HorarioDAO horarioDao;
    @MockBean AusenciaDAO ausenciaDao;
    @MockBean CalendarioLaboral calendario;
    @MockBean LogDAO logDao;
    @MockBean RendimientoService rendimiento;

    static final LocalDate HOY = LocalDate.of(2026, 12, 18);   // viernes

    private String token(Set<Rol> roles) {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", roles, null, 0));
    }

    @BeforeEach void montar() {
        when(rendimiento.hoy()).thenReturn(HOY);
        when(calendario.festivos()).thenReturn(Set.of(LocalDate.of(2026, 12, 25), LocalDate.of(2027, 1, 1)));
        when(horarioDao.periodos(21)).thenReturn(new Periodos(List.of()));
        when(usuariosDao.estado(5)).thenReturn(Optional.of(new UsuariosDAO.Estado(5, "Técnico A", Set.of(Rol.TECNICO), true, 21)));
    }

    private String rendimiento() { return token(Set.of(Rol.RENDIMIENTO)); }

    @Test void tecnicoYLogisticaNoEntran() throws Exception {
        for (String t : List.of(token(Set.of(Rol.TECNICO)), token(Set.of(Rol.LOGISTICA)))) {
            mvc.perform(get("/api/usuarios/5/ausencias?desde=2026-12-01&hasta=2026-12-31").header("Authorization", t))
                    .andExpect(status().isForbidden());
            mvc.perform(put("/api/usuarios/5/ausencias").header("Authorization", t).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"marcar\":[\"2026-12-22\"],\"quitar\":[]}")).andExpect(status().isForbidden());
        }
        verifyNoInteractions(ausenciaDao);
    }

    @Test void elCalendarioTraeLoMarcadoLoTrabajadoYLoBloqueado() throws Exception {
        when(ausenciaDao.deTecnico(eq(21), any(), any())).thenReturn(Set.of(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 22)));
        when(ausenciaDao.trabajados(eq(21), any(), any())).thenReturn(Map.of(LocalDate.of(2026, 12, 17), LocalTime.of(9, 15)));
        mvc.perform(get("/api/usuarios/5/ausencias?desde=2026-12-01&hasta=2026-12-31").header("Authorization", rendimiento()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ausencias", contains("2026-12-10", "2026-12-22")))
                .andExpect(jsonPath("$.trabajados[0].fecha").value("2026-12-17"))
                .andExpect(jsonPath("$.trabajados[0].primera").value("9:15"))
                .andExpect(jsonPath("$.festivos", contains("2026-12-25")))
                .andExpect(jsonPath("$.sinHorario", hasItem("2026-12-19")))      // sábado
                .andExpect(jsonPath("$.desdeHoy").value(1))
                .andExpect(jsonPath("$.tramos.length()").value(2));
    }

    @Test void masDe62DiasEs422() throws Exception {
        var r = mvc.perform(get("/api/usuarios/5/ausencias?desde=2026-12-01&hasta=2027-02-15").header("Authorization", rendimiento()))
                .andExpect(status().isUnprocessableEntity()).andReturn();
        assertEquals("Rango de 1 a 62 días.", ((ResponseStatusException) r.getResolvedException()).getReason());
    }

    @Test void unFestivoUnFinDeSemanaOUnDiaConTrabajoNoSeMarcan() throws Exception {
        when(ausenciaDao.trabajados(eq(21), any(), any())).thenReturn(Map.of(LocalDate.of(2026, 12, 17), LocalTime.of(9, 15)));
        for (var caso : List.of(
                new String[]{"2026-12-25", "El 25/12 es festivo."},
                new String[]{"2026-12-19", "El 19/12 no trabaja según su horario."},
                new String[]{"2026-12-17", "Ya ha registrado una reparación el 17/12 a las 9:15: ese día sí vino."})) {
            var r = mvc.perform(put("/api/usuarios/5/ausencias").header("Authorization", rendimiento())
                            .contentType(MediaType.APPLICATION_JSON).content("{\"marcar\":[\"" + caso[0] + "\"],\"quitar\":[]}"))
                    .andExpect(status().isUnprocessableEntity()).andReturn();
            assertEquals(caso[1], ((ResponseStatusException) r.getResolvedException()).getReason());
        }
        verify(ausenciaDao, never()).cambiar(anyInt(), any(), any(), anyInt());
    }

    @Test void marcaYQuitaSoloLoQueCambiaLoApuntaYRehaceElMesSiTocaUnDiaPasado() throws Exception {
        when(ausenciaDao.deTecnico(eq(21), any(), any())).thenReturn(Set.of(LocalDate.of(2026, 12, 17), LocalDate.of(2026, 12, 22)));
        mvc.perform(put("/api/usuarios/5/ausencias").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"marcar\":[\"2026-12-22\",\"2026-12-23\",\"2026-12-24\",\"2026-12-28\"],\"quitar\":[\"2026-12-17\",\"2026-12-21\"]}"))
                .andExpect(status().isNoContent());
        verify(ausenciaDao).cambiar(21, List.of(LocalDate.of(2026, 12, 23), LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 28)),
                List.of(LocalDate.of(2026, 12, 17)), 1);
        verify(logDao).insertar(1, "AUSENCIA",
                "marcó que Técnico A no viene del 23/12 al 28/12 (3 días); quitó que Técnico A no viene el 17/12");
        verify(rendimiento).rehacerMesDesdePeticion(YearMonth.of(2026, 12));
    }

    @Test void sinCambiosNoEscribeNada() throws Exception {
        when(ausenciaDao.deTecnico(eq(21), any(), any())).thenReturn(Set.of(LocalDate.of(2026, 12, 22)));
        mvc.perform(put("/api/usuarios/5/ausencias").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"marcar\":[\"2026-12-22\"],\"quitar\":[\"2026-12-23\"]}")).andExpect(status().isNoContent());
        verify(ausenciaDao, never()).cambiar(anyInt(), any(), any(), anyInt());
        verifyNoInteractions(logDao);
        verify(rendimiento, never()).rehacerMesDesdePeticion(any());
    }

    private org.springframework.test.web.servlet.ResultActions ponerCon(String token, String cuerpo) throws Exception {
        return mvc.perform(put("/api/usuarios/5/ausencias").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(cuerpo));
    }

    private void rechazo422(String cuerpo, String mensaje) throws Exception {
        var r = ponerCon(rendimiento(), cuerpo).andExpect(status().isUnprocessableEntity()).andReturn();
        assertEquals(mensaje, ((ResponseStatusException) r.getResolvedException()).getReason());
    }

    @Test void lasOtrasReglasDelPutSon422() throws Exception {
        rechazo422("{\"marcar\":[null],\"quitar\":[]}", "Falta una fecha.");
        rechazo422("{\"marcar\":[\"2026-12-22\"],\"quitar\":[\"2026-12-22\"]}", "El 22/12 está para marcar y para quitar.");
        rechazo422("{\"marcar\":[\"2027-12-20\"],\"quitar\":[]}", "Solo se puede marcar hasta un año antes o después de hoy.");
        rechazo422("{\"marcar\":[],\"quitar\":[\"2025-12-16\"]}", "Solo se puede marcar hasta un año antes o después de hoy.");
        verify(ausenciaDao, never()).cambiar(anyInt(), any(), any(), anyInt());
        verifyNoInteractions(logDao);
    }

    @Test void sinUnaDeLasDosListasTambienVale() throws Exception {
        ponerCon(rendimiento(), "{\"marcar\":[\"2026-12-22\"]}").andExpect(status().isNoContent());
        verify(ausenciaDao).cambiar(21, List.of(LocalDate.of(2026, 12, 22)), List.of(), 1);
        ponerCon(rendimiento(), "{}").andExpect(status().isNoContent());
        verify(ausenciaDao, times(1)).cambiar(anyInt(), any(), any(), anyInt());
    }

    @Test void soloHaciaDelanteNoRehaceElMes() throws Exception {
        ponerCon(rendimiento(), "{\"marcar\":[\"2026-12-22\"],\"quitar\":[]}").andExpect(status().isNoContent());
        verify(logDao).insertar(1, "AUSENCIA", "marcó que Técnico A no viene el 22/12");
        verify(rendimiento, never()).rehacerMesDesdePeticion(any());
    }

    @Test void siRehacerElMesFallaLoMarcadoQuedaGuardado() throws Exception {
        when(rendimiento.rehacerMesDesdePeticion(any())).thenThrow(new RuntimeException("sin base"));
        ponerCon(rendimiento(), "{\"marcar\":[\"2026-12-16\"],\"quitar\":[]}").andExpect(status().isNoContent());
        verify(ausenciaDao).cambiar(21, List.of(LocalDate.of(2026, 12, 16)), List.of(), 1);
        verify(logDao).insertar(1, "AUSENCIA", "marcó que Técnico A no viene el 16/12");
        verify(rendimiento).rehacerMesDesdePeticion(YearMonth.of(2026, 12));
    }

    @Test void elAdminTambienEntra() throws Exception {
        String admin = token(Set.of(Rol.ADMIN));
        mvc.perform(get("/api/usuarios/5/ausencias?desde=2026-12-01&hasta=2026-12-31").header("Authorization", admin))
                .andExpect(status().isOk());
        ponerCon(admin, "{\"marcar\":[\"2026-12-22\"],\"quitar\":[]}").andExpect(status().isNoContent());
        verify(ausenciaDao).cambiar(21, List.of(LocalDate.of(2026, 12, 22)), List.of(), 1);
    }

    @Test void unUsuarioQueNoExisteEs404() throws Exception {
        when(usuariosDao.estado(9)).thenReturn(Optional.empty());
        mvc.perform(get("/api/usuarios/9/ausencias?desde=2026-12-01&hasta=2026-12-31").header("Authorization", rendimiento()))
                .andExpect(status().isNotFound());
        mvc.perform(put("/api/usuarios/9/ausencias").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"marcar\":[\"2026-12-22\"],\"quitar\":[]}")).andExpect(status().isNotFound());
        verifyNoInteractions(ausenciaDao);
    }

    @Test void sinRolTecnicoEs409AunqueConserveLaFicha() throws Exception {
        when(usuariosDao.estado(7)).thenReturn(Optional.of(new UsuariosDAO.Estado(7, "Persona C", Set.of(Rol.LOGISTICA), true, 23)));
        mvc.perform(get("/api/usuarios/7/ausencias?desde=2026-12-01&hasta=2026-12-31").header("Authorization", rendimiento()))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/usuarios/7/ausencias").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"marcar\":[\"2026-12-22\"],\"quitar\":[]}")).andExpect(status().isConflict());
        verifyNoInteractions(ausenciaDao);
    }

    @Test void sinTecnicoEs409EnElPut() throws Exception {
        when(usuariosDao.estado(6)).thenReturn(Optional.of(new UsuariosDAO.Estado(6, "Persona B", Set.of(Rol.LOGISTICA), true, null)));
        var r = mvc.perform(put("/api/usuarios/6/ausencias").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"marcar\":[\"2026-12-22\"],\"quitar\":[]}")).andExpect(status().isConflict()).andReturn();
        assertEquals("Solo los técnicos tienen días que no viene.", ((ResponseStatusException) r.getResolvedException()).getReason());
        verifyNoInteractions(ausenciaDao);
    }

    @Test void sinTecnicoEs409() throws Exception {
        when(usuariosDao.estado(6)).thenReturn(Optional.of(new UsuariosDAO.Estado(6, "Persona B", Set.of(Rol.LOGISTICA), true, null)));
        mvc.perform(get("/api/usuarios/6/ausencias?desde=2026-12-01&hasta=2026-12-31").header("Authorization", rendimiento()))
                .andExpect(status().isConflict());
    }
}
