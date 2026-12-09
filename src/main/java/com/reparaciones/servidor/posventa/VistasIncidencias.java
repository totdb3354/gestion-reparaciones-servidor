package com.reparaciones.servidor.posventa;

import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Lo que ve la web de Posventa › Incidencias (spec 2026-12-09 §7). Solo lectura. */
public final class VistasIncidencias {

    private VistasIncidencias() {}

    public record EstadoEspejo(boolean activo, @Schema(nullable = true) LocalDateTime fechaDatos,
            @Schema(nullable = true) String ultimoFichero, @Schema(nullable = true) String ultimoResultado,
            @Schema(nullable = true) String ultimoMotivo, @Schema(nullable = true) LocalDateTime ultimoFin,
            boolean faltaCopiaDeHoy, boolean modoPrueba) {}

    public record Resumen(int id, String numero, @Schema(nullable = true) String caja, @Schema(nullable = true) LocalDateTime creada,
            @Schema(nullable = true) String aviso, @Schema(nullable = true) String cliente, int pedidosCliente,
            @Schema(nullable = true) String pedido, @Schema(nullable = true) LocalDate compra, @Schema(nullable = true) String sku,
            @Schema(nullable = true) String modelo, @Schema(nullable = true) String imei, @Schema(nullable = true) String imeiNuevo,
            List<String> motivos, @Schema(nullable = true) String motivoTexto, String estado,
            @Schema(nullable = true) LocalDateTime estadoDesde, @Schema(nullable = true) String comoLlega, boolean atascada,
            boolean llegada, @Schema(nullable = true) String solucion, @Schema(nullable = true) String avisoTarde,
            @Schema(nullable = true) String quienToca, @Schema(nullable = true) Boolean fueraDeGarantia, long dias, long diasEnPaso) {}

    public record Lista(EstadoEspejo espejo, Map<String, String> motivos, List<Resumen> incidencias) {}

    public record Persona(@Schema(nullable = true) String texto, @Schema(nullable = true) Integer idUsu) {}

    /** {@code tipo}: ERP, EXTERNO o TEXTO. */
    public record ReparadorVista(@Schema(nullable = true) String texto, String tipo, @Schema(nullable = true) Integer idTec,
            @Schema(nullable = true) Integer idExt) {}

    public record NotaVista(@Schema(nullable = true) LocalDateTime fecha, Persona quien, String texto) {}

    public record CambioVista(@Schema(nullable = true) LocalDateTime fecha, Persona quien, @Schema(nullable = true) String campo,
            @Schema(nullable = true) String antes, @Schema(nullable = true) String despues) {}

    public record Mini(int id, String numero, @Schema(nullable = true) String modelo, String estado,
            @Schema(nullable = true) LocalDateTime creada, @Schema(nullable = true) String motivoTexto,
            @Schema(nullable = true) String solucion, boolean archivo) {}

    public record NsysVista(@Schema(nullable = true) String estado, @Schema(nullable = true) String ubicacion,
            @Schema(nullable = true) String grado, @Schema(nullable = true) String batch) {}

    public record VentaVista(@Schema(nullable = true) String canal, @Schema(nullable = true) String pedido,
            @Schema(nullable = true) LocalDate fecha, @Schema(nullable = true) String plataforma) {}

    public record TallerVista(String idRep, @Schema(nullable = true) LocalDateTime fechaAsig,
            @Schema(nullable = true) LocalDateTime fechaFin, @Schema(nullable = true) String tecnico) {}

    public record ErpImei(List<NsysVista> nsys, List<NsysVista> nsysNuevo, List<VentaVista> ventas, List<TallerVista> taller) {}

    public record Ficha(Resumen resumen, boolean fechaAprox, @Schema(nullable = true) String recogidaNum,
            @Schema(nullable = true) String seguimientoLlegada, @Schema(nullable = true) LocalDateTime llegada,
            @Schema(nullable = true) Persona llegadaQuien, boolean llegaCaja, boolean llegaComplementos,
            @Schema(nullable = true) ReparadorVista reparador, List<ReparadorVista> tecnicos,
            @Schema(nullable = true) String solucionMotivo, @Schema(nullable = true) BigDecimal presupuesto,
            @Schema(nullable = true) Boolean acepta, @Schema(nullable = true) String diagnosticoTexto, List<String> encontrado,
            @Schema(nullable = true) String vueltaTransportista, @Schema(nullable = true) String vueltaSeguimiento,
            @Schema(nullable = true) LocalDate vueltaFecha, @Schema(nullable = true) String vueltaJunto,
            @Schema(nullable = true) String cierreMotivo, @Schema(nullable = true) String docTipo,
            @Schema(nullable = true) String docNum, @Schema(nullable = true) String telefono, @Schema(nullable = true) String email,
            @Schema(nullable = true) String direccion, @Schema(nullable = true) Integer webCasoId,
            @Schema(nullable = true) String webEnvio, @Schema(nullable = true) String excelEstado,
            @Schema(nullable = true) String excelTecnicos, @Schema(nullable = true) String excelCheckImei,
            @Schema(nullable = true) String excelRecepcion, int fotos, List<NotaVista> notas, List<CambioVista> historial,
            List<Mini> mismaCaja, List<Mini> otrasAbiertas, List<Mini> yaVino, List<Mini> origen, ErpImei erp) {}

    public record Contador(int avisos) {}

    public record ImeiAbierto(String imei, int idInc, String numero, String estado) {}

    public record Importacion(int id, String fichero, LocalDate fechaCopia, @Schema(nullable = true) LocalDateTime inicio,
            @Schema(nullable = true) LocalDateTime fin, String resultado, @Schema(nullable = true) Integer total,
            @Schema(nullable = true) String motivo) {}

    public record NoTraducidoVista(String tipo, String valor, int cuantas, @Schema(nullable = true) String ejemplo) {}

    public record Importaciones(List<Importacion> ultimas, Map<String, Integer> porEstado, List<NoTraducidoVista> noTraducido) {}
}
