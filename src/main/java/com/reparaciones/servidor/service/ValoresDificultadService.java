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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Guardado del PUT antiguo de valores de dificultad (spec 2026-09-01; tres decimales desde la 1.15.0): valida, escribe y
 *  apunta en el Log en una sola transacción. Avisar a la foto de las estadísticas y rehacer el mes no van aquí: lo hace el
 *  controlador cuando esta transacción ya ha terminado. */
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
     *  escribir. Los valores se guardan con tres decimales (DECIMAL(5,3), 1.15.0): se redondean aquí para que la
     *  comparación y el registro usen lo que de verdad queda en la base. Devuelve si algo cambió. */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean guardar(List<ValorDificultad> valores, int idUsu) {
        Map<String, Double> actuales = dao.getValores();
        // Validación completa ANTES de escribir nada
        Map<String, BigDecimal> nuevos = new LinkedHashMap<>();
        for (ValorDificultad v : valores) {
            if (v.getClave() == null || !actuales.containsKey(v.getClave()))
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Clave desconocida: " + v.getClave());
            if (Double.isNaN(v.getPuntos()) || v.getPuntos() < 0 || v.getPuntos() > 99.99)
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "Puntos fuera de rango para " + v.getClave());
            nuevos.put(v.getClave(), tresDecimales(v.getPuntos()));
        }
        StringBuilder detalle = new StringBuilder();
        nuevos.forEach((clave, nuevo) -> {
            BigDecimal antes = tresDecimales(actuales.get(clave));
            if (antes.compareTo(nuevo) == 0) return;
            // Las que calcula el ERP (glass, marco y láser, igualadas) quedan a mano: si no, el día 1 pisaría el cambio.
            // Las demás se cambian sin marca: nada las recalcula (calibración por tiempo apagada desde el 22/12).
            if (IgualacionGlass.calculaElErp(clave)) dao.fijarAMano(clave, nuevo.doubleValue());
            else dao.actualizar(clave, nuevo.doubleValue());
            if (detalle.length() > 0) detalle.append(", ");
            detalle.append(clave).append(": ").append(formatear(antes)).append(" -> ").append(formatear(nuevo));
        });
        if (detalle.length() == 0) return false;
        logDao.insertar(idUsu, "EDITAR_PUNTOS", detalle.toString());
        return true;
    }

    private static BigDecimal tresDecimales(double v) {
        return BigDecimal.valueOf(v).setScale(3, RoundingMode.HALF_UP);
    }

    private static String formatear(BigDecimal v) {
        String s = v.stripTrailingZeros().toPlainString();
        if (!s.contains(".")) s += ".0";
        return s.replace('.', ',');
    }
}
