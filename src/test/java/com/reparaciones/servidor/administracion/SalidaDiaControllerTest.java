package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.util.Horario;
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

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /api/tecnicos/{idTec}/salidas (spec 2026-12-28-salida-del-dia §5): ADMIN y RENDIMIENTO; vista, marcar, quitar, reglas y Log. */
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
class SalidaDiaControllerTest {

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;
    @MockBean TecnicoDAO tecnicoDao;
    @MockBean HorarioDAO horarioDao;
    @MockBean AusenciaDAO ausenciaDao;
    @MockBean CalendarioLaboral calendario;
    @MockBean LogDAO logDao;
    @MockBean RendimientoService rendimiento;

    static final LocalDate HOY = LocalDate.of(2026, 12, 28);   // lunes
    static LocalTime t(String hm) { return LocalTime.parse(hm); }

    private String token(Set<Rol> roles) {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", roles, null, 0));
    }
    private String rendimiento() { return token(Set.of(Rol.RENDIMIENTO)); }

    /** Técnico 21: de lunes a viernes de 8:30 a 14:30; el miércoles de 15:00 a 21:00. Festivo el 01/01; no viene el 31/12. */
    @BeforeEach void montar() {
        when(rendimiento.hoy()).thenReturn(HOY);
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(21, "Técnico A", true, false)));
        when(calendario.festivos()).thenReturn(Set.of(LocalDate.of(2027, 1, 1)));
        Map<DayOfWeek, Horario.Franja> m = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY))
            m.put(d, new Horario.Franja(t("08:30"), t("14:30")));
        m.put(DayOfWeek.WEDNESDAY, new Horario.Franja(t("15:00"), t("21:00")));
        when(horarioDao.periodos(21)).thenReturn(new Periodos(List.of(new Periodos.Periodo(LocalDate.of(2026, 1, 1), new Horario(m, true)))));
        when(ausenciaDao.deTecnico(eq(21), any(), any())).thenReturn(new TreeSet<>(Set.of(LocalDate.of(2026, 12, 31))));
    }

    @Test void tecnicoYLogisticaNoEntran() throws Exception {
        for (String tk : List.of(token(Set.of(Rol.TECNICO)), token(Set.of(Rol.LOGISTICA)))) {
            mvc.perform(get("/api/tecnicos/21/salidas").header("Authorization", tk)).andExpect(status().isForbidden());
            mvc.perform(put("/api/tecnicos/21/salidas").header("Authorization", tk).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"salida\":\"18:00\"}")).andExpect(status().isForbidden());
        }
        verifyNoInteractions(logDao);
        verify(ausenciaDao, never()).cambiarSalidas(anyInt(), any(), any(), any(), anyInt());
    }

    @Test void adminTambienEntra() throws Exception {
        mvc.perform(get("/api/tecnicos/21/salidas").header("Authorization", token(Set.of(Rol.ADMIN)))).andExpect(status().isOk());
    }

    @Test void tecnicoQueNoExisteEs404() throws Exception {
        mvc.perform(get("/api/tecnicos/99/salidas").header("Authorization", rendimiento())).andExpect(status().isNotFound());
    }

    @Test void laVistaTraeSuFranjaDeHoySusDiasYLasMarcadas() throws Exception {
        when(ausenciaDao.salidasDe(eq(21), any(), any())).thenReturn(new TreeMap<>(Map.of(
                HOY, new Salidas.Marca(t("18:00"), "Responsable"))));
        mvc.perform(get("/api/tecnicos/21/salidas").header("Authorization", rendimiento()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hoy").value("2026-12-28"))
                .andExpect(jsonPath("$.entradaHoy").value("08:30"))
                .andExpect(jsonPath("$.salidaNormalHoy").value("14:30"))
                .andExpect(jsonPath("$.dias[0].fecha").value("2026-12-28"))
                .andExpect(jsonPath("$.dias[2].fecha").value("2026-12-30"))
                .andExpect(jsonPath("$.dias[2].entrada").value("15:00"))
                .andExpect(jsonPath("$.dias[3].fecha").value("2027-01-04"))   // sin el 31/12 (no viene), el 01/01 ni el finde
                .andExpect(jsonPath("$.marcadas[0].salida").value("18:00"))
                .andExpect(jsonPath("$.marcadas[0].por").value("Responsable"))
                .andExpect(jsonPath("$.saltados", hasSize(0)));
    }

    @Test void marcarHastaUnDiaPoneLosLaborablesSaltaLosQueNoCuadranYDejaLog() throws Exception {
        mvc.perform(put("/api/tecnicos/21/salidas").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"salida\":\"13:00\",\"hasta\":\"2027-01-04\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.saltados[0].fecha").value("2026-12-30"))
                .andExpect(jsonPath("$.saltados[0].entrada").value("15:00"));
        verify(ausenciaDao).cambiarSalidas(21,
                List.of(LocalDate.of(2026, 12, 28), LocalDate.of(2026, 12, 29), LocalDate.of(2027, 1, 4)), t("13:00"), List.of(), 1);
        verify(logDao).insertar(1, "SALIDA_DIA", "Salida de Técnico A: 13:00 el 28/12, 29/12, 04/01 (3 días)");
    }

    @Test void sinHastaEsSoloHoyYSuSalidaNormalBorraLaDeHoy() throws Exception {
        when(ausenciaDao.salidasDe(eq(21), any(), any())).thenReturn(new TreeMap<>(Map.of(HOY, new Salidas.Marca(t("18:00"), "R"))));
        mvc.perform(put("/api/tecnicos/21/salidas").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"salida\":\"14:30\"}")).andExpect(status().isOk());
        verify(ausenciaDao).cambiarSalidas(21, List.of(), t("14:30"), List.of(HOY), 1);
        verify(logDao).insertar(1, "SALIDA_DIA", "Salida de Técnico A: quitada el 28/12");
    }

    @Test void sinCambiosNoEscribeNiDejaLog() throws Exception {
        mvc.perform(put("/api/tecnicos/21/salidas").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"salida\":\"14:30\"}")).andExpect(status().isOk());
        verify(ausenciaDao, never()).cambiarSalidas(anyInt(), any(), any(), any(), anyInt());
        verifyNoInteractions(logDao);
    }

    @Test void quitarSoloBorraLosQueEstan() throws Exception {
        when(ausenciaDao.salidasDe(eq(21), any(), any())).thenReturn(new TreeMap<>(Map.of(
                LocalDate.of(2026, 12, 29), new Salidas.Marca(t("18:00"), "R"))));
        mvc.perform(put("/api/tecnicos/21/salidas").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"quitar\":[\"2026-12-29\",\"2026-12-30\"]}")).andExpect(status().isOk());
        verify(ausenciaDao).cambiarSalidas(21, List.of(), null, List.of(LocalDate.of(2026, 12, 29)), 1);
        verify(logDao).insertar(1, "SALIDA_DIA", "Salida de Técnico A: quitada el 29/12");
    }

    @Test void reglasDel422SinEscribir() throws Exception {
        for (String cuerpo : List.of(
                "{}",                                                   // ni salida ni quitar
                "{\"salida\":\"18:00\",\"quitar\":[\"2026-12-29\"]}",  // las dos cosas
                "{\"salida\":\"18:15\"}",                               // no en punto ni y media
                "{\"salida\":\"21:30\"}",                               // pasa de las 21:00
                "{\"salida\":\"18:00\",\"hasta\":\"2026-12-27\"}",     // antes de hoy
                "{\"salida\":\"18:00\",\"hasta\":\"2027-01-29\"}",     // más de 31 días
                "{\"quitar\":[\"2026-12-27\"]}",                       // un día pasado
                "{\"quitar\":[null]}")) {
            mvc.perform(put("/api/tecnicos/21/salidas").header("Authorization", rendimiento()).contentType(MediaType.APPLICATION_JSON)
                    .content(cuerpo)).andExpect(status().isUnprocessableEntity());
        }
        verify(ausenciaDao, never()).cambiarSalidas(anyInt(), any(), any(), any(), anyInt());
        verifyNoInteractions(logDao);
    }
}
