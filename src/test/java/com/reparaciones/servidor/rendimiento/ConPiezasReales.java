package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.UsuariosOperativosTestConfig;
import com.reparaciones.servidor.avisos.AvisosTaller;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.ReparacionDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.service.CargaAsignacionesService;
import com.reparaciones.servidor.service.CargaPanelService;
import com.reparaciones.servidor.util.Jornada;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/** El progreso con todas las piezas de Spring: solo van simulados los DAO, el calendario y el reloj (el día lo pone cada prueba). */
@SpringBootTest
@AutoConfigureMockMvc
@Import({UsuariosOperativosTestConfig.class, ConPiezasReales.ConReloj.class})
@TestPropertySource(properties = {
        "spring.sql.init.mode=never",
        "spring.datasource.url=jdbc:mariadb://localhost:3306/reparaciones",
        "spring.datasource.hikari.initialization-fail-timeout=-1",
        "jwt.secret=secreto-solo-para-tests-de-32-caracteres-o-mas",
        "jwt.expiration=86400000"
})
abstract class ConPiezasReales {

    @MockBean ReparacionDAO reparacionDao;
    @MockBean TecnicoDAO tecnicoDao;
    @MockBean HorarioDAO horarioDao;
    @MockBean AusenciaDAO ausenciaDao;
    @MockBean RendimientoDAO dao;
    @MockBean DificultadPuntosDAO puntosDao;
    @MockBean LogDAO logDao;
    @MockBean CalendarioLaboral calendario;

    @Autowired Reloj reloj;
    @Autowired CargaPanelService panel;
    @Autowired RendimientoService rendimiento;
    @Autowired CierreDias cierre;

    @BeforeEach void olvidarLaCargaDeLaPruebaAnterior() {
        panel.olvidar();
    }

    /** Un reloj parado que cada prueba pone en hora (de Madrid). */
    static final class Reloj extends Clock {
        private volatile Instant ahora = Instant.EPOCH;

        void poner(LocalDateTime enMadrid) { ahora = enMadrid.atZone(Jornada.MADRID).toInstant(); }

        @Override public Instant instant() { return ahora; }
        @Override public ZoneId getZone() { return Jornada.MADRID; }
        @Override public Clock withZone(ZoneId zona) { return Clock.fixed(ahora, zona); }
    }

    /** Los tres servicios que miran la hora, con ese reloj. */
    @TestConfiguration
    static class ConReloj {
        @Bean Reloj relojDePrueba() { return new Reloj(); }

        @Bean @Primary RendimientoService rendimientoConReloj(RendimientoDAO dao, DificultadPuntosDAO puntosDao,
                HorarioDAO horarioDao, CalendarioLaboral calendario, TecnicoDAO tecnicoDao, LogDAO logDao,
                AusenciaDAO ausenciaDao, EstadisticasService estadisticas, Reloj reloj) {
            return new RendimientoService(dao, puntosDao, horarioDao, calendario, tecnicoDao, logDao, ausenciaDao, estadisticas, reloj);
        }

        @Bean @Primary CargaPanelService cargaPanelConReloj(CargaAsignacionesService asignaciones, TecnicoDAO tecnicoDao,
                RendimientoService rendimiento, AvisosTaller avisos, Reloj reloj) {
            return new CargaPanelService(asignaciones, tecnicoDao, rendimiento, avisos, reloj);
        }

        @Bean @Primary Dias100Service dias100ConReloj(HistoricoProgreso historico, RendimientoDAO dao, TecnicoDAO tecnicoDao,
                CalendarioLaboral calendario, Reloj reloj) {
            return new Dias100Service(historico, dao, tecnicoDao, calendario, reloj);
        }
    }
}
