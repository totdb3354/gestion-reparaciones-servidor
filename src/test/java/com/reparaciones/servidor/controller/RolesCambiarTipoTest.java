package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.dao.BorradorDAO;
import com.reparaciones.servidor.dao.ComponenteDAO;
import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionComponenteDAO;
import com.reparaciones.servidor.dao.PantallaRotaDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.nsys.TallerReparaciones;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.service.TipoTrabajo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

/** 1.7.0: cambiar el tipo es de LOGISTICA (supertécnico y admin), con la cadena de seguridad real. */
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
class RolesCambiarTipoTest {

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;

    private static final String CUERPO = "{\"tipo\":\"GLASS\",\"updatedAt\":\"2026-12-14T09:30:00\"}";

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    @MockBean ReparacionDAO dao;
    @MockBean ReparacionComponenteDAO rcDao;
    @MockBean LogDAO logDao;
    @MockBean BorradorDAO borradorDao;
    @MockBean ComponenteDAO componenteDao;
    @MockBean DificultadPuntosDAO dificultadDao;
    @MockBean TallerReparaciones taller;
    @MockBean PlatformTransactionManager transactionManager;
    /** GuardadoReparacion depende de PantallaRotaDAO (cierre de la marca «Pantalla rota»): sin MariaDB va mockeado. */
    @MockBean PantallaRotaDAO pantallaRotaDao;

    private String tecnico()      { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "tecnico_n", "", "TECNICO", 4)); }
    private String supertecnico() { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(7, "tecnico_f", "", "SUPERTECNICO", 3)); }
    private String admin()        { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null)); }

    private int cambiarComo(String autorizacion) throws Exception {
        return mvc.perform(patch("/api/reparaciones/asignaciones/A20261214_1/tipo")
                        .header("Authorization", autorizacion)
                        .contentType(MediaType.APPLICATION_JSON).content(CUERPO))
                .andReturn().getResponse().getStatus();
    }

    private void daoResponde() {
        when(dao.cambiarTipoAsignacion("A20261214_1", TipoTrabajo.GLASS, LocalDateTime.of(2026, 12, 14, 9, 30, 0)))
                .thenReturn(new ReparacionDAO.CambioTipoHecho("AG20261214_4", "350000000000011", 4, false));
    }

    @Test void siendoTecnicoEs403() throws Exception {
        assertEquals(403, cambiarComo(tecnico()));
        verifyNoInteractions(dao);
    }

    @Test void siendoSupertecnicoEs200() throws Exception {
        daoResponde();
        assertEquals(200, cambiarComo(supertecnico()));
    }

    /** 1.4.0: el ADMIN incluye LOGISTICA. */
    @Test void siendoAdminEs200() throws Exception {
        daoResponde();
        assertEquals(200, cambiarComo(admin()));
    }
}
