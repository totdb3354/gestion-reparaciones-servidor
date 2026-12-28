package com.reparaciones.servidor.administracion;

import com.reparaciones.servidor.controller.ValidacionUsuarios;
import com.reparaciones.servidor.dao.AusenciaDAO;
import com.reparaciones.servidor.dao.HorarioDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.TecnicoDAO;
import com.reparaciones.servidor.model.Tecnico;
import com.reparaciones.servidor.pedidos.CalendarioLaboral;
import com.reparaciones.servidor.rendimiento.RendimientoService;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

/**
 * «Sale hoy a las…» desde el reloj del panel de carga (spec 2026-12-28-salida-del-dia §5). ADMIN y RENDIMIENTO. El GET trae
 * lo que pinta la ventana; el PUT marca una salida (solo hoy o hasta un día) o quita días, solo lo que cambia, con su Log
 * ({@code SALIDA_DIA}). No rehace ningún mes: solo cambia la carga del panel (D1).
 */
@RestController
@RequestMapping("/api/tecnicos/{idTec}/salidas")
@PreAuthorize("hasAnyRole('ADMIN','RENDIMIENTO')")
public class SalidaDiaController {

    static final String MSG_NO_TECNICO = "No existe ese técnico o no está activo.";

    private final TecnicoDAO tecnicoDao;
    private final HorarioDAO horarioDao;
    private final AusenciaDAO ausenciaDao;
    private final CalendarioLaboral calendario;
    private final LogDAO logDao;
    private final RendimientoService rendimiento;

    public SalidaDiaController(TecnicoDAO tecnicoDao, HorarioDAO horarioDao, AusenciaDAO ausenciaDao,
                               CalendarioLaboral calendario, LogDAO logDao, RendimientoService rendimiento) {
        this.tecnicoDao = tecnicoDao;
        this.horarioDao = horarioDao;
        this.ausenciaDao = ausenciaDao;
        this.calendario = calendario;
        this.logDao = logDao;
        this.rendimiento = rendimiento;
    }

