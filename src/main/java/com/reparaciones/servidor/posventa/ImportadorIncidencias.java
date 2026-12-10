package com.reparaciones.servidor.posventa;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.reparaciones.servidor.nsys.ClienteDrive;
import com.reparaciones.servidor.nsys.ClienteDrive.FicheroDrive;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.reparaciones.servidor.posventa.EspejoDAO.*;

/** Una pasada de importación del espejo de incidencias: la copia más reciente de Drive, con frenos, traducida y aplicada. */
@Component
public class ImportadorIncidencias {

    private static final Logger log = LoggerFactory.getLogger(ImportadorIncidencias.class);
    static final double MINIMO = 0.9;
    static final Duration ESPERA_DRIVE = Duration.ofMinutes(2);
    private static final Pattern NOMBRE = Pattern.compile("incidencias-(\\d{4})-(\\d{2})-(\\d{2})\\.db");

    private final ClienteDrive drive;
    private final EspejoDAO dao;
    private final String carpeta;
    private final Set<String> firmas;
    private final Clock clock;
    private final ObjectMapper json = new ObjectMapper();

    @Autowired
    public ImportadorIncidencias(ClienteDrive drive, EspejoDAO dao,
            @Value("${incidencias.espejo.carpeta:}") String carpeta,
            @Value("${incidencias.espejo.firmas:Web,Excel}") String firmas) {
        this(drive, dao, carpeta, firmas, Clock.system(ReglasIncidencia.ZONA));
    }

    ImportadorIncidencias(ClienteDrive drive, EspejoDAO dao, String carpeta, String firmas, Clock clock) {
        this.drive = drive;
        this.dao = dao;
        this.carpeta = carpeta == null ? "" : carpeta.trim();
        this.firmas = Arrays.stream(firmas == null ? new String[0] : firmas.split(","))
                .map(String::trim).filter(f -> !f.isEmpty()).collect(Collectors.toSet());
        this.clock = clock;
    }

    static Optional<LocalDate> fechaDelNombre(String nombre) {
        Matcher m = NOMBRE.matcher(nombre == null ? "" : nombre);
        if (!m.matches()) return Optional.empty();
        try {
            return Optional.of(LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))));
        } catch (DateTimeException e) {
            return Optional.empty();
        }
    }

    private LocalDateTime ahora() {
        return LocalDateTime.now(clock);
    }

    public void pasada() {
        if (carpeta.isEmpty()) {
            log.warn("Incidencias: falta el ajuste incidencias.espejo.carpeta; no se importa nada");
            return;
        }
        int id = -1;
        Path temp = null;
        try {
            List<FicheroDrive> ficheros = drive.listar(carpeta, "incidencias-");
            Optional<FicheroDrive> elegido = ficheros.stream().filter(f -> fechaDelNombre(f.nombre()).isPresent())
                    .max(Comparator.comparing(f -> fechaDelNombre(f.nombre()).get()));
            if (elegido.isEmpty()) return;
            FicheroDrive f = elegido.get();
            LocalDate fecha = fechaDelNombre(f.nombre()).get();
            if (Duration.between(f.modificado(), clock.instant()).compareTo(ESPERA_DRIVE) < 0) return;
            Optional<LocalDate> ultima = dao.ultimaFechaCopia(Set.of(OK, RECHAZADO));
            if (ultima.isPresent() && !ultima.get().isBefore(fecha)) return;

            id = dao.empezar(f.nombre(), f.id(), fecha, LocalDateTime.ofInstant(f.modificado(), ReglasIncidencia.ZONA), ahora());
            temp = Files.createTempFile("incidencias-", ".db");
            drive.descargarA(f.id(), temp);
            LectorCopia.Copia copia;
            try {
                copia = LectorCopia.leer(temp);
            } catch (LectorCopia.CopiaNoValida e) {
                rechazar(id, null, e.getMessage());
                return;
            }
            int total = copia.incidencias().size();
            if (total == 0) {
                rechazar(id, 0, "La copia no trae incidencias");
                return;
            }
            Optional<Integer> previa = dao.totalUltimaAplicada();
            if (previa.isPresent() && total < previa.get() * MINIMO) {
                rechazar(id, total, String.format("Trae %d incidencias frente a las %d de la última aplicada: se trata como incompleta",
                        total, previa.get()));
                return;
            }
            Espejo.Completo espejo = new Traductor(dao.emparejador(firmas), dao.motivosConocidos()).traducir(copia);
            dao.reemplazar(espejo);
            dao.terminar(id, OK, total, json(espejo.porEstado()), json(limitar(espejo.noTraducido())), espejo.modoPrueba(), null, ahora());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (id >= 0) terminarEnError(id, "Importación interrumpida");
        } catch (IOException | SQLException | RuntimeException | LinkageError e) {
            log.warn("Incidencias: la importación falló", e);
            if (id >= 0) {
                String motivo = e.toString();
                if (motivo.length() > 500) motivo = motivo.substring(0, 500);
                terminarEnError(id, motivo);
            }
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    log.warn("Incidencias: no se pudo borrar el temporal {}", temp);
                }
            }
        }
    }

    static final int MAX_NO_TRADUCIDO_POR_TIPO = 50;

    /** Deja las primeras 50 entradas de cada tipo (la lista llega ordenada por tipo y por cuántas) y suma el resto en una
     *  «… y N más», para que el JSON guardado no crezca sin límite y el recuento total siga cuadrando. */
    static List<Espejo.NoTraducido> limitar(List<Espejo.NoTraducido> todas) {
        Map<String, List<Espejo.NoTraducido>> porTipo = new LinkedHashMap<>();
        for (Espejo.NoTraducido n : todas) porTipo.computeIfAbsent(n.tipo(), k -> new ArrayList<>()).add(n);
        List<Espejo.NoTraducido> r = new ArrayList<>();
        for (Map.Entry<String, List<Espejo.NoTraducido>> e : porTipo.entrySet()) {
            List<Espejo.NoTraducido> l = e.getValue();
            if (l.size() <= MAX_NO_TRADUCIDO_POR_TIPO) { r.addAll(l); continue; }
            r.addAll(l.subList(0, MAX_NO_TRADUCIDO_POR_TIPO));
            List<Espejo.NoTraducido> resto = l.subList(MAX_NO_TRADUCIDO_POR_TIPO, l.size());
            r.add(new Espejo.NoTraducido(e.getKey(), "… y " + resto.size() + " más",
                    resto.stream().mapToInt(Espejo.NoTraducido::cuantas).sum(), null));
        }
        return r;
    }

    /** Cierra la importación como ERROR sin dejar que un fallo al registrarlo escape de la pasada. */
    private void terminarEnError(int id, String motivo) {
        try {
            dao.terminar(id, ERROR, null, null, null, false, motivo, ahora());
        } catch (RuntimeException e) {
            log.warn("Incidencias: no se pudo registrar el error de la importación {} ({})", id, motivo, e);
        }
    }

    private void rechazar(int id, Integer total, String motivo) {
        log.warn("Incidencias: copia rechazada: {}", motivo);
        dao.terminar(id, RECHAZADO, total, null, null, false, motivo, ahora());
    }

    private String json(Object o) {
        try {
            return json.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
