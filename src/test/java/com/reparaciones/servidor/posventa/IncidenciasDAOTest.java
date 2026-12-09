package com.reparaciones.servidor.posventa;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Las lecturas del espejo con el JdbcTemplate mockeado, sin base de datos (como HechoDAOTest). */
class IncidenciasDAOTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final IncidenciasDAO dao = new IncidenciasDAO(jdbc);

    @Test void losTextosExactosDeLasConsultas() {
        assertEquals("SELECT ID_INC, NUMERO, CAJA, CREADA, AVISO, CLIENTE, PEDIDO, COMPRA, SKU, MODELO, IMEI, IMEI_NUEVO, MOTIVO_TEXTO,"
                + " ESTADO, ESTADO_DESDE, COMO_LLEGA, ATASCADA, LLEGADA, SOLUCION FROM Incidencia WHERE ARCHIVO = 0", IncidenciasDAO.SQL_RESUMENES);
        assertEquals("SELECT ID_INC, CLAVE FROM Incidencia_motivo WHERE TIPO = 'CLIENTE' ORDER BY ID_INC, ORDEN", IncidenciasDAO.SQL_MOTIVOS_CLIENTE);
        assertEquals("SELECT CLAVE, TEXTO FROM Motivo_incidencia ORDER BY ORDEN, CLAVE", IncidenciasDAO.SQL_CATALOGO);
        assertEquals("SELECT PLATAFORMA, COUNT(DISTINCT PEDIDO) AS N FROM Pedido_fila WHERE PEDIDO IS NOT NULL GROUP BY PLATAFORMA",
                IncidenciasDAO.SQL_PEDIDOS_POR_CLIENTE);
        assertEquals("SELECT ESTADO, LOCATION, GRADE, BATCH FROM Nsys_movil WHERE IMEI_SN = ? ORDER BY CAMBIADO DESC", IncidenciasDAO.SQL_NSYS);
        assertEquals("SELECT CANAL, PEDIDO, COALESCE(FECHA_COMPRA, FECHA) AS F, PLATAFORMA FROM Pedido_fila WHERE IMEI = ? ORDER BY F DESC LIMIT 20",
                IncidenciasDAO.SQL_VENTAS);
        assertEquals("SELECT r.ID_REP, r.FECHA_ASIG, r.FECHA_FIN, t.NOMBRE FROM Reparacion r JOIN Tecnico t ON t.ID_TEC = r.ID_TEC"
                + " WHERE r.IMEI = ? ORDER BY r.FECHA_ASIG DESC LIMIT 20", IncidenciasDAO.SQL_TALLER);
        assertEquals("SELECT ID_INC, NUMERO, ESTADO, IMEI, IMEI_NUEVO FROM Incidencia WHERE ARCHIVO = 0 AND ESTADO NOT IN ('enviada','cerrada')",
                IncidenciasDAO.SQL_IMEIS_ABIERTOS);
        assertEquals("SELECT ID_IMP, FICHERO, FECHA_COPIA, INICIO, FIN, RESULTADO, TOTAL, MOTIVO FROM Incidencia_importacion ORDER BY ID_IMP DESC LIMIT ?",
                IncidenciasDAO.SQL_IMPORTACIONES);
    }

    @Test void laListaNoTraeLasDelArchivoYLaFichaSiLasDeLaMismaCajaYElImei() {
        assertTrue(IncidenciasDAO.SQL_RESUMENES.endsWith("WHERE ARCHIVO = 0"));
        assertTrue(IncidenciasDAO.SQL_FILA.endsWith("FROM Incidencia WHERE ID_INC = ?"));
        assertTrue(IncidenciasDAO.SQL_MINIS_CLIENTE.contains("LOWER(TRIM(CLIENTE)) = LOWER(TRIM(?))"));
        assertTrue(IncidenciasDAO.SQL_MINIS_IMEI.contains("WHERE IMEI = ? OR IMEI_NUEVO = ?"));
        assertFalse(IncidenciasDAO.SQL_MINIS_IMEI.contains("ARCHIVO = 0"));
    }

    @SuppressWarnings("unchecked")
    @Test void losImeisAbiertosMapeanLasDosColumnas() throws Exception {
        dao.imeisAbiertos();
        ArgumentCaptor<RowMapper<IncidenciasDAO.FilaImei>> m = ArgumentCaptor.forClass(RowMapper.class);
        verify(jdbc).query(eq(IncidenciasDAO.SQL_IMEIS_ABIERTOS), m.capture());
        ResultSet rs = mock(ResultSet.class);
        when(rs.getInt("ID_INC")).thenReturn(7);
        when(rs.getString("NUMERO")).thenReturn("INC-7");
        when(rs.getString("ESTADO")).thenReturn("llegada");
        when(rs.getString("IMEI")).thenReturn("350000000000001");
        when(rs.getString("IMEI_NUEVO")).thenReturn("350000000000002");
        assertEquals(new IncidenciasDAO.FilaImei(7, "INC-7", "llegada", "350000000000001", "350000000000002"), m.getValue().mapRow(rs, 0));
    }

    @Test void lasImportacionesPidenElLimite() {
        dao.importaciones(10);
        verify(jdbc).query(eq(IncidenciasDAO.SQL_IMPORTACIONES), any(RowMapper.class), eq(10));
    }
}
