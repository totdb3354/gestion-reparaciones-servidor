package com.reparaciones.servidor.service;

import com.reparaciones.servidor.model.CargaTecnicosRespuesta;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;

/** La carga del panel, calculada en un solo sitio para el panel, la barra del técnico y el cierre del día (spec
 *  2026-12-29-progreso-tecnicos §5.1): así las tres cifras son siempre la misma. */
@Service
public class CargaPanelService {

    /** Los datos de un día para todos los técnicos activos. puntos: null si la carga en puntos falló. */
    public record Carga(LocalDate dia, CargaAsignacionesService.Estado estado, List<Tecnico> tecnicos,
                        RendimientoService.CargaHoy puntos) {}

    /** La de hoy, recién calculada. No lanza si fallan los puntos: van a null, como siempre en el panel. */
    public Carga deHoy() {
        throw new UnsupportedOperationException("Task S3");
    }

    /** La de hoy, compartida: vale hasta la siguiente escritura del taller y 10 s como mucho. */
    public Carga compartida() {
        throw new UnsupportedOperationException("Task S3");
    }

    /** La de un día ya acabado, con lo que seguía abierto a medianoche. Si los puntos no se pueden calcular, lanza. */
    public Carga deDiaCerrado(LocalDate dia) {
        throw new UnsupportedOperationException("Task S3");
    }

    /** Olvida la compartida. Se llama en cada escritura del taller, antes del aviso en directo. */
    public void olvidar() {
        throw new UnsupportedOperationException("Task S3");
    }

    /** La respuesta de {@code GET /api/reparaciones/carga-tecnicos}. */
    public CargaTecnicosRespuesta respuesta(Carga c, boolean verPuntos) {
        throw new UnsupportedOperationException("Task S3");
    }
}
