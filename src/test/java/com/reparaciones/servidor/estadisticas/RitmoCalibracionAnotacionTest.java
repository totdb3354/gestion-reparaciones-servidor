package com.reparaciones.servidor.estadisticas;

import com.reparaciones.servidor.util.Horario;
import com.reparaciones.servidor.util.Periodos;
import org.junit.jupiter.api.Test;

import java.time.*;
import java.util.*;

import static com.reparaciones.servidor.estadisticas.Fabrica.*;
import static org.junit.jupiter.api.Assertions.*;

/** Ritmo a lo largo del día, calibración y cómo anota (spec §4.4, §4.5, §5.7, §5.8). */
class RitmoCalibracionAnotacionTest {

    static final LocalDateTime AHORA = LocalDateTime.of(2026, 12, 15, 20, 0);
    static final LocalDate DESDE = LocalDate.of(2026, 9, 7);
    static final TecnicoEst A = new TecnicoEst(1, "Técnico A", Papel.TALLER), B = new TecnicoEst(2, "Técnico B", Papel.TALLER),
            R = new TecnicoEst(3, "Técnico R", Papel.TALLER), C = new TecnicoEst(4, "Técnico C", Papel.TALLER);

    static Horario manana() {
        Map<DayOfWeek, Horario.Franja> m = new EnumMap<>(DayOfWeek.class);
        for (DayOfWeek d : List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY))
            m.put(d, new Horario.Franja(LocalTime.of(8, 30), LocalTime.of(14, 30)));
        return new Horario(m, true);
    }

    /** Lunes a jueves: una batería cada {@code cada} minutos desde {@code ini} hasta {@code fin} (miércoles y jueves, una hora
     *  antes); {@code tanda} = de tres en tres en el mismo minuto (2 de cada 3 iguales al anterior: más del 60 %). */
    static List<FilaTrabajo> dias(int tec, LocalTime ini, LocalTime fin, int cada, boolean tanda) {
        List<FilaTrabajo> out = new ArrayList<>();
        for (LocalDate d = DESDE; d.isBefore(AHORA.toLocalDate()); d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() > 4) continue;
            LocalTime hastaDia = d.getDayOfWeek().getValue() <= 2 ? fin : fin.minusHours(1);
            for (LocalTime t = ini; !t.isAfter(hastaDia); t = t.plusMinutes(cada)) {
                out.add(r(tec, imeiNuevo(), d.atTime(t), "bati13"));
                if (tanda) {
                    out.add(r(tec, imeiNuevo(), d.atTime(t), "bati13"));
                    out.add(r(tec, imeiNuevo(), d.atTime(t), "bati13"));
                }
            }
        }
        return out;
    }

    static Foto taller() {
        List<FilaTrabajo> f = new ArrayList<>();
        f.addAll(dias(1, LocalTime.of(8, 45), LocalTime.of(17, 45), 20, false));
        f.addAll(dias(2, LocalTime.of(8, 45), LocalTime.of(17, 45), 30, true));
        f.addAll(dias(3, LocalTime.of(8, 45), LocalTime.of(14, 15), 20, false));
        return foto(AHORA, List.of(A, B, R, C), f, Map.of(),
                Map.of(3, new Periodos(List.of(new Periodos.Periodo(LocalDate.of(2026, 1, 1), manana())))));
    }

    @Test void ritmoDelDia() {
        var r = RitmoDelDia.calcular(taller());
        var a = r.tecnicos().stream().filter(x -> x.idTec() == 1).findFirst().orElseThrow();
        assertTrue(a.fiable());
        assertNotNull(a.manana());
        assertNotNull(a.tarde());
        var b = r.tecnicos().stream().filter(x -> x.idTec() == 2).findFirst().orElseThrow();
        assertFalse(b.fiable());
        assertEquals("cierra por tandas", b.motivo());
        var red = r.tecnicos().stream().filter(x -> x.idTec() == 3).findFirst().orElseThrow();
        assertNull(red.tarde());                     // de 8:30 a 14:30: no tiene tarde
        assertNull(red.tardeFrenteManana());
        assertFalse(r.curva().isEmpty());
        assertEquals("08:30", r.curva().get(0).hora());
        assertTrue(r.taller().dias() > 0);
        assertNotNull(r.ultimaTaller().ultimaMediana());
    }

    @Test void calibracionDeLaBateria() {
        var filas = Calibracion.calcular(taller());
        var bat = filas.stream().filter(x -> x.tarea().equals("Batería")).findFirst().orElseThrow();
        assertEquals(15.0, bat.estandarMin(), 1e-9);
        assertEquals(20.0, bat.medidoMin(), 1e-9);    // A y el de mañanas, cada 20 min; B cierra en tanda y no cuenta
        assertEquals(33.3, bat.desviacionPct(), 0.1);
        var chasis = filas.stream().filter(x -> x.tarea().equals("Chasis")).findFirst().orElseThrow();
        assertNull(chasis.medidoMin());
        assertEquals("sin datos suficientes", chasis.base());
    }

    @Test void calibracionDelCristal() {
        List<FilaTrabajo> f = new ArrayList<>();
        for (LocalDate d = LocalDate.of(2026, 10, 7); d.isBefore(AHORA.toLocalDate()); d = d.plusWeeks(1))   // miércoles, 8 h
            for (int k = 0; k < 12; k++) {
                String t = imeiNuevo();
                f.add(fila('G', 4, t, d.atTime(9, 0).plusMinutes(30L * k), "gi14negra", null));
                f.add(fila('G', 4, t, d.atTime(9, 10).plusMinutes(30L * k), "mci14negra", null));
            }
        var cri = Calibracion.calcular(foto(AHORA, List.of(C), f)).stream()
                .filter(x -> x.tarea().startsWith("Cristal")).findFirst().orElseThrow();
        assertEquals(0.0, cri.desviacionPct(), 1e-9);
        assertTrue(cri.porUnidades());
    }

    @Test void laFilaDeCristalSaleDeLosDiasDeGlassDeTodoElTaller() {
        List<FilaTrabajo> f = new ArrayList<>();
        for (LocalDate d = LocalDate.of(2026, 10, 7); d.isBefore(AHORA.toLocalDate()); d = d.plusWeeks(1)) {   // miércoles, 8 h
            for (int k = 0; k < 16; k++) {                       // A: día de glass, 16 cristales
                String t = imeiNuevo();
                f.add(fila('G', 1, t, d.atTime(9, 0).plusMinutes(25L * k), "gi14negra", null));
                f.add(fila('G', 1, t, d.atTime(9, 5).plusMinutes(25L * k), "mci14negra", null));
            }
            for (int k = 0; k < 6; k++) f.add(r(2, imeiNuevo(), d.atTime(9, 0).plusMinutes(60L * k), "chai13"));   // B: reparación…
            f.add(fila('G', 2, imeiNuevo(), d.atTime(16, 0), "gi14negra", null));                                 // …con un cristal suelto
        }
        var cri = Calibracion.calcular(foto(AHORA, List.of(A, B), f)).stream()
                .filter(x -> x.tarea().startsWith("Cristal")).findFirst().orElseThrow();
        assertEquals(30.0, cri.medidoMin(), 1e-9);               // 480 min / 16 cristales: el de B no cuenta
        assertEquals("10 días de glass · 16,0 cristales por día de 8 h (referencia 12)", cri.base());
    }

    @Test void comoAnotaEsDelTallerConVeinteTelefonosOMasYLaMediaEsLaDelTaller() {
        // A: 25 teléfonos R con batería en 6 meses; G: 3 R y el resto glass → G no sale; la última fila es «Media del taller»
        var g = new TecnicoEst(5, "Técnico G", Papel.TALLER);
        List<FilaTrabajo> f = new ArrayList<>();
        int n = 0;
        for (LocalDate d = LocalDate.of(2026, 11, 2); d.isBefore(AHORA.toLocalDate()); d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() > 5) continue;
            if (n < 25) f.add(r(1, imeiNuevo(), d.atTime(10, 0), "bati13"));
            if (n < 3) f.add(r(5, imeiNuevo(), d.atTime(10, 0), "bati13"));
            for (int k = 0; k < 12; k++) f.add(fila('G', 5, imeiNuevo(), d.atTime(9, 0).plusMinutes(30L * k), "gi14negra", null));
            n++;
        }
        var filas = Anotacion.calcular(foto(AHORA, List.of(A, g), f));
        assertEquals(List.of("Técnico A", "Media del taller"), filas.stream().map(Anotacion.Fila::nombre).toList());
        assertEquals("grupo:taller", filas.get(1).ambitoId());
        assertEquals(28, filas.get(1).telefonos());              // la media es la del taller: también los 3 de G
    }

    @Test void comoAnota() {
        List<FilaTrabajo> f = new ArrayList<>();
        for (LocalDate d = LocalDate.of(2026, 11, 2); d.isBefore(AHORA.toLocalDate()); d = d.plusDays(1)) {
            if (d.getDayOfWeek().getValue() > 5) continue;
            String t = imeiNuevo();
            f.add(r(1, t, d.atTime(10, 0), "bati13"));
            f.add(fila('R', 1, t, d.atTime(10, 0), "otroi13", "lavado camara"));
        }
        var filas = Anotacion.calcular(foto(AHORA, List.of(A), f));
        var a = filas.stream().filter(x -> "tec:1".equals(x.ambitoId())).findFirst().orElseThrow();
        assertEquals(2.0, a.lineasPorTelefono(), 1e-9);
        assertEquals(100.0, a.pctLavado(), 1e-9);
        assertEquals(100.0, a.pctTareaComentada(), 1e-9);
        assertEquals(0.0, a.pctOtroSinComentario(), 1e-9);
        assertTrue(filas.stream().anyMatch(Anotacion.Fila::media));
    }

    /** Como el programa externo (corte = último día completo): el día de hoy, sin acabar, no entra en el ritmo ni en la calibración. */
    @Test void hoyNoEntraEnElRitmoNiEnLaCalibracion() {
        List<FilaTrabajo> base = new ArrayList<>(dias(1, LocalTime.of(8, 45), LocalTime.of(17, 45), 20, false));
        List<FilaTrabajo> conHoy = new ArrayList<>(base);
        LocalDate hoy = AHORA.toLocalDate();                                    // martes
        for (LocalTime t = LocalTime.of(8, 45); !t.isAfter(LocalTime.of(17, 45)); t = t.plusMinutes(5))
            conHoy.add(r(1, imeiNuevo(), hoy.atTime(t), "bati13"));
        Foto sin = foto(AHORA, List.of(A), base), con = foto(AHORA, List.of(A), conHoy);
        assertEquals(RitmoDelDia.calcular(sin).taller().dias(), RitmoDelDia.calcular(con).taller().dias());
        var s = Calibracion.calcular(sin).stream().filter(x -> x.tarea().equals("Batería")).findFirst().orElseThrow();
        var c = Calibracion.calcular(con).stream().filter(x -> x.tarea().equals("Batería")).findFirst().orElseThrow();
        assertEquals(s.medidoMin(), c.medidoMin());
    }
}
