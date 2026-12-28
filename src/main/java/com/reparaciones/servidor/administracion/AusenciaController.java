package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.controller.ValidacionUsuarios;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.Rol;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Días que no viene un técnico en Gestión › Usuarios › ⏱ (spec 2026-12-17-carga-por-puntos §17). ADMIN y RENDIMIENTO.
 * El GET trae lo que pinta el calendario de un rango; el PUT marca y quita días, solo lo que cambia, con su Log
 * ({@code AUSENCIA}). Si toca un día pasado, rehace el mes: cambia las jornadas (spec §7).
 */
@RestController
@RequestMapping("/api/usuarios/{idUsu}/ausencias")
@PreAuthorize("hasAnyRole('ADMIN','RENDIMIENTO')")
public class AusenciaController {

    private static final Logger log = LoggerFactory.getLogger(AusenciaController.class);
    static final String MSG_NO_TECNICO = "Solo los técnicos tienen días que no viene.";
    static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("H:mm");
    static final int DIAS_ATRAS_TRAMOS = 90, MAX_DIAS_RANGO = 62, MAX_DIAS_CAMBIO = 366;

    private final UsuariosDAO usuariosDao;
    private final HorarioDAO horarioDao;
    private final AusenciaDAO ausenciaDao;
    private final CalendarioLaboral calendario;
    private final LogDAO logDao;
    private final RendimientoService rendimiento;

    public AusenciaController(UsuariosDAO usuariosDao, HorarioDAO horarioDao, AusenciaDAO ausenciaDao,
                              CalendarioLaboral calendario, LogDAO logDao, RendimientoService rendimiento) {
        this.usuariosDao = usuariosDao;
        this.horarioDao = horarioDao;
        this.ausenciaDao = ausenciaDao;
        this.calendario = calendario;
        this.logDao = logDao;
        this.rendimiento = rendimiento;
    }

