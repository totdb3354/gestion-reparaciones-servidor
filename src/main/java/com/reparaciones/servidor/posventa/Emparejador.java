package com.reparaciones.servidor.posventa;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Empareja los nombres de la app externa con los técnicos, los talleres externos y los usuarios del ERP. Un nombre que casa
 *  con más de uno (dos técnicos con el mismo nombre) no se empareja: queda como texto, igual que uno que no casa. */
public final class Emparejador {

    public record Reparador(Integer idTec, Integer idExt, String texto) {
        public boolean emparejado() { return idTec != null || idExt != null; }
    }

    private static final Integer AMBIGUO = -1;
    private final Map<String, Integer> tecnicos;
    private final Map<String, Integer> externos;
    private final Map<String, Integer> usuarios;
    private final Set<String> firmas = new HashSet<>();

    public Emparejador(Map<Integer, String> tecnicos, Map<Integer, String> externos, Map<Integer, List<String>> usuarios, Set<String> firmas) {
        this.tecnicos = indice(tecnicos);
        this.externos = indice(externos);
        Map<String, Integer> u = new HashMap<>();
        usuarios.forEach((id, nombres) -> nombres.forEach(n -> poner(u, Nombres.normalizar(n), id)));
        this.usuarios = u;
        firmas.forEach(f -> this.firmas.add(Nombres.normalizar(f)));
    }

    public Reparador reparador(String nombre) {
        String n = Nombres.normalizar(nombre);
        if (n.isEmpty()) return null;
        Integer tec = unico(tecnicos.get(n));
        if (tec != null) return new Reparador(tec, null, nombre.trim());
        Integer ext = unico(externos.get(n));
        if (ext != null) return new Reparador(null, ext, nombre.trim());
        return new Reparador(null, null, nombre.trim());
    }

    public Integer usuario(String quien) {
        String n = Nombres.normalizar(quien);
        if (n.isEmpty() || firmas.contains(n)) return null;
        return unico(usuarios.get(n));
    }

    public boolean esFirma(String quien) {
        return firmas.contains(Nombres.normalizar(quien));
    }

    private static Map<String, Integer> indice(Map<Integer, String> porId) {
        Map<String, Integer> m = new HashMap<>();
        porId.forEach((id, nombre) -> poner(m, Nombres.normalizar(nombre), id));
        return m;
    }

    private static void poner(Map<String, Integer> m, String clave, Integer id) {
        if (clave.isEmpty()) return;
        Integer previo = m.get(clave);
        m.put(clave, previo == null || previo.equals(id) ? id : AMBIGUO);
    }

    private static Integer unico(Integer id) {
        return id == null || id.equals(AMBIGUO) ? null : id;
    }
}
