package com.reparaciones.servidor.service;

import com.reparaciones.servidor.dao.DificultadPuntosDAO;
import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.model.ValorDificultad;
import com.reparaciones.servidor.rendimiento.IgualacionGlass;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/** Guardado del PUT antiguo de valores de dificultad (spec 2026-09-01): valida, escribe y apunta en el Log en una sola
 *  transacción. Rehacer el mes no va aquí: lo hace el controlador cuando esta transacción ya ha terminado. */
@Service
public class ValoresDificultadService {

    private final DificultadPuntosDAO dao;
    private final LogDAO logDao;

    public ValoresDificultadService(DificultadPuntosDAO dao, LogDAO logDao) {
        this.dao = dao;
        this.logDao = logDao;
    }

    /** READ COMMITTED como el resto del proyecto que lee y luego actualiza las mismas filas: en REPEATABLE READ, MariaDB da
     *  el error 1020 si la tarea de cada hora cambia una fila entre la lectura y el UPDATE. Todo o nada: valida antes de
     *  escribir. Devuelve si algo cambió. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean guardar(List<ValorDificultad> valores, int idUsu) {
        Map<String, Double> actuales = dao.getValores();
        // Validación completa ANTES de escribir nada
        for (ValorDificultad v : valores) {
            if (v.getClave() == null || !actuales.containsKey(v.getClave()))
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Clave desconocida: " + v.getClave());
            if (v.getPuntos() < 0 || v.getPuntos() > 99.99)
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Puntos fuera de rango para " + v.getClave());
        }
        StringBuilder detalle = new StringBuilder();
        for (ValorDificultad v : valores) {
            double antes = actuales.get(v.getClave());
            if (Math.abs(antes - v.getPuntos()) < 0.001) continue;
            // Las que calcula el ERP (medidas por tiempo e igualadas) quedan a mano: si no, el día 1 pisaría el cambio.
            if (IgualacionGlass.calculaElErp(v.getClave())) dao.fijarAMano(v.getClave(), v.getPuntos());
            else dao.actualizar(v.getClave(), v.getPuntos());
            if (detalle.length() > 0) detalle.append(", ");
            detalle.append(v.getClave()).append(": ")
                   .append(formatear(antes)).append(" -> ").append(formatear(v.getPuntos()));
        }
        if (detalle.length() == 0) return false;
        logDao.insertar(idUsu, "EDITAR_PUNTOS", detalle.toString());
        return true;
    }

    private static String formatear(double v) {
        String s = java.math.BigDecimal.valueOf(v).setScale(3, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
        if (!s.contains(".")) s += ".0";
        return s.replace('.', ',');
    }
}
