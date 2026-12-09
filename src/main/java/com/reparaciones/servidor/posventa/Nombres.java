package com.reparaciones.servidor.posventa;

import java.text.Normalizer;
import java.util.Locale;

/** Nombre comparable: sin mayúsculas, acentos, signos ni espacios dobles (spec 2026-12-09 §5). */
public final class Nombres {
    private Nombres() {}

    public static String normalizar(String s) {
        if (s == null) return "";
        String sinAcentos = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return sinAcentos.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }
}
