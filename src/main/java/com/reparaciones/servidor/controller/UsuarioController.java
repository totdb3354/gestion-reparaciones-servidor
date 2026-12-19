package com.reparaciones.servidor.controller;

import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.UsuarioDAO;
import com.reparaciones.servidor.idempotencia.RegistroIdempotencia;
import com.reparaciones.servidor.model.Usuario;
import com.reparaciones.servidor.model.ValorTexto;
import com.reparaciones.servidor.security.EstadoUsuarioService;
import com.reparaciones.servidor.security.PasswordTemporal;
import com.reparaciones.servidor.security.UsuarioPrincipal;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/usuarios")
public class UsuarioController {

    /** Nombre de la operación en {@link RegistroIdempotencia}. */
    static final String OP_ALTA = "alta-tecnico";

    private final UsuarioDAO           dao;
    private final LogDAO               logDao;
    private final RegistroIdempotencia idempotencia;
    private final EstadoUsuarioService estadoUsuario;

    public UsuarioController(UsuarioDAO dao, LogDAO logDao, RegistroIdempotencia idempotencia,
                             EstadoUsuarioService estadoUsuario) {
        this.dao           = dao;
        this.logDao        = logDao;
        this.idempotencia  = idempotencia;
        this.estadoUsuario = estadoUsuario;
    }

    @GetMapping("/tecnicos")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Usuario> getUsuariosTecnicos() {
        return dao.getUsuariosTecnicos();
    }

