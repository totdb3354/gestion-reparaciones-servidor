package com.reparaciones.servidor.estadisticas;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;

/** Estadísticas › Rendimiento (spec §6.1). Solo ADMIN, comprobado aquí (spec D3). */
@RestController
@RequestMapping("/api/estadisticas")
@PreAuthorize("hasRole('ADMIN')")
public class EstadisticasController {

    static final String MSG_DIA = "Ese día no está entre los últimos días con trabajo.";
    static final String MSG_PERIODO = "Ese periodo no existe.";

    private final EstadisticasService servicio;

    public EstadisticasController(EstadisticasService servicio) { this.servicio = servicio; }

    private static void agrupacionValida(String a) {
        if (!a.equals("semana") && !a.equals("bloque") && !a.equals("mes"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Agrupación desconocida: " + a);
    }

    @GetMapping("/periodos")
    public Vistas.Periodos periodos() { return Vistas.periodos(servicio.foto()); }

    @GetMapping("/dia")
    @ApiResponses({@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "404", content = @Content)})
    public Vistas.Dia dia(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fecha) {
        Foto f = servicio.foto();
        return Vistas.dia(f, fecha == null ? f.hoy() : fecha)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_DIA));
    }

    @GetMapping("/equipo")
    @ApiResponses({@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400", content = @Content),
            @ApiResponse(responseCode = "404", content = @Content)})
    public Vistas.Equipo equipo(@RequestParam String periodo, @RequestParam(defaultValue = "semana") String agrupacion) {
        agrupacionValida(agrupacion);
        return Vistas.equipo(servicio.foto(), periodo, agrupacion)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_PERIODO));
    }

    @GetMapping("/productividad")
    @ApiResponses({@ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "400", content = @Content),
            @ApiResponse(responseCode = "404", content = @Content)})
    public Vistas.Productividad productividad(@RequestParam String periodo, @RequestParam(defaultValue = "semana") String agrupacion) {
        agrupacionValida(agrupacion);
        return Vistas.productividad(servicio.foto(), periodo, agrupacion)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_PERIODO));
    }

    @GetMapping("/metodo")
    public Vistas.Metodo metodo() { return Vistas.metodo(servicio.foto()); }
}
