package com.reparaciones.servidor;

import org.springframework.boot.test.mock.mockito.MockBean;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Hace de red de seguridad del arranque (el proyecto no tenía test de contexto) y del contrato
 * que consume la app web: levanta el contexto completo de Spring sin tocar la BD —nada consulta
 * al arrancar: el único @Scheduled siempre activo corre a medianoche, las tareas de NSYS (0.9.17) solo
 * existen con nsys.importacion.activa o nsys.historico.activo y la de rendimiento se apaga en los tests con
 * rendimiento.tarea.activa=false (src/test/resources/config/application.properties)— y comprueba que /v3/api-docs exige sesión
 * y publica las rutas y esquemas de la Task 4. Deja el documento en target/openapi.json para que
 * la web genere de ahí sus tipos TypeScript.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(UsuariosOperativosTestConfig.class)
@TestPropertySource(properties = {
        // Sin BD: Hikari es perezoso, así que el contexto arranca aunque no haya MariaDB delante.
        "spring.sql.init.mode=never",
        "spring.datasource.url=jdbc:mariadb://localhost:3306/reparaciones",
        "spring.datasource.hikari.initialization-fail-timeout=-1",
        // application.properties no está en git (credenciales), así que el test trae sus propias claves.
        "jwt.secret=secreto-solo-para-tests-de-32-caracteres-o-mas",
        "jwt.expiration=86400000",
        // Para que un application.properties local con springdoc.api-docs.enabled=false no apague
        // el contrato y haga fallar este test de forma confusa.
        "springdoc.api-docs.enabled=true"
})
class OpenApiContractTest {

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    /**
     * Sin cabecera Authorization el servidor responde 403 (SecurityConfig no registra ningún
     * mecanismo de login, así que Spring Security usa Http403ForbiddenEntryPoint); con un token
     * inválido o caducado es el JwtAuthFilter el que responde 401. Se documentan los dos códigos
     * porque la web tiene que tratar ambos como "sin sesión".
     */
    @Test void elContextoArrancaYElContratoExigeSesion() throws Exception {
        var sinToken = mvc.perform(get("/v3/api-docs")).andReturn().getResponse();
        // Documenta la ausencia actual de un AuthenticationEntryPoint propio; si se añade uno,
        // este 403 debería pasar a 401 y este test tendría que actualizarse.
        assertEquals(403, sinToken.getStatus(), "el contrato OpenAPI no puede ser público");

        var tokenMalo = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer no-es-un-jwt"))
                .andReturn().getResponse();
        assertEquals(401, tokenMalo.getStatus(), "un token inválido debe dar 401");
    }

