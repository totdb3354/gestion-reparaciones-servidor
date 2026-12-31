package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.security.UsuarioPrincipal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** Estadísticas › Rendimiento (spec 2026-12-17-carga-por-puntos §11.4): solo RENDIMIENTO (el ADMIN lo tiene). */
@RestController
@RequestMapping("/api/rendimiento")
@PreAuthorize("hasRole('RENDIMIENTO')")
public class RendimientoController {

    private final RendimientoService servicio;
    private final Dias100Service dias100;

    public RendimientoController(RendimientoService servicio, Dias100Service dias100) {
        this.servicio = servicio;
        this.dias100 = dias100;
    }

    /** Pestaña «Días al 100 %» (spec 2026-12-29-progreso-tecnicos §5.2). mes: el del calendario («2026-12»); sin él, el actual. */
    @GetMapping("/dias-100")
    @ApiResponses({@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "422", content = @Content)})
    public Dias100 dias100(@RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") java.time.YearMonth mes) {
        return dias100.vista(mes);
    }

    @GetMapping("/ritmo")
    @ApiResponses({@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "422", content = @Content)})
    public List<VistasRendimiento.RitmoTecnico> ritmo(@RequestParam LocalDate desde, @RequestParam LocalDate hasta,
                                                      @RequestParam(defaultValue = "false") boolean v7) {
        return servicio.ritmo(desde, hasta, v7);
    }

    @GetMapping("/escala-glass")
    @ApiResponses({@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "422", content = @Content)})
    public VistasRendimiento.EscalaGlass escalaGlass(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                                                     @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
                                                     @RequestParam(defaultValue = "false") boolean v7) {
        return servicio.escalaGlass(desde, hasta, v7);
    }

    @GetMapping("/tecnicos")
    public VistaTecnicos tecnicos() {
        return servicio.vistaTecnicos();
    }

    @GetMapping("/puntos-fila")
    public VistasRendimiento.TablaPuntos puntosFila() {
        return servicio.tablaPuntos();
    }

    @PutMapping("/puntos-fila")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({@ApiResponse(responseCode = "204", content = @Content), @ApiResponse(responseCode = "422", content = @Content)})
    public void cambiarPuntos(@RequestBody List<VistasRendimiento.CambioValor> cambios,
                              @AuthenticationPrincipal UsuarioPrincipal principal) {
        servicio.cambiarPuntos(cambios, principal.getIdUsu());
    }

    @GetMapping("/estimacion")
    public List<VistasRendimiento.FilaEstimacionVista> estimacion() {
        return servicio.estimacionVista();
    }

    @PutMapping("/estimacion")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({@ApiResponse(responseCode = "204", content = @Content), @ApiResponse(responseCode = "422", content = @Content)})
    public void cambiarEstimacion(@RequestBody List<VistasRendimiento.CambioValor> cambios,
                                  @AuthenticationPrincipal UsuarioPrincipal principal) {
        servicio.cambiarEstimacion(cambios, principal.getIdUsu());
    }

    @GetMapping("/objetivos")
    public VistasRendimiento.Objetivos objetivos() {
        return servicio.objetivos();
    }

    @PutMapping("/objetivos")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({@ApiResponse(responseCode = "204", content = @Content), @ApiResponse(responseCode = "422", content = @Content)})
    public void cambiarObjetivos(@RequestBody VistasRendimiento.Objetivos o,
                                 @AuthenticationPrincipal UsuarioPrincipal principal) {
        servicio.cambiarObjetivos(o, principal.getIdUsu());
    }

    @PostMapping("/objetivos/previa")
    public List<VistasRendimiento.PreviaObjetivo> previa(@RequestBody VistasRendimiento.Objetivos o) {
        return servicio.previaObjetivos(o);
    }

    @PostMapping("/calculadora")
    public VistasRendimiento.Calculo calculadora(@RequestBody List<String> claves) {
        return servicio.calcular(claves);
    }
}
