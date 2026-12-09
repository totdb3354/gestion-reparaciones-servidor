package com.reparaciones.servidor.posventa;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** El espejo traducido, listo para insertar (spec 2026-12-09 §4). */
public final class Espejo {
    private Espejo() {}

    public record Incidencia(int idInc, String numero, String caja, LocalDateTime creada, boolean fechaAprox, String aviso,
            String cliente, String pedido, LocalDate compra, String sku, String modelo, String imei, String imeiNuevo,
            String motivoTexto, String estado, LocalDateTime estadoDesde, boolean atascada, boolean archivo,
            String comoLlega, String recogidaNum, String seguimientoLlegada, LocalDateTime llegada, String llegadaQuien,
            Integer llegadaIdUsu, boolean llegaCaja, boolean llegaComplementos, Integer reparadorIdTec, Integer reparadorIdExt,
            String reparadorTexto, String solucion, String solucionMotivo, BigDecimal presupuesto, Boolean acepta,
            String diagnosticoTexto, String vueltaTransportista, String vueltaSeguimiento, LocalDate vueltaFecha,
            String vueltaJunto, String cierreMotivo, String docTipo, String docNum, String telefono, String email,
            String direccion, Integer webCasoId, String webEnvio, Integer webClienteId, String webEmail, String webTelefono,
            String webRecogida, String webSeguimiento, String excelEstado, String excelTecnicos, String excelCheckImei,
            String excelRecepcion, int version) {}

    public record Motivo(int idInc, String tipo, String clave, int orden) {}
    public record Tecnico(int idInc, int orden, Integer idTec, Integer idExt, String nombre) {}
    public record Nota(int idInc, LocalDateTime fecha, String quien, Integer idUsu, String texto) {}
    public record Historial(Integer idInc, LocalDateTime fecha, String quien, Integer idUsu, String campo, String antes, String despues) {}
    public record Foto(int idInc, String archivo, boolean pendiente) {}
    public record NoTraducido(String tipo, String valor, int cuantas, String ejemplo) {}

    public record Completo(List<Incidencia> incidencias, List<Motivo> motivos, List<Tecnico> tecnicos, List<Nota> notas,
            List<Historial> historial, List<Foto> fotos, List<String> motivosAnadidos, List<NoTraducido> noTraducido,
            Map<String, Integer> porEstado, boolean modoPrueba) {}
}
