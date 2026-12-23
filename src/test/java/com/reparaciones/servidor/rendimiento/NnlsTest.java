package com.reparaciones.servidor.rendimiento;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** NNLS de Lawson–Hanson sobre la matriz de Gram (spec 2026-12-22-calibracion-dias-mezclados §3.4). */
class NnlsTest {

    @Test void sinRestriccionActivaEsLaSolucionNormal() {
        assertArrayEquals(new double[]{1, 2}, Nnls.resolver(new double[][]{{2, 1}, {1, 1}}, new double[]{4, 3}), 1e-9);
    }

    @Test void loQueSaldriaNegativoSeQuedaEnCero() {
        assertArrayEquals(new double[]{3, 0}, Nnls.resolver(new double[][]{{1, 0}, {0, 1}}, new double[]{3, -1}), 1e-9);
        // sin restricción daría (−1, 3); con x ≥ 0, (0, 2)
        assertArrayEquals(new double[]{0, 2}, Nnls.resolver(new double[][]{{2, 1}, {1, 1}}, new double[]{1, 2}), 1e-9);
    }

    @Test void unaColumnaSinDatosSeQuedaEnCero() {
        assertArrayEquals(new double[]{2, 0, 2},
                Nnls.resolver(new double[][]{{4, 0, 0}, {0, 0, 0}, {0, 0, 9}}, new double[]{8, 0, 18}), 1e-9);
    }

    @Test void nuncaDaNegativosYCumpleLasCondicionesDeOptimo() {
        Random azar = new Random(7);
        for (int t = 0; t < 200; t++) {
            int k = 6, n = 20;
            double[][] a = new double[n][k];
            double[] y = new double[n];
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < k; j++) a[i][j] = azar.nextGaussian();
                y[i] = azar.nextGaussian();
            }
            double[][] g = new double[k][k];
            double[] b = new double[k];
            for (int i = 0; i < n; i++)
                for (int p = 0; p < k; p++) {
                    b[p] += a[i][p] * y[i];
                    for (int q = 0; q < k; q++) g[p][q] += a[i][p] * a[i][q];
                }
            double[] x = Nnls.resolver(g, b);
            for (int p = 0; p < k; p++) {
                double w = b[p];
                for (int q = 0; q < k; q++) w -= g[p][q] * x[q];
                assertTrue(x[p] >= 0, "negativo");
                assertTrue(w <= 1e-8, "se podría bajar el error subiendo x" + p);
                if (x[p] > 0) assertEquals(0, w, 1e-8, "libre con gradiente");
            }
        }
    }
}