    /** Alta de usuario y técnico (spec 6 §4.1; spec política de contraseñas §3.2): los nombres se recortan antes de
     *  validar y se guardan recortados; los 422 de {@link ValidacionUsuarios#validarAlta} van antes que los dos 409 de
     *  duplicado. La contraseña la genera el servidor como en "Restablecer", el DAO la deja marcada como temporal y se
     *  devuelve una sola vez. Con clave de reintento, la respuesta guardada (con esa temporal) vive solo en la memoria
     *  de este proceso hasta que caduca: es lo que permite recuperarla si la primera respuesta se perdió. */
    @PostMapping("/tecnicos")
    @PreAuthorize("hasRole('ADMIN')")
    @ApiResponses({
        @ApiResponse(responseCode = "201", content = @Content(schema = @Schema(implementation = ValorTexto.class))),
        @ApiResponse(responseCode = "409", content = @Content),
        @ApiResponse(responseCode = "422", content = @Content)
    })
    public ResponseEntity<?> registrarTecnico(@RequestBody RegistrarTecnicoRequest req,
                                               @AuthenticationPrincipal UsuarioPrincipal principal,
                                               @RequestHeader(value = RegistroIdempotencia.CABECERA, required = false)
                                               String claveIdempotencia) {
        String nombreTecnico = recortar(req.nombreTecnico());
        String nombreUsuario = recortar(req.nombreUsuario());
        ValidacionUsuarios.validarAlta(nombreTecnico, nombreUsuario, req.rol());
        String rol = req.rol() != null ? req.rol() : "TECNICO";
        var peticion = new PeticionAltaTecnico(nombreTecnico, nombreUsuario, rol);
        try {
            return idempotencia.ejecutar(principal.getIdUsu(), OP_ALTA, claveIdempotencia, peticion,
                    () -> {
                        if (dao.existeNombreTecnico(nombreTecnico)) {
                            throw new Duplicado("Ya existe un técnico con ese nombre.");
                        }
                        if (dao.existeNombreUsuario(nombreUsuario)) {
                            throw new Duplicado("Ese nombre de usuario ya existe.");
                        }
                        String password = PasswordTemporal.generar();
                        try {
                            dao.registrarTecnico(nombreTecnico, nombreUsuario, password, rol);
                        } catch (DataIntegrityViolationException e) {
                            throw new Duplicado("Ese nombre de usuario ya existe.");
                        }
                        return ResponseEntity.status(HttpStatus.CREATED).body(new ValorTexto(password));
                    },
                    ignorado -> logDao.insertar(principal.getIdUsu(), "CREAR_USUARIO",
                            "NOMBRE_USUARIO: " + nombreUsuario + ", ROL: " + rol + ", TECNICO: " + nombreTecnico));
        } catch (Duplicado d) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", d.getMessage()));
        }
    }

    /** Lo que identifica un alta de técnico en el registro de reintentos. */
    private record PeticionAltaTecnico(String nombreTecnico, String nombreUsuario, String rol) {}

    /** 409 de duplicado dentro de la escritura del alta: no se registra y se responde con su mensaje. */
    private static final class Duplicado extends RuntimeException {
        Duplicado(String mensaje) {
            super(mensaje, null, false, false);
        }
    }

    private static String recortar(String s) {
        return s == null ? null : s.trim();
    }

    @PatchMapping("/tecnicos/{idTec}/activar")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content)
    })
    public void activarTecnico(@PathVariable int idTec,
                               @AuthenticationPrincipal UsuarioPrincipal principal) {
        exigirTecnico(idTec);
        String nombre = dao.getNombreByIdTec(idTec);
        dao.activarTecnico(idTec);
        olvidarEstadoDelTecnico(idTec);
        logDao.insertar(principal.getIdUsu(), "ACTIVAR_USUARIO",
                "ID_TEC: " + idTec + ", NOMBRE: " + nombre);
    }

    @PatchMapping("/tecnicos/{idTec}/desactivar")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content)
    })
    public void desactivarTecnico(@PathVariable int idTec,
                                  @AuthenticationPrincipal UsuarioPrincipal principal) {
        exigirTecnico(idTec);
        String nombre = dao.getNombreByIdTec(idTec);
        dao.desactivarTecnico(idTec);
        olvidarEstadoDelTecnico(idTec);
        logDao.insertar(principal.getIdUsu(), "DESACTIVAR_USUARIO",
                "ID_TEC: " + idTec + ", NOMBRE: " + nombre);
    }

    @PatchMapping("/tecnicos/{idTec}/excluir-estadisticas")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void excluirEstadisticas(@PathVariable int idTec,
                                    @AuthenticationPrincipal UsuarioPrincipal principal) {
        String nombre = dao.getNombreByIdTec(idTec);
        dao.excluirEstadisticas(idTec);
        logDao.insertar(principal.getIdUsu(), "EXCLUIR_ESTADISTICAS",
                "ID_TEC: " + idTec + ", NOMBRE: " + nombre);
    }

    @PatchMapping("/tecnicos/{idTec}/incluir-estadisticas")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void incluirEstadisticas(@PathVariable int idTec,
                                    @AuthenticationPrincipal UsuarioPrincipal principal) {
        String nombre = dao.getNombreByIdTec(idTec);
        dao.incluirEstadisticas(idTec);
        logDao.insertar(principal.getIdUsu(), "INCLUIR_ESTADISTICAS",
                "ID_TEC: " + idTec + ", NOMBRE: " + nombre);
    }

    @GetMapping("/tecnicos/{idTec}/tiene-reparaciones")
    @PreAuthorize("hasRole('ADMIN')")
    public Map<String, Boolean> tieneReparaciones(@PathVariable int idTec) {
        exigirTecnico(idTec);
        return Map.of("value", dao.tieneReferencias(idTec));
    }

    /** Spec 6 §4.2 (G8): el servidor vuelve a comprobar todas las referencias (409 sin borrar nada) y resuelve el
     *  usuario desde idTec; el idUsu de la query se conserva en el contrato (opcional) para el JavaFX y se ignora. */
    @DeleteMapping("/tecnicos/{idTec}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "404", content = @Content),
        @ApiResponse(responseCode = "409", content = @Content)
    })
    public void eliminarTecnico(@PathVariable int idTec,
                                @io.swagger.v3.oas.annotations.Parameter(
                                        description = "Ignorado: el servidor lo resuelve desde idTec")
                                @RequestParam(required = false) Integer idUsu,
                                @AuthenticationPrincipal UsuarioPrincipal principal) {
        exigirTecnico(idTec);
        String nombre = dao.getNombreByIdTec(idTec);
        if (dao.tieneReferencias(idTec)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, ValidacionUsuarios.msgTieneReferencias(nombre));
        }
        Integer idUsuReal = dao.getIdUsuByIdTec(idTec);
        if (idUsuReal == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ValidacionUsuarios.MSG_NO_ENCONTRADO);
        }
        dao.eliminarTecnico(idTec, idUsuReal);
        estadoUsuario.invalidar(idUsuReal);
        logDao.insertar(principal.getIdUsu(), "ELIMINAR_USUARIO",
                "ID_TEC: " + idTec + ", ID_USU: " + idUsuReal + ", NOMBRE: " + nombre);
    }

    /** Retira el estado cacheado del usuario de ese técnico para que el cambio recién escrito surta efecto en su
     *  siguiente petición, sin esperar a que caduque la caché de {@link EstadoUsuarioService}. Va siempre después
     *  de la escritura: antes, una petición suya entre medias volvería a cachear el estado anterior. */
    private void olvidarEstadoDelTecnico(int idTec) {
        Integer idUsu = dao.getIdUsuByIdTec(idTec);
        if (idUsu != null) estadoUsuario.invalidar(idUsu);
    }

    /** 404 {message: "Técnico no encontrado."} en vez del 500 de getNombreByIdTec (spec 6 §4.2). */
    private void exigirTecnico(int idTec) {
        if (!dao.existeTecnico(idTec)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ValidacionUsuarios.MSG_NO_ENCONTRADO);
        }
    }

    /**
     * Entrega una contraseña temporal para otro usuario. La genera el servidor, se devuelve una sola vez para
     * que el administrador la comunique, y el usuario está obligado a cambiarla al entrar (spec sp7b §5.4).
     * Si ese usuario no existe, la actualización no afecta a ninguna fila: 404 y sin registrar nada, como en
     * los demás endpoints de administración (p. ej. {@link #exigirTecnico}).
     */
    @PreAuthorize("hasRole('ADMIN')")
    @PostMapping("/{idUsu}/password-temporal")
    // El 200 declara su cuerpo ValorTexto a proposito: es lo unico que devuelve esta ruta y lo que la web
    // necesita para mostrar la contraseña una sola vez. Con @ApiResponses presente springdoc no añade el
    // 200 por su cuenta, asi que omitirlo lo borraria del contrato.
    @ApiResponses({
        @ApiResponse(responseCode = "200", content = @Content(schema = @Schema(implementation = ValorTexto.class))),
        @ApiResponse(responseCode = "404", content = @Content)
    })
    public ValorTexto entregarPasswordTemporal(@PathVariable int idUsu,
                                               @AuthenticationPrincipal UsuarioPrincipal principal) {
        String password = PasswordTemporal.generar();
        int filas = dao.fijarPasswordTemporal(idUsu, password);
        if (filas == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuario no encontrado: " + idUsu);
        }
        estadoUsuario.invalidar(idUsu);
        logDao.insertar(principal.getIdUsu(), "RESTABLECER_PASSWORD", "ID_USU: " + idUsu);
        return new ValorTexto(password);
    }

    /** Color de la cuenta (spec 2026-12-18-color-cuenta): cualquier usuario con sesión cambia solo el suyo, que sale del
     *  token (nunca de la URL ni del cuerpo). 422 si no es uno de los 6 de {@link ColoresCuenta}; «azul» se guarda como
     *  NULL. Sin log de actividad: es una preferencia, no una operación. */
    @PutMapping("/yo/color")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponses({
        @ApiResponse(responseCode = "204", content = @Content),
        @ApiResponse(responseCode = "422", content = @Content)
    })
    public void cambiarColor(@RequestBody ColorRequest req, @AuthenticationPrincipal UsuarioPrincipal principal) {
        if (!ColoresCuenta.valido(req.color())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, ColoresCuenta.MSG_NO_VALIDO);
        }
        dao.guardarColor(principal.getIdUsu(), ColoresCuenta.aGuardar(req.color()));
    }

    /** Cuerpo de {@link #cambiarColor}. Package-private para los tests, como {@link RegistrarTecnicoRequest}. */
    record ColorRequest(String color) {}

    /** Package-private (no private) para que los tests lo construyan; springdoc lo publica con el mismo nombre. Un
     *  "password" en el cuerpo (cliente antiguo) se ignora: la contraseña del alta la genera el servidor. */
    record RegistrarTecnicoRequest(String nombreTecnico, String nombreUsuario, String rol) {}
}
