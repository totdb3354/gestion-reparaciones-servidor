package com.reparaciones.servidor.dao;

import com.reparaciones.servidor.service.TipoTrabajo;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 1.7.0: cambiar el tipo crea la del otro tipo con los mismos datos, le pasa lo que colgaba y borra la vieja. */
class ReparacionDAOCambiarTipoTest {

    private static final String IMEI = "350000000000011";
    private static final String HOY = LocalDate.now(ZoneId.of("Europe/Madrid")).format(DateTimeFormatter.ofPattern("yyyyMMdd"));
    private static final LocalDateTime FECHA = LocalDateTime.of(2026, 12, 14, 9, 5, 0);
    private static final LocalDateTime UPD = LocalDateTime.of(2026, 12, 14, 9, 30, 0);

    private static ReparacionDAO.AsignacionParaCambio asig(String idRep, boolean chasis) {
        return new ReparacionDAO.AsignacionParaCambio(idRep, IMEI, 4, 3, null, FECHA, "Pantalla rota", true, chasis,
                false, false, UPD);
    }

    private static ReparacionDAO.AsignacionParaCambio con(ReparacionDAO.AsignacionParaCambio a, boolean porCerrar,
                                                          boolean entregada, String anterior) {
        return new ReparacionDAO.AsignacionParaCambio(a.idRep(), a.imei(), a.idTec(), a.idTecAsigna(), anterior,
                a.fechaAsig(), a.comentario(), a.urgente(), a.esChasis(), porCerrar, entregada, a.updatedAt());
    }

    /** JdbcTemplate que devuelve la fila bloqueada, las solicitudes vivas, las del otro tipo abiertas y el siguiente nº del día. */
    @SuppressWarnings("unchecked")
    private static JdbcTemplate jdbc(List<ReparacionDAO.AsignacionParaCambio> filas, int solicitudes, int otras, int siguiente) {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        String id = filas.isEmpty() ? "A" + HOY + "_1" : filas.get(0).idRep();
        when(jdbc.query(eq(ReparacionDAO.SQL_ASIG_PARA_CAMBIO), any(RowMapper.class), eq(id))).thenReturn((List) filas);
        when(jdbc.queryForObject(eq(ReparacionDAO.SQL_SOLICITUDES_VIVAS), eq(Integer.class), eq(id))).thenReturn(solicitudes);
        when(jdbc.queryForObject(eq(ReparacionDAO.SQL_GLASS_ABIERTAS_IMEI), eq(Integer.class), eq(IMEI))).thenReturn(otras);
        when(jdbc.queryForObject(eq(ReparacionDAO.SQL_REPARACIONES_ABIERTAS_IMEI), eq(Integer.class), eq(IMEI))).thenReturn(otras);
        when(jdbc.queryForObject(startsWith("SELECT COALESCE(MAX"), eq(Integer.class), anyString())).thenReturn(siguiente);
        return jdbc;
    }

    private static ReparacionDAO dao(JdbcTemplate jdbc) {
        return new ReparacionDAO(jdbc, mock(BorradorDAO.class), mock(MovimientoDAO.class));
    }

    @Test void reparacionAGlassCopiaLosDatosMueveLoQueCuelgaYBorraLaVieja() {
        String viejo = "A" + HOY + "_1", nuevo = "AG" + HOY + "_4";
        JdbcTemplate jdbc = jdbc(List.of(asig(viejo, true)), 0, 0, 4);

        ReparacionDAO.CambioTipoHecho hecho = dao(jdbc).cambiarTipoAsignacion(viejo, TipoTrabajo.GLASS, UPD);

        assertEquals(new ReparacionDAO.CambioTipoHecho(nuevo, IMEI, 4, true), hecho);
        InOrder orden = inOrder(jdbc);
        // Fecha original, mismo técnico y asignador, comentario, urgente y la marca de chasis tal cual (dormida en la glass).
        orden.verify(jdbc).update(ReparacionDAO.SQL_INSERTAR_CAMBIO, nuevo, IMEI, 4, 3, Timestamp.valueOf(FECHA),
                "Pantalla rota", true, true);
        orden.verify(jdbc).update("UPDATE Reparacion_borrador SET ID_REP = ? WHERE ID_REP = ?", nuevo, viejo);
        orden.verify(jdbc).update("UPDATE Reparacion_componente SET ID_REP = ? WHERE ID_REP = ?", nuevo, viejo);
        orden.verify(jdbc).update("DELETE FROM Reparacion WHERE ID_REP = ?", viejo);
        // El siguiente número se pide con el prefijo de destino.
        verify(jdbc).queryForObject(startsWith("SELECT COALESCE(MAX"), eq(Integer.class), eq("AG" + HOY + "_%"));
        // Busca la glass abierta del móvil, no la reparación.
        verify(jdbc).queryForObject(ReparacionDAO.SQL_GLASS_ABIERTAS_IMEI, Integer.class, IMEI);
        verify(jdbc, never()).queryForObject(eq(ReparacionDAO.SQL_REPARACIONES_ABIERTAS_IMEI), eq(Integer.class), any());
    }

