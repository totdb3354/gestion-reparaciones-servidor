package com.reparaciones.servidor.ventas;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.and;
import static org.mockito.AdditionalMatchers.not;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class VentasDAOTest {

    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 14, 10, 0);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final VentasDAO dao = new VentasDAO(jdbc);

    @Test void guardarCabeceraEsUnInsertConOnDuplicateQueNoTocaEsperaNiNota() {
        when(jdbc.queryForObject(startsWith("SELECT ID_VENTA FROM Venta_pedido WHERE ORDER_ID = ?"), eq(Integer.class), eq("6605"))).thenReturn(4);
        int id = dao.guardarCabecera(new VentasDAO.Cabecera("6605", "Cliente Uno SL", LocalDate.of(2026, 12, 14), "X", "Transferencia",
                "HOJA", null, null), AHORA);
        assertEquals(4, id);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), any(Object[].class));
        assertTrue(sql.getValue().startsWith("INSERT INTO Venta_pedido"));
        assertTrue(sql.getValue().contains("ON DUPLICATE KEY UPDATE"));
        assertFalse(sql.getValue().contains("EN_ESPERA_EN ="));
        assertFalse(sql.getValue().contains("NOTA ="));
    }

    @Test void guardarCabeceraLigaFechasComoSqlYVistoEn() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("6605"))).thenReturn(4);
        dao.guardarCabecera(new VentasDAO.Cabecera("6605", "C", LocalDate.of(2026, 12, 14), "X", "T", "HOJA", "MP1",
                LocalDate.of(2026, 12, 13)), AHORA);
        verify(jdbc).update(startsWith("INSERT INTO Venta_pedido"), eq("6605"), eq("C"), eq(java.sql.Date.valueOf("2026-12-14")),
                eq("X"), eq("T"), eq("HOJA"), eq("MP1"), eq(java.sql.Date.valueOf("2026-12-13")), eq(Timestamp.valueOf(AHORA)));
    }

    @Test void guardarComplementosBorraYReinsertaEnLote() {
        dao.guardarComplementos(4, List.of(new VentasDAO.Complemento(1, "FUNDA", 2, new BigDecimal("9.90")),
                new VentasDAO.Complemento(2, "CABLE", null, null)));
        verify(jdbc).update("DELETE FROM Venta_complemento WHERE ID_VENTA = ?", 4);
        ArgumentCaptor<List<Object[]>> lote = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(eq("INSERT INTO Venta_complemento (ID_VENTA, ORDEN, SKU, CANTIDAD, PRECIO) VALUES (?, ?, ?, ?, ?)"), lote.capture());
        assertEquals(2, lote.getValue().size());
        assertArrayEquals(new Object[]{4, 1, "FUNDA", 2, new BigDecimal("9.90")}, lote.getValue().get(0));
        assertArrayEquals(new Object[]{4, 2, "CABLE", null, null}, lote.getValue().get(1));
    }

    @Test void guardarComplementosVacioSoloBorra() {
        dao.guardarComplementos(4, List.of());
        verify(jdbc).update("DELETE FROM Venta_complemento WHERE ID_VENTA = ?", 4);
        verify(jdbc, never()).batchUpdate(anyString(), anyList());
    }

    @Test void guardarLineaUsaLosOchoParametros() {
        dao.guardarLinea(4, new VentasDAO.LineaLeida(7, "i13128AzulA", 1, new BigDecimal("500"), "aviso"), "359", true);
        verify(jdbc).update(startsWith("INSERT INTO Venta_linea (ID_FILA, ID_VENTA, SKU, ORDEN_SKU, L_HOJA, OK_HOJA, PRECIO, AVISO_PRECIO)"),
                eq(7), eq(4), eq("i13128AzulA"), eq(1), eq("359"), eq(true), eq(new BigDecimal("500")), eq("aviso"));
    }

    @Test void adoptarGuardaLoDeLaHoja() {
        dao.adoptar(7, "359", false);
        verify(jdbc).update("UPDATE Venta_linea SET L_HOJA = ?, OK_HOJA = ? WHERE ID_FILA = ?", "359", false, 7);
    }

    @Test void quererLMarcaPendienteSinPisarLaHoraDeUnoAnteriorYVuelveAIntentarlo() {
        dao.quererL(7, "359000000000001", AHORA);
        verify(jdbc).update("UPDATE Venta_linea SET L_ERP = ?, INTENTOS = 0, ULTIMO_INTENTO = NULL,"
                        + " PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?) WHERE ID_FILA = ?",
                "359000000000001", Timestamp.valueOf(AHORA), 7);
    }

    /** I2: quitar el IMEI deja la L vacia y quita el OK (si lo tenia, del ERP o de la hoja), todo en una sola escritura. */
    @Test void quitarImeiVaciaLaLYQuitaElOk() {
        dao.quitarImei(7, AHORA);
        verify(jdbc).update("UPDATE Venta_linea SET L_ERP = '', OK_ERP = IF(COALESCE(OK_ERP, OK_HOJA), 0, OK_ERP), INTENTOS = 0,"
                        + " ULTIMO_INTENTO = NULL, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?) WHERE ID_FILA = ?",
                Timestamp.valueOf(AHORA), 7);
    }

    @Test void quererOkLigaLosParametrosEnOrden() {
        dao.quererOk(7, true, 3, AHORA);
        verify(jdbc).update(startsWith("UPDATE Venta_linea SET OK_ERP = ?, OK_EN = IF(? AND OK_EN IS NULL, ?, OK_EN), OK_USU = IF(?, ?, OK_USU),"
                        + " INTENTOS = 0, ULTIMO_INTENTO = NULL,"),
                eq(true), eq(true), eq(Timestamp.valueOf(AHORA)), eq(true), eq(3), eq(Timestamp.valueOf(AHORA)), eq(7));
    }

    @Test void quererOkFalsoNoTocaOkEnNiUsuario() {
        dao.quererOk(7, false, 3, AHORA);
        verify(jdbc).update(startsWith("UPDATE Venta_linea SET OK_ERP = ?"),
                eq(false), eq(false), eq(Timestamp.valueOf(AHORA)), eq(false), eq(3), eq(Timestamp.valueOf(AHORA)), eq(7));
    }

    @Test void volcadaDejaLoEscritoComoUltimoVistoYQuitaElPendiente() {
        dao.volcada(7, "359000000000001", true, "359000000000001", null);
        verify(jdbc).update("UPDATE Venta_linea SET L_HOJA = ?, OK_HOJA = ?, INTENTOS = 0, ULTIMO_ERROR = NULL, ULTIMO_INTENTO = NULL,"
                        + " PENDIENTE_DESDE = IF(L_ERP <=> ? AND OK_ERP <=> ?, NULL, PENDIENTE_DESDE) WHERE ID_FILA = ?",
                "359000000000001", true, "359000000000001", null, 7);
    }

    @Test void falloRecortaElErrorA200YApuntaLaHoraDelIntento() {
        dao.fallo(7, "e".repeat(300), AHORA);
        verify(jdbc).update("UPDATE Venta_linea SET INTENTOS = INTENTOS + 1, ULTIMO_ERROR = ?, ULTIMO_INTENTO = ? WHERE ID_FILA = ?",
                "e".repeat(200), Timestamp.valueOf(AHORA), 7);
    }

    @Test void falloConErrorNuloNoReviente() {
        dao.fallo(7, null, AHORA);
        verify(jdbc).update("UPDATE Venta_linea SET INTENTOS = INTENTOS + 1, ULTIMO_ERROR = ?, ULTIMO_INTENTO = ? WHERE ID_FILA = ?",
                null, Timestamp.valueOf(AHORA), 7);
    }

    /** I5: solo las que toca intentar ya (espera creciente desde el ultimo fallo: 20 s, 40 s, 80 s... hasta 30 min) y sin las que
     *  ya agotaron los intentos (error final, esperan a una persona). */
    @Test void pendientesPideSoloLasQueTocaIntentarSinLasDeErrorFinal() {
        dao.pendientes(200, AHORA);
        verify(jdbc).query(contains("WHERE l.PENDIENTE_DESDE IS NOT NULL AND l.CONFLICTO_EN IS NULL AND l.INTENTOS < 10"
                        + VentasDAO.SIN_FILA_EN_CONFLICTO + " AND (l.ULTIMO_INTENTO IS NULL OR l.ULTIMO_INTENTO <= TIMESTAMPADD(SECOND, -LEAST(20 << LEAST(GREATEST(l.INTENTOS - 1, 0), 7), 1800), ?))"
                        + " ORDER BY l.INTENTOS, l.PENDIENTE_DESDE LIMIT ?"),
                any(RowMapper.class), eq(Timestamp.valueOf(AHORA)), eq(200));
    }

    /** I-3: cuenta las líneas y las filas del ERP en la cola (sin conflicto ni error final); una línea cuya fila del ERP está en
     *  conflicto no cuenta (no se escribe). */
    @Test void contarPendientesCuentaLasDeLaColaSinErrorFinal() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(4);
        assertEquals(4, dao.contarPendientes());
        verify(jdbc).queryForObject("SELECT (SELECT COUNT(*) FROM Venta_linea l WHERE l.PENDIENTE_DESDE IS NOT NULL AND l.CONFLICTO_EN IS NULL"
                + " AND l.INTENTOS < 10 AND NOT EXISTS (SELECT 1 FROM Venta_fila vf WHERE vf.ID_FILA = l.ID_FILA AND vf.CONFLICTO_EN IS NOT NULL"
                + " AND COALESCE(vf.CONFLICTO_COL, '') NOT IN ('L', 'M')))"
                + " + (SELECT COUNT(*) FROM Venta_fila f WHERE f.PENDIENTE_DESDE IS NOT NULL AND f.CONFLICTO_EN IS NULL AND f.INTENTOS < 10)",
                Integer.class);
    }

    /** I-3: las celdas (L/M/R) de una línea cuya fila del ERP está en conflicto no se escriben (p. ej. la G cambiada a mano: el IMEI
     *  y el OK de un modelo irían a una fila que dice otro). */
    @Test void pendientesNoTraeLasLineasConSuFilaDelErpEnConflicto() {
        assertTrue(VentasDAO.SQL_PENDIENTES.contains(
                " AND NOT EXISTS (SELECT 1 FROM Venta_fila vf WHERE vf.ID_FILA = l.ID_FILA AND vf.CONFLICTO_EN IS NOT NULL"));
    }

    /** Minor-1 (2.ª ronda): una fila del ERP en conflicto en la L o la M (quitada con IMEI u OK: su fila sí es la suya, la A y la G
     *  ya se comprobaron) no bloquea las celdas de su línea: si en el ERP se quita el IMEI o el OK, se escribe en la hoja y la línea
     *  se puede volver a quitar. Un conflicto en la A, la G, la H o «*» sí las bloquea. */
    @Test void unConflictoEnLaLOLaMDeLaFilaDelErpNoBloqueaLasCeldas() {
        String bloqueo = " AND NOT EXISTS (SELECT 1 FROM Venta_fila vf WHERE vf.ID_FILA = l.ID_FILA AND vf.CONFLICTO_EN IS NOT NULL"
                + " AND COALESCE(vf.CONFLICTO_COL, '') NOT IN ('L', 'M'))";
        assertTrue(VentasDAO.SQL_PENDIENTES.contains(bloqueo), VentasDAO.SQL_PENDIENTES);
        assertTrue(VentasDAO.SQL_CONTAR_PENDIENTES.contains(bloqueo), VentasDAO.SQL_CONTAR_PENDIENTES);
    }

    /** I-3: la vista necesita el detalle del conflicto y el último error de cada Venta_fila. */
    @Test void filasDeVentaTraenElConflictoYElUltimoError() {
        assertTrue(VentasDAO.SQL_FILAS_VENTA.contains("f.CONFLICTO_EN, f.CONFLICTO_COL, f.CONFLICTO_HOJA, f.ULTIMO_ERROR, f.FORZAR_BORRADO FROM Venta_fila f"));
    }

    @Test void reintentarVuelveAPonerLaLineaEnLaCola() {
        dao.reintentar(7, AHORA);
        verify(jdbc).update("UPDATE Venta_linea SET INTENTOS = 0, ULTIMO_INTENTO = NULL, PENDIENTE_DESDE = COALESCE(PENDIENTE_DESDE, ?)"
                + " WHERE ID_FILA = ?", Timestamp.valueOf(AHORA), 7);
    }

    /** I4: lo leido de la hoja se recorta al ancho de su columna (una celda larga no rompe la lectura). */
    @Test void loLeidoDeLaHojaSeRecortaAlAnchoDeSuColumna() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(4);
        dao.guardarCabecera(new VentasDAO.Cabecera("6".repeat(40), "c".repeat(200), null, "b".repeat(20), "f".repeat(50), "HOJA",
                "n".repeat(80), null), AHORA);
        verify(jdbc).update(startsWith("INSERT INTO Venta_pedido"), eq("6".repeat(30)), eq("c".repeat(150)), isNull(), eq("b".repeat(10)),
                eq("f".repeat(40)), eq("HOJA"), eq("n".repeat(60)), isNull(), eq(Timestamp.valueOf(AHORA)));
        verify(jdbc).queryForObject(anyString(), eq(Integer.class), eq("6".repeat(30)));

        dao.guardarLinea(4, new VentasDAO.LineaLeida(7, "s".repeat(70), 1, null, "a".repeat(300)), "l".repeat(70), false);
        verify(jdbc).update(startsWith("INSERT INTO Venta_linea"), eq(7), eq(4), eq("s".repeat(60)), eq(1), eq("l".repeat(60)), eq(false),
                isNull(), eq("a".repeat(250)));

        dao.adoptar(7, "l".repeat(70), false);
        verify(jdbc).update("UPDATE Venta_linea SET L_HOJA = ?, OK_HOJA = ? WHERE ID_FILA = ?", "l".repeat(60), false, 7);

        dao.conflicto(7, "L", "l".repeat(70), AHORA);
        verify(jdbc).update(startsWith("UPDATE Venta_linea SET CONFLICTO_EN"), eq(Timestamp.valueOf(AHORA)), eq("l".repeat(60)), eq("L"), eq(7));

        dao.guardarComplementos(4, List.of(new VentasDAO.Complemento(1, "g".repeat(70), 1, null)));
        ArgumentCaptor<List<Object[]>> lote = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(startsWith("INSERT INTO Venta_complemento"), lote.capture());
        assertEquals("g".repeat(60), lote.getValue().get(0)[2]);
    }

    @Test void conflictoSoloSeApuntaSiNoHayOtroAbierto() {
        dao.conflicto(7, "L", "359000000000009", AHORA);
        verify(jdbc).update("UPDATE Venta_linea SET CONFLICTO_EN = ?, CONFLICTO_HOJA = ?, CONFLICTO_COL = ? WHERE ID_FILA = ? AND CONFLICTO_EN IS NULL",
                Timestamp.valueOf(AHORA), "359000000000009", "L", 7);
    }

    /** I3: quedarse con la hoja en una columna no borra lo que la otra columna tiene pendiente de volcar. El pendiente se decide
     *  primero, con los valores de antes (asi no depende del orden en que MariaDB aplica las asignaciones). */
    @Test void resolverConLaHojaPasaLaHojaAlErpYSoloQuitaElPendienteSiLaOtraColumnaNoLoTiene() {
        dao.resolver(7, true, AHORA);
        verify(jdbc).update("UPDATE Venta_linea SET PENDIENTE_DESDE = CASE"
                + " WHEN CONFLICTO_COL = 'L' AND OK_ERP IS NOT NULL AND OK_ERP <> OK_HOJA THEN PENDIENTE_DESDE"
                + " WHEN CONFLICTO_COL = 'M' AND L_ERP IS NOT NULL AND NOT (L_ERP <=> L_HOJA) THEN PENDIENTE_DESDE ELSE NULL END,"
                + " L_ERP = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_ERP END,"
                + " OK_ERP = CASE WHEN CONFLICTO_COL = 'M' THEN (CONFLICTO_HOJA = 'OK') ELSE OK_ERP END,"
                + " L_HOJA = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_HOJA END,"
                + " OK_HOJA = CASE WHEN CONFLICTO_COL = 'M' THEN (CONFLICTO_HOJA = 'OK') ELSE OK_HOJA END,"
                + " CONFLICTO_EN = NULL, CONFLICTO_HOJA = NULL, CONFLICTO_COL = NULL, INTENTOS = 0, ULTIMO_ERROR = NULL, ULTIMO_INTENTO = NULL"
                + " WHERE ID_FILA = ?", 7);
    }

    @Test void resolverConElErpDejaLaHojaComoVistaYLaVuelveAPonerDesdeCero() {
        dao.resolver(7, false, AHORA);
        verify(jdbc).update(startsWith("UPDATE Venta_linea SET L_HOJA = CASE WHEN CONFLICTO_COL = 'L' THEN CONFLICTO_HOJA ELSE L_HOJA END"),
                eq(Timestamp.valueOf(AHORA)), eq(7));
        verify(jdbc).update(contains("INTENTOS = 0, ULTIMO_INTENTO = NULL"), eq(Timestamp.valueOf(AHORA)), eq(7));
    }

    @Test void esperaTrueGuardaHoraYUsuario() {
        dao.espera("6605", true, 3, AHORA);
        verify(jdbc).update("UPDATE Venta_pedido SET EN_ESPERA_EN = ?, EN_ESPERA_USU = ? WHERE ORDER_ID = ?", Timestamp.valueOf(AHORA), 3, "6605");
    }

    @Test void esperaFalseLimpiaHoraYUsuario() {
        dao.espera("6605", false, 3, AHORA);
        verify(jdbc).update("UPDATE Venta_pedido SET EN_ESPERA_EN = ?, EN_ESPERA_USU = ? WHERE ORDER_ID = ?", null, null, "6605");
    }

    @Test void notaPedidoGuardaLaNota() {
        dao.notaPedido("6605", "llamar");
        verify(jdbc).update("UPDATE Venta_pedido SET NOTA = ? WHERE ORDER_ID = ?", "llamar", "6605");
    }

    @Test void estadosPartePorTandas() {
        List<Integer> ids = new ArrayList<>();
        for (int i = 1; i <= 1200; i++) ids.add(i);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        assertTrue(dao.estados(ids).isEmpty());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeast(2)).query(sql.capture(), any(RowMapper.class), any(Object[].class));
        assertTrue(sql.getAllValues().get(0).contains(" WHERE l.ID_FILA IN (?"));
    }

    @Test void estadosDePedidosFiltraPorOrderId() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        dao.estadosDePedidos(List.of("6605", "6606"));
        verify(jdbc).query(endsWith(" WHERE v.ORDER_ID IN (?, ?)"), any(RowMapper.class), eq("6605"), eq("6606"));
    }

    @Test void estadosVacioNoToca() {
        assertTrue(dao.estados(List.of()).isEmpty());
        assertTrue(dao.estadosDePedidos(List.of()).isEmpty());
        verifyNoInteractions(jdbc);
    }

    @Test void abiertosPideLosNoFacturadosDe14DiasYLosDelErp() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        VentasDAO.Abiertos a = dao.abiertos(14, false, LocalDate.of(2026, 12, 15));
        assertTrue(a.pedidos().isEmpty());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(java.sql.Date.valueOf("2026-12-01")));
        assertTrue(sql.getValue().startsWith("SELECT ID_VENTA, ORDER_ID"));
        assertTrue(sql.getValue().contains("FROM Venta_pedido WHERE (CANCELADO_EN IS NULL AND FACTURADO_EN IS NULL AND (FECHA >= ? OR FECHA IS NULL OR ORIGEN = 'ERP'))"));
        assertFalse(sql.getValue().contains("FACTURADO_EN >= ?"));
        verifyNoMoreInteractions(jdbc);
    }

    @Test void abiertosConCerradosSumaLosFacturadosDe14Dias() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        dao.abiertos(14, true, LocalDate.of(2026, 12, 15));
        java.sql.Date desde = java.sql.Date.valueOf("2026-12-01");
        verify(jdbc).query(contains("OR (CANCELADO_EN IS NULL AND FACTURADO_EN >= ?)"), any(RowMapper.class), eq(desde), eq(desde));
    }

    @Test void abiertosTraeLineasYComplementosDeEsosPedidos() {
        VentasDAO.PedidoAbierto p = new VentasDAO.PedidoAbierto(4, "6605", "Cliente Uno SL", LocalDate.of(2026, 12, 14), "HOJA", null,
                null, null, null, null, null, null, false);
        when(jdbc.query(startsWith("SELECT ID_VENTA, ORDER_ID"), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>(List.of(p)));
        when(jdbc.query(contains("FROM Venta_linea"), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        when(jdbc.query(contains("FROM Venta_complemento"), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        VentasDAO.Abiertos a = dao.abiertos(14, false, LocalDate.of(2026, 12, 15));
        assertEquals(List.of(p), a.pedidos());
        verify(jdbc).query(contains("WHERE l.ID_VENTA IN (?)"), any(RowMapper.class), eq(4));
        verify(jdbc).query(contains("WHERE ID_VENTA IN (?)"), any(RowMapper.class), eq(4));
    }

    @Test void pedidoBuscaPorOrderId() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        assertTrue(dao.pedido("6605").pedidos().isEmpty());
        verify(jdbc).query(contains("FROM Venta_pedido WHERE ORDER_ID = ?"), any(RowMapper.class), eq("6605"));
    }

    /** Minor-5 (2.ª ronda): cuenta las líneas y también las filas del ERP (Venta_fila) pendientes, sin conflicto ni error final, de
     *  antes del límite; como el recuento de pendientes, una línea cuya fila del ERP está en conflicto (salvo en la L o la M) no
     *  cuenta. */
    @Test void pendientesViejasCuentaLasPendientesSinConflictoDeAntesDelLimite() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(3);
        assertEquals(3, dao.pendientesViejas(AHORA));
        verify(jdbc).queryForObject("SELECT (SELECT COUNT(*) FROM Venta_linea l WHERE l.PENDIENTE_DESDE IS NOT NULL AND l.CONFLICTO_EN IS NULL"
                + " AND l.INTENTOS < 10" + VentasDAO.SIN_FILA_EN_CONFLICTO + " AND l.PENDIENTE_DESDE < ?)"
                + " + (SELECT COUNT(*) FROM Venta_fila f WHERE f.PENDIENTE_DESDE IS NOT NULL AND f.CONFLICTO_EN IS NULL AND f.INTENTOS < 10"
                + " AND f.PENDIENTE_DESDE < ?)", Integer.class, Timestamp.valueOf(AHORA), Timestamp.valueOf(AHORA));
    }

    @Test void existePedidoMiraLaCabecera() {
        when(jdbc.queryForList(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(List.of(4));
        assertTrue(dao.existePedido("6605"));
        verify(jdbc).queryForList("SELECT ID_VENTA FROM Venta_pedido WHERE ORDER_ID = ?", Integer.class, "6605");
    }

    @Test void seguidasPideLasLineasDePedidosSinFacturarPorTandas() {
        when(jdbc.queryForList(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(List.of(7));
        assertEquals(java.util.Set.of(7), dao.seguidas(List.of(7, 8)));
        verify(jdbc).queryForList("SELECT l.ID_FILA FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA"
                + " WHERE v.FACTURADO_EN IS NULL AND l.ID_FILA IN (?, ?)", Integer.class, 7, 8);
        List<Integer> muchas = new ArrayList<>();
        for (int i = 1; i <= 1200; i++) muchas.add(i);
        dao.seguidas(muchas);
        verify(jdbc, atLeast(3)).queryForList(anyString(), eq(Integer.class), any(Object[].class));
    }

    @Test void seguidasSinIdsNoConsulta() {
        assertTrue(dao.seguidas(List.of()).isEmpty());
        verifyNoInteractions(jdbc);
    }

    @Test void facturadoDeFilaMiraSoloLaCabecera() {
        String sql = "SELECT v.FACTURADO_EN FROM Venta_linea l JOIN Venta_pedido v ON v.ID_VENTA = l.ID_VENTA WHERE l.ID_FILA = ?";
        when(jdbc.queryForList(sql, java.sql.Date.class, 7)).thenReturn(List.of(java.sql.Date.valueOf("2026-12-14")));
        java.util.List<java.sql.Date> sinFactura = new ArrayList<>();
        sinFactura.add(null);
        when(jdbc.queryForList(sql, java.sql.Date.class, 8)).thenReturn(sinFactura);
        when(jdbc.queryForList(sql, java.sql.Date.class, 9)).thenReturn(List.of());
        assertTrue(dao.facturadoDeFila(7));
        assertFalse(dao.facturadoDeFila(8));
        assertFalse(dao.facturadoDeFila(9));
    }

    // ---- Entrega 2: Venta_fila, alta, renumerar, cancelar ----

    @Test void crearPedidoErpGuardaOrigenErpYDevuelveElId() {
        when(jdbc.update(any(org.springframework.jdbc.core.PreparedStatementCreator.class), any(org.springframework.jdbc.support.KeyHolder.class)))
                .thenAnswer(inv -> {
                    ((org.springframework.jdbc.support.KeyHolder) inv.getArgument(1)).getKeyList()
                            .add(new java.util.HashMap<>(java.util.Map.of("ID_VENTA", 77L)));
                    return 1;
                });
        int id = dao.crearPedidoErp("7001", "Cliente Uno SL", LocalDate.of(2026, 12, 21), 3, AHORA);
        assertEquals(77, id);
        assertTrue(VentasDAO.SQL_CREAR_PEDIDO_ERP.startsWith("INSERT INTO Venta_pedido"));
        assertTrue(VentasDAO.SQL_CREAR_PEDIDO_ERP.contains("'ERP'"));
        assertTrue(VentasDAO.SQL_CREAR_PEDIDO_ERP.contains("CREADO_USU"));
    }

    @Test void crearFilaInsertaEnCrearPendienteYDevuelveElId() {
        when(jdbc.update(any(org.springframework.jdbc.core.PreparedStatementCreator.class), any(org.springframework.jdbc.support.KeyHolder.class)))
                .thenAnswer(inv -> {
                    ((org.springframework.jdbc.support.KeyHolder) inv.getArgument(1)).getKeyList()
                            .add(new java.util.HashMap<>(java.util.Map.of("ID_VFILA", 12L)));
                    return 1;
                });
        assertEquals(12, dao.crearFila(4, 900, "i15-128", 1, 1, 3, AHORA));
        assertTrue(VentasDAO.SQL_CREAR_FILA.startsWith("INSERT INTO Venta_fila"));
        assertTrue(VentasDAO.SQL_CREAR_FILA.contains("'CREAR'"));
        assertTrue(VentasDAO.SQL_CREAR_FILA.contains("PENDIENTE_DESDE"));
    }

    @Test void filasDeVentaVanPorOrdenConElOrderId() {
        dao.filasDeVenta(4);
        verify(jdbc).query(contains("JOIN Venta_pedido"), any(RowMapper.class), eq(4));
        assertTrue(VentasDAO.SQL_FILAS_DE_VENTA.endsWith("ORDER BY f.ORDEN, f.ID_VFILA"));
    }

    @Test void estructuraPendienteUsaLasMismasEsperasQuePendientes() {
        dao.estructuraPendiente(50, AHORA);
        verify(jdbc).query(contains("INTENTOS < " + VentasDAO.MAX_INTENTOS), any(RowMapper.class), eq(Timestamp.valueOf(AHORA)), eq(50));
        assertTrue(VentasDAO.SQL_ESTRUCTURA_PENDIENTE.contains(VentasDAO.espera("f")));
        assertTrue(VentasDAO.SQL_PENDIENTES.contains(VentasDAO.espera("l")));
        assertTrue(VentasDAO.SQL_ESTRUCTURA_PENDIENTE.contains("f.CONFLICTO_EN IS NULL"));
        assertTrue(VentasDAO.SQL_ESTRUCTURA_PENDIENTE.contains("ORDER BY f.ID_VENTA, f.ORDEN"));
    }

    @Test void filasPorCrearDevuelveLosIdFilaNoNulos() {
        when(jdbc.queryForList(contains("ESTADO = 'CREAR'"), eq(Integer.class))).thenReturn(List.of(5, 6));
        assertEquals(java.util.Set.of(5, 6), dao.filasPorCrear());
        assertTrue(VentasDAO.SQL_FILAS_POR_CREAR.contains("ID_FILA IS NOT NULL"));
    }

    @Test void idFilaDeVFilaSoloMoviles() {
        when(jdbc.query(contains("FROM Venta_fila"), any(org.springframework.jdbc.core.ResultSetExtractor.class), any(Object[].class)))
                .thenReturn(java.util.Map.of(1, 900));
        assertEquals(java.util.Map.of(1, 900), dao.idFilaDeVFila(List.of(1, 2)));
        assertTrue(VentasDAO.SQL_IDFILA_DE_VFILA.contains("ID_FILA IS NOT NULL"));
        assertTrue(dao.idFilaDeVFila(List.of()).isEmpty());
    }

    /** Lápida: las Venta_fila aún no BORRADA de un pedido cancelado cuyo ORDER_ID es su lápida (móviles y complementos). */
    @Test void vfilasDeLapidaSonLasNoBorradasDeUnPedidoCanceladoConLapida() {
        when(jdbc.queryForList(startsWith("SELECT f.ID_VFILA FROM Venta_fila f JOIN Venta_pedido v"), eq(Integer.class), any(Object[].class)))
                .thenReturn(List.of(31));
        assertEquals(java.util.Set.of(31), dao.vfilasDeLapida(List.of(31, 32)));
        String sql = String.format(VentasDAO.SQL_VFILAS_DE_LAPIDA, "?,?");
        assertTrue(sql.contains("f.ESTADO <> 'BORRADA'"), sql);
        assertTrue(sql.contains("v.CANCELADO_EN IS NOT NULL"), sql);
        assertTrue(sql.contains("v.ORDER_ID LIKE CONCAT('%cancelado-', v.ID_VENTA)"), sql);
        assertTrue(sql.endsWith("f.ID_VFILA IN (?,?)"), sql);
        // la lápida de VentasDAO.lapida (con número o sin él) acaba siempre en «cancelado-ID_VENTA»
        assertTrue(VentasDAO.lapida("7001", 4).endsWith("cancelado-4"));
        assertTrue(VentasDAO.lapida("123456789012345678901234567890", 4).endsWith("cancelado-4"));
        assertTrue(dao.vfilasDeLapida(List.of()).isEmpty());
        verify(jdbc, times(1)).queryForList(anyString(), eq(Integer.class), any(Object[].class));
    }

    @Test void idFilasDelErpSonLasQueTienenVentaFila() {
        when(jdbc.queryForList(startsWith("SELECT DISTINCT ID_FILA FROM Venta_fila WHERE ID_FILA IN"), eq(Integer.class), any(Object[].class)))
                .thenReturn(List.of(900));
        assertEquals(java.util.Set.of(900), dao.idFilasDelErp(List.of(900, 901)));
        assertTrue(dao.idFilasDelErp(List.of()).isEmpty());
    }

    /** m-1: lo que hay en la hoja se apunta siempre (EN_HOJA, SKU_HOJA, CANTIDAD_HOJA); el pendiente solo se quita si el ERP sigue
     *  queriendo eso mismo (si entretanto se pidió otro cambio, sigue pendiente y la pasada siguiente lo escribe). */
    @Test void enHojaApuntaSiempreLoDeLaHojaYSoloQuitaElPendienteSiCoincide() {
        dao.enHoja(3, "i15-128", 2);
        var orden = inOrder(jdbc);
        orden.verify(jdbc).update("UPDATE Venta_fila SET ESTADO = 'EN_HOJA', SKU_HOJA = ?, CANTIDAD_HOJA = ? WHERE ID_VFILA = ?"
                + " AND ESTADO IN ('CREAR','EN_HOJA')", "i15-128", 2, 3);
        orden.verify(jdbc).update("UPDATE Venta_fila SET PENDIENTE_DESDE = NULL, INTENTOS = 0, ULTIMO_ERROR = NULL, ULTIMO_INTENTO = NULL"
                + " WHERE ID_VFILA = ? AND ESTADO = 'EN_HOJA' AND SKU <=> ? AND CANTIDAD <=> ?", 3, "i15-128", 2);
    }

    @Test void enHojaRecortaElSkuComoAlGuardarlo() {
        String largo = "x".repeat(VentasDAO.ANCHO_SKU + 10);
        String recortado = "x".repeat(VentasDAO.ANCHO_SKU);
        dao.enHoja(3, largo, 2);
        verify(jdbc).update(startsWith("UPDATE Venta_fila SET ESTADO = 'EN_HOJA'"), eq(recortado), eq(2), eq(3));
        verify(jdbc).update(startsWith("UPDATE Venta_fila SET PENDIENTE_DESDE = NULL"), eq(3), eq(recortado), eq(2));
    }

    @Test void borradaQuitaElPendiente() {
        LocalDateTime ahora = LocalDateTime.of(2026, 12, 21, 12, 0);
        assertTrue(dao.borrada(3, null, ahora));
        verify(jdbc).update(and(startsWith("UPDATE Venta_fila SET ESTADO = 'BORRADA'"), contains("PENDIENTE_DESDE = NULL")), eq(3));
        // un complemento no tiene Pedido_fila
        verify(jdbc, never()).update(contains("Pedido_fila"), any(Object[].class));
    }

    /** Arreglo del aviso 1 (Task 7): la fila del movil ya no esta en la hoja → su Pedido_fila se cierra sin IMEI, en la misma
     *  transaccion (como FilasDAO.cerrarSimulador con IMEI nulo: solo una viva del Simulador; el IMEI no se toca). */
    @Test void borradaDeUnMovilCierraSuPedidoFila() {
        LocalDateTime ahora = LocalDateTime.of(2026, 12, 21, 12, 0);
        when(jdbc.update(startsWith("UPDATE Pedido_fila SET CERRADA_EN"), any(Object[].class))).thenReturn(1);
        assertTrue(dao.borrada(3, 903, ahora));
        verify(jdbc).update(startsWith("UPDATE Venta_fila SET ESTADO = 'BORRADA'"), eq(3));
        verify(jdbc).update(eq("UPDATE Pedido_fila SET CERRADA_EN = ? WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR' AND CERRADA_EN IS NULL"
                + " AND (IMEI IS NULL OR IMEI = '')"), eq(Timestamp.valueOf(ahora)), eq(903));
    }

    /** I-2: un móvil quitado al que han picado un IMEI después (su Pedido_fila lo tiene) no se cierra ni se da por borrado. */
    @Test void borradaDeUnMovilConImeiNoLaDaPorBorrada() {
        LocalDateTime ahora = LocalDateTime.of(2026, 12, 21, 12, 0);
        when(jdbc.queryForObject(startsWith("SELECT COUNT(*) FROM Pedido_fila WHERE ID_FILA = ? AND IMEI IS NOT NULL"), eq(Integer.class),
                eq(903))).thenReturn(1);
        assertFalse(dao.borrada(3, 903, ahora));
        verify(jdbc, never()).update(startsWith("UPDATE Venta_fila SET ESTADO = 'BORRADA'"), any(Object[].class));
        verify(jdbc, never()).update(startsWith("UPDATE Venta_linea"), any(Object[].class));
    }

    /** I-2: si su Pedido_fila ya estaba cerrada sin IMEI (p. ej. la cerró la lectura), se da por borrada igual. */
    @Test void borradaDeUnMovilYaCerradoSinImeiSeDaPorBorrada() {
        LocalDateTime ahora = LocalDateTime.of(2026, 12, 21, 12, 0);
        when(jdbc.queryForObject(startsWith("SELECT COUNT(*) FROM Pedido_fila"), eq(Integer.class), eq(903))).thenReturn(0);
        assertTrue(dao.borrada(3, 903, ahora));
        verify(jdbc).update(startsWith("UPDATE Venta_fila SET ESTADO = 'BORRADA'"), eq(3));
    }

    /** T7-4: al dar por borrado un móvil, su Venta_linea sale de la cola de volcado (una L pendiente ya no tiene fila). */
    @Test void borradaDeUnMovilQuitaElPendienteDeSuLinea() {
        LocalDateTime ahora = LocalDateTime.of(2026, 12, 21, 12, 0);
        when(jdbc.update(startsWith("UPDATE Pedido_fila SET CERRADA_EN"), any(Object[].class))).thenReturn(1);
        assertTrue(dao.borrada(3, 903, ahora));
        verify(jdbc).update("UPDATE Venta_linea SET PENDIENTE_DESDE = NULL WHERE ID_FILA = ?", 903);
    }

    @Test void idFilasQuitadasSonLasDeFilasEnBorrarOBorrada() {
        when(jdbc.queryForList(and(contains("FROM Venta_fila WHERE ESTADO IN ('BORRAR', 'BORRADA')"), contains("ID_FILA IN (?, ?)")),
                eq(Integer.class), eq(101), eq(102))).thenReturn(List.of(102));
        assertEquals(java.util.Set.of(102), dao.idFilasQuitadas(List.of(101, 102)));
        assertTrue(dao.idFilasQuitadas(List.of()).isEmpty());
    }

    /** Revision de la Task 7: un pedido cancelado deja sus filas en BORRAR; el volcador las sigue llevando a la hoja (la cola de
     *  la estructura no mira CANCELADO_EN). */
    @Test void laColaDeLaEstructuraTambienLlevaLasFilasDeUnPedidoCancelado() {
        String donde = VentasDAO.SQL_ESTRUCTURA_PENDIENTE.substring(VentasDAO.SQL_ESTRUCTURA_PENDIENTE.indexOf(" WHERE "));
        assertFalse(donde.contains("CANCELADO"), donde);
        assertFalse(donde.contains("ESTADO"), "todas las filas pendientes, tambien las BORRAR: " + donde);
    }

    @Test void vfilasBorradasSoloLasBorradas() {
        when(jdbc.queryForList(and(contains("FROM Venta_fila WHERE ESTADO = 'BORRADA'"), contains("ID_VFILA IN (?, ?)")), eq(Integer.class),
                eq(1), eq(2))).thenReturn(List.of(2));
        assertEquals(java.util.Set.of(2), dao.vfilasBorradas(List.of(1, 2)));
        assertTrue(dao.vfilasBorradas(List.of()).isEmpty());
    }

    /** Important-3 (2.ª ronda): de los móviles por borrar, los que tienen IMEI (picado en su Pedido_fila o pedido en la L de su
     *  Venta_linea) van a «L»; los que solo tienen el OK pedido en el ERP, a «M»; una nota en la L no cuenta. */
    @Test void bloqueosDeBorrarDiceLOMPorIdFila() {
        java.util.List<java.util.Map<String, Object>> filas = new ArrayList<>();
        filas.add(fila(901, "359000000000001", null, null));
        filas.add(fila(902, null, "359000000000002", null));
        filas.add(fila(903, "", "Llega 29", 1));
        filas.add(fila(904, null, "", 0));
        filas.add(fila(905, " ", null, null));
        when(jdbc.queryForList(and(contains("FROM Pedido_fila p LEFT JOIN Venta_linea l ON l.ID_FILA = p.ID_FILA"),
                contains("p.ID_FILA IN (?, ?, ?, ?, ?)")), eq(901), eq(902), eq(903), eq(904), eq(905))).thenReturn(filas);
        assertEquals(java.util.Map.of(901, "L", 902, "L", 903, "M"), dao.bloqueosDeBorrar(List.of(901, 902, 903, 904, 905)));
        assertTrue(dao.bloqueosDeBorrar(List.of()).isEmpty());
    }

    private static java.util.Map<String, Object> fila(int idFila, String imei, String lErp, Integer okErp) {
        java.util.Map<String, Object> m = new java.util.HashMap<>();
        m.put("ID_FILA", idFila);
        m.put("IMEI", imei);
        m.put("L_ERP", lErp);
        m.put("OK_ERP", okErp);
        return m;
    }

    @Test void quererBorrarConservaElPendienteMasAntiguo() {
        dao.quererBorrar(3, AHORA);
        verify(jdbc).update(and(startsWith("UPDATE Venta_fila SET ESTADO = 'BORRAR'"), contains("COALESCE(PENDIENTE_DESDE, ?)")),
                eq(Timestamp.valueOf(AHORA)), eq(3));
    }

    @Test void quererCambiarGuardaSkuYCantidad() {
        dao.quererCambiar(3, "i15-256", 2, AHORA);
        verify(jdbc).update(and(startsWith("UPDATE Venta_fila SET SKU = ?, CANTIDAD = ?"), contains("COALESCE(PENDIENTE_DESDE, ?)")),
                eq("i15-256"), eq(2), eq(Timestamp.valueOf(AHORA)), eq(3));
    }

    /** I-3: lo que pide una persona vuelve a intentarse desde cero: sin conflicto ni último error (si no, la fila no salía nunca de
     *  la cola de conflictos). */
    @Test void quererBorrarYQuererCambiarLimpianElConflictoYElError() {
        String limpia = "CONFLICTO_EN = NULL, CONFLICTO_HOJA = NULL, CONFLICTO_COL = NULL, ULTIMO_ERROR = NULL";
        assertTrue(VentasDAO.SQL_QUERER_BORRAR.contains(limpia), VentasDAO.SQL_QUERER_BORRAR);
        assertTrue(VentasDAO.SQL_QUERER_CAMBIAR.contains(limpia), VentasDAO.SQL_QUERER_CAMBIAR);
    }

    @Test void borrarFilaSoloSiEstaEnCrear() {
        dao.borrarFila(3);
        verify(jdbc).update(and(startsWith("DELETE FROM Venta_fila"), contains("ESTADO = 'CREAR'")), eq(3));
    }

    /** m-1: lo de la hoja se apunta siempre; el ERP lo adopta solo si sigue queriendo lo que vio el plan (si entretanto alguien
     *  pidió otro cambio, ese manda y la pasada siguiente lo escribe). */
    @Test void adoptarHojaSoloCambiaLoQueQuiereElErpSiSigueSiendoLoQueVioElPlan() {
        dao.adoptarHoja(3, "i14", 4, "i13", 1);
        var orden = inOrder(jdbc);
        orden.verify(jdbc).update("UPDATE Venta_fila SET SKU_HOJA = ?, CANTIDAD_HOJA = ? WHERE ID_VFILA = ?", "i14", 4, 3);
        orden.verify(jdbc).update("UPDATE Venta_fila SET SKU = ?, CANTIDAD = ? WHERE ID_VFILA = ? AND SKU <=> ? AND CANTIDAD <=> ?",
                "i14", 4, 3, "i13", 1);
    }

    @Test void falloFilaSumaIntentoYAnotaElError() {
        dao.falloFila(3, "x".repeat(300), AHORA);
        verify(jdbc).update(and(startsWith("UPDATE Venta_fila SET INTENTOS = INTENTOS + 1"), contains("ULTIMO_INTENTO")),
                eq("x".repeat(200)), eq(Timestamp.valueOf(AHORA)), eq(3));
    }

    @Test void conflictoFilaSoloSiNoHayOtroAbierto() {
        dao.conflictoFila(3, "G", "i99", AHORA);
        verify(jdbc).update(and(startsWith("UPDATE Venta_fila SET CONFLICTO_EN = ?"), endsWith("CONFLICTO_EN IS NULL")),
                eq(Timestamp.valueOf(AHORA)), eq("i99"), eq("G"), eq(3));
    }

    @Test void renumerarCambiaPedidoYPedidoFila() {
        when(jdbc.update(startsWith("UPDATE Venta_pedido SET ORDER_ID = ?"), eq("7002"), eq("7001"), eq(4), eq("7001"))).thenReturn(1);
        dao.renumerar(4, "7002", "7001");
        var orden = inOrder(jdbc);
        orden.verify(jdbc).update(and(startsWith("UPDATE Venta_pedido SET ORDER_ID = ?"), contains("COALESCE(NUMERO_CAMBIADO_DE, ?)")),
                eq("7002"), eq("7001"), eq(4), eq("7001"));
        orden.verify(jdbc).update(and(startsWith("UPDATE Pedido_fila SET PEDIDO = ?"),
                contains("ID_FILA IN (SELECT ID_FILA FROM Venta_linea WHERE ID_VENTA = ?)")), eq("7002"), eq(4));
    }

    /** Carrera con la cancelación: si el pedido ya no tiene el número que vio el plan (p. ej. su lápida) o está cancelado, el UPDATE
     *  no toca nada, no se tocan sus filas y se avisa con un error de la base (el volcador reintenta). */
    @Test void renumerarSoloSiSigueConElNumeroDelPlanYNoEstaCancelado() {
        var e = assertThrows(org.springframework.dao.ConcurrencyFailureException.class, () -> dao.renumerar(4, "7002", "7001"));
        assertNotNull(e.getMessage());
        verify(jdbc).update(and(contains("WHERE ID_VENTA = ? AND ORDER_ID = ?"), endsWith("CANCELADO_EN IS NULL")),
                eq("7002"), eq("7001"), eq(4), eq("7001"));
        verify(jdbc, never()).update(startsWith("UPDATE Pedido_fila"), any(), any());
    }

    /** Important-2 (2.ª ronda): soltar el número de un pedido nunca escrito: su ORDER_ID pasa a una lápida no numérica y única (por
     *  su ID_VENTA), recuerda el número en NUMERO_CAMBIADO_DE y sus Pedido_fila pasan a la lápida; solo si sigue con ese número. */
    @Test void liberarNumeroPoneUnaLapidaUnicaEnElPedidoYSusFilas() {
        when(jdbc.update(startsWith("UPDATE Venta_pedido SET ORDER_ID = ?"), eq("7001-cancelado-4"), eq("7001"), eq(4), eq("7001")))
                .thenReturn(1);
        assertEquals("7001-cancelado-4", dao.liberarNumero(4, "7001"));
        var orden = inOrder(jdbc);
        orden.verify(jdbc).update(and(startsWith("UPDATE Venta_pedido SET ORDER_ID = ?"),
                and(contains("COALESCE(NUMERO_CAMBIADO_DE, ?)"), endsWith("WHERE ID_VENTA = ? AND ORDER_ID = ?"))),
                eq("7001-cancelado-4"), eq("7001"), eq(4), eq("7001"));
        orden.verify(jdbc).update(startsWith("UPDATE Pedido_fila SET PEDIDO = ?"), eq("7001-cancelado-4"), eq(4));
    }

    @Test void liberarNumeroDeUnPedidoQueYaNoTieneEseNumeroNoTocaSusFilas() {
        assertNull(dao.liberarNumero(4, "7001"));
        verify(jdbc, never()).update(startsWith("UPDATE Pedido_fila"), any(), any());
    }

    @Test void laLapidaNoEsUnNumeroCabeEnLaColumnaYDevuelveElNumero() {
        assertEquals("7001-cancelado-4", VentasDAO.lapida("7001", 4));
        assertFalse(VentasDAO.lapida("7001", 4).matches("^[0-9]{1,9}$"));
        String larga = VentasDAO.lapida("123456789012345678901", 123456);
        assertTrue(larga.length() <= VentasDAO.ANCHO_ORDER_ID, larga);
        assertEquals("cancelado-123456", larga);
        assertEquals("7001", VentasDAO.numeroDeLapida("7001-cancelado-4"));
        assertNull(VentasDAO.numeroDeLapida("cancelado-123456"));
        assertNull(VentasDAO.numeroDeLapida("7001"));
        assertNull(VentasDAO.numeroDeLapida(null));
    }

    /** Minor-6 (2.ª ronda): quitar sin marca pone FORZAR_BORRADO; quitar como siempre lo quita; la lectura de filas lo trae. */
    @Test void quererBorrarSinMarcaPoneLaMarcaDeForzarYQuererBorrarLaQuita() {
        dao.quererBorrarSinMarca(21, AHORA);
        verify(jdbc).update(and(startsWith("UPDATE Venta_fila SET ESTADO = 'BORRAR'"), contains("FORZAR_BORRADO = 1")), any(), eq(21));
        dao.quererBorrar(22, AHORA);
        verify(jdbc).update(and(startsWith("UPDATE Venta_fila SET ESTADO = 'BORRAR'"), contains("FORZAR_BORRADO = 0")), any(), eq(22));
        assertTrue(VentasDAO.SQL_FILAS_VENTA.contains("f.FORZAR_BORRADO"));
    }

    @Test void deshacerRenumerarVuelveAlNumeroAnteriorYLimpiaElCambiadoDe() {
        when(jdbc.update(startsWith("UPDATE Venta_pedido SET ORDER_ID = ?, NUMERO_CAMBIADO_DE = CASE"), eq("7001"), eq("7001"), eq(4),
                eq("7002"))).thenReturn(1);
        dao.deshacerRenumerar(4, "7001", "7002");
        var orden = inOrder(jdbc);
        orden.verify(jdbc).update(and(startsWith("UPDATE Venta_pedido SET ORDER_ID = ?"),
                contains("CASE WHEN NUMERO_CAMBIADO_DE = ? THEN NULL ELSE NUMERO_CAMBIADO_DE END")), eq("7001"), eq("7001"), eq(4), eq("7002"));
        orden.verify(jdbc).update(startsWith("UPDATE Pedido_fila SET PEDIDO = ?"), eq("7001"), eq(4));
        assertTrue(VentasDAO.SQL_DESHACER_RENUMERAR.endsWith("WHERE ID_VENTA = ? AND ORDER_ID = ?"));
    }

    @Test void pedidoSimuladorDeOtroBuscaEnPedidoFilaSinLasFilasDelPropioPedido() {
        when(jdbc.queryForObject(eq(VentasDAO.SQL_PEDIDO_SIMULADOR_DE_OTRO), eq(Integer.class), eq("7001"), eq(4))).thenReturn(1);
        when(jdbc.queryForObject(eq(VentasDAO.SQL_PEDIDO_SIMULADOR_DE_OTRO), eq(Integer.class), eq("7002"), eq(4))).thenReturn(0);
        assertTrue(dao.pedidoSimuladorDeOtro("7001", 4));
        assertFalse(dao.pedidoSimuladorDeOtro("7002", 4));
        assertTrue(VentasDAO.SQL_PEDIDO_SIMULADOR_DE_OTRO.startsWith("SELECT COUNT(*) FROM Pedido_fila p WHERE p.CANAL = 'SIMULADOR'"
                + " AND p.PEDIDO = ?"));
        assertTrue(VentasDAO.SQL_PEDIDO_SIMULADOR_DE_OTRO.contains(
                "NOT EXISTS (SELECT 1 FROM Venta_linea l WHERE l.ID_FILA = p.ID_FILA AND l.ID_VENTA = ?)"));
    }

    @Test void deshacerRenumerarNoTocaLasFilasSiElPedidoYaNoTieneEseNumero() {
        dao.deshacerRenumerar(4, "7001", "7002");
        verify(jdbc, never()).update(startsWith("UPDATE Pedido_fila"), any(Object[].class));
    }

    @Test void cancelarPoneCanceladoEn() {
        dao.cancelar(4, AHORA);
        verify(jdbc).update(startsWith("UPDATE Venta_pedido SET CANCELADO_EN = ?"), eq(Timestamp.valueOf(AHORA)), eq(4));
    }

    @Test void losAbiertosNoTraenLosCancelados() {
        assertTrue(VentasDAO.SQL_ABIERTOS.contains("CANCELADO_EN IS NULL"));
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        dao.abiertos(14, true, LocalDate.of(2026, 12, 15));
        java.sql.Date desde = java.sql.Date.valueOf("2026-12-01");
        verify(jdbc).query(contains("CANCELADO_EN IS NULL AND FACTURADO_EN >= ?"), any(RowMapper.class), eq(desde), eq(desde));
    }

    @Test void elPedidoUnicoNoExcluyeCancelados() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class))).thenReturn(new ArrayList<>());
        dao.pedido("7001");
        verify(jdbc).query(and(contains("ORDER_ID = ?"), not(contains("CANCELADO_EN IS NULL"))), any(RowMapper.class), eq("7001"));
        assertTrue(VentasDAO.SQL_PEDIDOS.contains("CANCELADO_EN"));
    }

    @Test void mayorOrderIdNumericoIgnoraLosNoNumericos() {
        when(jdbc.queryForObject(contains("REGEXP '^[0-9]{1,9}$'"), eq(Integer.class))).thenReturn(7001);
        assertEquals(7001, dao.mayorOrderIdNumerico().getAsInt());
        when(jdbc.queryForObject(contains("REGEXP"), eq(Integer.class))).thenReturn(null);
        assertTrue(dao.mayorOrderIdNumerico().isEmpty());
    }

    @Test void mayorPedidoSimuladorNumericoSoloDeLasFilasDelSimuladorConCifras() {
        when(jdbc.queryForObject(and(contains("FROM Pedido_fila WHERE CANAL = 'SIMULADOR'"), contains("PEDIDO REGEXP '^[0-9]{1,9}$'")),
                eq(Integer.class))).thenReturn(6610);
        assertEquals(6610, dao.mayorPedidoSimuladorNumerico().getAsInt());
        when(jdbc.queryForObject(contains("FROM Pedido_fila"), eq(Integer.class))).thenReturn(null);
        assertTrue(dao.mayorPedidoSimuladorNumerico().isEmpty());
    }

    @Test void bloquearPedidoEsUnSelectForUpdateDeSuCabecera() {
        dao.bloquearPedido(9);
        verify(jdbc).queryForList("SELECT ID_VENTA FROM Venta_pedido WHERE ID_VENTA = ? FOR UPDATE", Integer.class, 9);
    }

    @Test void idVentaDePorOrderId() {
        when(jdbc.queryForList(startsWith("SELECT ID_VENTA FROM Venta_pedido WHERE ORDER_ID = ?"), eq(Integer.class), eq("7001"))).thenReturn(List.of(4));
        assertEquals(java.util.Optional.of(4), dao.idVentaDe("7001"));
        assertTrue(dao.idVentaDe("nada").isEmpty());
    }

    @Test void clientesSinLosExcluidosComparandoSinMayusculasNiEspacios() {
        when(jdbc.queryForList(contains("SELECT DISTINCT CLIENTE FROM Venta_pedido"), eq(String.class)))
                .thenReturn(List.of("Cliente Dos SL", "Cliente Uno SL", " Excluido SA "));
        assertEquals(List.of("Cliente Dos SL", "Cliente Uno SL"), dao.clientes(List.of("excluido sa")));
        assertTrue(VentasDAO.SQL_CLIENTES.contains("ORDER BY CLIENTE"));
    }

    @Test void skusRecientesDelSimuladorDesdeUnaFecha() {
        when(jdbc.queryForList(anyString(), eq(String.class), any(Object[].class))).thenReturn(List.of("i14", "i15"));
        assertEquals(List.of("i14", "i15"), dao.skusRecientes(LocalDate.of(2026, 11, 1)));
        verify(jdbc).queryForList(and(contains("DISTINCT SKU FROM Pedido_fila"), contains("CANAL = 'SIMULADOR'")), eq(String.class),
                eq(java.sql.Date.valueOf("2026-11-01")));
    }

    // ---- Revision final de la entrega 2 ----

    /** C-1 (b): el ERP es dueño del cliente y la fecha de sus pedidos (decisión 5): la lectura de la hoja no los pisa. */
    @Test void guardarCabeceraNoPisaClienteNiFechaDeUnPedidoDelErp() {
        assertTrue(VentasDAO.SQL_CABECERA.contains("CLIENTE = IF(ORIGEN = 'ERP', CLIENTE, VALUES(CLIENTE))"), VentasDAO.SQL_CABECERA);
        assertTrue(VentasDAO.SQL_CABECERA.contains("FECHA = IF(ORIGEN = 'ERP', FECHA, VALUES(FECHA))"), VentasDAO.SQL_CABECERA);
        assertFalse(VentasDAO.SQL_CABECERA.contains("CLIENTE = VALUES(CLIENTE)"), VentasDAO.SQL_CABECERA);
    }

    /** C-1 (a): los pedidos del ERP con filas por crear y ninguna escrita todavía en la hoja (sin espacios alrededor). */
    @Test void pedidosErpPorEscribirSonLosDelErpConFilasPorCrearYNingunaEscrita() {
        when(jdbc.queryForList(anyString(), eq(String.class))).thenReturn(List.of(" 7001 ", "7002"));
        assertEquals(java.util.Set.of("7001", "7002"), dao.pedidosErpPorEscribir());
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), eq(String.class));
        assertTrue(sql.getValue().contains("v.ORIGEN = 'ERP'"), sql.getValue());
        assertTrue(sql.getValue().contains("f.ESTADO = 'CREAR'"), sql.getValue());
        assertTrue(sql.getValue().contains("NOT EXISTS (SELECT 1 FROM Venta_fila f WHERE f.ID_VENTA = v.ID_VENTA AND (f.ESTADO = 'EN_HOJA' OR f.SKU_HOJA IS NOT NULL))"),
                sql.getValue());
    }

    /** I-4: hay filas del ERP vivas si alguna Venta_fila no esta BORRADA (una consulta que se para en la primera). */
    @Test void hayFilasDelErpVivasMiraLasNoBorradas() {
        when(jdbc.queryForList("SELECT 1 FROM Venta_fila WHERE ESTADO <> 'BORRADA' LIMIT 1", Integer.class)).thenReturn(List.of(1));
        assertTrue(dao.hayFilasDelErpVivas());
        when(jdbc.queryForList("SELECT 1 FROM Venta_fila WHERE ESTADO <> 'BORRADA' LIMIT 1", Integer.class)).thenReturn(List.of());
        assertFalse(dao.hayFilasDelErpVivas());
    }
}
