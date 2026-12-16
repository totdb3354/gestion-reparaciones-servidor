package com.reparaciones.servidor.ventas;

import com.reparaciones.servidor.pedidos.ClienteSheets;
import com.reparaciones.servidor.pedidos.LecturaSimulador;
import com.reparaciones.servidor.pedidos.TablaHoja;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;

import static com.reparaciones.servidor.ventas.PlanVolcadoTest.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class VolcadorTest {

    private static final LocalDateTime AHORA_T = LocalDateTime.of(2026, 12, 15, 10, 30, 0);
    private static final String HOJA = "hoja-de-prueba";
    private static final String PESTANA = "Registro actividad";

    private final VentasDAO dao = mock(VentasDAO.class);
    private final ClienteSheets sheets = mock(ClienteSheets.class);
    private final HojaEscritura hoja = mock(HojaEscritura.class);
    private final CerrojoSimulador cerrojo = new CerrojoSimulador();

    private Volcador volcador(boolean escribir) {
        return new Volcador(new AjustesVentas(escribir, "", "Marketplace B2B SL", HOJA, PESTANA), dao, sheets, hoja, 5000, cerrojo);
    }

    private void leer(TablaHoja primera, TablaHoja... siguientes) throws Exception {
        when(sheets.leerUltimas(HOJA, PESTANA, LecturaSimulador.FORMATO_FASE2, 5000)).thenReturn(primera, siguientes);
    }

    @Test void pendienteEscritaYConfirmadaQuedaVolcada() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, true);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(dao.contarPendientes()).thenReturn(1);
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", "")), tabla(fila(2, "6606", SKU, 359000000000009L, "OK", AHORA)));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(2, "L", IMEI, null),
                new PlanVolcado.Celda(2, "M", "OK", "#B6D7A8"), new PlanVolcado.Celda(2, "R", AHORA, null)));
        verify(dao).volcada(7, IMEI, true, IMEI, true);
        verify(dao, never()).fallo(anyInt(), any(), any());
        verify(dao, never()).conflicto(anyInt(), any(), any(), any());
        assertEquals(AHORA_T, v.estado().ultimaPasada());
        assertEquals(AHORA_T, v.estado().ultimaBuena());
        assertNull(v.estado().ultimoError());
        assertEquals(1, v.estado().pendientes());
    }

    @Test void elIdDeLaPestanaSePideEnCadaPasada() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55, 56);
        TablaHoja vacia = tabla(fila(2, "6606", SKU, "", "", ""));
        TablaHoja escrita = tabla(fila(2, "6606", SKU, 359000000000009L, "", ""));
        leer(vacia, escrita, vacia, escrita);
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        v.pasada(AHORA_T.plusSeconds(20));

        verify(hoja, times(2)).idPestana(HOJA, PESTANA);
        verify(hoja).escribir(eq(HOJA), eq(55), anyList());
        verify(hoja).escribir(eq(HOJA), eq(56), anyList());
    }

    @Test void escribeJustoTrasLeerYApuntaDespues() throws Exception {
        EstadoLinea conflicto = linea(6, "6605", 1, "", false, IMEI2, null);
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(conflicto, e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // en la fila del 6605 alguien ha puesto otro IMEI: conflicto
        leer(tabla(fila(2, "6605", SKU, "359000000000025", "", ""), fila(3, "6606", SKU, "", "", "")),
                tabla(fila(2, "6605", SKU, "359000000000025", "", ""), fila(3, "6606", SKU, 359000000000009L, "", "")));

        volcador(true).pasada(AHORA_T);

        var orden = inOrder(hoja, sheets, dao);
        orden.verify(hoja).idPestana(HOJA, PESTANA);
        orden.verify(sheets).leerUltimas(HOJA, PESTANA, LecturaSimulador.FORMATO_FASE2, 5000);
        orden.verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(3, "L", IMEI, null)));
        orden.verify(dao).conflicto(6, "L", "359000000000025", AHORA_T);
        orden.verify(sheets).leerUltimas(HOJA, PESTANA, LecturaSimulador.FORMATO_FASE2, 5000);
        orden.verify(dao).volcada(7, IMEI, false, IMEI, null);
    }

    @Test void siLaFilaEscritaSeMovioSeAvisaConSuNumero() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // al releer, en la fila 2 hay otro pedido (la del 6606 ha bajado a la 3)
        leer(tabla(fila(2, "6606", SKU, "", "", "")),
                tabla(fila(2, "6610", SKU, 359000000000009L, "", ""), fila(3, "6606", SKU, "", "", "")));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao).fallo(7, "Se escribió en una fila que se movió: revisar la fila 2", AHORA_T);
        verify(dao, never()).fallo(7, "Escrito pero no se confirma", AHORA_T);
        verify(dao, never()).volcada(anyInt(), any(), anyBoolean(), any(), any());
        assertEquals("Se escribió en una fila que se movió: revisar la fila 2", v.estado().ultimoError());
    }

    @Test void conLaMCanceladaSoloSeEscribeLaL() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, true);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "cancelado", "")), tabla(fila(2, "6606", SKU, 359000000000009L, "cancelado", "")));

        volcador(true).pasada(AHORA_T);

        verify(hoja).escribir(HOJA, 55, List.of(new PlanVolcado.Celda(2, "L", IMEI, null)));
        verify(dao).volcada(7, IMEI, true, IMEI, true);
    }

    @Test void conCabeceraEnLaRNoSeEscribe() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, true)));
        var conR = new java.util.HashMap<>(COLUMNAS);
        conR.put("Fecha OK", 17);
        leer(new TablaHoja(conR, List.of(fila(2, "6606", SKU, "", "", ""))));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        verify(dao, never()).fallo(anyInt(), any(), any());
        assertEquals("Las columnas del Simulador han cambiado: no se escribe", v.estado().ultimoError());
    }

    @Test void escritoPeroNoConfirmadoEsFallo() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        // al releer, alguien ya ha puesto otra cosa en la L
        leer(tabla(fila(2, "6606", SKU, "", "", "")), tabla(fila(2, "6606", SKU, IMEI2, "", "")));

        volcador(true).pasada(AHORA_T);

        verify(hoja).escribir(eq(HOJA), eq(55), anyList());
        verify(dao).fallo(7, "Escrito pero no se confirma", AHORA_T);
        verify(dao, never()).volcada(anyInt(), any(), anyBoolean(), any(), any());
    }

    @Test void conflictoSeApuntaYNoSeEscribe() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI2, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        leer(tabla(fila(2, "6606", SKU, IMEI, "", "")));

        volcador(true).pasada(AHORA_T);

        verify(dao).conflicto(7, "L", IMEI, AHORA_T);
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        verify(sheets, times(1)).leerUltimas(any(), any(), any(), anyInt());
    }

    @Test void sinFilaEsFalloYLoYaVolcadoQuedaVolcado() throws Exception {
        EstadoLinea perdida = linea(7, "6699", 1, "", false, IMEI, null);
        EstadoLinea hecha = linea(8, "6606", 1, "", false, IMEI, true);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(perdida, hecha));
        leer(tabla(fila(2, "6606", SKU, IMEI, "OK", AHORA)));

        volcador(true).pasada(AHORA_T);

        verify(dao).fallo(7, "No se encuentra la fila en el Simulador", AHORA_T);
        verify(dao).volcada(8, IMEI, true, IMEI, true);
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
    }

    @Test void sinPermisoDeEditorEsFalloConAviso() throws Exception {
        EstadoLinea e = linea(7, "6606", 1, "", false, IMEI, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(e));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", "")));
        doThrow(new IOException("Google Sheets respondió 403")).when(hoja).escribir(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao, never()).fallo(anyInt(), any(), any());
        verify(dao, never()).volcada(anyInt(), any(), anyBoolean(), any(), any());
        assertEquals("El ERP no puede escribir en el Simulador", v.estado().ultimoError());
        assertEquals(AHORA_T, v.estado().ultimaPasada());
        assertNull(v.estado().ultimaBuena());
    }

    /** I5: un fallo de Google al leer no es culpa de ninguna linea: no les cuenta un intento (no acaban en error final por una
     *  caida de Google); se para el volcador un rato. */
    @Test void unFalloAlLeerNoCuentaIntentoEnLasLineasYNoEscribe() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null), linea(8, "6607", 1, "", false, IMEI2, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets no respondió a tiempo"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(dao, never()).fallo(anyInt(), any(), any());
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        assertEquals("No se pudo leer el Simulador para volcar", v.estado().ultimoError());
    }

    @Test void un403AlLeerNoDiceQueNoPuedeEscribir() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets respondió 403"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        assertEquals("No se pudo leer el Simulador para volcar", v.estado().ultimoError());
    }

    @Test void un403AlPedirLaPestanaEsSinPermiso() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenThrow(new IOException("Google Sheets respondió 403"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verifyNoInteractions(sheets);
        verify(dao, never()).fallo(anyInt(), any(), any());
        assertEquals("El ERP no puede escribir en el Simulador", v.estado().ultimoError());
    }

    @Test void conLasColumnasMovidasNoSeEscribe() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        var movidas = new java.util.HashMap<>(COLUMNAS);
        movidas.put(LecturaSimulador.COLUMNA_M, 13);
        leer(new TablaHoja(movidas, List.of(fila(2, "6606", SKU, "", "", ""))));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        verify(dao, never()).fallo(anyInt(), any(), any());
        assertTrue(v.estado().ultimoError().contains("columnas"));
        assertNotNull(v.estado().ultimoError());
    }

    @Test void unErrorInesperadoNoSaleDeLaPasada() throws Exception {
        when(dao.pendientes(eq(200), any())).thenThrow(new IllegalStateException("base de datos caida"));
        Volcador v = volcador(true);
        assertDoesNotThrow(() -> v.pasada(AHORA_T));
        assertNotNull(v.estado().ultimoError());
    }

    @Test void interrumpidoRestauraLaInterrupcion() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new InterruptedException());
        try {
            volcador(true).pasada(AHORA_T);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        verify(hoja, never()).escribir(any(), anyInt(), anyList());
    }

    @Test void sinPendientesNoLeeLaHoja() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verifyNoInteractions(sheets, hoja);
        assertEquals(AHORA_T, v.estado().ultimaPasada());
        assertEquals(0, v.estado().pendientes());
    }

    @Test void apagadoNoHaceNada() {
        volcador(false).pasada(AHORA_T);
        verifyNoInteractions(dao, sheets, hoja);
    }

    /** I5: solo pide a la base las lineas que toca intentar ahora (la espera creciente la aplica la consulta). */
    @Test void soloPideLasQueTocaIntentarAhora() {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of());
        volcador(true).pasada(AHORA_T);
        verify(dao).pendientes(200, AHORA_T);
    }

    /** I5: un 429 (o un 5xx) de Google para todo el volcador un rato, sin contar intento a las lineas; despues vuelve a probar. */
    @Test void un429ParaElVolcadorUnRatoSinContarIntentos() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, "", "", "")));
        doThrow(new IOException("Google Sheets respondió 429")).when(hoja).escribir(any(), anyInt(), anyList());
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        v.pasada(AHORA_T.plusSeconds(20));
        v.pasada(AHORA_T.plusSeconds(40));

        verify(hoja, times(1)).escribir(any(), anyInt(), anyList());
        verify(dao, times(1)).pendientes(eq(200), any());
        verify(dao, never()).fallo(anyInt(), any(), any());
        assertNotNull(v.estado().ultimoError());

        v.pasada(AHORA_T.plusSeconds(61));
        verify(dao, times(2)).pendientes(eq(200), any());
    }

    @Test void un503AlLeerTambienParaElVolcador() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets respondió 503"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);
        v.pasada(AHORA_T.plusSeconds(20));

        verify(dao, times(1)).pendientes(eq(200), any());
        verify(dao, never()).fallo(anyInt(), any(), any());
    }

    /** I5: la pausa crece si Google sigue fallando (1 min, 2 min...) y se olvida tras una pasada buena. */
    @Test void laPausaCreceSiGoogleSigueFallando() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(7, "6606", 1, "", false, IMEI, null)));
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets respondió 503"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);                       // pausa 1 min
        v.pasada(AHORA_T.plusSeconds(61));       // falla otra vez: pausa 2 min
        v.pasada(AHORA_T.plusSeconds(61 + 100)); // aun en pausa
        verify(dao, times(2)).pendientes(eq(200), any());
        v.pasada(AHORA_T.plusSeconds(61 + 121));
        verify(dao, times(3)).pendientes(eq(200), any());
    }

    /** n2: una pasada con la cola vacia tambien olvida la pausa acumulada; un 429 suelto de dias despues pausa 1 min, no 30. */
    @Test void unaPasadaConLaColaVaciaOlvidaLaPausaAcumulada() throws Exception {
        List<EstadoLinea> una = List.of(linea(7, "6606", 1, "", false, IMEI, null));
        when(dao.pendientes(eq(200), any())).thenReturn(una, una, una, List.of(), una, una);
        when(sheets.leerUltimas(any(), any(), any(), anyInt())).thenThrow(new IOException("Google Sheets respondió 503"));
        Volcador v = volcador(true);

        v.pasada(AHORA_T);                        // pausa 1 min
        v.pasada(AHORA_T.plusSeconds(61));        // pausa 2 min
        v.pasada(AHORA_T.plusSeconds(182));       // pausa 4 min
        v.pasada(AHORA_T.plusSeconds(423));       // cola vacia: se olvida
        v.pasada(AHORA_T.plusSeconds(424));       // un 503 suelto: pausa 1 min
        v.pasada(AHORA_T.plusSeconds(485));
        verify(dao, times(6)).pendientes(eq(200), any());
    }

    /** I5: un 400 en el lote (una celda mala) no frena a las demas: se reintenta linea a linea y solo falla la mala. */
    @Test void un400EnElLoteSeReintentaLineaALinea() throws Exception {
        EstadoLinea buena = linea(7, "6606", 1, "", false, IMEI, null);
        EstadoLinea mala = linea(8, "6607", 1, "", false, IMEI2, null);
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(buena, mala));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        List<PlanVolcado.Celda> celdaBuena = List.of(new PlanVolcado.Celda(2, "L", IMEI, null));
        List<PlanVolcado.Celda> celdaMala = List.of(new PlanVolcado.Celda(3, "L", IMEI2, null));
        leer(tabla(fila(2, "6606", SKU, "", "", ""), fila(3, "6607", SKU, "", "", "")),
                tabla(fila(2, "6606", SKU, 359000000000009L, "", ""), fila(3, "6607", SKU, "", "", "")));
        doThrow(new IOException("Google Sheets respondió 400")).when(hoja).escribir(HOJA, 55, List.of(celdaBuena.get(0), celdaMala.get(0)));
        doThrow(new IOException("Google Sheets respondió 400")).when(hoja).escribir(HOJA, 55, celdaMala);
        Volcador v = volcador(true);

        v.pasada(AHORA_T);

        verify(hoja).escribir(HOJA, 55, celdaBuena);
        verify(dao).volcada(7, IMEI, false, IMEI, null);
        verify(dao).fallo(8, "Google Sheets respondió 400", AHORA_T);
        verify(dao, never()).fallo(eq(7), any(), any());
    }

    /** C1: el volcador nunca pone en una fila un IMEI que ya esta en otra del pedido. */
    @Test void unImeiQueYaEstaEnOtraFilaNoSeEscribeYEsFallo() throws Exception {
        when(dao.pendientes(eq(200), any())).thenReturn(List.of(linea(8, "6606", 2, "", false, IMEI, null)));
        when(hoja.idPestana(HOJA, PESTANA)).thenReturn(55);
        leer(tabla(fila(2, "6606", SKU, IMEI, "", ""), fila(3, "6606", SKU, "", "", "")));

        volcador(true).pasada(AHORA_T);

        verify(hoja, never()).escribir(any(), anyInt(), anyList());
        verify(dao).fallo(8, Volcador.MSG_IMEI_EN_OTRA_FILA, AHORA_T);
    }

    /** I1: con la lectura del Simulador en marcha (tiene el cerrojo), el volcador no hace nada y lo intenta en la pasada siguiente. */
    @Test void conLaLecturaEnMarchaNoHaceNada() throws Exception {
        java.util.concurrent.CountDownLatch dentro = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch salir = new java.util.concurrent.CountDownLatch(1);
        Thread lectura = new Thread(() -> cerrojo.con(() -> {
            dentro.countDown();
            try {
                salir.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        lectura.start();
        try {
            assertTrue(dentro.await(5, java.util.concurrent.TimeUnit.SECONDS));
            volcador(true).pasada(AHORA_T);
            verifyNoInteractions(dao, sheets, hoja);
        } finally {
            salir.countDown();
            lectura.join(5000);
        }
    }
}
