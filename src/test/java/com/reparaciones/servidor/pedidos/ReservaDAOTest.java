package com.reparaciones.servidor.pedidos;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Los metodos de {@link FilasDAO} de la reserva de IMEI (spec reserva §5 y §8). Datos inventados. */
@SuppressWarnings("unchecked")
class ReservaDAOTest {

    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 11, 24, 10, 0);
    private static final Timestamp T = Timestamp.valueOf(AHORA);
    private static final String IMEI_1 = "350000000000001";
    private static final String IMEI_2 = "350000000000002";
    private static final String IMEI_3 = "350000000000003";
    private static final String BLOQUEO = "SELECT ORIGEN, IMEI, MARCA, CERRADA_EN, IMEI_RESERVADO, SIN_STOCK_EN FROM Pedido_fila"
            + " WHERE ID_FILA = ? FOR UPDATE";
    private static final String RESERVAR = "UPDATE Pedido_fila SET IMEI_RESERVADO = ?, RESERVADA_EN = ?, SIN_STOCK_EN = NULL WHERE ID_FILA = ?";
    private static final String QUITAR = "UPDATE Pedido_fila SET IMEI_RESERVADO = NULL, RESERVADA_EN = NULL WHERE ID_FILA = ?";
    private static final String SIN_STOCK = "UPDATE Pedido_fila SET SIN_STOCK_EN = ? WHERE ID_FILA = ?";
    private static final String APUNTE = "INSERT INTO Pedido_fila_cambio (ID_FILA, ID_USU, FECHA, IMEI_ANTERIOR, IMEI_NUEVO, TIPO, DETALLE)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?)";
    private static final String APUNTE_TIPO = "INSERT INTO Pedido_fila_cambio (ID_FILA, ID_USU, FECHA, TIPO) VALUES (?, ?, ?, ?)";

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FilasDAO dao = new FilasDAO(jdbc);

    /** La fila 5 bloqueada con estos datos. */
    private void bloqueada(String origen, String imei, String marca, LocalDateTime cerradaEn, String reservado, LocalDateTime sinStockEn) {
        when(jdbc.query(eq(BLOQUEO), any(RowMapper.class), eq(5))).thenAnswer(inv -> {
            ResultSet rs = mock(ResultSet.class);
            when(rs.getString("ORIGEN")).thenReturn(origen);
            when(rs.getString("IMEI")).thenReturn(imei);
            when(rs.getString("MARCA")).thenReturn(marca);
            when(rs.getTimestamp("CERRADA_EN")).thenReturn(cerradaEn == null ? null : Timestamp.valueOf(cerradaEn));
            when(rs.getString("IMEI_RESERVADO")).thenReturn(reservado);
            when(rs.getTimestamp("SIN_STOCK_EN")).thenReturn(sinStockEn == null ? null : Timestamp.valueOf(sinStockEn));
            return new ArrayList<>(List.of(inv.<RowMapper<Object>>getArgument(1).mapRow(rs, 0)));
        });
    }

    /** Viva, sin IMEI, sin marca, sin reserva y sin «sin stock». */
    private void esperando() {
        bloqueada("SHIPPYPRO", null, null, null, null, null);
    }

    private void noEscribe() {
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    // ---------------------------------------------------------------- conReservaOEsperando

    @Test void conReservaOEsperandoPideLasVivasSinMarcaNiImeiYLasReservadas() {
        dao.conReservaOEsperando();
        verify(jdbc).query(eq(FilasDAO.SQL_FILAS + " WHERE (ORIGEN IN ('SHIPPYPRO', 'SIMULADOR') AND CERRADA_EN IS NULL AND MARCA IS NULL"
                + " AND (IMEI IS NULL OR IMEI = '')) OR IMEI_RESERVADO IS NOT NULL ORDER BY ID_FILA"), any(RowMapper.class));
    }

    // ---------------------------------------------------------------- reservar

    @Test void reservarBloqueaPoneLaReservaBorraSinStockYApuntaReservado() {
        esperando();
        assertTrue(dao.reservar(5, IMEI_1, "Puesto 1 · Caja · Listos · A-", AHORA));
        var orden = inOrder(jdbc);
        orden.verify(jdbc).query(eq(BLOQUEO), any(RowMapper.class), eq(5));
        orden.verify(jdbc).update(RESERVAR, IMEI_1, T, 5);
        orden.verify(jdbc).update(APUNTE, 5, null, T, null, IMEI_1, CambioImei.RESERVADO, "Puesto 1 · Caja · Listos · A-");
    }

    @Test void reservarTambienReservaUnaFilaDelSimulador() {
        bloqueada("SIMULADOR", null, null, null, null, null);
        assertTrue(dao.reservar(5, IMEI_1, "Puesto 1", AHORA));
        verify(jdbc).update(RESERVAR, IMEI_1, T, 5);
        verify(jdbc).update(APUNTE, 5, null, T, null, IMEI_1, CambioImei.RESERVADO, "Puesto 1");
    }

    @Test void reservarGuardaElImeiSinEspaciosYCortaElPorque() {
        esperando();
        assertTrue(dao.reservar(5, " " + IMEI_1 + " ", "x".repeat(300), AHORA));
        verify(jdbc).update(RESERVAR, IMEI_1, T, 5);
        verify(jdbc).update(APUNTE, 5, null, T, null, IMEI_1, CambioImei.RESERVADO, "x".repeat(250));
    }

    @Test void reservarNoHaceNadaSiLaFilaNoExiste() {
        assertFalse(dao.reservar(5, IMEI_1, "p", AHORA));
        noEscribe();
    }

    @Test void reservarNoHaceNadaSiLaFilaYaNoEsperaTelefono() {
        bloqueada("HISTORICO", null, null, null, null, null);
        assertFalse(dao.reservar(5, IMEI_1, "p", AHORA), "del historico");
        bloqueada("SHIPPYPRO", IMEI_2, null, null, null, null);
        assertFalse(dao.reservar(5, IMEI_1, "p", AHORA), "ya tiene IMEI");
        bloqueada("SHIPPYPRO", null, "CANCELADO", null, null, null);
        assertFalse(dao.reservar(5, IMEI_1, "p", AHORA), "con marca");
        bloqueada("SHIPPYPRO", null, null, AHORA.minusHours(1), null, null);
        assertFalse(dao.reservar(5, IMEI_1, "p", AHORA), "cerrada");
        bloqueada("SHIPPYPRO", null, null, null, IMEI_2, null);
        assertFalse(dao.reservar(5, IMEI_1, "p", AHORA), "ya reservada");
        noEscribe();
    }

    @Test void reservarConImeiVacioCuentaComoSinImei() {
        bloqueada("SHIPPYPRO", " ", null, null, null, null);
        assertTrue(dao.reservar(5, IMEI_1, "p", AHORA));
    }

    @Test void reservarNoAdmiteUnImeiQueNoCabeEnLaColumna() {
        esperando();
        assertFalse(dao.reservar(5, "A".repeat(21), "p", AHORA));
        assertFalse(dao.reservar(5, " ", "p", AHORA));
        assertFalse(dao.reservar(5, null, "p", AHORA));
        noEscribe();
    }

    // ---------------------------------------------------------------- soltarReserva

    @Test void soltarReservaBorraLaReservaYApuntaElMotivoConElReservado() {
        bloqueada("SHIPPYPRO", null, "CANCELADO", null, IMEI_1, null);
        dao.soltarReserva(5, IMEI_1, Reservas.CANCELADA, AHORA);
        var orden = inOrder(jdbc);
        orden.verify(jdbc).query(eq(BLOQUEO), any(RowMapper.class), eq(5));
        orden.verify(jdbc).update(QUITAR, 5);
        orden.verify(jdbc).update(APUNTE, 5, null, T, IMEI_1, null, CambioImei.RESERVA_QUITADA, "CANCELADA");
    }

    @Test void soltarReservaSinReservaNoHaceNada() {
        esperando();
        dao.soltarReserva(5, IMEI_1, Reservas.NO_DISPONIBLE, AHORA);
        dao.soltarReserva(6, IMEI_1, Reservas.NO_DISPONIBLE, AHORA); // no existe
        noEscribe();
    }

    @Test void soltarReservaNoTocaUnaFilaQueYaTieneImeiLoResuelveLaPasadaSiguiente() {
        bloqueada("SHIPPYPRO", IMEI_2, "CANCELADO", null, IMEI_1, null);
        dao.soltarReserva(5, IMEI_1, Reservas.CANCELADA, AHORA);
        bloqueada("SHIPPYPRO", IMEI_1, null, null, IMEI_1, null);
        dao.soltarReserva(5, IMEI_1, Reservas.NO_DISPONIBLE, AHORA);
        noEscribe();
    }

    @Test void soltarReservaNoTocaUnaReservaQueYaNoEsLaQueSeVio() {
        bloqueada("SHIPPYPRO", null, null, null, IMEI_2, null);
        dao.soltarReserva(5, IMEI_1, Reservas.NO_DISPONIBLE, AHORA);
        noEscribe();
    }

    @Test void soltarReservaComparaElReservadoPorClaveDeCruce() {
        bloqueada("SHIPPYPRO", "", null, AHORA, IMEI_1, null);
        dao.soltarReserva(5, " " + IMEI_1 + " ", Reservas.ENVIADA_SIN_IMEI, AHORA);
        verify(jdbc).update(APUNTE, 5, null, T, IMEI_1, null, CambioImei.RESERVA_QUITADA, "ENVIADA_SIN_IMEI");
    }

    // ---------------------------------------------------------------- soltarReservasPorPuesto (1.5.2)

    private static final String RESERVADAS_POR_PUESTO = "SELECT ID_FILA FROM Pedido_fila WHERE IMEI_RESERVADO = ? AND ID_FILA <> ?"
            + " AND CERRADA_EN IS NULL AND MARCA IS NULL AND (IMEI IS NULL OR IMEI = '')"
            + " AND EXISTS (SELECT 1 FROM Pedido_fila b WHERE b.ID_FILA = ? AND b.IMEI = ? AND b.CERRADA_EN IS NULL"
            + " AND (b.MARCA IS NULL OR b.MARCA <> 'CANCELADO')) ORDER BY ID_FILA";

    /** La consulta, con IMEI_1 puesto a mano en la fila 9, da estas filas con la reserva. */
    private void reservadoEn(Integer... ids) {
        when(jdbc.queryForList(RESERVADAS_POR_PUESTO, Integer.class, IMEI_1, 9, 9, IMEI_1)).thenReturn(List.of(ids));
    }

    @Test void soltarPorPuestoSueltaLaReservaDeLaOtraFilaComoPuestoEnOtraConElUsuario() {
        reservadoEn(5);
        bloqueada("SHIPPYPRO", null, null, null, IMEI_1, null);
        assertEquals(1, dao.soltarReservasPorPuesto(9, IMEI_1, 7, AHORA));
        var orden = inOrder(jdbc);
        orden.verify(jdbc).query(eq(BLOQUEO), any(RowMapper.class), eq(5));
        orden.verify(jdbc).update(QUITAR, 5);
        orden.verify(jdbc).update(APUNTE, 5, 7, T, IMEI_1, null, CambioImei.RESERVA_QUITADA, "PUESTO_EN_OTRA");
    }

    @Test void soltarPorPuestoTambienSueltaUnaFilaDelSimuladorYRecortaElImei() {
        reservadoEn(5);
        bloqueada("SIMULADOR", "", null, null, IMEI_1, null);
        assertEquals(1, dao.soltarReservasPorPuesto(9, " " + IMEI_1 + " ", 7, AHORA));
        verify(jdbc).update(QUITAR, 5);
    }

    @Test void soltarPorPuestoNoTocaUnaFilaQueConElBloqueoYaNoCumple() {
        reservadoEn(5);
        bloqueada("SHIPPYPRO", IMEI_2, null, null, IMEI_1, null);           // ya tiene IMEI
        assertEquals(0, dao.soltarReservasPorPuesto(9, IMEI_1, 7, AHORA));
        bloqueada("SHIPPYPRO", null, null, null, IMEI_2, null);             // su reserva ya es otra
        assertEquals(0, dao.soltarReservasPorPuesto(9, IMEI_1, 7, AHORA));
        bloqueada("SHIPPYPRO", null, null, AHORA, IMEI_1, null);            // cerrada: la suelta la pasada con su motivo
        assertEquals(0, dao.soltarReservasPorPuesto(9, IMEI_1, 7, AHORA));
        bloqueada("SHIPPYPRO", null, "EN_REVISION", null, IMEI_1, null);    // con marca: igual
        assertEquals(0, dao.soltarReservasPorPuesto(9, IMEI_1, 7, AHORA));
        noEscribe();
    }

    @Test void soltarPorPuestoSinOtrasFilasOSinImeiNoEscribe() {
        reservadoEn();
        assertEquals(0, dao.soltarReservasPorPuesto(9, IMEI_1, 7, AHORA));
        assertEquals(0, dao.soltarReservasPorPuesto(9, "  ", 7, AHORA));
        assertEquals(0, dao.soltarReservasPorPuesto(9, null, 7, AHORA));
        noEscribe();
    }

    @Test void soltarPorPuestoVaEnReadCommitted() throws Exception {
        var m = FilasDAO.class.getMethod("soltarReservasPorPuesto", int.class, String.class, Integer.class, LocalDateTime.class);
        var t = m.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertNotNull(t);
        assertEquals(org.springframework.transaction.annotation.Isolation.READ_COMMITTED, t.isolation());
    }

    // ---------------------------------------------------------------- puestosReservados (1.8.0)

    private static final String RESERVADO_DE_FILAS = "SELECT ID_FILA, IMEI_NUEVO, DETALLE FROM Pedido_fila_cambio WHERE TIPO = 'RESERVADO'"
            + " AND ID_FILA IN (?, ?) ORDER BY ID_CAMBIO";

    /** Lo que da la consulta para las filas 5 y 6, en orden de ID_CAMBIO: cada apunte es {idFila, IMEI_NUEVO, DETALLE}. */
    private void apuntesReservado(Object[]... apuntes) {
        when(jdbc.query(eq(RESERVADO_DE_FILAS), any(RowMapper.class), eq(5), eq(6))).thenAnswer(inv -> {
            List<Object> r = new ArrayList<>();
            for (Object[] a : apuntes) {
                ResultSet rs = mock(ResultSet.class);
                when(rs.getInt("ID_FILA")).thenReturn((Integer) a[0]);
                when(rs.getString("IMEI_NUEVO")).thenReturn((String) a[1]);
                when(rs.getString("DETALLE")).thenReturn((String) a[2]);
                r.add(inv.<RowMapper<Object>>getArgument(1).mapRow(rs, 0));
            }
            return r;
        });
    }

    /** Las filas 6 y 5 (desordenadas a proposito: la consulta va por id) con sus reservados de hoy. */
    private static Map<Integer, String> reservadosDeHoy() {
        Map<Integer, String> m = new LinkedHashMap<>();
        m.put(6, IMEI_2);
        m.put(5, IMEI_1);
        return m;
    }

    @Test void puestosReservadosDaElPuestoDelUltimoReservadoDelImeiDeHoy() {
        apuntesReservado(
                new Object[] {5, IMEI_3, "Puesto 1 · Caja · Listos · A"},        // una reserva anterior de otro IMEI: no cuenta
                new Object[] {5, IMEI_1, "Puesto 3 · Caja · Pulir · C"},
                new Object[] {6, " " + IMEI_2 + " ", "Puesto 2 · Caja · Listos · B"}); // por clave de cruce
        assertEquals(Map.of(5, 3, 6, 2), dao.puestosReservados(reservadosDeHoy()));
    }

    @Test void puestosReservadosElUltimoApunteManda() {
        apuntesReservado(
                new Object[] {5, IMEI_1, "Puesto 3 · Caja · Pulir · C"},
                new Object[] {5, IMEI_1, "Puesto 1 · Caja · Listos · A (antes puesto 3)"},
                new Object[] {6, IMEI_2, "Puesto 2 · Caja · Listos · B"},
                new Object[] {6, IMEI_2, "sin puesto"});
        assertEquals(Map.of(5, 1), dao.puestosReservados(reservadosDeHoy()));
    }

    @Test void puestosReservadosSinPuestoLegibleOSinImeiNoCuenta() {
        apuntesReservado(new Object[] {5, IMEI_1, null}, new Object[] {6, null, "Puesto 2 · Caja · Listos · B"});
        assertEquals(Map.of(), dao.puestosReservados(reservadosDeHoy()));
    }

    @Test void puestosReservadosSinFilasNoConsulta() {
        assertEquals(Map.of(), dao.puestosReservados(Map.of()));
        verifyNoInteractions(jdbc);
    }

    // ---------------------------------------------------------------- mejorarReserva (1.8.0)

    private static final String PORQUE_MEJOR = "Puesto 1 · Caja · Listos · A (antes puesto 3)";

    @Test void mejorarApuntaLaQuitadaPoneElNuevoYApuntaElReservado() {
        bloqueada("SHIPPYPRO", null, null, null, IMEI_1, null);
        assertTrue(dao.mejorarReserva(5, IMEI_1, IMEI_2, PORQUE_MEJOR, AHORA));
        var orden = inOrder(jdbc);
        orden.verify(jdbc).query(eq(BLOQUEO), any(RowMapper.class), eq(5));
        orden.verify(jdbc).update(APUNTE, 5, null, T, IMEI_1, null, CambioImei.RESERVA_QUITADA, "MEJOR_PUESTO");
        orden.verify(jdbc).update(RESERVAR, IMEI_2, T, 5);
        orden.verify(jdbc).update(APUNTE, 5, null, T, null, IMEI_2, CambioImei.RESERVADO, PORQUE_MEJOR);
    }

    @Test void mejorarTambienEnUnaFilaDelSimuladorConLosImeiRecortados() {
        bloqueada("SIMULADOR", "", null, null, IMEI_1, null);
        assertTrue(dao.mejorarReserva(5, " " + IMEI_1 + " ", " " + IMEI_2 + " ", PORQUE_MEJOR, AHORA));
        verify(jdbc).update(RESERVAR, IMEI_2, T, 5);
        verify(jdbc).update(APUNTE, 5, null, T, null, IMEI_2, CambioImei.RESERVADO, PORQUE_MEJOR);
    }

    @Test void mejorarNoHaceNadaSiConElBloqueoLaFilaYaNoEsComoSeVio() {
        bloqueada("SHIPPYPRO", null, null, null, IMEI_3, null);          // su reserva ya es otra
        assertFalse(dao.mejorarReserva(5, IMEI_1, IMEI_2, PORQUE_MEJOR, AHORA));
        bloqueada("SHIPPYPRO", null, null, null, null, null);            // ya no tiene reserva
        assertFalse(dao.mejorarReserva(5, IMEI_1, IMEI_2, PORQUE_MEJOR, AHORA));
        bloqueada("SHIPPYPRO", IMEI_3, null, null, IMEI_1, null);        // alguien pico a la vez
        assertFalse(dao.mejorarReserva(5, IMEI_1, IMEI_2, PORQUE_MEJOR, AHORA));
        bloqueada("SHIPPYPRO", null, "EN_REVISION", null, IMEI_1, null); // con marca
        assertFalse(dao.mejorarReserva(5, IMEI_1, IMEI_2, PORQUE_MEJOR, AHORA));
        bloqueada("SHIPPYPRO", null, null, AHORA, IMEI_1, null);         // cerrada
        assertFalse(dao.mejorarReserva(5, IMEI_1, IMEI_2, PORQUE_MEJOR, AHORA));
        bloqueada("HISTORICO", null, null, null, IMEI_1, null);          // ni de ShippyPro ni del Simulador
        assertFalse(dao.mejorarReserva(5, IMEI_1, IMEI_2, PORQUE_MEJOR, AHORA));
        assertFalse(dao.mejorarReserva(6, IMEI_1, IMEI_2, PORQUE_MEJOR, AHORA)); // no existe
        noEscribe();
    }

    @Test void mejorarNoAdmiteUnNuevoVacioOQueNoCabe() {
        bloqueada("SHIPPYPRO", null, null, null, IMEI_1, null);
        assertFalse(dao.mejorarReserva(5, IMEI_1, " ", PORQUE_MEJOR, AHORA));
        assertFalse(dao.mejorarReserva(5, IMEI_1, null, PORQUE_MEJOR, AHORA));
        assertFalse(dao.mejorarReserva(5, IMEI_1, "1".repeat(FilasDAO.ANCHO_RESERVADO + 1), PORQUE_MEJOR, AHORA));
        assertFalse(dao.mejorarReserva(5, null, IMEI_2, PORQUE_MEJOR, AHORA));
        noEscribe();
    }

    @Test void mejorarVaEnReadCommitted() throws Exception {
        var m = FilasDAO.class.getMethod("mejorarReserva", int.class, String.class, String.class, String.class, LocalDateTime.class);
        var t = m.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertNotNull(t);
        assertEquals(org.springframework.transaction.annotation.Isolation.READ_COMMITTED, t.isolation());
    }

    // ---------------------------------------------------------------- resolverReservaPuesta

    @Test void resolverConElMismoImeiConfirmaConElUsuarioYBorraLaReserva() {
        bloqueada("SHIPPYPRO", IMEI_1.toLowerCase() + " ", null, null, IMEI_1, null);
        dao.resolverReservaPuesta(5, 9, AHORA);
        var orden = inOrder(jdbc);
        orden.verify(jdbc).query(eq(BLOQUEO), any(RowMapper.class), eq(5));
        orden.verify(jdbc).update(QUITAR, 5);
        orden.verify(jdbc).update(APUNTE, 5, 9, T, IMEI_1, IMEI_1.toLowerCase() + " ", CambioImei.RESERVA_CONFIRMADA, null);
    }

    @Test void resolverConOtroImeiSustituyeConElReservadoComoAnterior() {
        bloqueada("SHIPPYPRO", IMEI_2, null, null, IMEI_1, null);
        dao.resolverReservaPuesta(5, null, AHORA);
        verify(jdbc).update(QUITAR, 5);
        verify(jdbc).update(APUNTE, 5, null, T, IMEI_1, IMEI_2, CambioImei.RESERVA_SUSTITUIDA, null);
    }

    @Test void resolverSinImeiOSinReservaNoHaceNada() {
        bloqueada("SHIPPYPRO", null, null, null, IMEI_1, null);
        dao.resolverReservaPuesta(5, null, AHORA);
        bloqueada("SHIPPYPRO", "", null, null, IMEI_1, null);
        dao.resolverReservaPuesta(5, null, AHORA);
        bloqueada("SHIPPYPRO", IMEI_2, null, null, null, null);
        dao.resolverReservaPuesta(5, null, AHORA);
        dao.resolverReservaPuesta(6, null, AHORA); // no existe
        noEscribe();
    }

    // ---------------------------------------------------------------- apuntarSinStock

    @Test void apuntarSinStockPoneLaHoraYApuntaSinStockUnaVez() {
        esperando();
        dao.apuntarSinStock(5, AHORA);
        var orden = inOrder(jdbc);
        orden.verify(jdbc).query(eq(BLOQUEO), any(RowMapper.class), eq(5));
        orden.verify(jdbc).update(SIN_STOCK, T, 5);
        orden.verify(jdbc).update(APUNTE_TIPO, 5, null, T, CambioImei.SIN_STOCK);
    }

    @Test void apuntarSinStockTambienApuntaEnUnaFilaDelSimulador() {
        bloqueada("SIMULADOR", null, null, null, null, null);
        dao.apuntarSinStock(5, AHORA);
        verify(jdbc).update(SIN_STOCK, T, 5);
        verify(jdbc).update(APUNTE_TIPO, 5, null, T, CambioImei.SIN_STOCK);
    }

    @Test void apuntarSinStockNoRepiteNiApuntaEnUnaFilaQueYaNoEspera() {
        bloqueada("SHIPPYPRO", null, null, null, null, AHORA.minusDays(1));
        dao.apuntarSinStock(5, AHORA);
        bloqueada("SHIPPYPRO", null, null, null, IMEI_1, null);
        dao.apuntarSinStock(5, AHORA);
        bloqueada("SHIPPYPRO", IMEI_1, null, null, null, null);
        dao.apuntarSinStock(5, AHORA);
        bloqueada("SHIPPYPRO", null, "ESPERA_STOCK", null, null, null);
        dao.apuntarSinStock(5, AHORA);
        bloqueada("SHIPPYPRO", null, null, AHORA, null, null);
        dao.apuntarSinStock(5, AHORA);
        dao.apuntarSinStock(6, AHORA); // no existe
        noEscribe();
    }
}
