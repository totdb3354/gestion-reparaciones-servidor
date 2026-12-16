package com.reparaciones.servidor.pedidos;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.KeyHolder;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("unchecked")
class FilasDAOTest {

    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 11, 10, 10, 0);
    private static final String COLUMNAS = "SELECT ID_FILA, FECHA, PLATAFORMA, SKU, IMEI, PEDIDO, FECHA_COMPRA, ORIGEN, CANAL, POSICION, CERRADA_EN,"
            + " ENVIO_FECHA, TRANSPORTISTA, SEGUIMIENTO, REABIERTA_EN, ENVIO_ID, IMPRESA_EN, FALTA_ENVIAR_EN, SINCRONIZADA_EN,"
            + " MARCA, MARCA_NOTA, MARCA_EN, (SELECT NOMBRE_USUARIO FROM Usuario WHERE ID_USU = Pedido_fila.MARCA_USU) AS MARCA_POR,"
            + " ASOCIADA_EN, ASOCIADA_ORIGEN, VALIDADA_IMEI, VALIDADA_EN, (SELECT NOMBRE_USUARIO FROM Usuario WHERE ID_USU = Pedido_fila.VALIDADA_USU) AS VALIDADA_POR,"
            + " FECHA_SALIDA, PAIS, IMEI_RESERVADO, RESERVADA_EN, SIN_STOCK_EN FROM Pedido_fila";
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final FilasDAO dao = new FilasDAO(jdbc);

    private static FilaPedido fila(int id, String plataforma, String imei) {
        return new FilaPedido(id, LocalDate.of(2026, 11, 10), plataforma, "i13128AzulA", imei, "402-0000000-0000001",
                LocalDate.of(2026, 11, 9), "SHIPPYPRO", Canal.AMAZON, 1, null);
    }

    @Test void laFilaEstaVivaSoloSiNoEstaCerradaYEnviadaSoloConFechaDeEnvio() {
        assertTrue(fila(1, "AMZ", null).viva());
        assertFalse(fila(1, "AMZ", null).enviada());
        FilaPedido cerrada = new FilaPedido(1, null, "AMZ", null, null, null, null, "SHIPPYPRO", null, null, AHORA);
        assertFalse(cerrada.viva());
        assertFalse(cerrada.enviada());
        assertTrue(new FilaPedido(1, null, "AMZ", null, null, null, null, "SHIPPYPRO", null, null, AHORA, AHORA, "UPSv2",
                "1Z0000000000000001").enviada());
    }

    @Test void vivasDeShippyProPideLasVivasDeEseOrigen() {
        dao.vivasDeShippyPro();
        verify(jdbc).query(startsWith(COLUMNAS + " WHERE ORIGEN = 'SHIPPYPRO' AND CERRADA_EN IS NULL"), any(RowMapper.class));
    }

    @Test void insertarVaPorLotesYCortaLosTextos() {
        String larga = "x".repeat(200);
        dao.insertar(List.of(new FilaPedido(0, LocalDate.of(2026, 11, 10), larga, larga, larga, larga, null, "SHIPPYPRO",
                Canal.PARTICULARES, 2, null)));
        ArgumentCaptor<List<Object[]>> lote = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(startsWith("INSERT INTO Pedido_fila (FECHA, PLATAFORMA, SKU, IMEI, PEDIDO, FECHA_COMPRA, ORIGEN, CANAL, POSICION)"),
                lote.capture());
        assertEquals(1, lote.getValue().size());
        assertArrayEquals(new Object[]{java.sql.Date.valueOf("2026-11-10"), "x".repeat(150), "x".repeat(60), "x".repeat(60),
                "x".repeat(60), null, "SHIPPYPRO", "PARTICULARES", 2}, lote.getValue().get(0));
    }

    @Test void insertarSinNadaNoToca() {
        dao.insertar(List.of());
        verifyNoInteractions(jdbc);
    }

    @Test void cerrarPoneLaHoraEnLasFilasIndicadasEnTandasDe500() {
        List<Integer> ids = new ArrayList<>();
        for (int i = 1; i <= 501; i++) ids.add(i);
        dao.cerrar(ids, AHORA);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, times(2)).update(startsWith("UPDATE Pedido_fila SET CERRADA_EN = ? WHERE CERRADA_EN IS NULL AND ID_FILA IN (?"), args.capture());
        assertEquals(501, args.getAllValues().get(0).length, "la hora y 500 ids");
        assertEquals(Timestamp.valueOf(AHORA), args.getAllValues().get(0)[0]);
        assertEquals(2, args.getAllValues().get(1).length, "la hora y 1 id");
    }

    @Test void cerrarSinIdsNoToca() {
        dao.cerrar(List.of(), AHORA);
        verifyNoInteractions(jdbc);
    }

    @Test void delPeriodoPideLasDeLasFechasOLasVivasEnOrdenDeHoja() {
        dao.delPeriodo(LocalDate.of(2026, 10, 10), LocalDate.of(2026, 11, 10));
        verify(jdbc).query(eq(COLUMNAS + " WHERE ORIGEN <> 'SIMULADOR' AND ((FECHA BETWEEN ? AND ?) OR CERRADA_EN IS NULL) ORDER BY FECHA, ID_FILA"),
                any(RowMapper.class), eq(java.sql.Date.valueOf("2026-10-10")), eq(java.sql.Date.valueOf("2026-11-10")));
    }

    @Test void buscarEscapaLosComodinesPideUnaMasYDevuelveEnOrdenDeHoja() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(new ArrayList<>(List.of(fila(3, "AMZ", null), fila(2, "AMZ", null), fila(1, "AMZ", null))));
        List<FilaPedido> r = dao.buscar("50%_a\\b", 2);
        String patron = "%50\\%\\_a\\\\b%";
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(patron), eq(patron), eq(patron), eq(patron), eq(patron), eq(3));
        assertTrue(sql.getValue().contains(" AND (PLATAFORMA LIKE ? ESCAPE '\\\\' OR SKU LIKE ? ESCAPE '\\\\'"
                + " OR IMEI LIKE ? ESCAPE '\\\\' OR IMEI_RESERVADO LIKE ? ESCAPE '\\\\' OR (PEDIDO LIKE ? ESCAPE '\\\\' AND "), sql.getValue());
        assertTrue(sql.getValue().endsWith(" ORDER BY FECHA DESC, ID_FILA DESC LIMIT ?"), sql.getValue());
        assertEquals(List.of(1, 2, 3), r.stream().map(FilaPedido::id).toList(), "el mas antiguo primero");
    }

    @Test void buscarPorNumeroDePedidoNoEncuentraLasFilasDeAmazonSinAsociar() {
        // El historico tiene CANAL nulo: con NOT IN a secas su pedido dejaria de encontrarse (NULL NOT IN ... no es cierto).
        assertTrue(FilasDAO.SQL_BUSCAR.contains("(PEDIDO LIKE ? ESCAPE '\\\\' AND (ASOCIADA_EN IS NOT NULL OR CANAL IS NULL"
                + " OR CANAL NOT IN ('AMAZON', 'AMAZON_STOCKROOM')))"), FilasDAO.SQL_BUSCAR);
        assertTrue(FilasDAO.SQL_BUSCAR.contains(" OR IMEI LIKE ? ESCAPE '\\\\' OR "), "el IMEI se sigue buscando en todas");
        assertEquals(6, FilasDAO.SQL_BUSCAR.chars().filter(c -> c == '?').count(), "los cinco textos y el tope");
    }

    @Test void buscarUnImeiEncuentraTambienLaFilaQueLoTieneReservado() {
        // 0.9.48.5: buscando el IMEI de un móvil reservado salía solo la venta antigua donde estaba puesto, no la fila que lo aparta.
        assertTrue(FilasDAO.SQL_BUSCAR.contains(" OR IMEI_RESERVADO LIKE ? ESCAPE '\\\\' OR "), FilasDAO.SQL_BUSCAR);
    }

    @Test void porBuscarPideSoloPendientesYFaltaPorEnviarSinImeiNiCancelado() throws Exception {
        // El JdbcTemplate es un mock: la seleccion de filas (viva sin IMEI, CANCELADO fuera, enviada solo con falta, historico y
        // otros canales fuera) la lleva el texto de la consulta; aqui se comprueba ese texto, los canales ligados y el mapeo.
        java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
        when(rs.getString("SKU")).thenReturn("i13128AzulA");
        when(rs.getString("PAIS")).thenReturn(null);
        when(rs.getString("CANAL")).thenReturn("PARTICULARES", (String) null);
        when(rs.getString("PLATAFORMA")).thenReturn("Cliente 0099", (String) null);
        when(rs.getDate("FECHA")).thenReturn(java.sql.Date.valueOf("2026-11-17"), (java.sql.Date) null);
        when(rs.getDate("FECHA_SALIDA")).thenReturn(java.sql.Date.valueOf("2026-11-19"), (java.sql.Date) null);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(inv -> List.of(inv.<RowMapper<FilasDAO.PorBuscar>>getArgument(1).mapRow(rs, 0),
                        inv.<RowMapper<FilasDAO.PorBuscar>>getArgument(1).mapRow(rs, 1)));
        List<FilasDAO.PorBuscar> r = dao.porBuscar(List.of(Canal.DISTRIBUIDORES, Canal.PARTICULARES, Canal.BACKIPHONE));
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq("DISTRIBUIDORES"), eq("PARTICULARES"), eq("BACKIPHONE"));
        assertEquals("SELECT SKU, PAIS, FECHA_SALIDA, CANAL, PLATAFORMA, FECHA FROM Pedido_fila WHERE ORIGEN = 'SHIPPYPRO' AND CANAL IN (?, ?, ?)"
                + " AND (IMEI IS NULL OR IMEI = '') AND (MARCA IS NULL OR MARCA <> 'CANCELADO')"
                + " AND (CERRADA_EN IS NULL OR (ENVIO_FECHA IS NOT NULL AND FALTA_ENVIAR_EN IS NOT NULL))", sql.getValue());
        assertEquals(new FilasDAO.PorBuscar("i13128AzulA", null, LocalDate.of(2026, 11, 19), Canal.PARTICULARES, "Cliente 0099", LocalDate.of(2026, 11, 17)), r.get(0));
        assertNull(r.get(1).fechaSalida());
        assertNull(r.get(1).canal());
        assertNull(r.get(1).cliente());
        assertNull(r.get(1).entro());
    }

    @Test void porBuscarSinCanalesNoToca() {
        assertTrue(dao.porBuscar(List.of()).isEmpty());
        verifyNoInteractions(jdbc);
    }

    @Test void laFilaTraeSuAsociacion() throws Exception {
        java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
        when(rs.getString("ORIGEN")).thenReturn("SHIPPYPRO");
        when(rs.getString("CANAL")).thenReturn("AMAZON");
        when(rs.getTimestamp("ASOCIADA_EN")).thenReturn(Timestamp.valueOf(AHORA));
        when(rs.getString("ASOCIADA_ORIGEN")).thenReturn("LIBRO");
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(inv -> List.of(inv.<RowMapper<FilaPedido>>getArgument(1).mapRow(rs, 0)));
        FilaPedido f = dao.porId(7).orElseThrow();
        assertEquals(AHORA, f.asociadaEn());
        assertEquals("LIBRO", f.asociadaOrigen());
        assertNull(fila(1, "AMZ", null).asociadaEn(), "una fila nueva sale sin asociar");
    }

    @Test void asociarHistoricoMarcaLasFilasSinAsociarYApuntaAsociadaSinUsuarioEnLotes() {
        List<Integer> ids = new ArrayList<>();
        for (int i = 1; i <= 501; i++) ids.add(i);
        dao.asociarHistorico(ids, AHORA);
        ArgumentCaptor<List<Object[]>> filas = ArgumentCaptor.forClass(List.class);
        verify(jdbc, times(2)).batchUpdate(eq("UPDATE Pedido_fila SET ASOCIADA_EN = ?, ASOCIADA_ORIGEN = 'HISTORICO'"
                + " WHERE ID_FILA = ? AND ORIGEN = 'SHIPPYPRO' AND ASOCIADA_EN IS NULL"), filas.capture());
        assertEquals(500, filas.getAllValues().get(0).size());
        assertArrayEquals(new Object[]{Timestamp.valueOf(AHORA), 1}, filas.getAllValues().get(0).get(0));
        ArgumentCaptor<List<Object[]>> apuntes = ArgumentCaptor.forClass(List.class);
        verify(jdbc, times(2)).batchUpdate(eq("INSERT INTO Pedido_fila_cambio (ID_FILA, ID_USU, FECHA, TIPO, DETALLE) VALUES (?, ?, ?, ?, ?)"),
                apuntes.capture());
        assertArrayEquals(new Object[]{501, null, Timestamp.valueOf(AHORA), "ASOCIADA", "HISTORICO"}, apuntes.getAllValues().get(1).get(0));
    }

    @Test void asociarHistoricoSinFilasNoToca() {
        dao.asociarHistorico(List.of(), AHORA);
        verifyNoInteractions(jdbc);
    }

    @Test void porIdDevuelveVacioSiNoExiste() {
        assertTrue(dao.porId(7).isEmpty());
        verify(jdbc).query(eq(COLUMNAS + " WHERE ID_FILA = ?"), any(RowMapper.class), eq(7));
    }

    @Test void shippyProConImeiBuscaPorLosImeiDeLaTandaEnLasVivasYLasRecientes() {
        dao.shippyProConImei(List.of("350000000000001", "350000000000002"), LocalDate.of(2026, 9, 11));
        verify(jdbc).query(eq(COLUMNAS + " WHERE ORIGEN IN ('SHIPPYPRO', 'SIMULADOR') AND IMEI IS NOT NULL AND IMEI <> ''"
                        + " AND (CERRADA_EN IS NULL OR FECHA >= ?) AND IMEI IN (?, ?) ORDER BY FECHA, ID_FILA"),
                any(RowMapper.class), eq(java.sql.Date.valueOf("2026-09-11")), eq("350000000000001"), eq("350000000000002"));
    }

    @Test void shippyProConImeiDesdePideTodasLasConImeiVivasORecientes() {
        dao.shippyProConImeiDesde(LocalDate.of(2026, 9, 11));
        verify(jdbc).query(eq(COLUMNAS + " WHERE ORIGEN IN ('SHIPPYPRO', 'SIMULADOR') AND IMEI IS NOT NULL AND IMEI <> ''"
                        + " AND (CERRADA_EN IS NULL OR FECHA >= ?) ORDER BY FECHA, ID_FILA"),
                any(RowMapper.class), eq(java.sql.Date.valueOf("2026-09-11")));
    }

    @Test void porMarcarDeShippyProPideLasFilasSinEnvioSinIdOSinImpresionVivasOCerradasDeEsosPedidos() {
        dao.porMarcarDeShippyPro(List.of(new SincroShippyPro.ClavePedido(Canal.AMAZON, "402-0000000-0000011"),
                new SincroShippyPro.ClavePedido(Canal.PARTICULARES, "W-1")));
        verify(jdbc).query(eq(COLUMNAS + " WHERE ORIGEN = 'SHIPPYPRO' AND (ENVIO_FECHA IS NULL OR IMPRESA_EN IS NULL OR ENVIO_ID IS NULL) AND ((CANAL = ? AND PEDIDO = ?) OR (CANAL = ? AND PEDIDO = ?))"),
                any(RowMapper.class), eq("AMAZON"), eq("402-0000000-0000011"), eq("PARTICULARES"), eq("W-1"));
    }

    @Test void porMarcarDeShippyProSinPedidosNoToca() {
        assertTrue(dao.porMarcarDeShippyPro(List.of()).isEmpty());
        verifyNoInteractions(jdbc);
    }

    @Test void marcarEnviadasPoneElEnvioYCierraSoloLasVivasEnUnLoteCortandoLosTextos() {
        dao.marcarEnviadas(List.of(
                new SincroShippyPro.MarcaEnvio(4, LocalDateTime.of(2026, 11, 9, 18, 0), "UPSv2", "1Z0000000000000001", 77L,
                        LocalDateTime.of(2026, 11, 9, 20, 0)),
                new SincroShippyPro.MarcaEnvio(5, LocalDateTime.of(2026, 11, 9, 19, 0), "t".repeat(60), null, null, null)), AHORA);
        ArgumentCaptor<List<Object[]>> lote = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(eq("UPDATE Pedido_fila SET ENVIO_FECHA = ?, TRANSPORTISTA = ?, SEGUIMIENTO = ?,"
                + " CERRADA_EN = COALESCE(CERRADA_EN, ?), ENVIO_ID = ?, IMPRESA_EN = ? WHERE ID_FILA = ? AND ENVIO_FECHA IS NULL"), lote.capture());
        assertArrayEquals(new Object[]{Timestamp.valueOf("2026-11-09 18:00:00"), "UPSv2", "1Z0000000000000001",
                Timestamp.valueOf(AHORA), 77L, Timestamp.valueOf("2026-11-09 20:00:00"), 4}, lote.getValue().get(0));
        assertArrayEquals(new Object[]{Timestamp.valueOf("2026-11-09 19:00:00"), "t".repeat(40), null,
                Timestamp.valueOf(AHORA), null, null, 5}, lote.getValue().get(1));
    }

    @Test void marcarEtiquetasCompletaElIdYLaImpresionEnUnLoteSinBorrarLoYaPuesto() {
        dao.marcarEtiquetas(List.of(new SincroShippyPro.MarcaEtiqueta(4, 77L, LocalDateTime.of(2026, 11, 9, 20, 0)),
                new SincroShippyPro.MarcaEtiqueta(5, null, LocalDateTime.of(2026, 11, 9, 21, 0))));
        ArgumentCaptor<List<Object[]>> lote = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(eq("UPDATE Pedido_fila SET ENVIO_ID = COALESCE(ENVIO_ID, ?),"
                + " IMPRESA_EN = COALESCE(IMPRESA_EN, ?) WHERE ID_FILA = ? AND ENVIO_FECHA IS NOT NULL"), lote.capture());
        assertArrayEquals(new Object[]{77L, Timestamp.valueOf("2026-11-09 20:00:00"), 4}, lote.getValue().get(0));
        assertArrayEquals(new Object[]{null, Timestamp.valueOf("2026-11-09 21:00:00"), 5}, lote.getValue().get(1));
    }

    @Test void marcarEtiquetasCambiaElEnvioDeUnaFilaSinImprimirConUnaEtiquetaRegenerada() {
        dao.marcarEtiquetas(List.of(new SincroShippyPro.MarcaEtiqueta(6, 88L, null,
                new SincroShippyPro.EnvioNuevo(LocalDateTime.of(2026, 11, 10, 12, 0), "UPSv2", "1Z0000000000000002"))));
        ArgumentCaptor<List<Object[]>> lote = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(eq("UPDATE Pedido_fila SET ENVIO_ID = ?, ENVIO_FECHA = ?, TRANSPORTISTA = ?,"
                + " SEGUIMIENTO = ?, IMPRESA_EN = ? WHERE ID_FILA = ? AND ENVIO_FECHA IS NOT NULL AND IMPRESA_EN IS NULL"), lote.capture());
        assertArrayEquals(new Object[]{88L, Timestamp.valueOf("2026-11-10 12:00:00"), "UPSv2", "1Z0000000000000002", null, 6},
                lote.getValue().get(0));
        verify(jdbc, never()).batchUpdate(startsWith("UPDATE Pedido_fila SET ENVIO_ID = COALESCE"), anyList());
    }

    @Test void marcarEtiquetasSinNadaNoToca() {
        dao.marcarEtiquetas(List.of());
        verifyNoInteractions(jdbc);
    }

    @Test void marcarEnviadasSinNadaNoToca() {
        dao.marcarEnviadas(List.of(), AHORA);
        verifyNoInteractions(jdbc);
    }

    private static final String SQL_BLOQUEO = "SELECT IMEI, ORIGEN, MARCA, VALIDADA_IMEI, IMEI_RESERVADO FROM Pedido_fila WHERE ID_FILA = ? FOR UPDATE";

    /** El mapeador del bloqueo recibe un ResultSet: se simula con la fila indicada. */
    @SuppressWarnings("unchecked")
    private void filaBloqueada(String imei, String origen) throws Exception {
        when(jdbc.query(eq(SQL_BLOQUEO), any(RowMapper.class), eq(5))).thenAnswer(inv -> {
            java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
            when(rs.getString("IMEI")).thenReturn(imei);
            when(rs.getString("ORIGEN")).thenReturn(origen);
            return new ArrayList<>(List.of(inv.<RowMapper<Object>>getArgument(1).mapRow(rs, 0)));
        });
    }

    @Test void ponerImeiBloqueaLeeElAnteriorActualizaYApuntaElCambio() throws Exception {
        filaBloqueada("350000000000001", "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, "350000000000002", null, 9, AHORA));
        var orden = inOrder(jdbc);
        orden.verify(jdbc).query(eq(SQL_BLOQUEO), any(RowMapper.class), eq(5));
        orden.verify(jdbc).update("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ?", "350000000000002", 5);
        orden.verify(jdbc).update("INSERT INTO Pedido_fila_cambio (ID_FILA, ID_USU, FECHA, IMEI_ANTERIOR, IMEI_NUEVO) VALUES (?, ?, ?, ?, ?)",
                5, 9, Timestamp.valueOf(AHORA), "350000000000001", "350000000000002");
    }

    @Test void imeiAnteriorQueCoincideSePoneYApuntaElCambio() throws Exception {
        filaBloqueada("350000000000001", "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, "350000000000002", "350000000000001", 9, AHORA));
        verify(jdbc).update("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ?", "350000000000002", 5);
        verify(jdbc).update(startsWith("INSERT INTO Pedido_fila_cambio"), eq(5), eq(9), eq(Timestamp.valueOf(AHORA)), eq("350000000000001"), eq("350000000000002"));
    }

    @Test void imeiAnteriorQueCoincideSePuedeQuitar() throws Exception {
        filaBloqueada("350000000000001", "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, null, "350000000000001", 9, AHORA));
        verify(jdbc).update("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ?", null, 5);
    }

    @Test void imeiAnteriorVacioCoincideConFilaSinImeiNuloOVacio() throws Exception {
        filaBloqueada(null, "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, "350000000000002", "", 9, AHORA));
        filaBloqueada("", "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, "350000000000002", "", 9, AHORA));
    }

    @Test void imeiAnteriorVacioConFilaConImeiEsCambiadaYNoEscribeNada() throws Exception {
        filaBloqueada("350000000000001", "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.CAMBIADA, dao.ponerImei(5, "350000000000002", "", 9, AHORA));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test void imeiAnteriorDistintoEsCambiadaYNoEscribeNiApunta() throws Exception {
        filaBloqueada("350000000000001", "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.CAMBIADA, dao.ponerImei(5, "350000000000002", "350000000000009", 9, AHORA));
        assertEquals(FilasDAO.Resultado.CAMBIADA, dao.ponerImei(5, null, "350000000000009", 9, AHORA));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test void cambiosDeFilaUnaSolaConsultaConUsuarioPorLeftJoinDelMasRecienteAlMasAntiguoConTope() {
        dao.cambiosDeFila(5);
        verify(jdbc).query(eq("SELECT u.NOMBRE_USUARIO, c.FECHA, c.IMEI_ANTERIOR, c.IMEI_NUEVO, c.TIPO, c.DETALLE FROM Pedido_fila_cambio c"
                + " LEFT JOIN Usuario u ON u.ID_USU = c.ID_USU WHERE c.ID_FILA = ? ORDER BY c.FECHA DESC, c.ID_CAMBIO DESC LIMIT 200"),
                any(RowMapper.class), eq(5));
    }

    @Test void cambiosDeFilaLeeUsuarioNuloFechaEImeis() throws Exception {
        when(jdbc.query(anyString(), any(RowMapper.class), eq(5))).thenAnswer(inv -> {
            java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
            when(rs.getString("NOMBRE_USUARIO")).thenReturn(null);
            when(rs.getTimestamp("FECHA")).thenReturn(Timestamp.valueOf(AHORA));
            when(rs.getString("IMEI_ANTERIOR")).thenReturn(null);
            when(rs.getString("IMEI_NUEVO")).thenReturn("350000000000002");
            when(rs.getString("TIPO")).thenReturn("IMEI");
            return new ArrayList<>(List.of(inv.<RowMapper<Object>>getArgument(1).mapRow(rs, 0)));
        });
        assertEquals(List.of(new CambioImei(null, AHORA, null, "350000000000002")), dao.cambiosDeFila(5));
    }

    @Test void ponerImeiCortaYAdmiteAnteriorNuloYUsuarioNulo() throws Exception {
        filaBloqueada(null, "SHIPPYPRO");
        dao.ponerImei(5, "9".repeat(80), null, null, AHORA);
        verify(jdbc).update("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ?", "9".repeat(60), 5);
        verify(jdbc).update(startsWith("INSERT INTO Pedido_fila_cambio"), eq(5), isNull(), eq(Timestamp.valueOf(AHORA)), isNull(), eq("9".repeat(60)));
    }

    @Test void ponerImeiDeUnaFilaQueNoExisteNoEscribeNada() {
        assertEquals(FilasDAO.Resultado.NO_EXISTE, dao.ponerImei(5, "350000000000002", null, 9, AHORA));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test void ponerImeiDeUnaFilaDelHistoricoNoEscribeNadaYDiceCerrada() throws Exception {
        filaBloqueada("texto de la hoja", "HISTORICO");
        assertEquals(FilasDAO.Resultado.CERRADA, dao.ponerImei(5, "350000000000002", null, 9, AHORA));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    private static final String SQL_DUP = FilasDAO.SQL_DUPLICADO;

    /** La consulta del duplicado devuelve la otra fila indicada (su WHERE decide cuales cuentan: viva o enviada con falta, ShippyPro, no la propia). */
    @SuppressWarnings("unchecked")
    private void otraFilaConElImei(String pedido, LocalDate fecha, String canal, Timestamp asociadaEn) {
        when(jdbc.query(eq(SQL_DUP), any(RowMapper.class), any(Object[].class))).thenAnswer(inv -> {
            java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
            when(rs.getString("PEDIDO")).thenReturn(pedido);
            when(rs.getDate("FECHA")).thenReturn(java.sql.Date.valueOf(fecha));
            when(rs.getString("CANAL")).thenReturn(canal);
            when(rs.getTimestamp("ASOCIADA_EN")).thenReturn(asociadaEn);
            return new ArrayList<>(List.of(inv.<RowMapper<Object>>getArgument(1).mapRow(rs, 0)));
        });
    }

    @Test void ponerUnImeiQueEstaEnOtraFilaVivaLanzaDuplicadoYNoEscribeNada() throws Exception {
        filaBloqueada(null, "SHIPPYPRO");
        otraFilaConElImei("0099-1110004-0000004", LocalDate.of(2026, 11, 17), "AMAZON", Timestamp.valueOf(AHORA));
        var e = assertThrows(ImeiDuplicadoException.class, () -> dao.ponerImei(5, "009900000000001", null, 9, AHORA));
        assertEquals("0099-1110004-0000004", e.pedido());
        assertEquals(LocalDate.of(2026, 11, 17), e.fecha());
        assertEquals(Canal.AMAZON, e.canal());
        assertFalse(e.sinAsociar());
        // el WHERE (otra fila: ID_FILA <> ?, ShippyPro, viva o enviada con falta) lleva el IMEI y la propia fila
        verify(jdbc).query(eq(SQL_DUP), any(RowMapper.class), eq("009900000000001"), eq(5));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test void elDuplicadoDeUnaFilaConFaltaPorEnviarTambienCuentaPorElWhere() {
        // «enviada con falta por enviar» entra por el segundo termino del WHERE; «enviada sin falta» y HISTORICO quedan fuera de el
        assertTrue(FilasDAO.SQL_DUPLICADO.contains(
                "((CERRADA_EN IS NULL AND (MARCA IS NULL OR MARCA <> 'CANCELADO')) OR (ENVIO_FECHA IS NOT NULL AND FALTA_ENVIAR_EN IS NOT NULL))"));
        assertTrue(FilasDAO.SQL_DUPLICADO.contains("ORIGEN = 'SHIPPYPRO'"));
        assertTrue(FilasDAO.SQL_DUPLICADO.contains("ID_FILA <> ?"));
    }

    @Test void siNoHayOtraFilaPendienteConElImeiSePone() throws Exception {
        // enviada sin falta o del historico: la consulta no devuelve nada y se pone (PUESTO)
        filaBloqueada(null, "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, "009900000000001", null, 9, AHORA));
        verify(jdbc).query(eq(SQL_DUP), any(RowMapper.class), eq("009900000000001"), eq(5));
        verify(jdbc).update("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ?", "009900000000001", 5);
    }

    @Test void unaFilaVivaCanceladaConElImeiNoLoBloquea() throws Exception {
        // una fila viva con MARCA = 'CANCELADO' no sale en ese pedido: el telefono esta libre y la consulta no la devuelve
        assertTrue(FilasDAO.SQL_DUPLICADO.contains("CERRADA_EN IS NULL AND (MARCA IS NULL OR MARCA <> 'CANCELADO')"));
        filaBloqueada(null, "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, "009900000000001", null, 9, AHORA));
        verify(jdbc).query(eq(FilasDAO.SQL_DUPLICADO), any(RowMapper.class), eq("009900000000001"), eq(5));
        verify(jdbc).update("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ?", "009900000000001", 5);
    }

    @Test void quitarElImeiNoComprueba() throws Exception {
        filaBloqueada("009900000000001", "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, null, null, 9, AHORA));
        verify(jdbc, never()).query(eq(SQL_DUP), any(RowMapper.class), any(Object[].class));
    }

    @Test void enAmazonSinAsociarElDuplicadoLoDiceSinAsociar() throws Exception {
        filaBloqueada(null, "SHIPPYPRO");
        otraFilaConElImei("FNSK1", LocalDate.of(2026, 11, 17), "AMAZON_STOCKROOM", null);
        var e = assertThrows(ImeiDuplicadoException.class, () -> dao.ponerImei(5, "009900000000001", null, 9, AHORA));
        assertTrue(e.sinAsociar());
        assertEquals(Canal.AMAZON_STOCKROOM, e.canal());
    }

    @Test void ponerImeiDeUnaFilaDeShippyProCerradaOEnviadaSiSePuede() throws Exception {
        // El bloqueo solo lee IMEI y ORIGEN: una fila de ShippyPro se edita se haya cerrado o enviado o no.
        filaBloqueada("350000000000001", "SHIPPYPRO");
        assertEquals(FilasDAO.Resultado.PUESTO, dao.ponerImei(5, "350000000000002", null, 9, AHORA));
        verify(jdbc).update("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ?", "350000000000002", 5);
    }

    @Test void empezarLecturaDevuelveElIdGenerado() {
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            ((KeyHolder) inv.getArgument(1)).getKeyList().add(Map.of("insert_id", 12));
            return 1;
        });
        assertEquals(12, dao.empezarLectura(AHORA));
    }

    @Test void terminarLecturaUneLosDesconocidosOrdenadosYCortaElMensaje() {
        dao.terminarLectura(4, "OK", 30, Set.of("b-sku", "a-sku"), "m".repeat(1200), AHORA);
        verify(jdbc).update("UPDATE Pedido_lectura SET FIN = ?, RESULTADO = ?, FILAS = ?, SKU_DESCONOCIDOS = ?, MENSAJE = ? WHERE ID_LECTURA = ?",
                Timestamp.valueOf(AHORA), "OK", 30, "a-sku, b-sku", "m".repeat(1000), 4);
    }

    @Test void terminarLecturaSinDesconocidosLosDejaNulos() {
        dao.terminarLectura(4, "ERROR", 0, List.of(), null, AHORA);
        verify(jdbc).update(anyString(), eq(Timestamp.valueOf(AHORA)), eq("ERROR"), eq(0), isNull(), isNull(), eq(4));
    }

    @Test void terminarLecturaCortaLosDesconocidosA500() {
        List<String> muchos = new ArrayList<>();
        for (int i = 0; i < 100; i++) muchos.add("sku-largo-numero-%03d".formatted(i));
        dao.terminarLectura(4, "OK", 1, muchos, null, AHORA);
        ArgumentCaptor<Object> texto = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(anyString(), eq(Timestamp.valueOf(AHORA)), eq("OK"), eq(1), texto.capture(), isNull(), eq(4));
        assertEquals(500, ((String) texto.getValue()).length());
    }

    @Test void cerradasDeShippyProPideLasCerradasDeEsosPedidosPorCanalYNumero() {
        dao.cerradasDeShippyPro(List.of(new SincroShippyPro.ClavePedido(Canal.AMAZON, "402-0000000-0000011"),
                new SincroShippyPro.ClavePedido(Canal.PARTICULARES, "W-1")));
        verify(jdbc).query(eq(COLUMNAS + " WHERE ORIGEN = 'SHIPPYPRO' AND CERRADA_EN IS NOT NULL AND ((CANAL = ? AND PEDIDO = ?) OR (CANAL = ? AND PEDIDO = ?))"),
                any(RowMapper.class), eq("AMAZON"), eq("402-0000000-0000011"), eq("PARTICULARES"), eq("W-1"));
    }

    @Test void cerradasDeShippyProSinPedidosNoToca() {
        assertTrue(dao.cerradasDeShippyPro(List.of()).isEmpty());
        verifyNoInteractions(jdbc);
    }

    @Test void reabrirBorraLaHoraDeCierreYLosDatosDelEnvioYApuntaCuandoEnTandasDe500() {
        List<Integer> ids = new ArrayList<>();
        for (int i = 1; i <= 501; i++) ids.add(i);
        dao.reabrir(ids, AHORA);
        ArgumentCaptor<Object[]> args = ArgumentCaptor.forClass(Object[].class);
        verify(jdbc, times(2)).update(startsWith("UPDATE Pedido_fila SET CERRADA_EN = NULL, ENVIO_FECHA = NULL, TRANSPORTISTA = NULL, SEGUIMIENTO = NULL,"
                + " ENVIO_ID = NULL, IMPRESA_EN = NULL, REABIERTA_EN = ? WHERE CERRADA_EN IS NOT NULL AND ID_FILA IN (?"), args.capture());
        assertEquals(501, args.getAllValues().get(0).length, "la hora y 500 ids");
        assertEquals(Timestamp.valueOf(AHORA), args.getAllValues().get(0)[0]);
        assertEquals(2, args.getAllValues().get(1).length, "la hora y 1 id");
    }

    @Test void reabrirSinIdsNoToca() {
        dao.reabrir(List.of(), AHORA);
        verifyNoInteractions(jdbc);
    }

    @Test void ultimaLecturaSinResultadosNoPreguntaYDaVacio() {
        assertTrue(dao.ultimaLectura(Set.of()).isEmpty());
        verifyNoInteractions(jdbc);
    }

    @Test void ponerImeiVaEnReadCommitted() throws Exception {
        var m = FilasDAO.class.getMethod("ponerImei", int.class, String.class, String.class, Integer.class, LocalDateTime.class);
        var t = m.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertNotNull(t);
        assertEquals(org.springframework.transaction.annotation.Isolation.READ_COMMITTED, t.isolation());
    }

    @Test void ultimaLecturaFiltraPorResultados() {
        dao.ultimaLectura(Set.of("OK"));
        verify(jdbc).query(contains("FROM Pedido_lectura WHERE RESULTADO IN (?) ORDER BY ID_LECTURA DESC LIMIT 1"), any(RowMapper.class), eq("OK"));
    }

    @Test void podarLecturasBorraLasAnterioresALaFecha() {
        dao.podarLecturas(AHORA);
        verify(jdbc).update("DELETE FROM Pedido_lectura WHERE INICIO < ?", Timestamp.valueOf(AHORA));
    }

    // ---------------------------------------------------------------- carga del historico

    private static FilaPedido historica(int n) {
        return new FilaPedido(0, LocalDate.of(2026, 3, 1), "x".repeat(200), "i13128AzulA", "CANCELADO", n == 0 ? null : "402-0000000-000000" + n,
                n == 0 ? null : LocalDate.of(2026, 2, 28), "HISTORICO", null, null, LocalDate.of(2026, 3, 1).atStartOfDay());
    }

    @Test void borrarHistoricoBorraSoloLasFilasDeEseOrigen() {
        when(jdbc.update(anyString())).thenReturn(7);
        assertEquals(7, dao.borrarHistorico());
        verify(jdbc).update("DELETE FROM Pedido_fila WHERE ORIGEN = 'HISTORICO'");
        verifyNoMoreInteractions(jdbc);
    }

    @Test void insertarHistoricoVaEnOrdenEnLotesDe500CerradasAMedianocheYCortaLosTextos() {
        List<FilaPedido> filas = new ArrayList<>();
        for (int i = 0; i < 1201; i++) filas.add(historica(i % 9));
        dao.insertarHistorico(filas);
        ArgumentCaptor<List<Object[]>> lote = ArgumentCaptor.forClass(List.class);
        verify(jdbc, times(3)).batchUpdate(eq("INSERT INTO Pedido_fila (FECHA, PLATAFORMA, SKU, IMEI, PEDIDO, FECHA_COMPRA, ORIGEN,"
                + " CANAL, POSICION, CERRADA_EN) VALUES (?, ?, ?, ?, ?, ?, 'HISTORICO', NULL, NULL, ?)"), lote.capture());
        assertEquals(List.of(500, 500, 201), lote.getAllValues().stream().map(List::size).toList());
        assertArrayEquals(new Object[]{java.sql.Date.valueOf("2026-03-01"), "x".repeat(150), "i13128AzulA", "CANCELADO", null, null,
                Timestamp.valueOf("2026-03-01 00:00:00")}, lote.getAllValues().get(0).get(0));
        assertArrayEquals(new Object[]{java.sql.Date.valueOf("2026-03-01"), "x".repeat(150), "i13128AzulA", "CANCELADO",
                "402-0000000-0000001", java.sql.Date.valueOf("2026-02-28"), Timestamp.valueOf("2026-03-01 00:00:00")},
                lote.getAllValues().get(0).get(1), "el orden del lote es el de la lista");
    }

    @Test void insertarHistoricoSinFilasNoToca() {
        dao.insertarHistorico(List.of());
        verifyNoInteractions(jdbc);
    }

    @Test void todasDeShippyProBloqueadasLasPideEnOrdenDeHojaConFOR_UPDATE() {
        dao.todasDeShippyProBloqueadas();
        verify(jdbc).query(eq(COLUMNAS + " WHERE ORIGEN = 'SHIPPYPRO' ORDER BY FECHA, ID_FILA FOR UPDATE"), any(RowMapper.class));
    }

    @Test void traspasarImeiSoloEscribeSiLaFilaNoTeniaImeiYApuntaElCambioSinUsuario() {
        when(jdbc.update(startsWith("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ? AND ORIGEN = 'SHIPPYPRO' AND (IMEI IS NULL OR IMEI = '')"),
                any(Object[].class))).thenReturn(1);
        assertTrue(dao.traspasarImei(5, "350000000000001", AHORA));
        verify(jdbc).update(contains("UPDATE Pedido_fila SET IMEI"), eq("350000000000001"), eq(5));
        verify(jdbc).update(eq("INSERT INTO Pedido_fila_cambio (ID_FILA, ID_USU, FECHA, IMEI_ANTERIOR, IMEI_NUEVO) VALUES (?, ?, ?, ?, ?)"),
                eq(5), isNull(), eq(Timestamp.valueOf(AHORA)), isNull(), eq("350000000000001"));
    }

    @Test void traspasarImeiSiLaFilaYaTeniaImeiNoApuntaNada() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        assertFalse(dao.traspasarImei(5, "350000000000001", AHORA));
        verify(jdbc, never()).update(startsWith("INSERT INTO Pedido_fila_cambio"), any(Object[].class));
    }

    // ---------------------------------------------------------------- Simulador

    private String sqlDeLaUltimaConsulta() {
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, atLeastOnce()).query(sql.capture(), any(RowMapper.class), any(Object[].class));
        return sql.getValue();
    }

    @Test void laVistaPedidosNoTraeLasDelSimuladorYLaDelSimuladorSoloEsas() {
        dao.delPeriodo(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), false);
        dao.delPeriodo(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), true);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).query(sql.capture(), any(RowMapper.class), any(Object[].class));
        assertTrue(sql.getAllValues().get(0).contains("ORIGEN <> 'SIMULADOR'"), sql.getAllValues().get(0));
        assertTrue(sql.getAllValues().get(1).contains("ORIGEN = 'SIMULADOR'"), sql.getAllValues().get(1));
    }

    @Test void buscarTambienSeparaLasVistas() {
        dao.buscar("abc", 500, false);
        dao.buscar("abc", 500, true);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(2)).query(sql.capture(), any(RowMapper.class), any(Object[].class));
        assertTrue(sql.getAllValues().get(0).contains("ORIGEN <> 'SIMULADOR' AND (PLATAFORMA LIKE"), sql.getAllValues().get(0));
        assertTrue(sql.getAllValues().get(1).contains("ORIGEN = 'SIMULADOR' AND (PLATAFORMA LIKE"), sql.getAllValues().get(1));
    }

    @Test void lasReservasYLosYaPuestosIncluyenElSimulador() {
        assertTrue(FilasDAO.SQL_CON_RESERVA_O_ESPERANDO.contains("ORIGEN IN ('SHIPPYPRO', 'SIMULADOR')"));
        assertTrue(FilasDAO.SQL_SHIPPYPRO_CON_IMEI_DESDE.contains("ORIGEN IN ('SHIPPYPRO', 'SIMULADOR')"));
    }

    @Test void lasDeShippyProSiguenSinVerElSimulador() {
        for (String sql : List.of(FilasDAO.SQL_VIVAS_SHIPPYPRO, FilasDAO.SQL_CERRADAS_SHIPPYPRO, FilasDAO.SQL_VENDIDOS,
                FilasDAO.SQL_VENDIDOS_RESERVADOS, FilasDAO.SQL_POR_BUSCAR))
            assertFalse(sql.contains("SIMULADOR"), sql);
    }

    @Test void deSimuladorSinPedidosPideSoloLasVivasYConPedidosEnTandasSinRepetir() {
        dao.deSimulador(List.of());
        verify(jdbc).query(eq(FilasDAO.SQL_VIVAS_SIMULADOR), any(RowMapper.class));
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(fila(1, "S", null), fila(2, "S", null)), List.of(fila(2, "S", null), fila(3, "S", null)));
        List<String> pedidos = new ArrayList<>();
        for (int i = 0; i < FilasDAO.TANDA + 1; i++) pedidos.add("P" + i);
        List<FilaPedido> r = dao.deSimulador(pedidos);
        assertEquals(List.of(1, 2, 3), r.stream().map(FilaPedido::id).toList());
    }

    @Test void cerrarSimuladorConImeiPoneElImeiApuntaYCierra() {
        when(jdbc.update(startsWith("UPDATE Pedido_fila SET IMEI = COALESCE(?, IMEI), CERRADA_EN = ?"), any(Object[].class))).thenReturn(1);
        dao.cerrarSimulador(7, "356001112223331", AHORA);
        verify(jdbc).update(eq("UPDATE Pedido_fila SET IMEI = COALESCE(?, IMEI), CERRADA_EN = ?"
                + " WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR' AND CERRADA_EN IS NULL"),
                eq("356001112223331"), eq(Timestamp.valueOf(AHORA)), eq(7));
        verify(jdbc).update(eq(FilasDAO.SQL_CAMBIO), eq(7), isNull(), eq(Timestamp.valueOf(AHORA)), isNull(), eq("356001112223331"));
    }

    @Test void cerrarSimuladorSinImeiSoloCierraYSiNoTocoNadaNoApunta() {
        when(jdbc.update(startsWith("UPDATE Pedido_fila SET IMEI = COALESCE"), any(Object[].class))).thenReturn(1);
        dao.cerrarSimulador(7, null, AHORA);
        verify(jdbc).update(startsWith("UPDATE Pedido_fila SET IMEI = COALESCE"), isNull(), eq(Timestamp.valueOf(AHORA)), eq(7));
        verify(jdbc, never()).update(startsWith("INSERT INTO Pedido_fila_cambio"), any(Object[].class));
        when(jdbc.update(startsWith("UPDATE Pedido_fila SET IMEI = COALESCE"), any(Object[].class))).thenReturn(0);
        dao.cerrarSimulador(8, "356001112223331", AHORA);
        verify(jdbc, never()).update(startsWith("INSERT INTO Pedido_fila_cambio"), any(Object[].class));
    }

    @Test void cerrarSimuladorCortaElImei() {
        when(jdbc.update(startsWith("UPDATE Pedido_fila SET IMEI = COALESCE"), any(Object[].class))).thenReturn(1);
        dao.cerrarSimulador(7, "9".repeat(100), AHORA);
        verify(jdbc).update(startsWith("UPDATE Pedido_fila SET IMEI = COALESCE"), eq("9".repeat(60)), any(), eq(7));
    }

    private void imeiPrevio(String imei) {
        when(jdbc.query(startsWith("SELECT IMEI FROM Pedido_fila WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR'"), any(RowMapper.class),
                any(Object[].class))).thenReturn(List.of(imei));
    }

    @Test void corregirSimuladorCambiaElImeiOReabreYApunta() {
        imeiPrevio("356001112223331");
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        dao.corregirSimulador(7, "356001112223332", AHORA);
        verify(jdbc).update(eq("UPDATE Pedido_fila SET IMEI = ? WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR' AND CERRADA_EN IS NOT NULL"),
                eq("356001112223332"), eq(7));
        verify(jdbc).update(eq(FilasDAO.SQL_CAMBIO), eq(7), isNull(), eq(Timestamp.valueOf(AHORA)), eq("356001112223331"),
                eq("356001112223332"));
        dao.corregirSimulador(8, null, AHORA);
        verify(jdbc).update(eq("UPDATE Pedido_fila SET IMEI = NULL, CERRADA_EN = NULL"
                + " WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR' AND CERRADA_EN IS NOT NULL"), eq(8));
        verify(jdbc).update(eq(FilasDAO.SQL_CAMBIO), eq(8), isNull(), eq(Timestamp.valueOf(AHORA)), eq("356001112223331"), isNull());
    }

    @Test void corregirSimuladorConElMismoImeiNoHaceNada() {
        imeiPrevio("356001112223331");
        dao.corregirSimulador(7, "356001112223331", AHORA);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test void corregirSimuladorSiNoTocaNingunaFilaNoApunta() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        dao.corregirSimulador(7, "356001112223332", AHORA);
        verify(jdbc, never()).update(startsWith("INSERT INTO Pedido_fila_cambio"), any(Object[].class));
    }

    @Test void quitarImeiSimuladorDejaLaFilaCerradaSinImeiYApunta() {
        imeiPrevio("356001112223331");
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        dao.quitarImeiSimulador(7, AHORA);
        verify(jdbc).update(eq("UPDATE Pedido_fila SET IMEI = NULL WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR' AND CERRADA_EN IS NOT NULL"), eq(7));
        verify(jdbc).update(eq(FilasDAO.SQL_CAMBIO), eq(7), isNull(), eq(Timestamp.valueOf(AHORA)), eq("356001112223331"), isNull());
    }

    @Test void notaSimuladorPoneYQuitaLaMarca() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        dao.notaSimulador(7, "CANCELADO", "Simulador: se cancela", AHORA);
        verify(jdbc).update(eq("UPDATE Pedido_fila SET MARCA = ?, MARCA_NOTA = ?, MARCA_EN = ?, MARCA_USU = NULL"
                + " WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR' AND CERRADA_EN IS NULL"),
                eq("CANCELADO"), eq("Simulador: se cancela"), eq(Timestamp.valueOf(AHORA)), eq(7));
        verify(jdbc).update(eq(FilasDAO.SQL_CAMBIO_DETALLE), eq(7), isNull(), eq(Timestamp.valueOf(AHORA)), eq("MARCA"),
                eq("CANCELADO" + FilasDAO.SEP_DETALLE + "Simulador: se cancela"));
        when(jdbc.query(startsWith("SELECT MARCA FROM Pedido_fila"), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of("CANCELADO"));
        dao.notaSimulador(7, null, null, AHORA);
        // Quitar la marca vale tambien en filas cerradas (el planificador cierra y quita la marca en la misma pasada), pero solo la «Simulador: ».
        verify(jdbc).update(eq("UPDATE Pedido_fila SET MARCA = NULL, MARCA_NOTA = NULL, MARCA_EN = NULL, MARCA_USU = NULL"
                + " WHERE ID_FILA = ? AND ORIGEN = 'SIMULADOR' AND MARCA IS NOT NULL AND MARCA_NOTA LIKE 'Simulador: %'"), eq(7));
        verify(jdbc).update(eq(FilasDAO.SQL_CAMBIO_DETALLE), eq(7), isNull(), eq(Timestamp.valueOf(AHORA)), eq("MARCA_QUITADA"), eq("CANCELADO"));
    }

    @Test void notaSimuladorSiNoTocaNingunaFilaNoApunta() {
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(0);
        dao.notaSimulador(7, "EN_REVISION", "Simulador: x", AHORA);
        dao.notaSimulador(7, null, null, AHORA);
        verify(jdbc, never()).update(startsWith("INSERT INTO Pedido_fila_cambio"), any(Object[].class));
    }

    @Test void imeiEnOtraFilaSimuladorExcluyeLaPropiaYSoloMiraAbiertasYCerradasRecientes() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(1);
        LocalDate desde = LocalDate.of(2026, 9, 11);
        assertTrue(dao.imeiEnOtraFilaSimulador("356001112223331", 7, desde));
        // un movil devuelto y vendido otra vez meses despues no es un repetido
        verify(jdbc).queryForObject(eq("SELECT COUNT(*) FROM Pedido_fila WHERE ORIGEN = 'SIMULADOR' AND IMEI = ? AND ID_FILA <> ?"
                + " AND (CERRADA_EN IS NULL OR FECHA >= ?)"),
                eq(Integer.class), eq("356001112223331"), eq(7), eq(java.sql.Date.valueOf(desde)));
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(Object[].class))).thenReturn(0);
        assertFalse(dao.imeiEnOtraFilaSimulador("356001112223331", 0, desde));
    }

    @Test void contarCambiosDeHistoricoCuentaLosApuntesDeFilasHistorico() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(3);
        assertEquals(3, dao.contarCambiosDeHistorico());
        verify(jdbc).queryForObject("SELECT COUNT(*) FROM Pedido_fila_cambio c JOIN Pedido_fila f ON f.ID_FILA = c.ID_FILA"
                + " WHERE f.ORIGEN = 'HISTORICO'", Integer.class);
    }

    @Test void ponerSalidasSoloTocaLasFilasVivasDelPedidoDeEseCanal() {
        dao.ponerSalidas(List.of(new FilasDAO.Salida(Canal.AMAZON, "0099-1", LocalDate.of(2026, 11, 19), "DE"),
                new FilasDAO.Salida(Canal.PARTICULARES, "0099-2", null, null)));
        ArgumentCaptor<List<Object[]>> lote = ArgumentCaptor.forClass(List.class);
        verify(jdbc).batchUpdate(eq("UPDATE Pedido_fila SET FECHA_SALIDA = ?, PAIS = ? WHERE ORIGEN = 'SHIPPYPRO' AND CANAL = ?"
                + " AND PEDIDO = ? AND CERRADA_EN IS NULL"), lote.capture());
        assertEquals(2, lote.getValue().size());
        assertArrayEquals(new Object[]{java.sql.Date.valueOf("2026-11-19"), "DE", "AMAZON", "0099-1"}, lote.getValue().get(0));
        assertArrayEquals(new Object[]{null, null, "PARTICULARES", "0099-2"}, lote.getValue().get(1));
    }

    @Test void ponerSalidasSinNadaNoToca() {
        dao.ponerSalidas(List.of());
        verifyNoInteractions(jdbc);
    }

    @Test void laFilaLeidaTraeFechaSalidaYPais() throws Exception {
        java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
        when(rs.getString("ORIGEN")).thenReturn("SHIPPYPRO");
        when(rs.getString("CANAL")).thenReturn("AMAZON");
        when(rs.getDate("FECHA_SALIDA")).thenReturn(java.sql.Date.valueOf("2026-11-19"));
        when(rs.getString("PAIS")).thenReturn("DE");
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(inv -> List.of(inv.<RowMapper<FilaPedido>>getArgument(1).mapRow(rs, 0)));
        FilaPedido f = dao.porId(7).orElseThrow();
        assertEquals(LocalDate.of(2026, 11, 19), f.fechaSalida());
        assertEquals("DE", f.pais());
        assertNull(fila(1, "AMZ", null).fechaSalida(), "una fila nueva sale sin fecha de salida");
    }

    @Test void laFilaLeidaTraeLaReservaDeImei() throws Exception {
        java.sql.ResultSet rs = mock(java.sql.ResultSet.class);
        when(rs.getString("ORIGEN")).thenReturn("SHIPPYPRO");
        when(rs.getString("CANAL")).thenReturn("AMAZON");
        when(rs.getString("IMEI_RESERVADO")).thenReturn("356000000000001");
        when(rs.getTimestamp("RESERVADA_EN")).thenReturn(java.sql.Timestamp.valueOf("2026-11-24 10:00:00"));
        when(rs.getTimestamp("SIN_STOCK_EN")).thenReturn(java.sql.Timestamp.valueOf("2026-11-24 09:00:00"));
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(inv -> List.of(inv.<RowMapper<FilaPedido>>getArgument(1).mapRow(rs, 0)));
        FilaPedido f = dao.porId(7).orElseThrow();
        assertEquals("356000000000001", f.imeiReservado());
        assertEquals(LocalDateTime.of(2026, 11, 24, 10, 0), f.reservadaEn());
        assertEquals(LocalDateTime.of(2026, 11, 24, 9, 0), f.sinStockEn());
        assertNull(fila(1, "AMZ", null).imeiReservado(), "una fila nueva sale sin reserva");
    }

    @Test void porIdsPideEnTandasYVacioNoToca() {
        assertTrue(dao.porIds(java.util.List.of()).isEmpty());
        verifyNoInteractions(jdbc);
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        for (int i = 1; i <= 600; i++) ids.add(i);
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class))).thenReturn(new java.util.ArrayList<>());
        dao.porIds(ids);
        verify(jdbc, times(2)).query(contains(" WHERE ID_FILA IN (?"), any(org.springframework.jdbc.core.RowMapper.class), any(Object[].class));
    }
}
