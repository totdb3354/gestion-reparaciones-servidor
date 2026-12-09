package com.reparaciones.servidor.posventa;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Posventa › Incidencias, etapa 1 (spec 2026-12-09 §7): solo lectura, solo LOGISTICA (el ADMIN la incluye). */
@RestController
@RequestMapping("/api/incidencias")
@PreAuthorize("hasRole('LOGISTICA')")
public class IncidenciasController {

    static final String MSG_NO_EXISTE = "Esa incidencia no existe.";
    private final IncidenciasService servicio;

    public IncidenciasController(IncidenciasService servicio) { this.servicio = servicio; }

    @GetMapping public VistasIncidencias.Lista lista() { return servicio.lista(); }

    @GetMapping("/{id:\\d+}")
    public VistasIncidencias.Ficha ficha(@PathVariable int id) {
        return servicio.ficha(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NO_EXISTE));
    }

    @GetMapping("/contador") public VistasIncidencias.Contador contador() { return servicio.contador(); }
    @GetMapping("/importaciones") public VistasIncidencias.Importaciones importaciones() { return servicio.importaciones(); }
    @GetMapping("/imeis-abiertos") public List<VistasIncidencias.ImeiAbierto> imeisAbiertos() { return servicio.imeisAbiertos(); }
}
