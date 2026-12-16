package com.reparaciones.servidor.pedidos;

import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FilasControllerTest {

    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final LocalDateTime AHORA = LocalDateTime.of(2026, 11, 10, 10, 0);
    private static final String IMEI = "350000000000001";
    private final VistaFilas vista = mock(VistaFilas.class);
    private final FilasDAO dao = mock(FilasDAO.class);
    private final FilasController controller = new FilasController(vista, dao, new RegistroIdempotencia(),
            Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID));
    private final UsuarioPrincipal super_ = new UsuarioPrincipal(7, "super", "", "SUPERTECNICO", 3);

    private static FilaPedido fila(String origen, LocalDateTime cerradaEn) {
        return new FilaPedido(5, LocalDate.of(2026, 11, 5), "AMZ", "i13128AzulA", null, "402-0000000-0000005",
                LocalDate.of(2026, 11, 4), origen, Canal.AMAZON, 1, cerradaEn);
    }

    private static FilaVista vistaDe(String imei) {
        return new FilaVista(5, LocalDate.of(2026, 11, 5), "AMZ", "i13128AzulA", imei, "402-0000000-0000005",
                LocalDate.of(2026, 11, 4), "PENDIENTE", true, null, null, null, null, false, "OK", null, "i13128AzulA", "Listos", "AMAZON");
    }

    private static int estado(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run).getStatusCode().value();
    }

    // ---------------------------------------------------------------- GET /filas

    @Test void buscarConUnSoloCaracterEs400() {
        assertEquals(400, estado(() -> controller.filas(null, null, "a", "pedidos")));
        assertEquals(400, estado(() -> controller.filas(null, null, "  a ", "pedidos")));
        verifyNoInteractions(vista);
    }

    @Test void buscarSeRecortaYSinBuscarPasaElPeriodo() {
        ListaFilas vacia = new ListaFilas(List.of(), false);
        when(vista.filas(any(), any(), any(), anyBoolean())).thenReturn(vacia);

        assertSame(vacia, controller.filas(null, null, "  amz ", "pedidos"));
        verify(vista).filas(null, null, "amz", false);

        controller.filas(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1), "   ", "pedidos");
        verify(vista).filas(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 1), "", false);
    }

    @Test void laVistaSimuladorPideSoloEsasFilas() {
        ListaFilas vacia = new ListaFilas(List.of(), false);
        when(vista.filas(any(), any(), any(), anyBoolean())).thenReturn(vacia);
        assertSame(vacia, controller.filas(null, null, null, "simulador"));
        verify(vista).filas(null, null, "", true);
    }

    @Test void unaVistaDesconocidaEs400() {
        assertEquals(400, estado(() -> controller.filas(null, null, null, "otra")));
        verifyNoInteractions(vista);
    }

    @Test void ponerImeiEnUnaLineaDelSimuladorEs409() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SIMULADOR", null)));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> controller.ponerImei(5, new PeticionImei(IMEI), super_, null));
        assertEquals(409, e.getStatusCode().value());
        assertEquals("Esta línea es del Simulador: el IMEI se teclea allí", e.getReason());
        verify(dao, never()).ponerImei(anyInt(), any(), any(), any(), any());
    }

    @Test void marcaFaltaEnviarYValidacionEnUnaLineaDelSimuladorTambienSon409() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SIMULADOR", null)));
        assertEquals(409, estado(() -> controller.ponerMarca(5, new PeticionMarca("CANCELADO", null, null), super_, null)));
        assertEquals(409, estado(() -> controller.ponerFaltaEnviar(5, new PeticionFaltaEnviar(true), super_, null)));
        assertEquals(409, estado(() -> controller.ponerValidacion(5, new PeticionValidacion(true, null), super_, null)));
        verify(dao, never()).ponerMarca(anyInt(), any(), any(), any(), any(), any());
    }

    // ---------------------------------------------------------------- fase 2 del Simulador

    private static FilaPedido filaSimulador7() {
        return new FilaPedido(7, LocalDate.of(2026, 11, 5), "SIM", "i13128AzulA", null, "6605",
                LocalDate.of(2026, 11, 4), "SIMULADOR", Canal.AMAZON, 1, null);
    }

    @Test void conFase2SePuedePonerElImeiDeUnaFilaDelSimuladorYSeAvisaAVentas() {
        ParticipanteSimulador participante = mock(ParticipanteSimulador.class);
        when(participante.fase2()).thenReturn(true);
        when(participante.seguidas(List.of(7))).thenReturn(Set.of(7));
        FilasController conFase2 = new FilasController(vista, dao, new RegistroIdempotencia(),
                Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID), participante);
        UsuarioPrincipal logistica = new UsuarioPrincipal(1, "admin", "", "ADMIN", null);
        when(dao.porId(7)).thenReturn(Optional.of(filaSimulador7()));
        when(dao.ponerImei(7, IMEI, null, 1, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        FilaVista v = vistaDe(IMEI);
        when(vista.fila(7)).thenReturn(Optional.of(v));

        assertSame(v, conFase2.ponerImei(7, new PeticionImei(IMEI), logistica, null));
        verify(participante).imeiPuesto(7, IMEI, 1, AHORA);
    }

    @Test void conFase2QuitarElImeiDeUnaFilaDelSimuladorTambienAvisa() {
        ParticipanteSimulador participante = mock(ParticipanteSimulador.class);
        when(participante.fase2()).thenReturn(true);
        when(participante.seguidas(List.of(7))).thenReturn(Set.of(7));
        FilasController conFase2 = new FilasController(vista, dao, new RegistroIdempotencia(),
                Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID), participante);
        when(dao.porId(7)).thenReturn(Optional.of(filaSimulador7()));
        when(dao.ponerImei(7, null, null, 7, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        when(vista.fila(7)).thenReturn(Optional.of(vistaDe(null)));

        conFase2.ponerImei(7, new PeticionImei(""), super_, null);
        verify(participante).imeiPuesto(7, null, 7, AHORA);
    }

    @Test void conFase2UnaFilaDeShippyProNoAvisaAVentas() {
        ParticipanteSimulador participante = mock(ParticipanteSimulador.class);
        when(participante.fase2()).thenReturn(true);
        when(participante.seguidas(List.of(7))).thenReturn(Set.of(7));
        FilasController conFase2 = new FilasController(vista, dao, new RegistroIdempotencia(),
                Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID), participante);
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(5, IMEI, null, 7, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        when(vista.fila(5)).thenReturn(Optional.of(vistaDe(IMEI)));

        conFase2.ponerImei(5, new PeticionImei(IMEI), super_, null);
        verify(participante, never()).imeiPuesto(anyInt(), any(), any(), any());
    }

    @Test void conFase2LaMarcaYLaValidacionDeUnaFilaDelSimuladorPasan() {
        ParticipanteSimulador participante = mock(ParticipanteSimulador.class);
        when(participante.fase2()).thenReturn(true);
        when(participante.seguidas(List.of(7))).thenReturn(Set.of(7));
        FilasController conFase2 = new FilasController(vista, dao, new RegistroIdempotencia(),
                Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID), participante);
        when(dao.porId(7)).thenReturn(Optional.of(filaSimulador7()));
        when(dao.ponerMarca(7, "EN_REVISION", null, null, 7, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        when(dao.ponerValidacion(7, false, null, null, null, 7, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        when(vista.fila(7)).thenReturn(Optional.of(vistaDe(null)));

        conFase2.ponerMarca(7, new PeticionMarca("EN_REVISION", null, null), super_, null);
        conFase2.ponerValidacion(7, new PeticionValidacion(false, null), super_, null);
        verify(dao).ponerMarca(7, "EN_REVISION", null, null, 7, AHORA);
        verify(dao).ponerValidacion(7, false, null, null, null, 7, AHORA);
        // «Falta por enviar» sigue siendo solo de ShippyPro.
        assertEquals(409, estado(() -> conFase2.ponerFaltaEnviar(7, new PeticionFaltaEnviar(true), super_, null)));
    }

    @Test void conFase2UnaFilaDelSimuladorQueNoSigueElErpEs409() {
        ParticipanteSimulador participante = mock(ParticipanteSimulador.class);
        when(participante.fase2()).thenReturn(true);
        when(participante.seguidas(List.of(7))).thenReturn(Set.of());
        FilasController conFase2 = new FilasController(vista, dao, new RegistroIdempotencia(),
                Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID), participante);
        when(dao.porId(7)).thenReturn(Optional.of(filaSimulador7()));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> conFase2.ponerImei(7, new PeticionImei(IMEI), super_, null));
        assertEquals(409, e.getStatusCode().value());
        assertEquals("Esta línea del Simulador no la sigue el ERP: cámbiala en la hoja", e.getReason());
        assertEquals(FilasController.MSG_SIMULADOR_NO_SEGUIDA, reason(() -> conFase2.ponerMarca(7, new PeticionMarca("CANCELADO", null, null), super_, null)));
        assertEquals(FilasController.MSG_SIMULADOR_NO_SEGUIDA, reason(() -> conFase2.ponerValidacion(7, new PeticionValidacion(true, null), super_, null)));
        verify(dao, never()).ponerImei(anyInt(), any(), any(), any(), any());
        verify(dao, never()).ponerMarca(anyInt(), any(), any(), any(), any(), any());
        verify(dao, never()).ponerValidacion(anyInt(), anyBoolean(), any(), any(), any(), any(), any());
        verify(participante, never()).imeiPuesto(anyInt(), any(), any(), any());
    }

    @Test void conFase2SiVentasFallaAlApuntarElImeiSeRelanza() {
        ParticipanteSimulador participante = mock(ParticipanteSimulador.class);
        when(participante.fase2()).thenReturn(true);
        when(participante.seguidas(List.of(7))).thenReturn(Set.of(7));
        FilasController conFase2 = new FilasController(vista, dao, new RegistroIdempotencia(),
                Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID), participante);
        when(dao.porId(7)).thenReturn(Optional.of(filaSimulador7()));
        when(dao.ponerImei(7, IMEI, null, 7, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        doThrow(new IllegalStateException("x")).when(participante).imeiPuesto(7, IMEI, 7, AHORA);
        assertThrows(IllegalStateException.class, () -> conFase2.ponerImei(7, new PeticionImei(IMEI), super_, null));
    }

    private static String reason(Runnable r) {
        return assertThrows(ResponseStatusException.class, r::run).getReason();
    }

    @Test void sinFase2SigueEl409() {
        ParticipanteSimulador participante = mock(ParticipanteSimulador.class);
        when(participante.fase2()).thenReturn(false);
        FilasController sinFase2 = new FilasController(vista, dao, new RegistroIdempotencia(),
                Clock.fixed(AHORA.atZone(MADRID).toInstant(), MADRID), participante);
        when(dao.porId(7)).thenReturn(Optional.of(filaSimulador7()));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> sinFase2.ponerImei(7, new PeticionImei(IMEI), super_, null));
        assertEquals(409, e.getStatusCode().value());
        assertEquals(FilasController.MSG_SIMULADOR, e.getReason());
        assertEquals(409, estado(() -> sinFase2.ponerMarca(7, new PeticionMarca("CANCELADO", null, null), super_, null)));
        assertEquals(409, estado(() -> sinFase2.ponerValidacion(7, new PeticionValidacion(true, null), super_, null)));
        verify(dao, never()).ponerImei(anyInt(), any(), any(), any(), any());
        verify(dao, never()).ponerMarca(anyInt(), any(), any(), any(), any(), any());
        verify(participante, never()).imeiPuesto(anyInt(), any(), any(), any());
    }

    // ---------------------------------------------------------------- recomendados

    @Test void recomendadosDeUnaFilaInexistenteEs404() {
        when(vista.recomendados(99)).thenReturn(Optional.empty());
        assertEquals(404, estado(() -> controller.recomendados(99)));
    }

    @Test void recomendadosDevuelveLosCandidatos() {
        List<Recomendador.Candidato> c = List.of(new Recomendador.Candidato(IMEI, "i13128AzulA", "Listos", 1));
        when(vista.recomendados(5)).thenReturn(Optional.of(c));
        assertEquals(c, controller.recomendados(5));
    }

    // ---------------------------------------------------------------- cambios

    @Test void cambiosDeUnaFilaQueNoExisteEs404() {
        when(dao.porId(99)).thenReturn(Optional.empty());
        assertEquals(404, estado(() -> controller.cambios(99)));
        verify(dao, never()).cambiosDeFila(anyInt());
    }

    @Test void cambiosDeUnaFilaDelHistoricoEsVaciaSinConsultarCambios() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("HISTORICO", AHORA.minusDays(30))));
        assertEquals(List.of(), controller.cambios(5));
        verify(dao, never()).cambiosDeFila(anyInt());
    }

    @Test void cambiosDeUnaFilaDeShippyProLosDaElDao() {
        List<CambioImei> c = List.of(new CambioImei("super", AHORA, IMEI, null), new CambioImei(null, AHORA.minusDays(1), null, IMEI));
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.cambiosDeFila(5)).thenReturn(c);
        assertEquals(c, controller.cambios(5));
    }

    // ---------------------------------------------------------------- PUT /filas/{id}/imei

    @Test void imeiAnteriorSeLlevaAlDaoYUnaFilaCambiadaEs409SinElImeiAjeno() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(5, IMEI, "", 7, AHORA)).thenReturn(FilasDAO.Resultado.CAMBIADA);
        org.springframework.web.server.ResponseStatusException e = org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.web.server.ResponseStatusException.class,
                () -> controller.ponerImei(5, new PeticionImei(IMEI, ""), super_, null));
        assertEquals(409, e.getStatusCode().value());
        assertEquals(FilasController.MSG_CAMBIADO, e.getReason());
        assertFalse(e.getReason().contains(IMEI));
    }

    @Test void unImeiDuplicadoEs409ConElTextoDelPedidoYUnReintentoConLaMismaClaveVuelveAdar409() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(5, IMEI, null, 7, AHORA)).thenThrow(
                new ImeiDuplicadoException("0099-1110004-0000004", LocalDate.of(2026, 11, 17), Canal.AMAZON, false));
        for (int i = 0; i < 2; i++) {
            ResponseStatusException e = assertThrows(ResponseStatusException.class,
                    () -> controller.ponerImei(5, new PeticionImei(IMEI, null), super_, "clave-dup"));
            assertEquals(409, e.getStatusCode().value());
            assertEquals("Este IMEI ya está en el pedido 0099-1110004-0000004 (fila del 17/11)", e.getReason());
        }
        verify(dao, times(2)).ponerImei(5, IMEI, null, 7, AHORA);
    }

    @Test void unImeiDuplicadoSinAsociarEnStockroomDiceFnsk() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(5, IMEI, null, 7, AHORA)).thenThrow(
                new ImeiDuplicadoException("FNSK1", LocalDate.of(2026, 11, 17), Canal.AMAZON_STOCKROOM, true));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> controller.ponerImei(5, new PeticionImei(IMEI, null), super_, null));
        assertEquals(409, e.getStatusCode().value());
        assertEquals("Este IMEI ya está en una fila de FNSK del 17/11 sin asociar", e.getReason());
    }

    @Test void imeiAnteriorMalFormadoEs400() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        assertEquals(400, estado(() -> controller.ponerImei(5, new PeticionImei(IMEI, "123"), super_, null)));
        verify(dao, never()).ponerImei(anyInt(), any(), any(), any(), any());
    }

    @Test void reintentoConLaMismaClaveYElMismoImeiAnteriorNoVuelveAEscribir() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(anyInt(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);
        when(vista.fila(5)).thenReturn(Optional.of(mock(FilaVista.class)));
        controller.ponerImei(5, new PeticionImei(IMEI, " "), super_, "clave-ant");
        controller.ponerImei(5, new PeticionImei(IMEI, ""), super_, "clave-ant");
        verify(dao, times(1)).ponerImei(5, IMEI, "", 7, AHORA);
    }

    // 1.5.2: la persona manda; la reserva de ese IMEI en otra fila se suelta al momento.

    @Test void ponerUnImeiSueltaAlMomentoSuReservaEnOtrasFilasConElUsuarioYDevuelveLaFila() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(5, IMEI, null, 7, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        FilaVista v = vistaDe(IMEI);
        when(vista.fila(5)).thenReturn(Optional.of(v));
        assertSame(v, controller.ponerImei(5, new PeticionImei(IMEI, null), super_, null));
        var orden = inOrder(dao, vista);
        orden.verify(dao).ponerImei(5, IMEI, null, 7, AHORA);
        orden.verify(dao).soltarReservasPorPuesto(5, IMEI, 7, AHORA);
        orden.verify(vista).fila(5);
    }

    @Test void quitarElImeiNoSueltaReservas() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(5, null, null, 7, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        when(vista.fila(5)).thenReturn(Optional.of(vistaDe(null)));
        controller.ponerImei(5, new PeticionImei("  ", null), super_, null);
        verify(dao, never()).soltarReservasPorPuesto(anyInt(), any(), any(), any());
    }

    @Test void sinGuardarElImeiNoSeSueltanReservas() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(5, IMEI, "", 7, AHORA)).thenReturn(FilasDAO.Resultado.CAMBIADA);
        assertEquals(409, estado(() -> controller.ponerImei(5, new PeticionImei(IMEI, ""), super_, null)));
        when(dao.ponerImei(5, IMEI, null, 7, AHORA)).thenThrow(
                new ImeiDuplicadoException("0099-1110004-0000004", LocalDate.of(2026, 11, 17), Canal.AMAZON, false));
        assertEquals(409, estado(() -> controller.ponerImei(5, new PeticionImei(IMEI, null), super_, null)));
        verify(dao, never()).soltarReservasPorPuesto(anyInt(), any(), any(), any());
    }

    @Test void siSoltarLaReservaFallaElImeiQuedaPuestoYSeDevuelveLaFila() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(5, IMEI, null, 7, AHORA)).thenReturn(FilasDAO.Resultado.PUESTO);
        when(dao.soltarReservasPorPuesto(5, IMEI, 7, AHORA)).thenThrow(new org.springframework.dao.CannotAcquireLockException("bloqueo"));
        FilaVista v = vistaDe(IMEI);
        when(vista.fila(5)).thenReturn(Optional.of(v));
        assertSame(v, controller.ponerImei(5, new PeticionImei(IMEI, null), super_, null));
    }

    @Test void sinImeiAnteriorNoSeComprueba() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(anyInt(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);
        when(vista.fila(5)).thenReturn(Optional.of(mock(FilaVista.class)));
        controller.ponerImei(5, new PeticionImei(IMEI, null), super_, null);
        verify(dao).ponerImei(5, IMEI, null, 7, AHORA);
    }

    @Test void unImeiQueNoSon15CifrasEs400SinTocarNada() {
        for (String malo : List.of("123", "35000000000000A", "3500000000000011", "3500 0000 0000 01"))
            assertEquals(400, estado(() -> controller.ponerImei(5, new PeticionImei(malo), super_, null)), malo);
        verify(dao, never()).ponerImei(anyInt(), any(), any(), any(), any());
    }

    @Test void unaFilaQueNoExisteEs404() {
        when(dao.porId(5)).thenReturn(Optional.empty());
        assertEquals(404, estado(() -> controller.ponerImei(5, new PeticionImei(IMEI), super_, null)));
        verify(dao, never()).ponerImei(anyInt(), any(), any(), any(), any());
    }

    @Test void unaFilaDelHistoricoEs409() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("HISTORICO", AHORA.minusDays(30))));
        ResponseStatusException e = assertThrows(ResponseStatusException.class,
                () -> controller.ponerImei(5, new PeticionImei(IMEI), super_, null));
        assertEquals(409, e.getStatusCode().value());
        assertEquals("La fila es del histórico y no se edita", e.getReason());
        verify(dao, never()).ponerImei(anyInt(), any(), any(), any(), any());
    }

    @Test void unaFilaDeShippyProCerradaOEnviadaSiSeEdita() {
        when(vista.fila(5)).thenReturn(Optional.of(vistaDe(IMEI)));
        when(dao.ponerImei(anyInt(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", AHORA.minusDays(1))));
        controller.ponerImei(5, new PeticionImei(IMEI), super_, null);
        when(dao.porId(5)).thenReturn(Optional.of(new FilaPedido(5, LocalDate.of(2026, 11, 5), "AMZ", "i13128AzulA", null,
                "402-0000000-0000005", LocalDate.of(2026, 11, 4), "SHIPPYPRO", Canal.AMAZON, 1, AHORA.minusDays(1),
                AHORA.minusDays(2), "UPSv2", "1Z0000000000000001")));
        controller.ponerImei(5, new PeticionImei(IMEI), super_, null);
        verify(dao, times(2)).ponerImei(5, IMEI, null, 7, AHORA);
    }

    @Test void siElDaoDiceCerradaTrasLaComprobacionEs409YSiNoExisteEs404() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(dao.ponerImei(anyInt(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.CERRADA);
        assertEquals(409, estado(() -> controller.ponerImei(5, new PeticionImei(IMEI), super_, null)));
        when(dao.ponerImei(anyInt(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.NO_EXISTE);
        assertEquals(404, estado(() -> controller.ponerImei(5, new PeticionImei(IMEI), super_, null)));
        verify(vista, never()).fila(anyInt());
    }

    @Test void ponerUnImeiLoRegistraConElUsuarioYDevuelveLaFilaReleida() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        FilaVista releida = vistaDe(IMEI);
        when(vista.fila(5)).thenReturn(Optional.of(releida));
        when(dao.ponerImei(anyInt(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);

        FilaVista r = controller.ponerImei(5, new PeticionImei(" " + IMEI + " "), super_, null);

        assertSame(releida, r);
        verify(dao).ponerImei(5, IMEI, null, 7, AHORA);
    }

    @Test void nuloOEnBlancoQuitaElImei() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(vista.fila(5)).thenReturn(Optional.of(vistaDe(null)));
        when(dao.ponerImei(anyInt(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);

        controller.ponerImei(5, new PeticionImei(null), super_, null);
        controller.ponerImei(5, new PeticionImei("   "), super_, null);

        verify(dao, times(2)).ponerImei(5, null, null, 7, AHORA);
    }

    @Test void elReintentoConLaMismaClaveNoRepiteLaEscritura() {
        when(dao.porId(5)).thenReturn(Optional.of(fila("SHIPPYPRO", null)));
        when(vista.fila(5)).thenReturn(Optional.of(vistaDe(IMEI)));
        when(dao.ponerImei(anyInt(), any(), any(), any(), any())).thenReturn(FilasDAO.Resultado.PUESTO);

        FilaVista primera = controller.ponerImei(5, new PeticionImei(IMEI), super_, "clave-1");
        FilaVista segunda = controller.ponerImei(5, new PeticionImei(IMEI), super_, "clave-1");

        assertSame(primera, segunda);
        verify(dao, times(1)).ponerImei(5, IMEI, null, 7, AHORA);
    }

    // ---------------------------------------------------------------- fuentes

    @Test void lasFuentesSonLasDeLaVista() {
        List<FuenteVista> f = List.of(new FuenteVista("SHIPPYPRO", null, null, 0, null, null, "SIN_DATOS", null));
        when(vista.fuentes()).thenReturn(f);
        assertSame(f, controller.fuentes());
    }
}