    @Test void glassAReparacionConElPrefijoA() {
        String viejo = "AG" + HOY + "_2", nuevo = "A" + HOY + "_8";
        JdbcTemplate jdbc = jdbc(List.of(asig(viejo, true)), 0, 0, 8);

        ReparacionDAO.CambioTipoHecho hecho = dao(jdbc).cambiarTipoAsignacion(viejo, TipoTrabajo.REPARACION, UPD);

        assertEquals(nuevo, hecho.idNuevo());
        // La marca de chasis vuelve con la reparación: «reversible en ambos sentidos siempre».
        verify(jdbc).update(ReparacionDAO.SQL_INSERTAR_CAMBIO, nuevo, IMEI, 4, 3, Timestamp.valueOf(FECHA),
                "Pantalla rota", true, true);
        verify(jdbc).queryForObject(ReparacionDAO.SQL_REPARACIONES_ABIERTAS_IMEI, Integer.class, IMEI);
    }

    private static void sinEscribir(JdbcTemplate jdbc) {
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test void inexistenteOCerradaEs404() {
        JdbcTemplate jdbc = jdbc(List.of(), 0, 0, 1);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> dao(jdbc).cambiarTipoAsignacion("A" + HOY + "_1", TipoTrabajo.GLASS, UPD));
        assertEquals(HttpStatus.NOT_FOUND, e.getStatusCode());
        assertEquals("Recurso no encontrado: A" + HOY + "_1", e.getReason());
        sinEscribir(jdbc);
    }

    @Test void unPulidoEs404() {
        String id = "AP" + HOY + "_1";
        JdbcTemplate jdbc = jdbc(List.of(asig(id, false)), 0, 0, 1);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> dao(jdbc).cambiarTipoAsignacion(id, TipoTrabajo.GLASS, UPD));
        assertEquals(HttpStatus.NOT_FOUND, e.getStatusCode());
        sinEscribir(jdbc);
    }

    @Test void alMismoTipoEs409() {
        String id = "AG" + HOY + "_1";
        JdbcTemplate jdbc = jdbc(List.of(asig(id, false)), 0, 0, 1);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> dao(jdbc).cambiarTipoAsignacion(id, TipoTrabajo.GLASS, UPD));
        assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
        assertEquals("Ya es glass", e.getReason());
        sinEscribir(jdbc);
    }

    @Test void updatedAtViejoEs409() {
        String id = "A" + HOY + "_1";
        JdbcTemplate jdbc = jdbc(List.of(asig(id, false)), 0, 0, 1);
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> dao(jdbc).cambiarTipoAsignacion(id, TipoTrabajo.GLASS, UPD.minusMinutes(1)));
        assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
        assertEquals("Dato modificado por otro usuario", e.getReason());
        sinEscribir(jdbc);
    }

    @Test void cadaBloqueoEs409ConSuMotivoYNoEscribe() {
        String a = "A" + HOY + "_1", ag = "AG" + HOY + "_1";
        record Caso(ReparacionDAO.AsignacionParaCambio fila, TipoTrabajo destino, int solicitudes, int otras, String motivo) {}
        List<Caso> casos = List.of(
                new Caso(con(asig(a, false), true, false, null), TipoTrabajo.GLASS, 0, 0,
                        "Está «por cerrar»: el técnico ya lo dio por terminado."),
                new Caso(asig(a, false), TipoTrabajo.GLASS, 1, 0,
                        "Tiene una solicitud de pieza pendiente. Resuélvela o recházala antes."),
                new Caso(con(asig(ag, false), false, true, null), TipoTrabajo.REPARACION, 0, 0, "La glass ya está entregada."),
                new Caso(asig(a, false), TipoTrabajo.GLASS, 0, 1, "Este móvil ya tiene una glass abierta."),
                new Caso(asig(ag, false), TipoTrabajo.REPARACION, 0, 1, "Este móvil ya tiene una reparación abierta."),
                new Caso(con(asig(a, false), false, false, "R20261201_3"), TipoTrabajo.GLASS, 0, 0,
                        "Viene de una incidencia de R20261201_3: su tipo lo marca el trabajo original."));
        for (Caso c : casos) {
            JdbcTemplate jdbc = jdbc(List.of(c.fila()), c.solicitudes(), c.otras(), 9);
            ResponseStatusException e = assertThrows(ResponseStatusException.class,
                    () -> dao(jdbc).cambiarTipoAsignacion(c.fila().idRep(), c.destino(), UPD), c.motivo());
            assertEquals(HttpStatus.CONFLICT, e.getStatusCode(), c.motivo());
            assertEquals(c.motivo(), e.getReason());
            sinEscribir(jdbc);
        }
    }
    /** Decisión 1.7.0: todas las lecturas del cambio bloquean. Sin lecturas consistentes no se abre la foto de la
     *  transacción, y sin foto MariaDB 11.6+ no puede dar el error 1020 (innodb_snapshot_isolation). */
    @Test void todasLasLecturasDelCambioBloquean() {
        for (String sql : List.of(ReparacionDAO.SQL_ASIG_PARA_CAMBIO, ReparacionDAO.SQL_SOLICITUDES_VIVAS,
                ReparacionDAO.SQL_GLASS_ABIERTAS_IMEI, ReparacionDAO.SQL_REPARACIONES_ABIERTAS_IMEI)) {
            assertTrue(sql.endsWith(" FOR UPDATE"), sql);
        }
    }
}
