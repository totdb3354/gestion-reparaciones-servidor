package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /api/glass/prediccion (spec 3b §4.1): la glass automática del modal "Asignar trabajos" elige
 * al técnico de menor carga entre los habilitados para glass, con el mismo cálculo que
 * /reparaciones/carga-tecnicos (mismo patrón de test que {@link CargaTecnicosControllerTest}).
 */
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
class PrediccionGlassControllerTest {

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;

    private static final String IMEI = "111111111111111";
    private static final String CUERPO = """
            {"imei":"111111111111111","conCliente":true,"verdes":[]}""";

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    @MockBean ReparacionDAO dao;
    @MockBean TecnicoDAO tecnicoDao;
    @MockBean com.reparaciones.servidor.dao.HorarioDAO horarioDao;

    private String tecnico()      { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "tecnico_n", "", "TECNICO", 4)); }
    private String supertecnico() { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(7, "tecnico_f", "", "SUPERTECNICO", 3)); }
    private String admin()        { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null)); }

    private ReparacionResumen asig(String idRep, String imei, int idTec, String cliente) {
        ReparacionResumen r = new ReparacionResumen(idRep, imei, null, null, null, null, null,
                false, false, null, null, idTec, 0, null, null, null, 0, false, null, null, null);
        r.setCliente(cliente);
        return r;
    }

    private void dosHabilitados() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(
                new Tecnico(1, "Técnico A", true, true),
                new Tecnico(2, "Técnico B", true, true)));
    }

    private ResultActions predecir(String token, String cuerpo) throws Exception {
        return mvc.perform(post("/api/glass/prediccion").header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(cuerpo));
    }

    @Test void tecnicoRecibe403() throws Exception { // 1.4.0: el ADMIN incluye LOGISTICA y ya no recibe 403 aquí (lo cubre EquivalenciaAutorizacionTest).
        predecir(tecnico(), CUERPO).andExpect(status().isForbidden());
    }

    @Test void eligeAlDeMenorCarga() throws Exception {
        dosHabilitados();
        when(dao.getAsignacionesGlass(null)).thenReturn(List.of(asig("AG1", "222222222222222", 1, "CLI")));
        predecir(supertecnico(), CUERPO)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idTec").value(2))
                .andExpect(jsonPath("$.nombre").value("Técnico B"));
    }

    @Test void lasVerdesDelCuerpoCuentan() throws Exception {
        dosHabilitados();
        String cuerpo = """
                {"imei":"111111111111111","conCliente":true,"verdes":[
                  {"imei":"333333333333333","idTec":1,"tipo":"GLASS","esChasis":false,"conCliente":true}]}""";
        predecir(supertecnico(), cuerpo).andExpect(jsonPath("$.idTec").value(2));
    }

    @Test void sinCandidatoDevuelveNulos() throws Exception {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(new Tecnico(3, "Técnico C", true, false)));
        predecir(supertecnico(), CUERPO)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idTec").value(nullValue()))
                .andExpect(jsonPath("$.nombre").value(nullValue()));
    }

    @Test void siFallanLasCompletadasHoyCalculaSoloConLoAbierto() throws Exception {
        dosHabilitados();
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenThrow(new RuntimeException("BD caída"));
        when(dao.getAsignacionesGlass(null)).thenReturn(List.of(asig("AG1", "222222222222222", 1, "CLI")));
        predecir(supertecnico(), CUERPO).andExpect(status().isOk()).andExpect(jsonPath("$.idTec").value(2));
    }

    /** 1.11.0: con la misma carga, la glass va a quien tiene más horas a la semana aunque el alfabeto diga otra cosa. */
    @Test void laGlassVaAQuienTieneMasHorasConLaMismaCarga() throws Exception {
        dosHabilitados();
        java.util.Map<java.time.DayOfWeek, com.reparaciones.servidor.util.Horario.Franja> manana = new java.util.EnumMap<>(java.time.DayOfWeek.class);
        for (java.time.DayOfWeek d : java.util.List.of(java.time.DayOfWeek.MONDAY, java.time.DayOfWeek.TUESDAY,
                java.time.DayOfWeek.WEDNESDAY, java.time.DayOfWeek.THURSDAY, java.time.DayOfWeek.FRIDAY))
            manana.put(d, new com.reparaciones.servidor.util.Horario.Franja(java.time.LocalTime.of(8, 30), java.time.LocalTime.of(14, 30)));
        when(horarioDao.vigentes(any())).thenReturn(java.util.Map.of(1, new com.reparaciones.servidor.util.Horario(manana, true)));
        when(dao.getAsignaciones(null)).thenReturn(List.of(asig("A_1", "222222222222222", 1, null), asig("A_2", "333333333333333", 2, null)));
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenReturn(List.of());

        predecir(supertecnico(), """
                {"imei":"000000000000009","conCliente":false,"verdes":[]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idTec").value(2));
    }

    @Test void laGlassAutomaticaNoLeDaNadaAQuienNoViene() throws Exception {
        // dos técnicos de glass activos, 1 y 2, sin carga; el 1 no viene hoy
        dosHabilitados();
        when(ausenciaDao.ausentesEl(any())).thenReturn(java.util.Set.of(1));
        predecir(supertecnico(), """
                {"imei":"350000000000001","conCliente":false,"verdes":[]}""")
                .andExpect(status().isOk()).andExpect(jsonPath("$.idTec").value(2));
    }

    /** 1.20.0 (spec 2026-12-28-salida-del-dia, D1): la salida marcada hoy no cambia el reparto. Mismo horario y misma carga:
     *  la glass va al Técnico A por orden alfabético, y sigue yendo a él aunque el B salga hoy más tarde (con esas horas, el
     *  B saldría con menos carga). Horario los siete días: la prueba no depende del día en que corre. */
    @Test void laSalidaDeHoyNoCambiaQuienSeLlevaLaGlass() throws Exception {
        dosHabilitados();
        Map<DayOfWeek, Horario.Franja> todos = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) todos.put(d, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30)));
        when(horarioDao.vigentes(any())).thenReturn(Map.of(1, new Horario(todos, true), 2, new Horario(todos, true)));
        when(dao.getAsignaciones(null)).thenReturn(List.of(asig("A_1", "222222222222222", 1, null), asig("A_2", "333333333333333", 2, null)));
        String cuerpo = """
                {"imei":"111111111111111","conCliente":false,"verdes":[]}""";

        when(ausenciaDao.salidasEl(any())).thenReturn(Map.of());
        predecir(supertecnico(), cuerpo).andExpect(status().isOk()).andExpect(jsonPath("$.idTec").value(1));

        when(ausenciaDao.salidasEl(any())).thenReturn(Map.of(2, new Salidas.Marca(LocalTime.of(21, 0), "Responsable")));
        predecir(supertecnico(), cuerpo).andExpect(status().isOk()).andExpect(jsonPath("$.idTec").value(1));
    }

    @Test void imeiNuloEs422() throws Exception {
        // Con candidatos y asignaciones abiertas de por medio para que, sin la validación, PrediccionGlass.elegir
        // llegue a comparar el imei (null) contra r.getImei() y reviente con NPE (500) en vez de devolver 422.
        dosHabilitados();
        when(dao.getAsignacionesGlass(null)).thenReturn(List.of(asig("AG1", "222222222222222", 1, "CLI")));
        String cuerpo = """
                {"imei":null,"conCliente":true,"verdes":[]}""";
        predecir(supertecnico(), cuerpo).andExpect(status().is(422));
    }

    @Test void imeiMalFormadoEs422() throws Exception {
        String cuerpo = """
                {"imei":"123","conCliente":true,"verdes":[]}""";
        predecir(supertecnico(), cuerpo).andExpect(status().is(422));
    }
}
