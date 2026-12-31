package com.reparaciones.servidor.rendimiento;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.PropiedadAsignacion;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/mi-progreso con la cadena de seguridad real: solo el rol TECNICO con su ficha, y siempre lo suyo. */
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
class MiProgresoControllerTest {

    static final LocalDate HOY = LocalDate.of(2026, 12, 16);

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;
    @MockBean MiProgresoService servicio;

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    private String token(Set<Rol> roles, Integer idTec) {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "usuario_u", "", roles, idTec, 0));
    }

    private static MiProgreso ejemplo() {
        return new MiProgreso(HOY, true, true, 92, false, true, 4, 12, false,
                List.of(new MiProgreso.Dia(HOY.minusDays(1), MiProgreso.Resultado.SUMA)));
    }

    @Test void cadaTecnicoRecibeLoSuyo() throws Exception {
        when(servicio.de(4)).thenReturn(ejemplo());
        // aunque mande otro técnico en la dirección, cuenta el del token
        mvc.perform(get("/api/mi-progreso?idTec=5&tecnico=5").header("Authorization", token(Set.of(Rol.TECNICO), 4)))
                .andExpect(status().isOk());
        verify(servicio).de(4);
        verifyNoMoreInteractions(servicio);
    }

    @Test void unTecnicoQueTambienEsDeLogisticaLoVe() throws Exception {
        when(servicio.de(4)).thenReturn(ejemplo());
        mvc.perform(get("/api/mi-progreso").header("Authorization", token(Set.of(Rol.TECNICO, Rol.LOGISTICA), 4)))
                .andExpect(status().isOk());
    }

    @Test void sinElRolTecnicoOSinFichaEs403() throws Exception {
        for (Rol rol : List.of(Rol.LOGISTICA, Rol.RENDIMIENTO, Rol.ADMIN))
            mvc.perform(get("/api/mi-progreso").header("Authorization", token(Set.of(rol), 4))).andExpect(status().isForbidden());
        var res = mvc.perform(get("/api/mi-progreso").header("Authorization", token(Set.of(Rol.TECNICO), null)))
                .andExpect(status().isForbidden()).andReturn().getResponse();
        assertEquals(PropiedadAsignacion.MSG_NO_ES_TUYA, res.getErrorMessage());
        mvc.perform(get("/api/mi-progreso")).andExpect(status().isForbidden());
        verify(servicio, never()).de(anyInt());
    }

    /** D2: ni puntos ni la cifra del objetivo. Un campo nuevo en la respuesta tiene que pasar por aquí. */
    @Test void laRespuestaSoloLlevaPorcentajesYRacha() throws Exception {
        when(servicio.de(4)).thenReturn(ejemplo());
        String cuerpo = mvc.perform(get("/api/mi-progreso").header("Authorization", token(Set.of(Rol.TECNICO), 4)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode json = new ObjectMapper().readTree(cuerpo);
        assertEquals(Set.of("fecha", "visible", "mide", "pct", "terminado", "conObjetivo", "racha", "mejor", "esRecord", "dias"),
                claves(json));
        assertEquals(Set.of("fecha", "resultado"), claves(json.path("dias").path(0)));
        assertEquals("2026-12-16", json.path("fecha").asText());
        assertEquals(92, json.path("pct").asInt());
        assertEquals("SUMA", json.path("dias").path(0).path("resultado").asText());
    }

    @Test void siLosPuntosFallanEs503ConSuMensaje() throws Exception {
        when(servicio.de(4)).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "No se puede calcular tu progreso ahora."));
        var res = mvc.perform(get("/api/mi-progreso").header("Authorization", token(Set.of(Rol.TECNICO), 4)))
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        assertEquals("No se puede calcular tu progreso ahora.", res.getErrorMessage());
    }

    private static Set<String> claves(JsonNode n) {
        Set<String> out = new HashSet<>();
        n.fieldNames().forEachRemaining(out::add);
        return out;
    }
}
