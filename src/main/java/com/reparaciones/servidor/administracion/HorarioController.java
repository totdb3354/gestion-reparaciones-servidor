package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.estadisticas.EstadisticasService;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Horario de un técnico en Gestión › Usuarios (spec 2026-12-15-horario-por-tecnico). ADMIN y, desde la carga por puntos,
 * RENDIMIENTO (spec 2026-12-17-carga-por-puntos §11.4). Periodos con fecha
 * «desde»: guardar con un «desde» que ya existe lo sustituye (por eso no lleva clave de reintento: repetir deja lo mismo).
 * Cada cambio queda en el registro de actividad.
 */
@RestController
@RequestMapping("/api/usuarios/{idUsu}/horario")
@PreAuthorize("hasAnyRole('ADMIN','RENDIMIENTO')")
public class HorarioController {

    /** Cuerpo del PUT: {@code taller = true} = como el taller (los días se ignoran). */
    public record GuardarPeriodoRequest(boolean taller, @Schema(nullable = true) List<DiaHorario> dias) {}

    private final UsuariosDAO usuariosDao;
    private final HorarioDAO horarioDao;
    private final LogDAO logDao;
    private final EstadisticasService estadisticas;

    public HorarioController(UsuariosDAO usuariosDao, HorarioDAO horarioDao, LogDAO logDao,
                             EstadisticasService estadisticas) {
        this.usuariosDao = usuariosDao;
        this.horarioDao = horarioDao;
        this.logDao = logDao;
        this.estadisticas = estadisticas;
    }

    @GetMapping
    @ApiResponses({
        @ApiResponse(responseCode = "200"),
        @ApiResponse(responseCode = "404", content = @Content)
    })
    public List<PeriodoHorario> leer(@PathVariable int idUsu) {
        UsuariosDAO.Estado e = exigir(idUsu);
        return e.idTec() == null ? List.of() : ValidacionHorario.lista(horarioDao.periodos(e.idTec()));
    }

    @PutMapping("/{desde}")
    @ApiResponses({
        @ApiResponse(responseCode = "200"),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content),
        @ApiResponse(responseCode = "422", content = @Content)
    })
    public List<PeriodoHorario> guardar(@PathVariable int idUsu, @PathVariable String desde,
                                        @RequestBody GuardarPeriodoRequest req,
                                        @AuthenticationPrincipal UsuarioPrincipal principal) {
        LocalDate fecha = ValidacionHorario.fecha(desde);
        Map<DayOfWeek, Horario.Franja> dias = req.taller() ? null : ValidacionHorario.dias(req.dias());
        UsuariosDAO.Estado e = exigir(idUsu);
        if (e.idTec() == null || !e.marcados().contains(Rol.TECNICO))
            throw new ResponseStatusException(HttpStatus.CONFLICT, ValidacionHorario.MSG_NO_TECNICO);
        Horario antes = horarioDao.periodos(e.idTec()).en(fecha);
        horarioDao.guardar(e.idTec(), fecha, dias);
        estadisticas.invalidar();
        Horario nuevo = dias == null ? Horario.TALLER : new Horario(dias, true);
        logDao.insertar(principal.getIdUsu(), "CAMBIAR_HORARIO", e.nombre() + ", desde el " + fecha.format(ValidacionHorario.DD_MM_AAAA)
                + ": " + ValidacionHorario.texto(nuevo) + " (antes: " + ValidacionHorario.texto(antes) + ")");
        return ValidacionHorario.lista(horarioDao.periodos(e.idTec()));
    }

    @DeleteMapping("/{desde}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "422", content = @Content)
    })
    public void borrar(@PathVariable int idUsu, @PathVariable String desde,
                       @AuthenticationPrincipal UsuarioPrincipal principal) {
        LocalDate fecha = ValidacionHorario.fecha(desde);
        UsuariosDAO.Estado e = exigir(idUsu);
        if (e.idTec() == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, ValidacionHorario.MSG_SIN_PERIODO);
        Periodos periodos = horarioDao.periodos(e.idTec());
        Periodos.Periodo borrado = periodos.lista().stream().filter(p -> p.desde().equals(fecha)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, ValidacionHorario.MSG_SIN_PERIODO));
        if (!horarioDao.borrar(e.idTec(), fecha))
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ValidacionHorario.MSG_SIN_PERIODO);
        estadisticas.invalidar();
        logDao.insertar(principal.getIdUsu(), "BORRAR_HORARIO", e.nombre() + ": borrado el periodo desde el "
                + fecha.format(ValidacionHorario.DD_MM_AAAA) + " (" + ValidacionHorario.texto(borrado.horario()) + ")");
    }

    private UsuariosDAO.Estado exigir(int idUsu) {
        return usuariosDao.estado(idUsu)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, UsuariosController.MSG_NO_ENCONTRADO));
    }
}
