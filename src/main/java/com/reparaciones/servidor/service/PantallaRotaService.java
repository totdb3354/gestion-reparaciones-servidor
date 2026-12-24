package com.reparaciones.servidor.service;

import com.reparaciones.servidor.dao.LogDAO;
import com.reparaciones.servidor.dao.PantallaRotaDAO;
import com.reparaciones.servidor.model.MarcaPantalla;
import com.reparaciones.servidor.model.PantallaRota;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Poner, cambiar o quitar la marca «Pantalla rota» del IMEI (spec 2026-12-23-pantalla-rota-etiqueta §3). Leer la marca de
 * antes, decidir, escribir y dejar el log van en una sola transacción, para que el «antes» del log sea el de verdad y un fallo
 * del log no deje un cambio sin apuntar. READ COMMITTED como los demás servicios que leen y luego actualizan (MariaDB 1020).
 * Las validaciones (existencia, estado, rol, dueño) las hace el controlador antes de llamar.
 */
@Service
public class PantallaRotaService {

    private final PantallaRotaDAO pantallaRota;
    private final LogDAO log;

    public PantallaRotaService(PantallaRotaDAO pantallaRota, LogDAO log) {
        this.pantallaRota = pantallaRota;
        this.log = log;
    }

    /** @param nuevo el tipo que queda; {@code null} quita la marca. Mismo tipo que ya tiene: no hace nada (ni log). */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void cambiar(String imei, String idRep, PantallaRota nuevo, int idUsu) {
        PantallaRota antes = pantallaRota.abierta(imei).map(MarcaPantalla::tipo).orElse(null);
        if (antes == nuevo) return;
        if (nuevo == null) {
            pantallaRota.quitar(imei, idUsu);
        } else {
            pantallaRota.poner(imei, nuevo, pantallaRota.tecnicoCargado(imei, idRep, nuevo), idUsu);
        }
        log.insertar(idUsu, "PANTALLA_ROTA", "IMEI: " + imei + ", ASIGNACION: " + idRep + ", "
                + texto(antes) + " → " + texto(nuevo));
    }

    private static String texto(PantallaRota p) {
        if (p == null) return "sin marca";
        return p == PantallaRota.GLASS ? "rota en glass" : "rota al abrir";
    }
}
