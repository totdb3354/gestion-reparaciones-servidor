package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.security.JwtUtil;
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
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/rendimiento/dias-100 con la cadena de seguridad real: solo RENDIMIENTO (y el ADMIN, que lo incluye). */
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
class Dias100ControllerTest {

    private static final String RUTA = "/api/rendimiento/dias-100";
    private static final LocalDate HOY = LocalDate.of(2026, 12, 16), AYER = LocalDate.of(2026, 12, 15);

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;
    @MockBean Dias100Service servicio;

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    private String token(Rol rol, Integer idTec) {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(9, "usuario_u", "", Set.of(rol), idTec, 0));
    }

    private static Dias100 ejemplo(String mes) {
        var racha = new Dias100.Tramo(AYER, AYER, 1, null, null);
        var fila = new Dias100.FilaTecnico(1, "Técnico A", true, 81.5, racha, null, racha, new Dias100.Cuenta(1, 1),
                new Dias100.Cuenta(0, 0), 104, new Dias100.DiaPct(AYER, 104), List.of(racha),
                List.of(new Dias100.Mes("2026-12", 16.4, AYER.minusDays(30), AYER, 17.4)),
                List.of(new Dias100.Dia(AYER, ResultadoDia.SUMA, 104)));
        return new Dias100(HOY, AYER, mes, "2026-12", 20, List.of(), List.of(fila));
    }

    @Test void soloRendimientoYAdmin() throws Exception {
        when(servicio.vista(null)).thenReturn(ejemplo("2026-12"));
        mvc.perform(get(RUTA).header("Authorization", token(Rol.TECNICO, 4))).andExpect(status().isForbidden());
        mvc.perform(get(RUTA).header("Authorization", token(Rol.LOGISTICA, null))).andExpect(status().isForbidden());
        verifyNoInteractions(servicio);
        mvc.perform(get(RUTA).header("Authorization", token(Rol.ADMIN, null))).andExpect(status().isOk());
        mvc.perform(get(RUTA).header("Authorization", token(Rol.RENDIMIENTO, null))).andExpect(status().isOk())
                .andExpect(jsonPath("$.mes").value("2026-12"))
                .andExpect(jsonPath("$.desde").value("2026-12-15"))
                .andExpect(jsonPath("$.tecnicos[0].racha.dias").value(1))
                .andExpect(jsonPath("$.tecnicos[0].esteMes.al100").value(1))
                .andExpect(jsonPath("$.tecnicos[0].dias[0].resultado").value("SUMA"))
                .andExpect(jsonPath("$.tecnicos[0].dias[0].pct").value(104));
    }

    @Test void elMesVaEnLaDireccion() throws Exception {
        when(servicio.vista(YearMonth.of(2026, 11))).thenReturn(ejemplo("2026-11"));
        mvc.perform(get(RUTA + "?mes=2026-11").header("Authorization", token(Rol.RENDIMIENTO, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mes").value("2026-11"));
        mvc.perform(get(RUTA + "?mes=noviembre").header("Authorization", token(Rol.RENDIMIENTO, null)))
                .andExpect(status().isBadRequest());
    }

    @Test void unMesSinDatosEs422ConSuMensaje() throws Exception {
        when(servicio.vista(YearMonth.of(2025, 1))).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "No hay datos de ese mes."));
        var res = mvc.perform(get(RUTA + "?mes=2025-01").header("Authorization", token(Rol.RENDIMIENTO, null)))
                .andExpect(status().isUnprocessableEntity()).andReturn().getResponse();
        assertEquals("No hay datos de ese mes.", res.getErrorMessage());
    }
}
