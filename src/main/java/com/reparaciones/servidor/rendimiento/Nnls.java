package com.reparaciones.servidor.rendimiento;

/**
 * Mínimos cuadrados no negativos (Lawson–Hanson) sobre la matriz de Gram (spec 2026-12-22-calibracion-dias-mezclados §3.4):
 * minimiza ½·xᵀGx − bᵀx con x ≥ 0, que es lo mismo que ‖Ax − y‖² con G = AᵀA y b = Aᵀy. Trabaja con matrices de K × K (17
 * como mucho), no con los cientos de días. Puro.
 */
public final class Nnls {

    private Nnls() {}

    /** x ≥ 0 que mejor resuelve G·x = b. Una columna sin datos (o que repite otra) se queda en 0. */
    public static double[] resolver(double[][] g, double[] b) {
        int k = b.length;
        double escala = 1;
        for (int i = 0; i < k; i++) escala = Math.max(escala, Math.abs(g[i][i]));
        double tol = 1e-10 * escala;
        boolean[] libre = new boolean[k];
        double[] x = new double[k];
        for (int vuelta = 0; vuelta < 3 * k + 10; vuelta++) {
            double[] w = gradiente(g, b, x);
            int j = -1;
            double max = tol;
            for (int i = 0; i < k; i++)
                if (!libre[i] && w[i] > max) { max = w[i]; j = i; }
            if (j < 0) break;
            libre[j] = true;
            for (int interior = 0; interior <= k; interior++) {
                double[] z = resolverLibres(g, b, libre, escala);
                boolean positivo = true;
                for (int i = 0; i < k; i++) if (libre[i] && z[i] <= 0) positivo = false;
                if (positivo) { x = z; break; }
                double alfa = 1;
                for (int i = 0; i < k; i++) {
                    if (!libre[i] || z[i] > 0) continue;
                    double d = x[i] - z[i];
                    alfa = Math.min(alfa, d <= 0 ? 0 : x[i] / d);
                }
                for (int i = 0; i < k; i++) x[i] += alfa * (z[i] - x[i]);
                for (int i = 0; i < k; i++)
                    if (libre[i] && x[i] <= 1e-12) { x[i] = 0; libre[i] = false; }
            }
        }
        for (int i = 0; i < k; i++) if (x[i] < 0) x[i] = 0;
        return x;
    }

    /** b − G·x: lo que bajaría el error al subir cada x. */
    private static double[] gradiente(double[][] g, double[] b, double[] x) {
        int k = b.length;
        double[] w = new double[k];
        for (int i = 0; i < k; i++) {
            double s = b[i];
            for (int j = 0; j < k; j++) s -= g[i][j] * x[j];
            w[i] = s;
        }
        return w;
    }

    /** G·z = b solo con las columnas libres (las demás, 0), por eliminación con pivote. Una columna sin pivote (sin datos o
     *  igual a otra) sale de las libres y se resuelve otra vez sin ella. */
    private static double[] resolverLibres(double[][] g, double[] b, boolean[] libre, double escala) {
        int k = b.length;
        while (true) {
            int[] p = new int[k];
            int n = 0;
            for (int i = 0; i < k; i++) if (libre[i]) p[n++] = i;
            double[][] a = new double[n][n + 1];
            for (int r = 0; r < n; r++) {
                for (int c = 0; c < n; c++) a[r][c] = g[p[r]][p[c]];
                a[r][n] = b[p[r]];
            }
            int singular = -1;
            for (int c = 0; c < n && singular < 0; c++) {
                int piv = c;
                for (int r = c + 1; r < n; r++) if (Math.abs(a[r][c]) > Math.abs(a[piv][c])) piv = r;
                if (Math.abs(a[piv][c]) < 1e-12 * escala) { singular = c; break; }
                double[] t = a[c]; a[c] = a[piv]; a[piv] = t;
                for (int r = 0; r < n; r++) {
                    if (r == c || a[r][c] == 0) continue;
                    double f = a[r][c] / a[c][c];
                    for (int q = c; q <= n; q++) a[r][q] -= f * a[c][q];
                }
            }
            if (singular >= 0) { libre[p[singular]] = false; continue; }
            double[] z = new double[k];
            for (int r = 0; r < n; r++) z[p[r]] = a[r][n] / a[r][r];
            return z;
        }
    }
}
