package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.administracion.Salidas;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.model.ReparacionResumen;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.security.JwtUtil;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.service.CargaTecnicos;
import com.reparaciones.servidor.util.Horario;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import org.springframework.context.annotation.Import;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

import static org.hamcrest.Matchers.closeTo;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/reparaciones/carga-tecnicos (spec 3a §5): la carga diaria por técnico que antes
 *  calculaba el cliente JavaFX, con la cadena de seguridad real. */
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
class CargaTecnicosControllerTest {

    /** Días que no viene (carga por puntos): sin él, lo que lo use esperaría 30 s a la base. */
    @MockBean AusenciaDAO ausenciaDao;

    private static final String IMEI_1 = "000000000000001";

    @Autowired MockMvc mvc;
    @Autowired JwtUtil jwtUtil;

    @MockBean ReparacionDAO dao;
    @MockBean TecnicoDAO tecnicoDao;
    @MockBean com.reparaciones.servidor.dao.HorarioDAO horarioDao;
    /** Sin when(...) devuelve null: las pruebas de antes siguen comprobando la fórmula de antes (la vuelta atrás). */
    @MockBean com.reparaciones.servidor.rendimiento.RendimientoService rendimiento;

    private String tecnico()      { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(8, "tecnico_n", "", "TECNICO", 4)); }
    private String supertecnico() { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(7, "tecnico_f", "", "SUPERTECNICO", 3)); }
    private String admin()        { return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(1, "admin", "", "ADMIN", null)); }

    /** Asignación abierta con los campos que usa el cálculo (mismo helper que CargaTecnicosTest). */
    private ReparacionResumen asig(String idRep, int idTec, String cliente) {
        ReparacionResumen r = new ReparacionResumen(idRep, IMEI_1, null, null, null, null, null,
                false, false, null, null, idTec, 0, null, null, null, 0, false, null, null, null);
        r.setCliente(cliente);
        return r;
    }

    private void mockearTecnicosActivos() {
        when(tecnicoDao.getAllActivos()).thenReturn(List.of(
                new Tecnico(1, "T1", true, false),
                new Tecnico(2, "T2", true, false)));
    }

    /** 1.11.0: T2 trabaja de 8:30 a 14:30 TODOS los días (así la prueba no depende del día en que corre): 6 h hoy, horario
     *  propio, y su % va sobre 6 h. T1 sigue con el del taller. */
    @Test void cadaTecnicoLlevaSusHorasDeHoy() throws Exception {
        mockearTecnicosActivos();
        java.util.Map<java.time.DayOfWeek, com.reparaciones.servidor.util.Horario.Franja> todos = new java.util.EnumMap<>(java.time.DayOfWeek.class);
        for (java.time.DayOfWeek d : java.time.DayOfWeek.values())
            todos.put(d, new com.reparaciones.servidor.util.Horario.Franja(java.time.LocalTime.of(8, 30), java.time.LocalTime.of(14, 30)));
        when(horarioDao.vigentes(any())).thenReturn(java.util.Map.of(2, new com.reparaciones.servidor.util.Horario(todos, true)));
        when(dao.getAsignaciones(null)).thenReturn(List.of(asig("A_1", 2, "CLI")));
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenReturn(List.of());
        double horasT1 = com.reparaciones.servidor.util.Horario.TALLER.horasDe(CargaTecnicos.diaDeHoy());

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[1].idTec").value(2))
                .andExpect(jsonPath("$.total[1].horasHoy").value(6.0))
                .andExpect(jsonPath("$.total[1].horarioPropio").value(true))
                .andExpect(jsonPath("$.total[1].sinJornada").value(false))
                .andExpect(jsonPath("$.total[1].pctPendiente", closeTo(5.0 * 9 / 6, 1e-6)))
                .andExpect(jsonPath("$.total[0].horasHoy").value(horasT1))
                .andExpect(jsonPath("$.total[0].horarioPropio").value(false))
                .andExpect(jsonPath("$.total[0].sinJornada").value(horasT1 == 0));
    }

    /**
     * Fija el contrato central de la spec (pedidos y total viajan juntos, con contenidos
     * distintos): T1 tiene dos asignaciones abiertas normales, una con cliente y otra sin
     * cliente; solo la primera cuenta en "pedidos", las dos en "total". T2 no tiene ninguna.
     *
     * Los recuentos del desglose (pendiente.normales) no dependen de la jornada del día —
     * CargaTecnicos.calcularDia los acumula antes de escalarlos por el factor de horas—, así
     * que 1 y 2 son deterministas cualquier día de la semana, a diferencia de comparar
     * directamente pctPendiente (que en fin de semana da 0 en los dos alcances por igual).
     * sinJornada sí depende del día real, así que se calcula aquí con el mismo helper que usa
     * el controlador en vez de asumir un día de la semana concreto.
     *
     * "hecho" lleva además una asignación cerrada hoy de un tipo distinto (glass) al de las
     * abiertas (normales): así el mapeo posicional de dto() en ReparacionController (normales,
     * chasis, porCerrar, glass, enEsperaPieza) se afirma en positivo y una permuta entre esos
     * campos se detecta. pctHecho/pctPendiente de T1 se comparan contra el resultado de llamar
     * a CargaTecnicos.calcularDia() con los mismos datos, en vez de fijar un valor o comparar con
     * cero: así la aserción es determinista cualquier día de la semana (entre semana, hecho y
     * pendiente de T1 salen de tipos distintos y por tanto de valores distintos si se permutan;
     * en fin de semana el factor de jornada es 0 y ambos dan legítimamente 0, indistinguibles
     * entre sí, pero eso no hace la aserción intermitente: sigue comparando contra el mismo
     * cálculo de producción que el controlador usa esa misma petición).
     */
    @Test void supertecnicoRecibeLosDosAlcances() throws Exception {
        mockearTecnicosActivos();
        List<ReparacionResumen> abiertas = List.of(
                asig("A_1", 1, "CLI"),
                asig("A_2", 1, null));
        List<ReparacionResumen> cerradasHoy = List.of(asig("AG_1", 1, "CLI"));
        when(dao.getAsignaciones(null)).thenReturn(abiertas);
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenReturn(cerradasHoy);
        var dia = CargaTecnicos.diaDeHoy();
        boolean sinJornadaHoy = com.reparaciones.servidor.util.Horario.TALLER.horasDe(dia) == 0;
        CargaTecnicos.DiaTecnico esperadoTotalT1   = CargaTecnicos.calcularDia(abiertas, cerradasHoy, dia, false).get(1);
        CargaTecnicos.DiaTecnico esperadoPedidosT1 = CargaTecnicos.calcularDia(abiertas, cerradasHoy, dia, true).get(1);

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pedidos.length()").value(2))
                .andExpect(jsonPath("$.total.length()").value(2))
                // T1 (fila 0): la asignación sin cliente solo cuenta en "total".
                .andExpect(jsonPath("$.pedidos[0].idTec").value(1))
                .andExpect(jsonPath("$.pedidos[0].nombre").value("T1"))
                .andExpect(jsonPath("$.pedidos[0].pendiente.normales").value(1))
                .andExpect(jsonPath("$.total[0].pendiente.normales").value(2))
                // T1 "hecho" hoy: una glass (distinta del tipo de las abiertas), en positivo.
                .andExpect(jsonPath("$.pedidos[0].hecho.glass").value(1))
                .andExpect(jsonPath("$.total[0].hecho.glass").value(1))
                .andExpect(jsonPath("$.pedidos[0].hecho.normales").value(0))
                .andExpect(jsonPath("$.pedidos[0].hecho.chasis").value(0))
                // pctHecho/pctPendiente de T1, contra el cálculo de producción (ver javadoc).
                .andExpect(jsonPath("$.total[0].pctPendiente", closeTo(esperadoTotalT1.pctPendiente(), 1e-9)))
                .andExpect(jsonPath("$.total[0].pctHecho", closeTo(esperadoTotalT1.pctHecho(), 1e-9)))
                .andExpect(jsonPath("$.pedidos[0].pctPendiente", closeTo(esperadoPedidosT1.pctPendiente(), 1e-9)))
                .andExpect(jsonPath("$.pedidos[0].pctHecho", closeTo(esperadoPedidosT1.pctHecho(), 1e-9)))
                // T2 (fila 1): sin asignaciones, desglose a cero en los dos alcances.
                .andExpect(jsonPath("$.pedidos[1].idTec").value(2))
                .andExpect(jsonPath("$.pedidos[1].nombre").value("T2"))
                .andExpect(jsonPath("$.pedidos[1].sinJornada").value(sinJornadaHoy))
                .andExpect(jsonPath("$.total[1].sinJornada").value(sinJornadaHoy))
                .andExpect(jsonPath("$.pedidos[1].pendiente.normales").value(0))
                .andExpect(jsonPath("$.pedidos[1].pendiente.chasis").value(0))
                .andExpect(jsonPath("$.pedidos[1].pendiente.porCerrar").value(0))
                .andExpect(jsonPath("$.pedidos[1].pendiente.glass").value(0))
                .andExpect(jsonPath("$.pedidos[1].pendiente.enEsperaPieza").value(0))
                .andExpect(jsonPath("$.pedidos[1].hecho.normales").value(0))
                .andExpect(jsonPath("$.total[1].hecho.normales").value(0));
    }

    /**
     * Las glass abiertas cuentan en el tramo PENDIENTE, como en el JavaFX (la lista que
     * PendientesSuperTecnicoController pasa a calcularDia es reparaciones + glass + pulido). Aquí el
     * técnico 1 solo tiene una glass abierta —getAsignaciones() devuelve vacío—, así que con la versión
     * anterior, que alimentaba el cálculo solo con dao.getAsignaciones(null), su pendiente salía a cero
     * mientras el tramo "hecho" sí contaba glass (getAsignacionesCompletadasHoy une A% y AG%).
     *
     * Se mockea también getAsignacionesPulido() con una fila AP… para fijar que el pulido viaja en la
     * lista pero NO computa (decisión A5): pendiente.normales/chasis/porCerrar siguen a cero.
     *
     * DETERMINISMO (ningún test puede depender del día en que se ejecute):
     * - pendiente.glass es un RECUENTO del desglose, y calcularDia lo acumula ANTES de escalarlo por el
     *   factor de jornada: vale 1 cualquier día de la semana, fin de semana incluido.
     * - pctPendiente no se compara contra un literal, sino contra CargaTecnicos.calcularDia() invocado
     *   aquí con el mismo día que resuelve el controlador (en fin de semana el factor es 0 y los dos dan
     *   0 legítimamente, sin volver intermitente la aserción).
     * - "entre semana es mayor que cero" se afirma sobre el cálculo puro con un día FIJO (lunes), que no
     *   depende del reloj: es la propiedad que se quiere fijar, sin sacarla del día real.
     */
    @Test void laCargaPendienteCuentaLasGlassAbiertas() throws Exception {
        mockearTecnicosActivos();
        List<ReparacionResumen> glass  = List.of(asig("AG_9", 1, "CLI"));
        List<ReparacionResumen> pulido = List.of(asig("AP_9", 1, "CLI"));
        when(dao.getAsignaciones(null)).thenReturn(List.of());
        when(dao.getAsignacionesGlass(null)).thenReturn(glass);
        when(dao.getAsignacionesPulido(null)).thenReturn(pulido);
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenReturn(List.of());
        List<ReparacionResumen> abiertas = new ArrayList<>(glass);
        abiertas.addAll(pulido);
        var dia = CargaTecnicos.diaDeHoy();
        CargaTecnicos.DiaTecnico esperadoTotalT1   = CargaTecnicos.calcularDia(abiertas, List.of(), dia, false).get(1);
        CargaTecnicos.DiaTecnico esperadoPedidosT1 = CargaTecnicos.calcularDia(abiertas, List.of(), dia, true).get(1);
        // Entre semana la glass abierta consume jornada: se afirma sobre el cálculo puro con día fijo.
        assertTrue(CargaTecnicos.calcularDia(abiertas, List.of(), DayOfWeek.MONDAY, true).get(1).pctPendiente() > 0,
                "entre semana una glass abierta tiene que dar pctPendiente > 0");

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                // T1: la glass abierta cuenta como pendiente, y el pulido que viaja con ella no computa.
                .andExpect(jsonPath("$.pedidos[0].idTec").value(1))
                .andExpect(jsonPath("$.pedidos[0].pendiente.glass").value(1))
                .andExpect(jsonPath("$.total[0].pendiente.glass").value(1))
                .andExpect(jsonPath("$.pedidos[0].pendiente.normales").value(0))
                .andExpect(jsonPath("$.pedidos[0].pendiente.chasis").value(0))
                .andExpect(jsonPath("$.pedidos[0].pendiente.porCerrar").value(0))
                .andExpect(jsonPath("$.pedidos[0].hecho.glass").value(0))
                .andExpect(jsonPath("$.pedidos[0].pctPendiente", closeTo(esperadoPedidosT1.pctPendiente(), 1e-9)))
                .andExpect(jsonPath("$.total[0].pctPendiente", closeTo(esperadoTotalT1.pctPendiente(), 1e-9)))
                // T2 no tiene nada: el reparto por técnico no se mezcla.
                .andExpect(jsonPath("$.pedidos[1].idTec").value(2))
                .andExpect(jsonPath("$.pedidos[1].pendiente.glass").value(0));
    }

    @Test void adminTambienPuedeConsultarla() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(null)).thenReturn(List.of());
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenReturn(List.of());

        int status = mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", admin()))
                .andReturn().getResponse().getStatus();
        assertEquals(200, status);
    }

    /** El panel calcula en cada petición, como siempre: lo que se comparte es solo la barra del técnico (1.21.0). */
    @Test void cadaPeticionDelPanelSeCalculaDeNuevo() throws Exception {
        mockearTecnicosActivos();
        for (int i = 0; i < 2; i++)
            mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico())).andExpect(status().isOk());
        verify(dao, org.mockito.Mockito.times(2)).getAsignaciones(null);
    }

    @Test void tecnicoRecibe403() throws Exception {
        int status = mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", tecnico()))
                .andReturn().getResponse().getStatus();
        assertEquals(403, status);
    }

    @Test void siFallanLasCompletadasHoyDegradaASoloPendiente() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(null)).thenReturn(List.of(asig("A_1", 1, "CLI")));
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenThrow(new RuntimeException("BD caída"));

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pedidos[*].pctHecho", everyItem(is(0.0))))
                .andExpect(jsonPath("$.total[*].pctHecho", everyItem(is(0.0))));
    }

    /** El endpoint pasa el inicio de hoy: una «por cerrar» marcada ahora y abierta sale en los dos tramos. */
    @Test void unaPorCerrarMarcadaAhoraSaleEnHechoYEnPendiente() throws Exception {
        mockearTecnicosActivos();
        ReparacionResumen r = asig("A_1", 1, "CLI");
        r.setPorCerrar(true);
        r.setPorCerrarAt(java.time.LocalDateTime.now());
        when(dao.getAsignaciones(null)).thenReturn(List.of(r));
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenReturn(List.of());

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pedidos[0].hecho.porCerrar").value(1))
                .andExpect(jsonPath("$.pedidos[0].pendiente.porCerrar").value(1));
    }

    private String rendimiento() {
        return "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(9, "rendimiento_r", "",
                java.util.Set.of(com.reparaciones.servidor.security.Rol.RENDIMIENTO), null, 0));
    }

    private void mockearPuntos() {
        var fila1 = new com.reparaciones.servidor.rendimiento.CargaPuntos.Fila(1, 9.0, 3.0, 18.0, 50.0, 16.6667, List.of());
        var fila2 = new com.reparaciones.servidor.rendimiento.CargaPuntos.Fila(2, 0, 0, 16.0, 0, 0, List.of());
        var nivel1 = new com.reparaciones.servidor.rendimiento.RendimientoDAO.NivelGuardado(1, "TALLER", 800, 50, 16.0,
                false, null, null, 17.0);
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenReturn(new com.reparaciones.servidor.rendimiento.RendimientoService.CargaHoy(
                java.util.Map.of(1, fila1, 2, fila2), java.util.Map.of(1, fila1, 2, fila2),
                java.util.Map.of(1, nivel1), java.util.Map.of(1, 19.125)));
    }

    @Test void logisticaVePorcentajesEnPuntosPeroNoLosPuntos() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(any())).thenReturn(List.of());
        mockearPuntos();
        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[?(@.idTec == 1)].pctHecho").value(50.0))
                .andExpect(jsonPath("$.total[?(@.idTec == 1)].puntosHecho").value(org.hamcrest.Matchers.contains((Object) null)));
    }

    /** Desde el 22/12/2026 un técnico puede llevar también RENDIMIENTO: ve la carga y los puntos como cualquier RENDIMIENTO. */
    @Test void tecnicoConRendimientoVeLosPuntos() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(any())).thenReturn(List.of());
        mockearPuntos();
        String quien = "Bearer " + jwtUtil.generateToken(new UsuarioPrincipal(10, "tecnico_r", "",
                java.util.Set.of(com.reparaciones.servidor.security.Rol.TECNICO, com.reparaciones.servidor.security.Rol.RENDIMIENTO), 4, 0));
        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", quien))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[?(@.idTec == 1)].puntosHecho").value(9.0))
                .andExpect(jsonPath("$.total[?(@.idTec == 1)].puntosCien").value(18.0));
    }

    @Test void rendimientoYAdminVenLosPuntos() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(any())).thenReturn(List.of());
        mockearPuntos();
        for (String quien : List.of(rendimiento(), admin()))
            mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", quien))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.total[?(@.idTec == 1)].puntosHecho").value(9.0))
                    .andExpect(jsonPath("$.total[?(@.idTec == 1)].puntosCien").value(18.0))
                    .andExpect(jsonPath("$.total[?(@.idTec == 1)].objetivoDia").value(19.125))
                    .andExpect(jsonPath("$.total[?(@.idTec == 1)].usaMediana").value(false))
                    .andExpect(jsonPath("$.total[?(@.idTec == 2)].usaMediana").value(true));
    }

    @Test void quienNoVieneHoySaleAusenteSinPorcentajesNiPuntos() throws Exception {
        mockearTecnicosActivos();
        // el 2 con % y puntos distintos de cero, para que el «ausente» se note
        var fila1 = new com.reparaciones.servidor.rendimiento.CargaPuntos.Fila(1, 9.0, 3.0, 18.0, 50.0, 16.6667, List.of());
        var fila2 = new com.reparaciones.servidor.rendimiento.CargaPuntos.Fila(2, 4.0, 2.0, 16.0, 25.0, 12.5, List.of());
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenReturn(new com.reparaciones.servidor.rendimiento.RendimientoService.CargaHoy(
                java.util.Map.of(1, fila1, 2, fila2), java.util.Map.of(1, fila1, 2, fila2), java.util.Map.of(), java.util.Map.of()));
        when(ausenciaDao.ausentesEl(any())).thenReturn(java.util.Set.of(2));
        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", rendimiento()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[?(@.idTec == 2)].ausente", hasItem(true)))
                .andExpect(jsonPath("$.total[?(@.idTec == 2)].pctHecho", hasItem(0.0)))
                .andExpect(jsonPath("$.total[?(@.idTec == 2)].puntosCien", hasItem(nullValue())))
                .andExpect(jsonPath("$.total[?(@.idTec == 1)].ausente", hasItem(false)))
                .andExpect(jsonPath("$.pedidos[?(@.idTec == 2)].ausente", hasItem(true)));
    }

    @Test void siLosPuntosFallanVaLaCargaDeAntes() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(any())).thenReturn(List.of(asig("A1", 1, null)));
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenThrow(new RuntimeException("sin base"));
        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[?(@.idTec == 1)].puntosHecho").value(org.hamcrest.Matchers.contains((Object) null)));
    }

    /** 1.20.0: T2 trabaja de 8:30 a 14:30 TODOS los días; hoy sale a las 18:00 → 9 h hoy, y su % va sobre 9 h. */
    private void t2DeOchoYMediaADosYMedia() {
        mockearTecnicosActivos();
        Map<DayOfWeek, Horario.Franja> todos = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : DayOfWeek.values()) todos.put(d, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30)));
        when(horarioDao.vigentes(any())).thenReturn(Map.of(2, new Horario(todos, true)));
        when(dao.getAsignaciones(null)).thenReturn(List.of(asig("A_1", 2, "CLI")));
        when(dao.getAsignacionesCompletadasHoy(any(Timestamp.class))).thenReturn(List.of());
    }

    @Test void conSalidaDeHoyLasHorasSonLasDeEsaSalida() throws Exception {
        t2DeOchoYMediaADosYMedia();
        when(ausenciaDao.salidasEl(any())).thenReturn(Map.of(2, new Salidas.Marca(LocalTime.of(18, 0), "Responsable")));

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[1].idTec").value(2))
                .andExpect(jsonPath("$.total[1].horasHoy").value(9.0))
                .andExpect(jsonPath("$.total[1].salidaHoy").value("18:00"))
                .andExpect(jsonPath("$.total[1].salidaHoyPor").value("Responsable"))
                .andExpect(jsonPath("$.pedidos[1].salidaHoy").value("18:00"))
                .andExpect(jsonPath("$.total[1].pctPendiente", closeTo(5.0 * 9 / 9, 1e-6)))   // aquí, la fórmula de antes
                .andExpect(jsonPath("$.total[0].salidaHoy", nullValue()));

        // la carga en puntos recibe esas mismas horas: 9 las del T2 y las de su horario las del T1
        ArgumentCaptor<ToDoubleFunction<Integer>> horasHoy = ArgumentCaptor.captor();
        verify(rendimiento).cargaDe(any(), any(), any(), horasHoy.capture());
        assertEquals(9.0, horasHoy.getValue().applyAsDouble(2), 1e-9);
        assertEquals(Horario.TALLER.horasDe(CargaTecnicos.diaDeHoy()), horasHoy.getValue().applyAsDouble(1), 1e-9);
    }

    @Test void unaSalidaQueNoEsPosteriorALaEntradaSeIgnora() throws Exception {
        t2DeOchoYMediaADosYMedia();
        when(ausenciaDao.salidasEl(any())).thenReturn(Map.of(2, new Salidas.Marca(LocalTime.of(8, 0), "Responsable")));

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[1].horasHoy").value(6.0))
                .andExpect(jsonPath("$.total[1].salidaHoy", nullValue()))
                .andExpect(jsonPath("$.total[1].salidaHoyPor", nullValue()));
    }

    @Test void siHoyNoVieneLaSalidaNoCuenta() throws Exception {
        t2DeOchoYMediaADosYMedia();
        when(ausenciaDao.ausentesEl(any())).thenReturn(Set.of(2));
        when(ausenciaDao.salidasEl(any())).thenReturn(Map.of(2, new Salidas.Marca(LocalTime.of(18, 0), "Responsable")));

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[1].ausente").value(true))
                .andExpect(jsonPath("$.total[1].horasHoy").value(6.0))
                .andExpect(jsonPath("$.total[1].salidaHoy", nullValue()));
    }

    @Test void siFallaLaConsultaDeSalidasSeSigueConElHorario() throws Exception {
        t2DeOchoYMediaADosYMedia();
        when(ausenciaDao.salidasEl(any())).thenThrow(new RuntimeException("sin base"));

        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[1].horasHoy").value(6.0))
                .andExpect(jsonPath("$.total[1].salidaHoy", nullValue()));
    }

    /** 1.20.0 (spec 2026-12-28-salida-del-dia §8.2): lo hecho hoy por pieza o tarea, en cada alcance lo suyo. */
    private void mockearPuntosConTareas() {
        var bat3 = new com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha("Batería", 3, null);
        var cha1 = new com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha("Chasis", 1, null);
        var bat2 = new com.reparaciones.servidor.model.CargaTecnicosRespuesta.TareaHecha("Batería", 2, null);
        var total1 = new com.reparaciones.servidor.rendimiento.CargaPuntos.Fila(1, 9.0, 3.0, 18.0, 50.0, 16.6667, List.of(bat3, cha1));
        var pedidos1 = new com.reparaciones.servidor.rendimiento.CargaPuntos.Fila(1, 5.0, 1.0, 18.0, 27.7778, 5.5556, List.of(bat2));
        var fila2 = new com.reparaciones.servidor.rendimiento.CargaPuntos.Fila(2, 0, 0, 16.0, 0, 0, List.of());
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenReturn(new com.reparaciones.servidor.rendimiento.RendimientoService.CargaHoy(
                java.util.Map.of(1, total1, 2, fila2), java.util.Map.of(1, pedidos1, 2, fila2),
                java.util.Map.of(), java.util.Map.of()));
    }

    /** Son recuentos, no puntos: LOGÍSTICA (aquí, el supertécnico) los ve, sin puntos. */
    @Test void logisticaVeLoHechoHoyPorPiezaOTareaDeCadaAlcanceSinPuntos() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(any())).thenReturn(List.of());
        mockearPuntosConTareas();
        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[0].idTec").value(1))
                .andExpect(jsonPath("$.total[0].hechoPorTarea", org.hamcrest.Matchers.hasSize(2)))
                .andExpect(jsonPath("$.total[0].hechoPorTarea[0].tarea").value("Batería"))
                .andExpect(jsonPath("$.total[0].hechoPorTarea[0].cantidad").value(3))
                .andExpect(jsonPath("$.total[0].hechoPorTarea[0].detalle", nullValue()))
                .andExpect(jsonPath("$.total[0].hechoPorTarea[1].tarea").value("Chasis"))
                .andExpect(jsonPath("$.pedidos[0].hechoPorTarea", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.pedidos[0].hechoPorTarea[0].cantidad").value(2))
                .andExpect(jsonPath("$.total[1].hechoPorTarea", org.hamcrest.Matchers.hasSize(0)))
                .andExpect(jsonPath("$.total[0].puntosHecho", nullValue()));
    }

    /** §8.2.3: quien hoy no viene pero ha guardado algo lleva sus recuentos como cualquiera (los % sí van a 0). */
    @Test void elAusenteConTrabajoGuardadoHoyLlevaSusRecuentos() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(any())).thenReturn(List.of());
        mockearPuntosConTareas();
        when(ausenciaDao.ausentesEl(any())).thenReturn(Set.of(1));
        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", supertecnico()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[0].idTec").value(1))
                .andExpect(jsonPath("$.total[0].ausente").value(true))
                .andExpect(jsonPath("$.total[0].pctHecho").value(0.0))
                .andExpect(jsonPath("$.total[0].hechoPorTarea", org.hamcrest.Matchers.hasSize(2)))
                .andExpect(jsonPath("$.total[0].hechoPorTarea[0].cantidad").value(3))
                .andExpect(jsonPath("$.pedidos[0].hechoPorTarea", org.hamcrest.Matchers.hasSize(1)))
                .andExpect(jsonPath("$.pedidos[0].hechoPorTarea[0].cantidad").value(2));
    }

    /** D12: si la carga en puntos falla, no hay recuentos (null, no []); lo pendiente sigue saliendo de las asignaciones. */
    @Test void siLosPuntosFallanNoHayRecuentosDeHoy() throws Exception {
        mockearTecnicosActivos();
        when(dao.getAsignaciones(any())).thenReturn(List.of(asig("A1", 1, null)));
        when(rendimiento.cargaDe(any(), any(), any(), any())).thenThrow(new RuntimeException("sin base"));
        mvc.perform(get("/api/reparaciones/carga-tecnicos").header("Authorization", admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total[0].hechoPorTarea", nullValue()))
                .andExpect(jsonPath("$.pedidos[0].hechoPorTarea", nullValue()))
                .andExpect(jsonPath("$.total[0].pendiente.normales").value(1));
    }
}