    @Test void elContratoPublicaLosEsquemasDeLaWeb() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));

        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token))
                .andReturn().getResponse();
        assertEquals(200, res.getStatus());

        JsonNode doc = JSON.readTree(res.getContentAsString());

        JsonNode paths = doc.get("paths");
        assertNotNull(paths, "el contrato no trae paths");
        for (String ruta : List.of("/api/clientes", "/api/clientes/activos", "/api/clientes/{idCli}",
                "/api/clientes/{idCli}/tiene-telefonos", "/api/clientes/{idCli}/activo",
                "/api/auth/login", "/api/reparaciones/pendientes/contadores", "/api/glass/prediccion",
                "/api/asignaciones/lote", "/api/reparaciones/asignaciones/{idRep}/tipo", "/api/usuarios/yo/color")) {
            assertTrue(paths.has(ruta), () -> "falta la ruta " + ruta + " en el contrato");
        }

        JsonNode esquemas = doc.path("components").path("schemas");
        assertFalse(esquemas.isMissingNode(), "el contrato no trae components.schemas");
        // Los records anidados se publican prefijados por su controller (ver OpenApiConfig):
        // ReparacionEditarRequest está en la lista para demostrar que los dos EditarRequest ya no chocan.
        for (String esquema : List.of("LoginResponse", "ValorBooleano", "Cliente", "ClienteNombreRequest",
                "ClienteEditarRequest", "ClienteActivoRequest", "AuthLoginRequest",
                "ReparacionEditarRequest", "ContadoresPendientes", "ValorTexto")) {
            assertTrue(esquemas.has(esquema),
                    () -> "falta el esquema " + esquema + "; publicados: " + nombres(esquemas));
        }

        JsonNode clienteEditar = esquemas.path("ClienteEditarRequest").path("properties");
        for (String campo : List.of("nombre", "updatedAt")) {
            assertTrue(clienteEditar.has(campo), () -> "ClienteEditarRequest sin el campo " + campo
                    + "; tiene: " + nombres(clienteEditar));
        }

        JsonNode clienteActivo = esquemas.path("ClienteActivoRequest").path("properties");
        for (String campo : List.of("activo", "updatedAt")) {
            assertTrue(clienteActivo.has(campo), () -> "ClienteActivoRequest sin el campo " + campo
                    + "; tiene: " + nombres(clienteActivo));
        }

        assertTrue(refDelCuerpo(paths, "/api/clientes/{idCli}", "put").endsWith("/ClienteEditarRequest"),
                () -> "PUT /api/clientes/{idCli} referencia "
                        + refDelCuerpo(paths, "/api/clientes/{idCli}", "put"));
        assertTrue(refDelCuerpo(paths, "/api/clientes/{idCli}/activo", "patch")
                        .endsWith("/ClienteActivoRequest"),
                () -> "PATCH /api/clientes/{idCli}/activo referencia "
                        + refDelCuerpo(paths, "/api/clientes/{idCli}/activo", "patch"));

        JsonNode loginResponse = esquemas.path("LoginResponse").path("properties");
        for (String campo : List.of("idUsu", "nombreUsuario", "rol", "idTec", "token", "color")) {
            assertTrue(loginResponse.has(campo),
                    () -> "LoginResponse sin el campo " + campo + "; tiene: " + nombres(loginResponse));
        }

        assertEquals("boolean", esquemas.path("ValorBooleano").path("properties").path("value")
                .path("type").asText(), "ValorBooleano.value debe ser boolean");

        JsonNode contadores = esquemas.path("ContadoresPendientes").path("properties");
        for (String campo : List.of("reparaciones", "glass", "pulidos")) {
            assertEquals("integer", contadores.path(campo).path("type").asText(),
                    () -> "ContadoresPendientes." + campo + " debe ser integer");
        }

        String refTieneTelefonos = refDeLaRespuesta(paths, "/api/clientes/{idCli}/tiene-telefonos",
                "get", "200");
        assertTrue(refTieneTelefonos.endsWith("/ValorBooleano"),
                () -> "GET /api/clientes/{idCli}/tiene-telefonos responde " + refTieneTelefonos);

        // Nullabilidad (spec web-taller §5.3): todo required, nullable explícito
        JsonNode resumen = esquemas.path("ReparacionResumen");
        List<String> requeridos = new ArrayList<>();
        resumen.path("required").forEach(n -> requeridos.add(n.asText()));
        List<String> propiedades = nombres(resumen.path("properties"));
        assertEquals(propiedades.size(), requeridos.size(), "ReparacionResumen: todas las propiedades deben ser required");
        assertTrue(requeridos.containsAll(propiedades));
        assertTrue(resumen.path("properties").path("fechaFin").path("nullable").asBoolean(false), "fechaFin nullable");
        assertTrue(resumen.path("properties").path("glassEntregadoPor").path("nullable").asBoolean(false), "glassEntregadoPor nullable");
        assertTrue(resumen.path("properties").path("clienteTelefono").path("nullable").asBoolean(false),
                "clienteTelefono nullable (spec 0.9.8 §5)");
        assertFalse(resumen.path("properties").path("idRep").path("nullable").asBoolean(false), "idRep no nullable");
        // 0.9.21 (spec «Descripción completa donde pone «Modelo»» §2.3): capacidad y color de NSYS, nullables y al final.
        assertNullable(esquemas, "ReparacionResumen", "capacidad", "color");
        // 0.9.24 (spec «La descripción del móvil dice si es eSIM» §2.3): detrás, esEsim, no nullable.
        assertNoNullable(esquemas, "ReparacionResumen", "esEsim");
        assertEquals(List.of("capacidad", "color", "esEsim"), propiedades.subList(propiedades.size() - 3, propiedades.size()),
                "capacidad, color y esEsim van al final de ReparacionResumen");
        assertTrue(esquemas.path("LoginResponse").path("properties").path("idTec").path("nullable").asBoolean(false), "idTec nullable");
        assertTrue(esquemas.path("LoginResponse").path("required").toString().contains("\"token\""));
        assertTrue(esquemas.path("ReparacionMotivoRequest").path("properties").path("motivo").path("nullable").asBoolean(false));
        assertTrue(esquemas.path("TelefonoClienteRequest").path("properties").path("idCli").path("nullable").asBoolean(false));
        assertTrue(esquemas.path("TelefonoImeiRequest").path("properties").path("clienteExplicito").path("nullable").asBoolean(false));
        assertTrue(esquemas.path("ValorTexto").path("properties").path("value").path("nullable").asBoolean(false));
        assertTrue(refDeLaRespuesta(paths, "/api/reparaciones/{idRep}/referenciadora", "get", "200").endsWith("/ValorTexto"));
        assertTrue(paths.has("/api/reparaciones/imei/{imei}/cerrados"), "falta GET /imei/{imei}/cerrados (0.9.8)");
        assertTrue(paths.path("/api/reparaciones/cliente").has("patch"), "falta PATCH /api/reparaciones/cliente (0.9.8)");
        assertTrue(esquemas.has("TrabajoCerrado"), "falta el esquema TrabajoCerrado (0.9.8)");
        assertTrue(paths.path("/api/usuarios/{idUsu}/papel-estadistica").has("put"), "falta PUT …/papel-estadistica");
        assertTrue(paths.path("/api/rendimiento/tecnicos").has("get"), "falta GET /api/rendimiento/tecnicos");
        assertTrue(paths.path("/api/rendimiento/puntos-fila").has("put"), "falta PUT /api/rendimiento/puntos-fila");
        assertFalse(paths.has("/api/reparaciones/estadisticas/puntos"), "sigue el endpoint de puntos antiguo");
        assertTrue(esquemas.path("UsuarioVista").path("properties").has("papelEstadistica"));
        // Días que no viene (spec 2026-12-17-carga-por-puntos §17): GET y PUT, y tres campos sueltos al final de UsuarioVista.
        assertTrue(paths.path("/api/usuarios/{idUsu}/ausencias").has("get"), "falta GET …/ausencias");
        assertTrue(paths.path("/api/usuarios/{idUsu}/ausencias").has("put"), "falta PUT …/ausencias");
        assertCodigos(paths, "/api/usuarios/{idUsu}/ausencias", "get", "200", "404", "409", "422");
        assertCodigos(paths, "/api/usuarios/{idUsu}/ausencias", "put", "204", "404", "409", "422");
        assertNoNullable(esquemas, "UsuarioVista", "ausenteHoy");
        assertNullable(esquemas, "UsuarioVista", "ausenciaDesde", "ausenciaHasta");
        assertTrue(esquemas.path("CargaTecnicosRespuestaFilaCarga").path("properties").has("puntosCien"));

        // Fix tras revisión (spec §5.3): comentario/motivo genuinamente opcionales en los cuerpos
        // de petición, verificado contra el DAO caso a caso (ver task-3-report.md).
        assertTrue(esquemas.path("TelefonoEstadoRequest").path("properties").path("motivo").path("nullable").asBoolean(false));
        assertTrue(esquemas.path("PulidoAsignacionPulidoRequest").path("properties").path("comentario").path("nullable").asBoolean(false));
        assertTrue(esquemas.path("ReparacionAsignacionRequest").path("properties").path("comentario").path("nullable").asBoolean(false), "ReparacionAsignacionRequest.comentario nullable");
        assertTrue(esquemas.path("PulidoActualizarPulidoRequest").path("properties").path("comentario").path("nullable").asBoolean(false));
        assertTrue(esquemas.path("ReparacionActualizarAsignacionRequest").path("properties").path("comentarioAsignacion").path("nullable").asBoolean(false));
        assertTrue(esquemas.path("GlassGlassAsignacionRequest").path("properties").path("comentario").path("nullable").asBoolean(false));

        // ── Sub-proyecto 2 (spec web-formulario §5.5): formulario de reparación y campana ──
        for (String esquema : List.of("Componente", "FilaReparacion", "Reparacion", "SolicitudResumen",
                "SolicitudStock", "ReparacionDAODetalleEdicion", "ReparacionDAOAsignacionActiva",
                "ReparacionInsertarCompletaRequest", "ReparacionGuardarFilaRequest", "ReparacionAgotarRequest",
                "ReparacionEditarRequest", "ReparacionBorradorRequest", "SolicitudStockInsertarRequest",
                "SolicitudEstadoRequest", "SolicitudStockEstadoRequest", "ValorEntero", "ValorTexto",
                "ContenidoBorrador")) {
            assertTrue(esquemas.has(esquema),
                    () -> "falta el esquema " + esquema + "; publicados: " + nombres(esquemas));
        }

        for (String ruta : List.of(
                // formulario
                "/api/componentes/agrupados",
                "/api/reparaciones/imei/{imei}",
                "/api/reparaciones/imei/{imei}/incidencia-activa",
                "/api/reparaciones/imei/{imei}/asignaciones-activas",
                "/api/reparaciones/imei/{imei}/ya-reparados",
                "/api/reparaciones/imei/{imei}/acciones",
                "/api/reparaciones/asignaciones/{idAsignacion}/solicitudes",
                "/api/reparaciones/{idRep}/borrador",
                "/api/reparaciones/{idRep}/detalle-edicion",
                "/api/reparaciones/{idRep}",
                "/api/reparaciones/{idAsignacion}/filas",
                "/api/reparaciones/{idAsignacion}/agotar-componente",
                "/api/reparaciones/completa",
                "/api/telefonos/{imei}/modelo",
                // campana
                "/api/componentes/gestionados",
                "/api/solicitudes", "/api/solicitudes/count",
                "/api/solicitudes/{idRc}/estado", "/api/solicitudes/{idRc}/limpiar",
                "/api/solicitudes-stock", "/api/solicitudes-stock/count",
                "/api/solicitudes-stock/{idSol}/estado", "/api/solicitudes-stock/{idSol}")) {
            assertTrue(paths.has(ruta), () -> "falta la ruta " + ruta + " en el contrato");
        }

        // Nullabilidad campo a campo (todo lo demás es required y no nulo)
        assertNullable(esquemas, "FilaReparacion", "observacion", "prefijo", "descripcionSolicitud", "estadoSolicitud");
        assertNullable(esquemas, "Componente", "ultimoPedido", "idComMaster");
        assertNullable(esquemas, "Componente", "consumoDiario", "pedir60", "autoPedido");
        assertTrue(paths.has("/api/componentes/{idCom}/auto-pedido"), "falta /api/componentes/{idCom}/auto-pedido en el contrato");
        assertTrue(paths.has("/api/parametros/prevision"), "falta /api/parametros/prevision en el contrato");
        assertNoNullable(esquemas, "PesosPrevision", "peso1", "peso2", "peso3");
        assertNullable(esquemas, "SolicitudResumen", "tipoComponente", "descripcion");
        assertNullable(esquemas, "SolicitudStock", "descripcion");
        assertNullable(esquemas, "Reparacion", "fechaFin");
        assertNullable(esquemas, "ReparacionDAODetalleEdicion", "observacion");
        assertNullable(esquemas, "ReparacionInsertarCompletaRequest", "idRepAnterior", "idAsignacion", "categoria");
        assertNullable(esquemas, "ReparacionGuardarFilaRequest", "idRepAnterior");
        assertNullable(esquemas, "ReparacionAgotarRequest", "descripcion");
        assertNullable(esquemas, "ReparacionEditarRequest", "observacionNueva");
        assertNullable(esquemas, "SolicitudStockInsertarRequest", "descripcion");
        assertNullable(esquemas, "ContenidoBorrador", "contenido");
        assertNoNullable(esquemas, "FilaReparacion", "idCom", "cantidad", "reutilizado", "esSolicitud", "enCamino");
        assertNoNullable(esquemas, "Componente", "idCom", "tipo", "stock", "stockMinimo", "activo", "enCamino");
        assertNoNullable(esquemas, "SolicitudResumen", "idRc", "idRep", "imei", "nombreTecnico", "estado", "fechaSolicitud");
        assertNoNullable(esquemas, "SolicitudStock", "idSol", "idCom", "tipoComponente", "nombreUsuario", "estado", "fecha");
        assertNoNullable(esquemas, "ReparacionDAOAsignacionActiva", "idRep", "nombreTecnico", "idTec");
        assertNoNullable(esquemas, "ReparacionInsertarCompletaRequest", "filas", "imei", "idTec");
        assertNoNullable(esquemas, "ReparacionGuardarFilaRequest", "filas", "imei", "idTec");
        assertNoNullable(esquemas, "ReparacionBorradorRequest", "contenido");

        assertEquals("integer", esquemas.path("ValorEntero").path("properties").path("value").path("type").asText(),
                "ValorEntero.value debe ser integer");
        assertEquals("integer", esquemas.path("ReparacionInsertarCompletaRequest").path("properties").path("idTec")
                .path("type").asText(), "el idTec del cuerpo se conserva en el contrato (compatibilidad)");
        assertEquals("string", esquemas.path("SolicitudEstadoRequest").path("properties").path("estado")
                .path("type").asText());
        assertEquals("string", esquemas.path("SolicitudStockEstadoRequest").path("properties").path("estado")
                .path("type").asText());

        // Las ocho respuestas que dejan de ser Map y los dos cuerpos de estado
        assertTrue(refDeLaRespuesta(paths, "/api/solicitudes/count", "get", "200").endsWith("/ValorEntero"));
        assertTrue(refDeLaRespuesta(paths, "/api/solicitudes-stock/count", "get", "200").endsWith("/ValorEntero"));
        assertTrue(refDeLaRespuesta(paths, "/api/reparaciones/imei/{imei}/incidencia-activa", "get", "200")
                .endsWith("/ValorTexto"));
        assertTrue(refDeLaRespuesta(paths, "/api/telefonos/{imei}/modelo", "get", "200").endsWith("/ValorTexto"));
        assertTrue(refDeLaRespuesta(paths, "/api/reparaciones/{idAsignacion}/filas", "post", "201")
                .endsWith("/ValorTexto"));
        assertTrue(refDeLaRespuesta(paths, "/api/reparaciones/{idRep}/borrador", "get", "200")
                .endsWith("/ContenidoBorrador"));
        assertTrue(refDelCuerpo(paths, "/api/solicitudes/{idRc}/estado", "patch").endsWith("/SolicitudEstadoRequest"));
        assertTrue(refDelCuerpo(paths, "/api/solicitudes-stock/{idSol}/estado", "patch")
                .endsWith("/SolicitudStockEstadoRequest"));
        assertTrue(refDelCuerpo(paths, "/api/reparaciones/{idRep}/borrador", "put").endsWith("/ReparacionBorradorRequest"));
        assertTrue(refDeLaRespuesta(paths, "/api/reparaciones/{idRep}/detalle-edicion", "get", "200")
                .endsWith("/ReparacionDAODetalleEdicion"));
        assertTrue(refDeLaRespuesta(paths, "/api/compras/cantidad-en-camino/{idCom}", "get", "200").endsWith("/ValorEntero"),
                "cantidad-en-camino debe responder ValorEntero");

        Path destino = Path.of("target", "openapi.json");
        Files.createDirectories(destino.getParent());
        Files.writeString(destino, JSON.writerWithDefaultPrettyPrinter()
                .writeValueAsString(ordenarCodigosDeRespuesta(doc)));
    }

    /** 0.9.9 (spec «Pedidos por bloques» §5): rutas y esquemas de los bloques y los campos nuevos de compras. */
    @Test void elContratoPublicaLosBloquesDePedidos() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        assertTrue(paths.path("/api/compras/{idCompra}/bloque").has("patch"), "falta PATCH /api/compras/{idCompra}/bloque");
        for (String accion : List.of("confirmar", "recibir", "cancelar", "borrar", "separar", "juntar")) {
            assertTrue(paths.path("/api/bloques-compra/{idBloque}/" + accion).has("post"), () -> "falta POST …/" + accion);
        }
        assertTrue(paths.path("/api/bloques-compra/{idBloque}/nota").has("patch"), "falta PATCH …/nota");
        assertTrue(refDelCuerpo(paths, "/api/compras/{idCompra}/bloque", "patch").endsWith("/BloqueCompraMoverRequest"));
        assertTrue(refDelCuerpo(paths, "/api/bloques-compra/{idBloque}/recibir", "post").endsWith("/BloqueCompraLineasRequest"));
        assertTrue(refDelCuerpo(paths, "/api/bloques-compra/{idBloque}/juntar", "post").endsWith("/BloqueCompraJuntarRequest"));
        assertTrue(refDelCuerpo(paths, "/api/bloques-compra/{idBloque}/nota", "patch").endsWith("/BloqueCompraNotaRequest"));
        assertTrue(refDeLaRespuesta(paths, "/api/bloques-compra/{idBloque}/separar", "post", "200").endsWith("/BloqueCompraSepararRespuesta"));

        assertNullable(esquemas, "CompraComponente", "idBloque", "fechaBloque", "notaBloque", "bloqueUpdatedAt");
        assertNoNullable(esquemas, "CompraComponente", "bloqueAntiguo");
        assertNullable(esquemas, "LoteComprasPeticion", "destinos");
        assertNullable(esquemas, "LoteComprasDestino", "idBloque");
        assertNoNullable(esquemas, "LoteComprasDestino", "idProv");
        // destino es una $ref: OpenAPI 3.0 ignora "nullable" junto a un $ref, así que el contrato lo publica como
        // DestinoPedido requerido aunque el servidor acepta nulo (regla por defecto). La web debe enviar {idBloque: null}.
        assertTrue(esquemas.path("CompraEditarRequest").path("properties").path("destino").path("$ref").asText().endsWith("/DestinoPedido"));
        assertNullable(esquemas, "DestinoPedido", "idBloque");
        assertNoNullable(esquemas, "LineaVista", "idCompra", "updatedAt");
        assertNullable(esquemas, "BloqueCompraMoverRequest", "idBloque");
        assertNoNullable(esquemas, "BloqueCompraJuntarRequest", "destino", "lineas");
        assertNullable(esquemas, "BloqueCompraNotaRequest", "nota");
        assertNoNullable(esquemas, "BloqueCompraSepararRespuesta", "idBloque");
    }

    /** 0.9.15 (spec «Añadir otro» §4): los otros pedidos dentro del bloque de su proveedor. */
    @Test void elContratoPublicaLosOtrosEnBloques() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        assertTrue(paths.path("/api/compras-otros/{id}/bloque").has("patch"), "falta PATCH /api/compras-otros/{id}/bloque");
        assertTrue(refDelCuerpo(paths, "/api/compras-otros/{id}/bloque", "patch").endsWith("/BloqueCompraMoverRequest"));

        assertNullable(esquemas, "CompraOtro", "idBloque", "fechaBloque", "notaBloque", "bloqueUpdatedAt");
        assertNoNullable(esquemas, "CompraOtro", "bloqueAntiguo");

        assertNullable(esquemas, "LoteComprasPeticion", "otros");
        assertTrue(esquemas.path("LoteComprasPeticion").path("properties").path("otros").path("items").path("$ref").asText()
                .endsWith("/LoteComprasOtrosLinea"), "otros es una lista de LoteComprasOtrosLinea");
        assertNoNullable(esquemas, "LoteComprasRespuesta", "idsCreados", "idsOtrosCreados");
        assertEquals("integer", esquemas.path("LoteComprasRespuesta").path("properties").path("idsOtrosCreados")
                .path("items").path("type").asText(), "idsOtrosCreados debe ser una lista de enteros");

        // tipo: required como todas las propiedades (OpenApiConfig) y nullable; el servidor también lo acepta ausente.
        assertNullable(esquemas, "LineaVista", "tipo");
        assertTrue(esquemas.path("LineaVista").path("required").toString().contains("\"tipo\""), "LineaVista.tipo debe ser required");
        List<String> valores = new ArrayList<>();
        esquemas.path("LineaVista").path("properties").path("tipo").path("enum").forEach(v -> valores.add(v.asText()));
        assertEquals(List.of("PIEZA", "OTRO"), valores);

        // destino es una $ref (OpenAPI 3.0 ignora "nullable" junto a un $ref), como CompraEditarRequest.destino.
        assertTrue(esquemas.path("CompraOtroEditarRequest").path("properties").path("destino").path("$ref").asText()
                .endsWith("/DestinoPedido"), "CompraOtroEditarRequest.destino referencia DestinoPedido");
    }

    /** «Pedidos» como la hoja (spec §7): las cuatro rutas y sus esquemas, con su nulabilidad. */
    @Test void elContratoPublicaLosPedidosComoLaHoja() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        for (String operacion : List.of("get /api/pedidos/filas", "get /api/pedidos/filas/{id}/recomendados",
                "put /api/pedidos/filas/{id}/imei", "put /api/pedidos/filas/{id}/falta-enviar", "put /api/pedidos/filas/{id}/marca",
                "put /api/pedidos/filas/{id}/validacion", "post /api/pedidos/sincronizados", "post /api/pedidos/asociaciones", "get /api/pedidos/asociaciones", "get /api/bot/devoluciones", "post /api/bot/movimientos",
                "get /api/pedidos/filas/{id}/cambios", "get /api/pedidos/fuentes",
                "get /api/pedidos/filas/{id}/etiqueta")) {
            String[] partes = operacion.split(" ", 2);
            assertTrue(paths.path(partes[1]).has(partes[0]), () -> "falta la ruta " + operacion + " en el contrato");
        }
        assertTrue(paths.path("/api/pedidos/filas/{id}/etiqueta").path("get").path("responses").path("200").path("content")
                .has("application/pdf"), "la etiqueta responde un pdf");
        for (String nombre : List.of("desde", "hasta", "buscar")) {
            assertFalse(parametro(paths, "/api/pedidos/filas", "get", nombre).path("required").asBoolean(true),
                    () -> nombre + " debe ser opcional");
        }
        for (String esquema : List.of("FilaVista", "ListaFilas", "FuenteVista", "RecomendadorCandidato", "PeticionImei", "CambioImei",
                "PeticionFaltaEnviar", "PeticionMarca", "SincronizadosPeticion", "SincronizadosPedidoImeis", "SincronizadosRespuesta",
                "PeticionAsociaciones", "PeticionAsociacionesPar", "RespuestaAsociaciones", "EstadoAsociaciones",
                "EstadoAsociacionesPasada", "EstadoAsociacionesRevisar"))
            assertTrue(esquemas.has(esquema), () -> "falta el esquema " + esquema + "; publicados: " + nombres(esquemas));

        assertNullable(esquemas, "FilaVista", "sku", "imei", "pedido", "fechaCompra", "envioFecha", "transportista", "seguimiento", "impresaEn",
                "nivel", "motivo", "skuMovil", "caja", "canal", "faltaEnviarEn", "sincronizadaEn", "marca", "marcaNota", "marcaEn", "marcaPor",
                "asociadaEn", "asociadaOrigen", "validadaEn", "validadaPor", "motivoValidado", "imeiReservado", "reservadaEn");
        assertNoNullable(esquemas, "PeticionAsociaciones", "canal", "pares");
        assertNullable(esquemas, "PeticionAsociacionesPar", "pedido", "imei");
        // Estadísticas: swagger-core aplicaba el nullable de un $ref al componente; ahora solo a la propiedad.
        for (String c : List.of("KpiEstadisticas", "EstPeriodo", "EstObjetivo"))
            assertFalse(esquemas.path(c).has("nullable"), c + " no debe ser nullable como componente");
        com.reparaciones.servidor.estadisticas.Vistas.REFERENCIAS_NULABLES.forEach((esquema, propiedades) -> {
            for (String p : propiedades) {
                JsonNode prop = esquemas.path(esquema).path("properties").path(p);
                assertTrue(prop.path("nullable").asBoolean(false), esquema + "." + p + " nullable");
                assertTrue(prop.path("allOf").path(0).path("$ref").asText().startsWith("#/components/schemas/"), esquema + "." + p + " allOf -> $ref");
                assertTrue(esquemas.path(esquema).path("required").toString().contains("\"" + p + "\""), esquema + "." + p + " sigue required");
            }
        });
        assertFalse(esquemas.path("EstFilaTecnico").path("properties").path("kpi").has("nullable"), "EstFilaTecnico.kpi no es nullable");
        // Rendimiento: los parámetros con que se calculó el mes (null si no los tiene); Objetivos sigue sin nulos
        JsonNode parametros = esquemas.path("VistaTecnicos").path("properties").path("parametros");
        assertTrue(parametros.path("nullable").asBoolean(false), "VistaTecnicos.parametros nullable");
        assertEquals("#/components/schemas/VistasRendimientoObjetivos", parametros.path("allOf").path(0).path("$ref").asText());
        assertTrue(esquemas.path("VistaTecnicos").path("required").toString().contains("\"parametros\""));
        assertFalse(esquemas.path("VistasRendimientoObjetivos").has("nullable"), "Objetivos no es nullable como componente");
        assertTrue(esquemas.path("EstSerie").path("properties").path("valores").path("items").path("nullable").asBoolean(false),
                "EstSerie.valores admite null en sus elementos");
        assertNoNullable(esquemas, "RespuestaAsociaciones", "confirmadas", "intercambiadas", "puestas", "yaEstaban", "paraRevisar", "descartadas", "ajenos");
        assertNoNullable(esquemas, "EstadoAsociaciones", "canales");
        assertNoNullable(esquemas, "EstadoAsociacionesPasada", "canal", "cuando", "confirmadas", "intercambiadas", "puestas", "yaEstaban",
                "paraRevisar", "descartadas", "revisar");
        assertNullable(esquemas, "EstadoAsociacionesPasada", "libroModificado", "error", "errorEn");
        assertNoNullable(esquemas, "EstadoAsociacionesRevisar", "pedido", "imei", "motivo", "vistoEn");
        assertTrue(paths.path("/api/pedidos/asociaciones").path("get").path("responses").path("200").toString()
                .contains("/EstadoAsociaciones\""), "el GET devuelve EstadoAsociaciones");
        assertNoNullable(esquemas, "FilaVista", "idFila", "fecha", "plataforma", "estado", "editable", "tieneEtiqueta");
        assertNoNullable(esquemas, "ListaFilas", "filas", "hayMas");
        assertNullable(esquemas, "FuenteVista", "ultimaBuena", "resultado", "skuDesconocidos", "motivo", "aviso");
        assertNoNullable(esquemas, "FuenteVista", "fuente", "filas", "nivel");
        assertNullable(esquemas, "PeticionImei", "imei", "imeiAnterior");
        assertNullable(esquemas, "CambioImei", "usuario", "imeiAnterior", "imeiNuevo");
        assertNoNullable(esquemas, "CambioImei", "fecha", "tipo");
        assertNullable(esquemas, "PeticionFaltaEnviar", "falta");
        assertNullable(esquemas, "PeticionMarca", "marca", "nota", "marcaAnterior");
        assertNullable(esquemas, "PeticionValidacion", "validar", "imeiAnterior");
        assertNullable(esquemas, "CambioImei", "detalle");
        assertNoNullable(esquemas, "RecomendadorCandidato", "imei", "nivel");
        assertNullable(esquemas, "RecomendadorCandidato", "sku", "caja");
    }

    /** La lista de IMEI vendidos para el bot (spec «lista de IMEI vendidos para el bot» §3): ruta, parametro opcional y esquema. */
    @Test void elContratoPublicaLosVendidosParaElBot() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");
        assertTrue(paths.path("/api/pedidos/vendidos").has("get"), "falta GET /api/pedidos/vendidos");
        assertFalse(parametro(paths, "/api/pedidos/vendidos", "get", "dias").path("required").asBoolean(true), "dias es opcional");
        assertFalse(parametro(paths, "/api/pedidos/vendidos", "get", "canal").path("required").asBoolean(true), "canal es opcional");
        assertFalse(esquemas.path("Vendido").path("properties").has("plataforma"), "plataforma no se publica");
        assertTrue(esquemas.has("Vendido"), () -> "falta el esquema Vendido; publicados: " + nombres(esquemas));
        assertNoNullable(esquemas, "Vendido", "imei", "fechaImei");
        assertNullable(esquemas, "Vendido", "sku", "canal", "pedido");
    }

    /** «Pedidos como la hoja» (spec §8): la carga a mano del histórico, solo ADMIN, con su estado y su informe. */
    @Test void elContratoPublicaLaCargaDelHistoricoDeLaHoja() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        JsonNode ruta = paths.path("/api/pedidos/historico");
        assertTrue(ruta.has("post"), "falta POST /api/pedidos/historico");
        assertTrue(ruta.has("get"), "falta GET /api/pedidos/historico");
        assertCodigos(paths, "/api/pedidos/historico", "post", "202", "400", "409");
        assertCodigos(paths, "/api/pedidos/filas/{id}/imei", "put", "200", "400", "404", "409");
        assertCodigos(paths, "/api/pedidos/filas/{id}/falta-enviar", "put", "200", "400", "404", "409");
        assertCodigos(paths, "/api/pedidos/filas/{id}/marca", "put", "200", "400", "404", "409");
        assertCodigos(paths, "/api/pedidos/filas/{id}/validacion", "put", "200", "400", "404", "409");
        assertCodigos(paths, "/api/pedidos/sincronizados", "post", "200", "400", "401", "404");
        assertCodigos(paths, "/api/pedidos/asociaciones", "post", "200", "400", "401", "404");
        assertTrue(ruta.path("post").path("responses").path("202").toString().contains("/CargaHistoricoEstadoCarga\""),
                "el 202 devuelve el estado");
        assertTrue(ruta.path("get").path("responses").path("200").toString().contains("/CargaHistoricoEstadoCarga\""));
        for (String esquema : List.of("CargaHistoricoEstadoCarga", "InformeCarga"))
            assertTrue(esquemas.has(esquema), () -> "falta el esquema " + esquema + "; publicados: " + nombres(esquemas));

        assertNoNullable(esquemas, "CargaHistoricoEstadoCarga", "estado");
        assertEquals(List.of("NUNCA", "EN_CURSO", "OK", "ERROR"), valoresDe(esquemas.path("CargaHistoricoEstadoCarga").path("properties").path("estado")));
        assertNullable(esquemas, "CargaHistoricoEstadoCarga", "empezo", "acabo", "motivo");
        // informe (null salvo en OK) es una $ref: OpenAPI 3.0 ignora "nullable" junto a un $ref, como CompraEditarRequest.destino.
        assertTrue(esquemas.path("CargaHistoricoEstadoCarga").path("properties").path("informe").path("$ref").asText().endsWith("/InformeCarga"));
        assertNoNullable(esquemas, "InformeCarga", "filasLeidas", "cargadasHistorico", "descartadasVacias", "sinFechaHeredada",
                "sinFechaDescartada", "incidenciasDescartadas", "pendientesSinImeiNoCargadas", "imeiNoEsImei", "traspasadasA", "traspasadasB", "traspasadasC", "yaPuesto", "conflicto",
                "casadasSinImei", "sinPareja", "yaVendidoNsys", "ventaAnterior", "plataformas");
        assertEquals("integer", esquemas.path("InformeCarga").path("properties").path("plataformas").path("additionalProperties").path("type").asText());
    }

    private static List<String> valoresDe(JsonNode propiedad) {
        List<String> v = new java.util.ArrayList<>();
        propiedad.path("enum").forEach(n -> v.add(n.asText()));
        return v;
    }

    /** 0.9.9 (ampliación): piezas de cada proveedor y lo pendiente en el listado de Stock (spec 2026-10-11 §4 y 2026-10-12 §4.3). */
    @Test void elContratoPublicaLasPiezasDeCadaProveedor() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        JsonNode piezas = paths.path("/api/proveedores/{idProv}/piezas");
        assertTrue(piezas.has("get"), "falta GET /api/proveedores/{idProv}/piezas");
        assertTrue(piezas.has("put"), "falta PUT /api/proveedores/{idProv}/piezas");
        assertFalse(paths.has("/api/proveedores/{idProv}/componentes"), "el PUT por referencias ya no existe");
        assertTrue(refDelCuerpo(paths, "/api/proveedores/{idProv}/piezas", "put").endsWith("/ProveedorPiezasRequest"));
        assertNoNullable(esquemas, "ProveedorPiezasRequest", "tipos");
        assertNoNullable(esquemas, "ProveedorPiezasTipoRequest", "prefijo", "excluidos");
        assertNoNullable(esquemas, "ProveedorPiezasTipo", "prefijo", "vende", "modelos", "excluidos");
        assertTrue(piezas.path("get").path("responses").path("200").toString().contains("/ProveedorPiezasTipo\""),
                "el GET devuelve una lista de ProveedorPiezasTipo");
        assertNullable(esquemas, "Componente", "pendiente", "proveedores");
        JsonNode items = esquemas.path("Componente").path("properties").path("proveedores").path("items");
        assertEquals("integer", items.path("type").asText());
        assertFalse(items.path("nullable").asBoolean(), "los ids de proveedor no son nulos");
    }

    /**
     * Sub-proyecto 4b (spec §4.5): los dos lotes de pedidos con sus esquemas, los nulos que el servidor ya mandaba en
     * los pedidos (el tipo generado mentía: inventario de Pedidos §22) y el precioEur ignorado de las cuatro peticiones.
     */
    @Test void elContratoPublicaLosLotesYLosNulosDePedidos() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token))
                .andReturn().getResponse();
        assertEquals(200, res.getStatus());

        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        for (String ruta : List.of("/api/compras/lote", "/api/compras-otros/lote")) {
            assertTrue(paths.path(ruta).has("post"), () -> "falta POST " + ruta + " en el contrato");
        }
        for (String esquema : List.of("LoteComprasPeticion", "LoteComprasLinea", "LoteComprasSolicitudes",
                "LoteComprasRespuesta", "LoteComprasOtrosPeticion", "LoteComprasOtrosLinea")) {
            assertTrue(esquemas.has(esquema),
                    () -> "falta el esquema " + esquema + "; publicados: " + nombres(esquemas));
        }
        assertTrue(refDelCuerpo(paths, "/api/compras/lote", "post").endsWith("/LoteComprasPeticion"));
        assertTrue(refDelCuerpo(paths, "/api/compras-otros/lote", "post").endsWith("/LoteComprasOtrosPeticion"));
        assertTrue(refDeLaRespuesta(paths, "/api/compras/lote", "post", "200").endsWith("/LoteComprasRespuesta"));
        assertTrue(refDeLaRespuesta(paths, "/api/compras-otros/lote", "post", "200").endsWith("/LoteComprasRespuesta"));

        assertNullable(esquemas, "LoteComprasLinea", "idCom", "idProv");
        assertNoNullable(esquemas, "LoteComprasLinea", "cantidad", "esUrgente", "precioUnidad");
        assertNoNullable(esquemas, "LoteComprasPeticion", "lineas", "solicitudes");
        assertNoNullable(esquemas, "LoteComprasSolicitudes", "urgentes", "preventivas");
        assertNoNullable(esquemas, "LoteComprasRespuesta", "idsCreados");
        assertEquals("integer", esquemas.path("LoteComprasRespuesta").path("properties").path("idsCreados")
                .path("items").path("type").asText(), "idsCreados debe ser una lista de enteros");
        assertNullable(esquemas, "LoteComprasOtrosLinea", "idProv", "concepto");
        assertNoNullable(esquemas, "LoteComprasOtrosLinea", "cantidad", "esUrgente", "precioUnidad");
        assertNoNullable(esquemas, "LoteComprasOtrosPeticion", "lineas");

        assertNullable(esquemas, "CompraComponente", "cantidadRecibida", "fechaLlegada");
        assertNullable(esquemas, "CompraOtro", "cantidadRecibida", "fechaLlegada");
        assertNoNullable(esquemas, "CompraComponente", "idCompra", "cantidad", "estado", "precioEur", "updatedAt");
        assertNoNullable(esquemas, "CompraOtro", "idCompraOtro", "concepto", "cantidad", "estado", "precioEur");

        for (String peticion : List.of("CompraInsertarRequest", "CompraEditarRequest",
                "CompraOtroInsertarRequest", "CompraOtroEditarRequest")) {
            assertNullable(esquemas, peticion, "precioEur");
            assertEquals("number", esquemas.path(peticion).path("properties").path("precioEur").path("type").asText(),
                    () -> peticion + ".precioEur debe seguir siendo number");
        }
    }

    /**
     * Sub-proyecto 6 (spec §4.6): la lista de acciones y el límite del log, el idUsu opcional del borrado de técnicos,
     * los nulos de LogActividad y los códigos reales del alta, el borrado, activar/desactivar y cambiar contraseña
     * (antes el contrato decía 200 con un objeto vacío donde el servidor responde 201/204).
     */
    @Test void elContratoPublicaLaGestion() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token))
                .andReturn().getResponse();
        assertEquals(200, res.getStatus());

        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        for (String ruta : List.of("/api/logs", "/api/logs/acciones", "/api/usuarios/tecnicos",
                "/api/usuarios/tecnicos/{idTec}", "/api/usuarios/tecnicos/{idTec}/tiene-reparaciones",
                "/api/auth/cambiar-password")) {
            assertTrue(paths.has(ruta), () -> "falta la ruta " + ruta + " en el contrato");
        }

        JsonNode acciones = paths.path("/api/logs/acciones").path("get").path("responses").path("200")
                .path("content").elements().next().path("schema");
        assertEquals("array", acciones.path("type").asText(), "GET /api/logs/acciones devuelve una lista");
        assertEquals("string", acciones.path("items").path("type").asText(), "…de textos");

        JsonNode limite = parametro(paths, "/api/logs", "get", "limite");
        assertEquals("query", limite.path("in").asText());
        assertFalse(limite.path("required").asBoolean(true), "limite es opcional (el JavaFX no lo manda)");
        assertEquals("integer", limite.path("schema").path("type").asText());

        JsonNode idUsu = parametro(paths, "/api/usuarios/tecnicos/{idTec}", "delete", "idUsu");
        assertFalse(idUsu.path("required").asBoolean(true), "idUsu del DELETE pasa a opcional (se ignora)");

        assertNullable(esquemas, "LogActividad", "detalle", "motivo");
        assertNoNullable(esquemas, "LogActividad", "idLog", "fecha", "nombreUsuario", "accion");

        assertCodigos(paths, "/api/usuarios/tecnicos", "post", "201", "409", "422");
        assertCodigos(paths, "/api/usuarios/tecnicos/{idTec}", "delete", "204", "404", "409");
        assertCodigos(paths, "/api/usuarios/tecnicos/{idTec}/activar", "patch", "204", "404");
        assertCodigos(paths, "/api/usuarios/tecnicos/{idTec}/desactivar", "patch", "204", "404");
        // 1.4.0: Gestión › Usuarios con roles que se suman.
        assertCodigos(paths, "/api/usuarios", "post", "201", "409", "422");
        assertCodigos(paths, "/api/usuarios/{idUsu}/roles", "put", "204", "404", "409", "422");
        assertCodigos(paths, "/api/usuarios/{idUsu}/activar", "patch", "204", "404", "409");
        assertCodigos(paths, "/api/usuarios/{idUsu}/desactivar", "patch", "204", "404", "409");
        assertCodigos(paths, "/api/usuarios/{idUsu}", "delete", "204", "404", "409");
        assertCodigos(paths, "/api/usuarios/{idUsu}/tiene-historial", "get", "200", "404");
        assertCodigos(paths, "/api/auth/cambiar-password", "patch", "204", "422", "429");
    }

    /** 0.9.17, pieza 1 del módulo de teléfonos: el stock de teléfonos y el rastro (spec 2026-10-16 §8). */
    @Test void elContratoPublicaElStockDeTelefonos() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        for (String ruta : List.of("/api/stock-telefonos", "/api/stock-telefonos/estado", "/api/stock-telefonos/buscar",
                "/api/stock-telefonos/{imeiSn}", "/api/stock-telefonos/{imeiSn}/rastro", "/api/stock-telefonos/importaciones")) {
            assertTrue(paths.has(ruta), () -> "falta la ruta " + ruta + " en el contrato");
        }
        assertTrue(refDeLaRespuesta(paths, "/api/stock-telefonos/estado", "get", "200").endsWith("/StockTelefonosEstadoImportacion"));
        assertTrue(refDeLaRespuesta(paths, "/api/stock-telefonos/{imeiSn}", "get", "200").endsWith("/StockTelefonosFichaMovil"));
        JsonNode imei = parametro(paths, "/api/stock-telefonos/buscar", "get", "imei");
        assertEquals("query", imei.path("in").asText());

        assertNullable(esquemas, "StockTelefonosMovilStock", "modelo", "modeloMaestro", "capacidad", "color", "sku", "ubicacion", "dias");
        assertNoNullable(esquemas, "StockTelefonosMovilStock", "imeiSn", "lote", "grado", "bateriaNueva", "esEsim", "estado",
                "trabajos");
        // 0.9.18: los trabajos abiertos de cada móvil (spec 2026-10-19 §6.1).
        assertNullable(esquemas, "TrabajoAbierto", "entregado");
        assertNoNullable(esquemas, "TrabajoAbierto", "categoria", "tecnico", "desde");
        assertNullable(esquemas, "StockTelefonosEstadoImportacion", "ultimaExportacion", "ultimoFallo", "motivoFallo");
        assertNoNullable(esquemas, "StockTelefonosEstadoImportacion", "nivel");
        assertNullable(esquemas, "StockTelefonosMovilBuscado", "modelo", "modeloMaestro", "capacidad", "color", "ubicacion", "fechaVenta");
        assertNoNullable(esquemas, "StockTelefonosMovilBuscado", "imeiSn", "estado");
        assertNullable(esquemas, "StockTelefonosFichaMovil", "modelo", "modeloMaestro", "capacidad", "color", "gradoAnterior",
                "sku", "ubicacion", "dias", "fechaVenta", "revisadoEl", "pendienteRevisionDesde");
        assertNoNullable(esquemas, "StockTelefonosFichaMovil", "imeiSn", "lote", "grado", "bateriaNueva", "estado", "entradas",
                "revisadoDevolucion");
        assertNullable(esquemas, "EventoRastro", "lote", "de", "a", "aNsys", "idRep", "tecnico", "categoria", "revision");
        assertNoNullable(esquemas, "EventoRastro", "fecha", "soloDia", "fuente", "tipo");
        // 0.9.21 (spec «SKU del taller» §4): lo que vale, con lo de NSYS al lado cuando el taller lo cambia.
        assertNullable(esquemas, "StockTelefonosMovilStock", "colorNsys", "gradoNsys", "skuNsys");
        assertNullable(esquemas, "StockTelefonosFichaMovil", "colorNsys", "gradoNsys", "skuNsys", "ponerProducto", "ponerGrado");
        assertNoNullable(esquemas, "StockTelefonosFichaMovil", "porPasar");
        assertNullable(esquemas, "StockTelefonosMovilBuscado", "colorNsys");
        assertNullable(esquemas, "StockTelefonosMovilComprobado", "colorNsys", "gradoNsys");
        assertNullable(esquemas, "EventoRastro", "dato", "origen", "motivo");

        // 0.9.18: comprobar una lista de IMEIs (spec 2026-10-19 §6.2).
        assertTrue(refDelCuerpo(paths, "/api/stock-telefonos/comprobar", "post").endsWith("/StockTelefonosPeticionComprobar"));
        assertNoNullable(esquemas, "StockTelefonosPeticionComprobar", "imeis");
        assertNullable(esquemas, "StockTelefonosMovilComprobado", "modelo", "modeloMaestro", "capacidad", "color", "grado",
                "ubicacion", "estado", "fechaVenta");
        assertNoNullable(esquemas, "StockTelefonosMovilComprobado", "imei", "encontrado", "bateriaNueva", "trabajos");

        // 0.9.18: lista de importaciones de la píldora (spec 2026-10-19 §6.5). `historico` siempre viene (con total = 0
        // si no hay ninguna importación HISTORICO), para no depender de un objeto nullable junto a un $ref.
        assertTrue(refDeLaRespuesta(paths, "/api/stock-telefonos/importaciones", "get", "200")
                .endsWith("/StockTelefonosListaImportaciones"));
        assertEquals("query", parametro(paths, "/api/stock-telefonos/importaciones", "get", "limite").path("in").asText());
        assertNoNullable(esquemas, "StockTelefonosListaImportaciones", "importaciones", "historico");
        assertNullable(esquemas, "StockTelefonosFilaImportacion", "segundos", "motivo");
        assertNoNullable(esquemas, "StockTelefonosFilaImportacion", "fichero", "fechaExportacion", "resultado", "filas", "cambios");
        assertNullable(esquemas, "StockTelefonosProgresoHistorico", "ultimo", "hasta");
        assertNoNullable(esquemas, "StockTelefonosProgresoHistorico", "total", "hechos");

        // 0.9.21 (spec «SKU del taller» §4): la corrección a mano, la lista «Por pasar a NSYS» y las opciones del diálogo.
        for (String ruta : List.of("/api/stock-telefonos/por-pasar", "/api/stock-telefonos/{imeiSn}/colores",
                "/api/stock-telefonos/{imeiSn}/taller", "/api/stock-telefonos/por-pasar/tarjetas",
                "/api/stock-telefonos/por-pasar/hecho", "/api/stock-telefonos/por-pasar/avisos/{idAviso}/revisado",
                "/api/stock-telefonos/por-pasar/plantilla-color", "/api/stock-telefonos/por-pasar/plantilla-altas",
                "/api/stock-telefonos/por-pasar/descarte")) {
            assertTrue(paths.has(ruta), () -> "falta la ruta " + ruta + " en el contrato");
        }
        for (String esquema : List.of("TarjetasPorPasar", "FilaColorNsys", "FilaGradoNsys", "FilaAltaNsys", "FilaRevisarNsys",
                "PorPasarPeticionHecho", "PorPasarPeticionDeshacer", "FilaDescartadaNsys", "PorPasarPeticionDescarte",
                "PorPasarPeticionDeshacerDescarte")) {
            assertTrue(esquemas.has(esquema), () -> "falta el esquema " + esquema + "; publicados: " + nombres(esquemas));
        }
        // «Fuera de su caja»: la quinta tarjeta de «Por pasar a NSYS».
        assertTrue(esquemas.has("FilaCajaNsys"), () -> "falta el esquema FilaCajaNsys; publicados: " + nombres(esquemas));
        assertTrue(esquemas.path("TarjetasPorPasar").path("properties").has("cajas"), "TarjetasPorPasar no lleva «cajas»");
        assertNullable(esquemas, "FilaCajaNsys", "modelo", "modeloMaestro", "capacidad", "color", "gradoNsys", "caja", "ubicacion");
        assertNoNullable(esquemas, "FilaCajaNsys", "imeiSn", "esEsim", "grado", "cajaQueToca");
        assertTrue(refDelCuerpo(paths, "/api/stock-telefonos/{imeiSn}/taller", "put").endsWith("/StockTelefonosPeticionTaller"));
        assertTrue(refDelCuerpo(paths, "/api/stock-telefonos/{imeiSn}/taller", "delete").endsWith("/StockTelefonosPeticionVolver"));
        assertTrue(refDeLaRespuesta(paths, "/api/stock-telefonos/{imeiSn}/colores", "get", "200").endsWith("/OpcionesTaller"));
        assertNullable(esquemas, "StockTelefonosPeticionTaller", "color", "grado");
        assertNoNullable(esquemas, "StockTelefonosPeticionTaller", "motivo");
        assertNullable(esquemas, "StockTelefonosPeticionVolver", "motivo");
        assertNullable(esquemas, "FilaPorPasar", "modelo", "modeloMaestro", "capacidad", "productoNsys", "gradoNsys",
                "ponerProducto", "ponerGrado", "sku");
        assertNoNullable(esquemas, "FilaPorPasar", "imeiSn", "porQue", "desde");
        assertNullable(esquemas, "PorQueTaller", "usuario", "motivo", "idRep");
        assertNoNullable(esquemas, "PorQueTaller", "dato", "origen");
        assertNullable(esquemas, "OpcionesTaller", "productoActual");
        assertNoNullable(esquemas, "OpcionesTaller", "colores", "skus");
        assertNullable(esquemas, "OpcionColor", "producto");
        assertNoNullable(esquemas, "OpcionColor", "color");
        assertTrue(refDelCuerpo(paths, "/api/stock-telefonos/por-pasar/descarte", "put").endsWith("/PorPasarPeticionDescarte"));
        assertTrue(refDelCuerpo(paths, "/api/stock-telefonos/por-pasar/descarte", "delete").endsWith("/PorPasarPeticionDeshacerDescarte"));
        assertNoNullable(esquemas, "PorPasarPeticionDescarte", "imeiSn", "motivo");
        assertNoNullable(esquemas, "PorPasarPeticionDeshacerDescarte", "imeiSn");
        assertNullable(esquemas, "FilaAltaNsys", "descartadoAntesPor", "descartadoAntesEn", "descartadoAntesMotivo");
        assertNullable(esquemas, "FilaDescartadaNsys", "modelo", "descartadoPor");
        assertNoNullable(esquemas, "FilaDescartadaNsys", "imeiSn", "ultimoTrabajo", "categoria", "descartadoEn", "motivo");
        assertNoNullable(esquemas, "TarjetasPorPasar", "descartadas");
        // 0.9.22 pieza 4 (spec §4-§6): «Sin grado en NSYS», los que han vuelto y la batería recordada en el diálogo.
        assertTrue(esquemas.has("FilaSinGradoNsys"), () -> "falta el esquema FilaSinGradoNsys; publicados: " + nombres(esquemas));
        assertNoNullable(esquemas, "TarjetasPorPasar", "sinGrado");
        assertNullable(esquemas, "FilaSinGradoNsys", "modelo", "modeloMaestro", "capacidad", "gradoNsys", "bateriaIdRep",
                "bateriaNueva", "bateriaEn", "vendidoEn", "bajaEn", "vueltoDesde");
        assertNoNullable(esquemas, "FilaSinGradoNsys", "imeiSn", "ultimoTrabajo", "ultimoTrabajoEn", "categoria");
        for (String fila : List.of("FilaColorNsys", "FilaGradoNsys", "FilaRevisarNsys"))
            assertNullable(esquemas, fila, "vendidoEn", "bajaEn", "vueltoDesde");
        assertNullable(esquemas, "OpcionesTaller", "bateriaIdRep", "bateriaNueva", "bateriaEn");
        assertNoNullable(esquemas, "SkuMaestro", "color", "grado", "sku");
        assertNullable(esquemas, "FilaColorNsys", "colorDe", "colorA", "ponerProducto", "hechoPor", "hechoEn", "hechoVolvio");
        assertNullable(esquemas, "FilaGradoNsys", "gradoDe", "gradoA", "hechoEn", "hechoVolvio");
        assertNullable(esquemas, "FilaAltaNsys", "modelo", "tecnico", "cliente", "hechoEn", "hechoVolvio");
        assertNullable(esquemas, "FilaRevisarNsys", "modelo", "causa", "usuario");
        assertNullable(esquemas, "FilaPorPasar", "ponerProducto");
        assertTrue(esquemas.path("FilaPorPasar").path("properties").has("ponerCompruebalo"));
        assertTrue(esquemas.path("OpcionColor").path("properties").has("compruebalo"));
        assertTrue(esquemas.path("StockTelefonosFichaMovil").path("properties").has("ponerCompruebalo"));
        // 0.9.24 (spec «La descripción del móvil dice si es eSIM» §2.3): esEsim, no nullable, en lo que lleva la descripción.
        for (String esquema : List.of("StockTelefonosFichaMovil", "StockTelefonosMovilBuscado", "StockTelefonosMovilComprobado",
                "FilaColorNsys", "FilaGradoNsys", "FilaRevisarNsys", "FilaSinGradoNsys"))
            assertNoNullable(esquemas, esquema, "esEsim");
        // 0.9.25 (spec «Qué revisar» §10.10): la ruta de los vendidos se retiró y no debe volver.
        assertFalse(paths.has("/api/stock-telefonos/vendidos"), "los vendidos ya no existen");
        assertFalse(esquemas.has("StockTelefonosMovilVendido"), "los vendidos ya no existen");
        // 0.9.25 (spec «Qué revisar» §10.3): el Excel para imprimir.
        assertTrue(refDelCuerpo(paths, "/api/stock-telefonos/que-revisar/excel", "post").endsWith("/StockTelefonosPeticionExcel"));
        assertNoNullable(esquemas, "StockTelefonosPeticionExcel", "hoja", "columnas", "filas");
        assertTrue(paths.path("/api/stock-telefonos/que-revisar/excel").path("post").path("responses").path("200").path("content")
                .has("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"), "el Excel responde un xlsx");
        // 0.9.26 (spec «cajas del cambio de color» §5.1): la caja de NSYS de cada fila de «Cambio de color».
        assertNullable(esquemas, "FilaColorNsys", "caja");
    }

    /** 0.9.21 (spec «SKU del taller», pieza 2, §2.4): la banda del formulario. */
    @Test void elContratoPublicaLaPreviaDelSkuDelTaller() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");
        String ruta = "/api/reparaciones/sku-taller/previsualizar";
        assertTrue(paths.has(ruta), "falta la ruta de la previsualización del SKU del taller");
        assertTrue(refDelCuerpo(paths, ruta, "post").endsWith("/PeticionPreviaTaller"));
        assertTrue(refDeLaRespuesta(paths, ruta, "post", "200").endsWith("/PreviaTaller"));
        assertNoNullable(esquemas, "PeticionPreviaTaller", "imei", "filas");
        assertNullable(esquemas, "FilaPreviaTaller", "idRep");
        assertNoNullable(esquemas, "FilaPreviaTaller", "idCom", "reutilizada");
        assertNoNullable(esquemas, "PreviaTaller", "enNsys", "antes", "despues", "colorSinDeducir", "gradoSinCalcular");
        assertNullable(esquemas, "ValoresTaller", "color", "grado");
    }

    /** Las 24 rutas de la primera generación que la 0.9.0 dejó en 403 con aviso (spec sp7b §4.1 y D7; tarea 27). Se borraron el
     *  03/11 tras más de un mes sin ningún intento en producción. Las que comparten ruta con una viva solo pierden su método. */
    private static final List<String> RETIRADAS = List.of(
            "get /api/componentes", "post /api/componentes", "get /api/componentes/stock-bajo", "get /api/componentes/chasis",
            "get /api/componentes/evolucion-stock", "patch /api/componentes/{idCom}/stock", "delete /api/componentes/{idCom}",
            "get /api/compras/en-camino",
            "get /api/reparacion-componentes/{idRep}", "post /api/reparacion-componentes",
            "delete /api/reparacion-componentes/{idRep}/{idCom}", "patch /api/reparacion-componentes/{idRep}/incidencia",
            "get /api/reparaciones", "post /api/reparaciones", "get /api/reparaciones/imei/{imei}/count",
            "get /api/reparaciones/historial/imei/{imei}", "get /api/reparaciones/asignaciones/imei/{imei}",
            "get /api/reparaciones/imei/{imei}/tecnicos-asignados", "get /api/reparaciones/estadisticas",
            "patch /api/reparaciones/{idRep}/completar",
            "post /api/tecnicos", "delete /api/tecnicos/{idTec}",
            "get /api/telefonos", "get /api/telefonos/{imei}/exists");

    /** 1.11.0: horario por técnico. */
    @Test void elContratoPublicaElHorario() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        assertTrue(paths.path("/api/usuarios/{idUsu}/horario").has("get"), "falta GET …/horario");
        assertTrue(paths.path("/api/usuarios/{idUsu}/horario/{desde}").has("put"), "falta PUT …/horario/{desde}");
        assertTrue(paths.path("/api/usuarios/{idUsu}/horario/{desde}").has("delete"), "falta DELETE …/horario/{desde}");
        assertNullable(esquemas, "UsuarioVista", "horarioDesde", "horarioDias");
        assertNullable(esquemas, "PeriodoHorario", "hasta");
        assertNoNullable(esquemas, "PeriodoHorario", "desde", "taller", "dias");
        assertNoNullable(esquemas, "CargaTecnicosRespuestaFilaCarga", "horasHoy", "horarioPropio");
        // 1.20.0 (spec 2026-12-28-salida-del-dia §4.1): la salida marcada hoy y quién la marcó.
        assertNullable(esquemas, "CargaTecnicosRespuestaFilaCarga", "salidaHoy", "salidaHoyPor");
        // 1.20.0 (§8.2): lo hecho hoy por pieza o tarea. La lista es nullable; TareaHecha, como componente, no (si lo fuera,
        // el tipo de la web saldría «{…} | null»).
        assertNullable(esquemas, "CargaTecnicosRespuestaFilaCarga", "hechoPorTarea");
        JsonNode hechoPorTarea = esquemas.path("CargaTecnicosRespuestaFilaCarga").path("properties").path("hechoPorTarea");
        assertEquals("array", hechoPorTarea.path("type").asText());
        assertEquals("#/components/schemas/CargaTecnicosRespuestaTareaHecha", hechoPorTarea.path("items").path("$ref").asText());
        assertFalse(esquemas.path("CargaTecnicosRespuestaTareaHecha").has("nullable"), "TareaHecha no es nullable como componente");
        assertNoNullable(esquemas, "CargaTecnicosRespuestaTareaHecha", "tarea", "cantidad");
        assertNullable(esquemas, "CargaTecnicosRespuestaTareaHecha", "detalle");
        // 1.20.0 (§5): GET y PUT de las salidas de un técnico.
        assertCodigos(paths, "/api/tecnicos/{idTec}/salidas", "get", "200", "404");
        assertCodigos(paths, "/api/tecnicos/{idTec}/salidas", "put", "200", "404", "422");
        assertNullable(esquemas, "SalidasVista", "entradaHoy", "salidaNormalHoy");
        assertNoNullable(esquemas, "SalidasVista", "hoy", "dias", "marcadas", "saltados");
        assertNullable(esquemas, "SalidasMarcada", "por");
        assertNoNullable(esquemas, "SalidasMarcada", "fecha", "salida");
        assertNullable(esquemas, "SalidasCambio", "salida", "hasta", "quitar");
    }

    /** 1.21.0 (spec 2026-12-29-progreso-tecnicos §5): el progreso del técnico y los días al 100 % del responsable. */
    @Test void elContratoPublicaElProgreso() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");

        // Lo del técnico: sin parámetros (siempre lo suyo) y solo porcentajes (D2).
        assertCodigos(paths, "/api/mi-progreso", "get", "200", "403", "503");
        assertTrue(paths.path("/api/mi-progreso").path("get").path("parameters").isMissingNode(), "mi-progreso no tiene parámetros");
        assertTrue(refDeLaRespuesta(paths, "/api/mi-progreso", "get", "200").endsWith("/MiProgreso"));
        assertEquals(Set.of("fecha", "visible", "mide", "pct", "terminado", "conObjetivo", "racha", "mejor", "esRecord", "dias"),
                Set.copyOf(nombres(esquemas.path("MiProgreso").path("properties"))), "ni puntos ni la cifra del objetivo");
        assertNullable(esquemas, "MiProgreso", "pct");
        assertNoNullable(esquemas, "MiProgreso", "fecha", "visible", "mide", "terminado", "conObjetivo", "racha", "mejor", "esRecord", "dias");
        assertNoNullable(esquemas, "MiProgresoDia", "fecha", "resultado");
        assertEquals(List.of("SUMA", "CORTA", "NEUTRO"), valoresDe(esquemas.path("MiProgresoDia").path("properties").path("resultado")));

        // Lo del responsable.
        assertCodigos(paths, "/api/rendimiento/dias-100", "get", "200", "422");
        assertFalse(parametro(paths, "/api/rendimiento/dias-100", "get", "mes").path("required").asBoolean(true), "mes es opcional");
        assertTrue(refDeLaRespuesta(paths, "/api/rendimiento/dias-100", "get", "200").endsWith("/Dias100"));
        assertNullable(esquemas, "Dias100", "desde");
        assertNoNullable(esquemas, "Dias100", "hoy", "mes", "mesActual", "jornadasTramo", "festivos", "tecnicos");
        // racha, mejorRacha y mejorDia pueden ser null, pero son una $ref: la web lo pone en su tipo (client.ts).
        assertNullable(esquemas, "Dias100FilaTecnico", "ultimoCorte", "mediaMes");
        assertNoNullable(esquemas, "Dias100FilaTecnico", "idTec", "nombre", "conObjetivo", "jornadas", "esteMes", "mesAnterior", "rachas",
                "meses", "dias");
        assertFalse(esquemas.path("Dias100Tramo").has("nullable"), "Tramo no es nullable como componente: es el elemento de rachas");
        assertNullable(esquemas, "Dias100Tramo", "corte", "pctCorte");
        assertNoNullable(esquemas, "Dias100Tramo", "desde", "hasta", "dias");
        assertNoNullable(esquemas, "Dias100Cuenta", "al100", "medidos");
        assertNoNullable(esquemas, "Dias100DiaPct", "fecha", "pct");
        assertNoNullable(esquemas, "Dias100Mes", "mes", "mejorTramo", "desde", "hasta", "objetivo");
        assertNoNullable(esquemas, "Dias100Dia", "fecha", "resultado");
        assertNullable(esquemas, "Dias100Dia", "pct");
        assertEquals(List.of("SUMA", "CORTA", "TERMINADO", "NO_VINO", "FESTIVO", "NO_LABORABLE", "SIN_OBJETIVO", "SIN_FOTO"),
                valoresDe(esquemas.path("Dias100Dia").path("properties").path("resultado")));
    }

    /** 1.15.0: Estadísticas, subproyecto 1. */
    @Test void elContratoPublicaLasEstadisticas() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode paths = JSON.readTree(res.getContentAsString()).get("paths");
        for (String p : List.of("/api/estadisticas/periodos", "/api/estadisticas/dia", "/api/estadisticas/equipo",
                "/api/estadisticas/productividad", "/api/estadisticas/metodo"))
            assertTrue(paths.path(p).has("get"), "falta GET " + p);
        JsonNode esquemas = JSON.readTree(res.getContentAsString()).path("components").path("schemas");
        for (String s : List.of("EstPeriodos", "EstDia", "EstEquipo", "EstProductividad", "EstMetodo", "KpiEstadisticas",
                "FilaRitmo", "FilaCalibracion", "FilaAnotacion", "ControlDatos", "BarraPuntos", "RitmoDia"))
            assertTrue(esquemas.has(s), "falta el esquema " + s);
        assertTrue(paths.path("/api/usuarios/{idUsu}/papel-estadistica").has("put"), "falta PUT …/papel-estadistica");
        assertFalse(paths.has("/api/reparaciones/estadisticas/puntos"), "sigue el endpoint de puntos antiguo");
        assertFalse(paths.has("/api/usuarios/tecnicos/{idTec}/excluir-estadisticas"), "sigue excluir-estadisticas");
        assertFalse(paths.has("/api/usuarios/tecnicos/{idTec}/incluir-estadisticas"), "sigue incluir-estadisticas");
        JsonNode vista = esquemas.path("UsuarioVista").path("properties");
        assertTrue(vista.has("papelEstadistica"));
        assertFalse(vista.has("esEstadistica"));
        // un solo equipo (carga por puntos, D12): el grupo es TALLER o APOYO en la vista y en el PUT
        assertEquals("[\"TALLER\",\"APOYO\"]", vista.path("papelEstadistica").path("enum").toString());
        assertEquals("[\"TALLER\",\"APOYO\"]", esquemas.path("UsuariosPapelRequest").path("properties").path("papel").path("enum").toString());
    }

    /** «Pantalla rota» como etiqueta del IMEI (spec 2026-12-23): una sola ruta PUT y el campo en el resumen. */
    @Test void elContratoPublicaLaPantallaRota() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        JsonNode esquemas = doc.path("components").path("schemas");
        JsonNode ruta = paths.path("/api/reparaciones/asignaciones/{idRep}/pantalla-rota");
        assertTrue(ruta.has("put"), "falta PUT de la asignación");
        assertFalse(ruta.has("patch"), "sigue el PATCH del 21/12");
        assertFalse(ruta.has("get"), "sigue el GET del 21/12");
        assertFalse(paths.has("/api/reparaciones/{idRep}/pantalla-rota"), "siguen las rutas …/{idRep}/pantalla-rota del 21/12");
        assertNullable(esquemas, "ReparacionPantallaRotaRequest", "tipo");
        assertNullable(esquemas, "ReparacionResumen", "pantallaRota");
        assertEquals("[\"GLASS\",\"ABRIR\"]",
                esquemas.path("ReparacionResumen").path("properties").path("pantallaRota").path("enum").toString());
        assertFalse(esquemas.has("ReparacionPantallaRotaVista"), "sigue la vista del 21/12");
    }

    @Test void lasRutasRetiradasYaNoExisten() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token)).andReturn().getResponse();
        assertEquals(200, res.getStatus());
        JsonNode paths = JSON.readTree(res.getContentAsString()).get("paths");
        assertEquals(24, RETIRADAS.size());
        List<String> siguen = RETIRADAS.stream().filter(r -> {
            String[] partes = r.split(" ", 2);
            return paths.path(partes[1]).has(partes[0]);
        }).toList();
        assertEquals(List.of(), siguen, "rutas retiradas que siguen en el contrato");
        // Las vivas que comparten ruta con una retirada siguen ahí.
        for (String viva : List.of("put /api/componentes/{idCom}", "delete /api/reparacion-componentes/{idRep}/incidencia",
                "get /api/tecnicos", "post /api/telefonos")) {
            String[] partes = viva.split(" ", 2);
            assertTrue(paths.path(partes[1]).has(partes[0]), () -> "falta la ruta viva " + viva);
        }
    }

    /** Un parámetro (query o path) de una operación, por nombre. */
    private static JsonNode parametro(JsonNode paths, String ruta, String metodo, String nombre) {
        for (JsonNode p : paths.path(ruta).path(metodo).path("parameters")) {
            if (nombre.equals(p.path("name").asText())) return p;
        }
        return fail(metodo + " " + ruta + " no declara el parámetro " + nombre);
    }

    /** Los códigos de respuesta de una operación son exactamente estos (sin el 200 genérico de ResponseEntity<?>). */
    private static void assertCodigos(JsonNode paths, String ruta, String metodo, String... codigos) {
        List<String> declarados = nombres(paths.path(ruta).path(metodo).path("responses"));
        assertEquals(Set.of(codigos), Set.copyOf(declarados), () -> metodo + " " + ruta + " declara " + declarados);
    }

    /**
     * Reintentos seguros (tarea añadida al cierre 2026-09-19): las cuatro escrituras no repetibles del
     * formulario, más POST /api/asignaciones/lote (sub-proyecto 3b), publican {@code Idempotency-Key}
     * como cabecera opcional, igual que las altas sueltas de solicitud de stock, proveedor, cliente, técnico
     * e incidencia (0.8.5); ninguna otra operación la declara.
     */
    @Test void lasEscriturasDelFormularioAdmitenClaveDeIdempotencia() throws Exception {
        String token = jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null));
        var res = mvc.perform(get("/v3/api-docs").header("Authorization", "Bearer " + token))
                .andReturn().getResponse();
        assertEquals(200, res.getStatus());

        JsonNode doc = JSON.readTree(res.getContentAsString());
        JsonNode paths = doc.get("paths");
        assertNotNull(paths, "el contrato no trae paths");

        Set<String> conCabecera = Set.of(
                "post /api/reparaciones/completa",
                "post /api/reparaciones/{idAsignacion}/filas",
                "post /api/reparaciones/{idAsignacion}/agotar-componente",
                "put /api/reparaciones/{idRep}",
                "post /api/asignaciones/lote",
                "post /api/compras/lote",
                "post /api/compras-otros/lote",
                "post /api/solicitudes-stock",
                "post /api/proveedores",
                "post /api/clientes",
                "post /api/usuarios/tecnicos",
                "post /api/usuarios",
                "post /api/reparaciones/{idRep}/incidencia",
                "put /api/pedidos/filas/{id}/imei",
                "put /api/pedidos/filas/{id}/falta-enviar",
                "put /api/pedidos/filas/{id}/marca",
                "put /api/pedidos/filas/{id}/validacion");

        for (String operacion : conCabecera) {
            String[] partes = operacion.split(" ", 2);
            assertTrue(admiteCabeceraIdempotencia(paths, partes[1], partes[0]),
                    () -> operacion + " no declara " + RegistroIdempotencia.CABECERA + " como cabecera opcional");
        }

        Set<String> metodosHttp = Set.of("get", "post", "put", "patch", "delete");
        paths.fields().forEachRemaining(entradaRuta -> {
            String ruta = entradaRuta.getKey();
            entradaRuta.getValue().fields().forEachRemaining(entradaOp -> {
                String metodo = entradaOp.getKey();
                if (!metodosHttp.contains(metodo)) return;
                if (conCabecera.contains(metodo + " " + ruta)) return;
                assertFalse(admiteCabeceraIdempotencia(paths, ruta, metodo),
                        () -> metodo + " " + ruta + " no debería declarar " + RegistroIdempotencia.CABECERA);
            });
        });
    }

    private static boolean admiteCabeceraIdempotencia(JsonNode paths, String ruta, String metodo) {
        JsonNode parametros = paths.path(ruta).path(metodo).path("parameters");
        if (!parametros.isArray()) return false;
        for (JsonNode p : parametros) {
            if ("header".equals(p.path("in").asText())
                    && RegistroIdempotencia.CABECERA.equals(p.path("name").asText())
                    && !p.path("required").asBoolean(true)) {
                return true;
            }
        }
        return false;
    }

    /** Ordena por clave los códigos de cada "responses" para que el volcado sea estable entre arranques. */
    private static JsonNode ordenarCodigosDeRespuesta(JsonNode doc) {
        JsonNode paths = doc.get("paths");
        if (paths != null) {
            paths.forEach(operaciones -> operaciones.forEach(operacion -> {
                if (operacion instanceof ObjectNode opNode
                        && opNode.get("responses") instanceof ObjectNode responses) {
                    var ordenadas = new TreeMap<String, JsonNode>();
                    responses.fields().forEachRemaining(e -> ordenadas.put(e.getKey(), e.getValue()));
                    responses.removeAll();
                    ordenadas.forEach(responses::set);
                }
            }));
        }
        return doc;
    }

    /** $ref del esquema del requestBody de una operación (application/json o el único que haya). */
    private static String refDelCuerpo(JsonNode paths, String ruta, String metodo) {
        JsonNode contenido = paths.path(ruta).path(metodo).path("requestBody").path("content");
        assertFalse(contenido.isMissingNode(),
                () -> metodo + " " + ruta + " no declara requestBody en el contrato");
        JsonNode media = contenido.has("application/json")
                ? contenido.path("application/json")
                : contenido.elements().next();
        String ref = media.path("schema").path("$ref").asText("");
        assertFalse(ref.isEmpty(),
                () -> metodo + " " + ruta + " no referencia ningún esquema: " + media);
        return ref;
    }

    /** $ref del esquema de una respuesta (código dado) de una operación. */
    private static String refDeLaRespuesta(JsonNode paths, String ruta, String metodo, String codigo) {
        JsonNode contenido = paths.path(ruta).path(metodo).path("responses").path(codigo).path("content");
        assertFalse(contenido.isMissingNode(),
                () -> metodo + " " + ruta + " no declara el código " + codigo + " en el contrato");
        JsonNode media = contenido.has("application/json")
                ? contenido.path("application/json")
                : contenido.elements().next();
        String ref = media.path("schema").path("$ref").asText("");
        assertFalse(ref.isEmpty(),
                () -> metodo + " " + ruta + " " + codigo + " no referencia ningún esquema: " + media);
        return ref;
    }

    private static void assertNullable(JsonNode esquemas, String esquema, String... campos) {
        for (String campo : campos) {
            JsonNode propiedad = esquemas.path(esquema).path("properties").path(campo);
            assertFalse(propiedad.isMissingNode(), () -> esquema + " sin el campo " + campo);
            assertTrue(propiedad.path("nullable").asBoolean(false), () -> esquema + "." + campo + " debe ser nullable");
        }
    }

    private static void assertNoNullable(JsonNode esquemas, String esquema, String... campos) {
        for (String campo : campos) {
            JsonNode propiedad = esquemas.path(esquema).path("properties").path(campo);
            assertFalse(propiedad.isMissingNode(), () -> esquema + " sin el campo " + campo);
            assertFalse(propiedad.path("nullable").asBoolean(false), () -> esquema + "." + campo + " no debe ser nullable");
            assertTrue(esquemas.path(esquema).path("required").toString().contains("\"" + campo + "\""),
                    () -> esquema + "." + campo + " debe ser required");
        }
    }

    private static List<String> nombres(JsonNode objeto) {
        var lista = new ArrayList<String>();
        objeto.fieldNames().forEachRemaining(lista::add);
        return lista;
    }
}
