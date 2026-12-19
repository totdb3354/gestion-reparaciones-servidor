package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.ComponenteDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ProveedorDAO;
import com.reparaciones.servidor.model.LoteCompras;
import com.reparaciones.servidor.model.Proveedor;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.service.CompraLoteService;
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

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Los lotes de pedidos (spec 4b §4.4): solo SUPERTECNICO, clave obligatoria y wiring del controlador y el servicio
 *  nuevos con la cadena de seguridad real. */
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
class RolesCompraLoteTest {

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    @MockBean CompraLoteService servicio;
    @MockBean ComponenteDAO componenteDao;
    @MockBean ProveedorDAO proveedorDao;
    @MockBean LogDAO logDao;

    private String tecnico()      { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "tecnico2", "", "TECNICO", 4)); }
    private String supertecnico() { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(7, "tecnico1", "", "SUPERTECNICO", 3)); }
    private String admin()        { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null)); }

    private static final String CUERPO_COMPRAS = """
            {"lineas":[{"idCom":1,"idProv":2,"cantidad":1,"esUrgente":false,"precioUnidad":0.0}],
             "solicitudes":{"urgentes":[],"preventivas":[]}}""";

    private static final String CUERPO_OTROS = """
            {"lineas":[{"idProv":2,"concepto":"Cinta de embalar","cantidad":1,"esUrgente":false,"precioUnidad":0.0}]}""";

    /** 0.9.15: «Nuevo pedido» con solo un otro (sin piezas). */
    private static final String CUERPO_SOLO_OTROS = """
            {"lineas":[],"solicitudes":{"urgentes":[],"preventivas":[]},"destinos":null,
             "otros":[{"idProv":2,"concepto":"Cinta de embalar","cantidad":2,"esUrgente":false,"precioUnidad":1.5}]}""";

    private ResultActions lote(String ruta, String cuerpo, String token, String clave) throws Exception {
        var peticion = post(ruta).header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON).content(cuerpo);
        if (clave != null) peticion = peticion.header("Idempotency-Key", clave);
        return mvc.perform(peticion);
    }

    private void catalogo() {
        when(componenteDao.getBasico(1)).thenReturn(Optional.of(new ComponenteDAO.Basico(1, 1, "lcd-x-negro", true)));
        when(proveedorDao.getById(2)).thenReturn(Optional.of(new Proveedor(2, "Proveedor A", true, "EUR", null, "COMPONENTES")));
    }

    @Test void comprasTecnicoRecibe403() throws Exception { // 1.4.0: el ADMIN incluye LOGISTICA y ya no recibe 403 aquí (lo cubre EquivalenciaAutorizacionTest).
        lote("/api/compras/lote", CUERPO_COMPRAS, tecnico(), "c1").andExpect(status().isForbidden());
    }

    @Test void comprasSupertecnicoGuardaYDevuelveLosIds() throws Exception {
        catalogo();
        when(servicio.guardarCompras(anyList(), anyList(), anyList(), anyMap(), anyList())).thenReturn(new CompraLoteService.ResultadoLote(new LoteCompras.Respuesta(List.of(41)), List.of()));
        lote("/api/compras/lote", CUERPO_COMPRAS, supertecnico(), "c3")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idsCreados[0]").value(41))
                .andExpect(jsonPath("$.idsOtrosCreados").isEmpty());
    }

    @Test void comprasSinClaveEs400() throws Exception {
        catalogo();
        lote("/api/compras/lote", CUERPO_COMPRAS, supertecnico(), null).andExpect(status().isBadRequest());
    }

    @Test void comprasConSoloOtrosGuardaYDevuelveLosIdsDeLosOtros() throws Exception {
        catalogo();
        when(servicio.guardarCompras(anyList(), anyList(), anyList(), anyMap(), anyList())).thenReturn(new CompraLoteService.ResultadoLote(
                new LoteCompras.Respuesta(List.of(), List.of(88)), List.of(), Map.of(2, 90)));
        lote("/api/compras/lote", CUERPO_SOLO_OTROS, supertecnico(), "c4")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idsCreados").isEmpty())
                .andExpect(jsonPath("$.idsOtrosCreados[0]").value(88));
        verify(servicio).guardarCompras(eq(List.of()), eq(List.of()), eq(List.of()), eq(Map.of()),
                eq(List.of(new CompraLoteService.LineaOtro(2, "Cinta de embalar", 2, false, 1.5, "EUR", 1.5))));
    }

    @Test void otrosTecnicoRecibe403() throws Exception { // 1.4.0: el ADMIN incluye LOGISTICA y ya no recibe 403 aquí (lo cubre EquivalenciaAutorizacionTest).
        lote("/api/compras-otros/lote", CUERPO_OTROS, tecnico(), "o1").andExpect(status().isForbidden());
    }

    @Test void otrosSupertecnicoGuardaYDevuelveLosIds() throws Exception {
        catalogo();
        when(servicio.guardarOtros(anyList())).thenReturn(new CompraLoteService.ResultadoLote(new LoteCompras.Respuesta(List.of(51)), List.of(), Map.of(2, 90)));
        lote("/api/compras-otros/lote", CUERPO_OTROS, supertecnico(), "o3")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.idsCreados[0]").value(51));
    }

    @Test void otrosSinClaveEs400() throws Exception {
        catalogo();
        lote("/api/compras-otros/lote", CUERPO_OTROS, supertecnico(), null).andExpect(status().isBadRequest());
    }
}