    @GetMapping
    @ApiResponses({ @ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "404", content = @Content) })
    public Salidas.Vista leer(@PathVariable int idTec) {
        exigir(idTec);
        return vista(idTec, List.of());
    }

    /** Marca o quita. Las salidas y su línea del Log van juntas, todo o nada. READ COMMITTED porque lee antes de escribir: con el
     *  aislamiento por defecto, MariaDB daría el error 1020 si otra persona cambia la misma fila a la vez. */
    @PutMapping
    @Transactional(isolation = Isolation.READ_COMMITTED)
    @ApiResponses({ @ApiResponse(responseCode = "200"), @ApiResponse(responseCode = "404", content = @Content),
            @ApiResponse(responseCode = "422", content = @Content) })
    public Salidas.Vista cambiar(@PathVariable int idTec, @RequestBody Salidas.Cambio c,
                                 @AuthenticationPrincipal UsuarioPrincipal principal) {
        Tecnico t = exigir(idTec);
        LocalDate hoy = rendimiento.hoy();
        boolean conSalida = c.salida() != null;
        boolean conQuitar = c.quitar() != null && !c.quitar().isEmpty();
        if (!conSalida && !conQuitar) throw regla("Falta la salida o los días a quitar.");
        if (conSalida && conQuitar) throw regla("O una salida o días a quitar, no las dos cosas.");
        if (conQuitar) return quitar(t, c.quitar(), hoy, principal.getIdUsu());

        Periodos periodos = horarioDao.periodos(idTec);
        Horario.Franja franjaHoy = periodos.en(hoy).franjaDe(hoy.getDayOfWeek());
        LocalTime salida = Salidas.leerSalida(c.salida(), franjaHoy == null ? null : franjaHoy.salida());
        LocalDate fin = c.hasta() == null ? hoy : c.hasta();
        if (fin.isBefore(hoy) || fin.isAfter(hoy.plusDays(Salidas.MAX_DIAS)))
            throw regla("«Hasta» tiene que ser de hoy a " + Salidas.MAX_DIAS + " días.");
        List<Salidas.DiaLab> dias = Salidas.laborables(periodos, calendario.festivos(),
                ausenciaDao.deTecnico(idTec, hoy, fin), hoy, fin);
        Salidas.exigirQueValga(salida, dias);
        Map<LocalDate, LocalTime> ya = new HashMap<>();
        ausenciaDao.salidasDe(idTec, hoy, fin).forEach((d, m) -> ya.put(d, m.salida()));
        Salidas.Plan p = Salidas.planear(dias, salida, ya);
        if (!p.vacio()) {
            ausenciaDao.cambiarSalidas(idTec, p.poner(), salida, p.quitar(), principal.getIdUsu());
            logDao.insertar(principal.getIdUsu(), "SALIDA_DIA", Salidas.textoLog(t.getNombre(), salida, p.poner(), p.quitar()));
        }
        return vista(idTec, p.saltados());
    }

    private Salidas.Vista quitar(Tecnico t, List<LocalDate> dias, LocalDate hoy, int idUsu) {
        // ArrayList y no List.of(): contains(null) en una lista inmutable lanza NullPointerException (un 500).
        List<LocalDate> pedidos = new ArrayList<>(dias);
        if (pedidos.contains(null)) throw regla("Falta una fecha.");
        if (pedidos.stream().anyMatch(d -> d.isBefore(hoy))) throw regla("Solo se pueden quitar días de hoy en adelante.");
        List<LocalDate> orden = pedidos.stream().distinct().sorted().toList();
        Map<LocalDate, Salidas.Marca> ya = ausenciaDao.salidasDe(t.getIdTec(), orden.get(0), orden.get(orden.size() - 1));
        List<LocalDate> quitados = orden.stream().filter(ya::containsKey).toList();
        if (!quitados.isEmpty()) {
            ausenciaDao.cambiarSalidas(t.getIdTec(), List.of(), null, quitados, idUsu);
            logDao.insertar(idUsu, "SALIDA_DIA", Salidas.textoLog(t.getNombre(), null, List.of(), quitados));
        }
        return vista(t.getIdTec(), List.of());
    }

    private Salidas.Vista vista(int idTec, List<Salidas.Salto> saltados) {
        LocalDate hoy = rendimiento.hoy(), fin = hoy.plusDays(Salidas.MAX_DIAS);
        Periodos periodos = horarioDao.periodos(idTec);
        Horario.Franja f = periodos.en(hoy).franjaDe(hoy.getDayOfWeek());
        List<Salidas.Dia> dias = Salidas.laborables(periodos, calendario.festivos(), ausenciaDao.deTecnico(idTec, hoy, fin), hoy, fin)
                .stream().map(d -> new Salidas.Dia(d.fecha(), d.entrada().format(Salidas.HM), d.salidaNormal().format(Salidas.HM))).toList();
        List<Salidas.Marcada> marcadas = ausenciaDao.salidasDe(idTec, hoy, hoy.plusYears(1)).entrySet().stream()
                .map(e -> new Salidas.Marcada(e.getKey(), e.getValue().salida().format(Salidas.HM), e.getValue().por())).toList();
        List<Salidas.Saltado> salt = saltados.stream()
                .map(s -> new Salidas.Saltado(s.fecha(), s.entrada().format(Salidas.HM))).toList();
        return new Salidas.Vista(hoy, f == null ? null : f.entrada().format(Salidas.HM),
                f == null ? null : f.salida().format(Salidas.HM), dias, marcadas, salt);
    }

    /** 404 si no es un técnico activo. */
    private Tecnico exigir(int idTec) {
        return tecnicoDao.getAllActivos().stream().filter(t -> t.getIdTec() == idTec).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, MSG_NO_TECNICO));
    }

    private static ResponseStatusException regla(String mensaje) {
        return ValidacionUsuarios.regla(mensaje);
    }
}