    @GetMapping
    @ApiResponses({ @ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "404", content = @Content),
            @ApiResponse(responseCode = "409", content = @Content), @ApiResponse(responseCode = "422", content = @Content) })
    public Ausencias.Calendario leer(@PathVariable int idUsu,
                                     @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
                                     @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta) {
        if (hasta.isBefore(desde) || desde.plusDays(MAX_DIAS_RANGO - 1).isBefore(hasta)) throw regla("Rango de 1 a 62 días.");
        int idTec = tecnico(exigir(idUsu));
        LocalDate hoy = rendimiento.hoy();
        Set<LocalDate> fest = calendario.festivos();
        Predicate<LocalDate> lab = Ausencias.laborable(horarioDao.periodos(idTec), fest);
        LocalDate ini = min(desde, hoy.minusDays(DIAS_ATRAS_TRAMOS)), fin = max(hasta, hoy.plusDays(MAX_DIAS_CAMBIO));
        Set<LocalDate> marcadas = ausenciaDao.deTecnico(idTec, ini, fin);
        List<LocalDate> enRango = marcadas.stream().filter(d -> !d.isBefore(desde) && !d.isAfter(hasta)).sorted().toList();
        List<Ausencias.Tramo> tramos = Ausencias.tramos(
                marcadas.stream().filter(d -> !d.isBefore(hoy.minusDays(DIAS_ATRAS_TRAMOS))).toList(), lab);
        List<Ausencias.DiaTrabajado> trab = hoy.isBefore(desde) ? List.of()
                : ausenciaDao.trabajados(idTec, desde, min(hasta, hoy)).entrySet().stream()
                        .map(e -> new Ausencias.DiaTrabajado(e.getKey(), e.getValue().format(HM))).toList();
        List<LocalDate> festivos = new ArrayList<>(), sinHorario = new ArrayList<>();
        for (LocalDate d = desde; !d.isAfter(hasta); d = d.plusDays(1)) {
            if (fest.contains(d)) festivos.add(d);
            else if (!lab.test(d)) sinHorario.add(d);
        }
        int desdeHoy = (int) marcadas.stream().filter(d -> !d.isBefore(hoy)).count();
        return new Ausencias.Calendario(enRango, trab, festivos, sinHorario, tramos, desdeHoy);
    }

    @PutMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({ @ApiResponse(responseCode = "204", content = @Content), @ApiResponse(responseCode = "404", content = @Content),
            @ApiResponse(responseCode = "409", content = @Content), @ApiResponse(responseCode = "422", content = @Content) })
    public void cambiar(@PathVariable int idUsu, @RequestBody Ausencias.Cambio c, @AuthenticationPrincipal UsuarioPrincipal principal) {
        UsuariosDAO.Estado e = exigir(idUsu);
        int idTec = tecnico(e);
        // ArrayList y no List.of(): contains(null) en una lista inmutable lanza NullPointerException (un 500).
        List<LocalDate> marcar = c.marcar() == null ? new ArrayList<>() : c.marcar();
        List<LocalDate> quitar = c.quitar() == null ? new ArrayList<>() : c.quitar();
        if (marcar.contains(null) || quitar.contains(null)) throw regla("Falta una fecha.");
        for (LocalDate d : marcar) if (quitar.contains(d)) throw regla("El " + d.format(Ausencias.DM) + " está para marcar y para quitar.");
        LocalDate hoy = rendimiento.hoy();
        List<LocalDate> todas = Stream.concat(marcar.stream(), quitar.stream()).sorted().toList();
        if (todas.isEmpty()) return;
        if (todas.get(0).isBefore(hoy.minusDays(MAX_DIAS_CAMBIO)) || todas.get(todas.size() - 1).isAfter(hoy.plusDays(MAX_DIAS_CAMBIO)))
            throw regla("Solo se puede marcar hasta un año antes o después de hoy.");
        Set<LocalDate> fest = calendario.festivos();
        Predicate<LocalDate> lab = Ausencias.laborable(horarioDao.periodos(idTec), fest);
        List<LocalDate> aMarcar = marcar.stream().distinct().sorted().toList();
        for (LocalDate d : aMarcar) {
            if (fest.contains(d)) throw regla("El " + d.format(Ausencias.DM) + " es festivo.");
            if (!lab.test(d)) throw regla("El " + d.format(Ausencias.DM) + " no trabaja según su horario.");
        }
        if (!aMarcar.isEmpty()) {
            Map<LocalDate, LocalTime> trab = ausenciaDao.trabajados(idTec, aMarcar.get(0), aMarcar.get(aMarcar.size() - 1));
            for (LocalDate d : aMarcar)
                if (trab.containsKey(d)) throw regla("Ya ha registrado una reparación el " + d.format(Ausencias.DM)
                        + " a las " + trab.get(d).format(HM) + ": ese día sí vino.");
        }
        Set<LocalDate> ya = ausenciaDao.deTecnico(idTec, todas.get(0), todas.get(todas.size() - 1));
        List<LocalDate> nuevos = aMarcar.stream().filter(d -> !ya.contains(d)).toList();
        List<LocalDate> quitados = quitar.stream().distinct().filter(ya::contains).sorted().toList();
        if (nuevos.isEmpty() && quitados.isEmpty()) return;
        ausenciaDao.cambiar(idTec, nuevos, quitados, principal.getIdUsu());
        StringJoiner det = new StringJoiner("; ");
        if (!nuevos.isEmpty()) det.add("marcó que " + e.nombre() + " no viene " + Ausencias.texto(Ausencias.tramos(nuevos, lab)));
        if (!quitados.isEmpty()) det.add("quitó que " + e.nombre() + " no viene " + Ausencias.texto(Ausencias.tramos(quitados, lab)));
        logDao.insertar(principal.getIdUsu(), "AUSENCIA", det.toString());
        if (Stream.concat(nuevos.stream(), quitados.stream()).anyMatch(d -> d.isBefore(hoy))) {
            try {
                rendimiento.rehacerMesDesdePeticion(YearMonth.from(hoy));   // un día pasado cambia jornadas (spec §7); también invalida la vista
            } catch (RuntimeException ex) {
                log.warn("Días que no viene: no se pudo rehacer el mes; lo hará la tarea de cada hora", ex);
            }
        }
    }

    /** 404 si la persona no existe, como {@link HorarioController}. */
    private UsuariosDAO.Estado exigir(int idUsu) {
        return usuariosDao.estado(idUsu)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, UsuariosController.MSG_NO_ENCONTRADO));
    }

    /** Su ficha de técnico; 409 si no tiene o ya no tiene el rol Técnico (lo mismo que HorarioController.guardar). */
    private static int tecnico(UsuariosDAO.Estado e) {
        if (e.idTec() == null || !e.marcados().contains(Rol.TECNICO))
            throw new ResponseStatusException(HttpStatus.CONFLICT, MSG_NO_TECNICO);
        return e.idTec();
    }

    private static ResponseStatusException regla(String mensaje) {
        return ValidacionUsuarios.regla(mensaje);
    }

    private static LocalDate min(LocalDate a, LocalDate b) { return a.isBefore(b) ? a : b; }

    private static LocalDate max(LocalDate a, LocalDate b) { return a.isAfter(b) ? a : b; }
}
