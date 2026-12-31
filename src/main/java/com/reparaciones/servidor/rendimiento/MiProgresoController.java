package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.security.PropiedadAsignacion;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/** El progreso del técnico del token (spec 2026-12-29-progreso-tecnicos §5.1). Sin parámetros a propósito: nadie puede pedir el de otro. */
@RestController
@RequestMapping("/api/mi-progreso")
@PreAuthorize("hasRole('TECNICO')")
public class MiProgresoController {

    private final MiProgresoService servicio;

    public MiProgresoController(MiProgresoService servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    @ApiResponses({@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "403", content = @Content),
            @ApiResponse(responseCode = "503", content = @Content)})
    public MiProgreso leer(@AuthenticationPrincipal UsuarioPrincipal principal) {
        PropiedadAsignacion.exigirTrabajoPropio(principal);
        return servicio.de(principal.getIdTec());
    }
}
