package com.reparaciones.servidor.rendimiento;

import com.reparaciones.servidor.estadisticas.FilaTrabajo;
import com.reparaciones.servidor.util.Jornada;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;

/** Lecturas y escrituras de la carga por puntos (spec 2026-12-17-carga-por-puntos §11.1). Las fechas de la base van en UTC. */
@Repository
public class RendimientoDAO {

    private final JdbcTemplate jdbc;

    public RendimientoDAO(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Fila(FilaTrabajo fila, boolean conCliente) {}

    public record NivelGuardado(int idTec, String papel, double puntos, double jornadas, double nivel, boolean usaMediana,
                                Double mediaGrupo, Double mejorGrupo, Double objetivo,
                                Double racha, LocalDate rachaDesde, LocalDate rachaHasta, Integer rachaDias,
                                Double semana, LocalDate semanaDesde, Integer semanaDias, Double referencia, Integer idMejor,
                                Double pesoMedia, Double pesoReferencia, Integer jornadasRacha, Integer minEquipo) {
        /** Para quien no necesita racha ni semana: pruebas y la carga del panel. */
        public NivelGuardado(int idTec, String papel, double puntos, double jornadas, double nivel, boolean usaMediana,
                             Double mediaGrupo, Double mejorGrupo, Double objetivo) {
            this(idTec, papel, puntos, jornadas, nivel, usaMediana, mediaGrupo, mejorGrupo, objetivo,
                    null, null, null, null, null, null, null, null, null, null, null, null, null);
        }

        /** Los parámetros con los que se calculó la fila (spec 2026-12-23-objetivo-por-racha §6), o null si le falta
         *  alguno (filas de la 1.18.2 o de antes de guardarlos). */
        public Niveles.Parametros parametrosDelCalculo() {
            if (pesoMedia == null || pesoReferencia == null || jornadasRacha == null || minEquipo == null) return null;
            return new Niveles.Parametros(pesoMedia, pesoReferencia, minEquipo, jornadasRacha);
        }
    }

    /** Los parámetros con los que se calculó el mes, de sus filas guardadas (todas llevan los mismos); vacío si ninguna los
     *  tiene. */
    public static Optional<Niveles.Parametros> parametrosDe(Collection<NivelGuardado> niveles) {
        return niveles.stream().map(NivelGuardado::parametrosDelCalculo).filter(Objects::nonNull).findFirst();
    }

    public record FilaEstimacion(TipoAsignacion tipo, double puntos, Double puntosErp, boolean aMano, Integer casos) {}

    public record Cambio(LocalDateTime fecha, String usuario, String accion, String detalle) {}

    static final String SQL_FILAS = """
            SELECT r.ID_REP, r.ID_TEC, r.IMEI, r.FECHA_FIN, r.ID_CLI, c.TIPO, rc.OBSERVACIONES
              FROM Reparacion r
              LEFT JOIN Reparacion_componente rc ON rc.ID_REP = r.ID_REP AND rc.ES_SOLICITUD = 0
              LEFT JOIN Componente c ON rc.ID_COM = c.ID_COM
             WHERE (r.ID_REP LIKE 'R%' OR r.ID_REP LIKE 'G%' OR r.ID_REP LIKE 'P%')
               AND r.FECHA_FIN >= ? AND r.FECHA_FIN < ?""";

    static final String SQL_CERRADAS = """
            SELECT ID_REP, ID_TEC, IMEI, FECHA_ASIG, FECHA_FIN, ES_CHASIS FROM Reparacion
             WHERE ID_REP LIKE 'A%' AND FECHA_FIN >= ? AND FECHA_FIN < ?""";

    /** Inicio de un día de Madrid, como instante (la base y la JVM del contenedor van en UTC). */
    static Timestamp inicio(LocalDate dia) {
        return Timestamp.from(dia.atStartOfDay(Jornada.MADRID).toInstant());
    }

    static LocalDateTime madrid(Timestamp ts) {
        return ts == null ? null : Jornada.aMadrid(ts).toLocalDateTime();
    }

    private static Double dbl(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        Object o = rs.getObject(col);
        return o == null ? null : rs.getDouble(col);
    }

    public List<Fila> filas(LocalDate desde, LocalDate hasta) {
        return jdbc.query(SQL_FILAS, (rs, i) -> new Fila(
                new FilaTrabajo(rs.getString("ID_REP"), rs.getInt("ID_TEC"), rs.getString("IMEI"),
                        madrid(rs.getTimestamp("FECHA_FIN")), rs.getString("TIPO"), rs.getString("OBSERVACIONES")),
                rs.getObject("ID_CLI") != null), inicio(desde), inicio(hasta.plusDays(1)));
    }

    public List<Asignacion> asignacionesCerradas(LocalDate desde, LocalDate hasta) {
        return jdbc.query(SQL_CERRADAS, (rs, i) -> new Asignacion(rs.getString("ID_REP"), rs.getInt("ID_TEC"),
                rs.getString("IMEI") == null ? "" : rs.getString("IMEI").strip(),
                madrid(rs.getTimestamp("FECHA_ASIG")), madrid(rs.getTimestamp("FECHA_FIN")),
                TipoAsignacion.de(rs.getString("ID_REP"), rs.getBoolean("ES_CHASIS")), false, false),
                inicio(desde), inicio(hasta.plusDays(1)));
    }

    // ── Nivel y objetivo del mes ──────────────────────────────────────────────

    public boolean hayNiveles(YearMonth mes) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM Objetivo_mes WHERE MES = ?", Integer.class, mes.toString());
        return n != null && n > 0;
    }

    /** REGLA de las filas de Objetivo_mes calculadas con la regla por racha (spec 2026-12-23-objetivo-por-racha §5): las de
     *  la 1.18.2 la tienen a NULL y la tarea de cada hora rehace el mes. */
    static final String REGLA_RACHA = "RACHA";

    /** Las filas del mes ya salieron de la regla por racha y llevan los parámetros con que se calcularon (spec
     *  2026-12-23-objetivo-por-racha §5 y §6). Filas RACHA con alguna P_ a NULL (de antes de guardarlos) no cuentan: la
     *  tarea de cada hora rehace el mes y lo deja fijado con los parámetros vigentes. guardarNiveles escribe las cuatro P_
     *  en todas las filas del mes (también Apoyo y quien no tiene objetivo), así que vale con mirar una. */
    public boolean hayNivelesConRacha(YearMonth mes) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM Objetivo_mes WHERE MES = ? AND REGLA = ?"
                        + " AND P_PESO_MEDIA IS NOT NULL AND P_PESO_REF IS NOT NULL AND P_RACHA IS NOT NULL"
                        + " AND P_MIN_EQUIPO IS NOT NULL", Integer.class, mes.toString(), REGLA_RACHA);
        return n != null && n > 0;
    }

    private static java.sql.Date fecha(LocalDate d) { return d == null ? null : java.sql.Date.valueOf(d); }

    private static LocalDate fecha(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        java.sql.Date d = rs.getDate(col);
        return d == null ? null : d.toLocalDate();
    }

    private static Integer entero(java.sql.ResultSet rs, String col) throws java.sql.SQLException {
        Object o = rs.getObject(col);
        return o == null ? null : rs.getInt(col);
    }

    /** Los parámetros con los que se calculó el mes (spec 2026-12-23-objetivo-por-racha §6): los de sus filas de la regla
     *  por racha que los tienen todos (son los mismos en todas). Vacío si el mes no tiene ninguna: se calcula con los
     *  vigentes y desde entonces el mes se queda con esos hasta el día 1 siguiente. */
    public Optional<Niveles.Parametros> parametrosDelMes(YearMonth mes) {
        List<Niveles.Parametros> l = jdbc.query("SELECT P_PESO_MEDIA, P_PESO_REF, P_MIN_EQUIPO, P_RACHA FROM Objetivo_mes"
                        + " WHERE MES = ? AND REGLA = ? AND P_PESO_MEDIA IS NOT NULL AND P_PESO_REF IS NOT NULL"
                        + " AND P_RACHA IS NOT NULL AND P_MIN_EQUIPO IS NOT NULL LIMIT 1",
                (rs, i) -> new Niveles.Parametros(rs.getDouble("P_PESO_MEDIA"), rs.getDouble("P_PESO_REF"),
                        rs.getInt("P_MIN_EQUIPO"), rs.getInt("P_RACHA")),
                mes.toString(), REGLA_RACHA);
        return l == null ? Optional.empty() : l.stream().findFirst();
    }

    /** Sustituye las filas del mes; cada una lleva los parámetros con los que se calculó ({@code p}). */
    @Transactional
    public void guardarNiveles(YearMonth mes, List<Niveles.Nivel> niveles, Map<Integer, Niveles.Ritmo> ritmos,
                               Niveles.Parametros p) {
        jdbc.update("DELETE FROM Objetivo_mes WHERE MES = ?", mes.toString());
        for (Niveles.Nivel n : niveles) {
            Niveles.Ritmo r = ritmos.getOrDefault(n.idTec(), new Niveles.Ritmo(0, 0, 0, 0));
            Rachas.Tramo ra = n.racha(), se = n.semana();
            jdbc.update("INSERT INTO Objetivo_mes (MES, ID_TEC, PAPEL, PUNTOS, JORNADAS, NIVEL, USA_MEDIANA, MEDIA_GRUPO,"
                            + " MEJOR_GRUPO, OBJETIVO, RACHA, RACHA_DESDE, RACHA_HASTA, RACHA_DIAS, SEMANA, SEMANA_DESDE,"
                            + " SEMANA_DIAS, REFERENCIA, ID_TEC_MEJOR, REGLA, P_PESO_MEDIA, P_PESO_REF, P_RACHA, P_MIN_EQUIPO,"
                            + " CALCULADO_AT) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,NOW())",
                    mes.toString(), n.idTec(), n.papel().name(), r.puntos(), r.jornadas(), n.nivel(), n.usaMediana(),
                    n.mediaGrupo(), n.mejorGrupo(), n.objetivo(),
                    ra == null ? null : ra.media(), ra == null ? null : fecha(ra.desde()), ra == null ? null : fecha(ra.hasta()),
                    ra == null ? null : ra.dias(),
                    se == null ? null : se.media(), se == null ? null : fecha(se.desde()), se == null ? null : se.dias(),
                    n.referencia(), n.idMejor(), REGLA_RACHA, p.pesoMedia(), p.pesoMejor(), (int) Math.round(p.minObjetivo()),
                    (int) Math.round(p.minEquipo()));
        }
    }

    private static final String COLUMNAS_NIVEL = "ID_TEC, PAPEL, PUNTOS, JORNADAS, NIVEL, USA_MEDIANA, MEDIA_GRUPO, MEJOR_GRUPO,"
            + " OBJETIVO, RACHA, RACHA_DESDE, RACHA_HASTA, RACHA_DIAS, SEMANA, SEMANA_DESDE, SEMANA_DIAS, REFERENCIA, ID_TEC_MEJOR,"
            + " P_PESO_MEDIA, P_PESO_REF, P_RACHA, P_MIN_EQUIPO";

    private static NivelGuardado nivel(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new NivelGuardado(rs.getInt("ID_TEC"),
                rs.getString("PAPEL"), rs.getDouble("PUNTOS"), rs.getDouble("JORNADAS"), rs.getDouble("NIVEL"),
                rs.getBoolean("USA_MEDIANA"), dbl(rs, "MEDIA_GRUPO"), dbl(rs, "MEJOR_GRUPO"), dbl(rs, "OBJETIVO"),
                dbl(rs, "RACHA"), fecha(rs, "RACHA_DESDE"), fecha(rs, "RACHA_HASTA"), entero(rs, "RACHA_DIAS"),
                dbl(rs, "SEMANA"), fecha(rs, "SEMANA_DESDE"), entero(rs, "SEMANA_DIAS"), dbl(rs, "REFERENCIA"),
                entero(rs, "ID_TEC_MEJOR"), dbl(rs, "P_PESO_MEDIA"), dbl(rs, "P_PESO_REF"), entero(rs, "P_RACHA"),
                entero(rs, "P_MIN_EQUIPO"));
    }

    public Map<Integer, NivelGuardado> niveles(YearMonth mes) {
        Map<Integer, NivelGuardado> out = new LinkedHashMap<>();
        jdbc.query("SELECT " + COLUMNAS_NIVEL + " FROM Objetivo_mes WHERE MES = ?",
                (RowCallbackHandler) rs -> out.put(rs.getInt("ID_TEC"), nivel(rs)), mes.toString());
        return out;
    }

    // ── Estimación por asignación ─────────────────────────────────────────────

    public List<FilaEstimacion> estimacion() {
        return jdbc.query("SELECT TIPO, PUNTOS, PUNTOS_ERP, A_MANO, CASOS FROM Carga_estimacion ORDER BY FIELD(TIPO,"
                        + " 'NORMAL','CHASIS','GLASS','PULIDO')",
                (rs, i) -> new FilaEstimacion(TipoAsignacion.valueOf(rs.getString("TIPO")), rs.getDouble("PUNTOS"),
                        dbl(rs, "PUNTOS_ERP"), rs.getBoolean("A_MANO"),
                        rs.getObject("CASOS") == null ? null : rs.getInt("CASOS")));
    }

    public Map<TipoAsignacion, Double> estimacionVigente() {
        Map<TipoAsignacion, Double> out = new EnumMap<>(TipoAsignacion.class);
        for (FilaEstimacion f : estimacion()) out.put(f.tipo(), f.puntos());
        return out;
    }

    /** @param puntos la media de la noche, o null si no hubo bastantes casos (entonces solo se apunta que se calculó). */
    public void guardarEstimacionErp(TipoAsignacion tipo, Double puntos, int casos) {
        jdbc.update("UPDATE Carga_estimacion SET PUNTOS_ERP = COALESCE(?, PUNTOS_ERP), CASOS = ?, CALCULADO_AT = NOW(),"
                + " PUNTOS = IF(A_MANO OR ? IS NULL, PUNTOS, ?) WHERE TIPO = ?", puntos, casos, puntos, puntos, tipo.name());
    }

    public int fijarEstimacion(TipoAsignacion tipo, double puntos) {
        return jdbc.update("UPDATE Carga_estimacion SET PUNTOS = ?, A_MANO = TRUE WHERE TIPO = ?", puntos, tipo.name());
    }

    public int quitarEstimacionAMano(TipoAsignacion tipo) {
        return jdbc.update("UPDATE Carga_estimacion SET A_MANO = FALSE, PUNTOS = COALESCE(PUNTOS_ERP, PUNTOS) WHERE TIPO = ?",
                tipo.name());
    }

    public LocalDate estimacionCalculadaEl() {
        Timestamp ts = jdbc.queryForObject("SELECT MAX(CALCULADO_AT) FROM Carga_estimacion", Timestamp.class);
        return ts == null ? null : Jornada.aMadrid(ts).toLocalDate();
    }

    // ── Parámetros de los objetivos ───────────────────────────────────────────

    static final List<String> CLAVES_OBJ = List.of("OBJ_PESO_MEDIA", "OBJ_PESO_MEJOR", "OBJ_MIN_EQUIPO", "OBJ_MIN_OBJETIVO");

    public Niveles.Parametros parametros() {
        Map<String, Integer> m = new HashMap<>();
        jdbc.query("SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE IN ('OBJ_PESO_MEDIA','OBJ_PESO_MEJOR','OBJ_MIN_EQUIPO',"
                + "'OBJ_MIN_OBJETIVO')", (RowCallbackHandler) rs -> m.put(rs.getString("CLAVE"), rs.getInt("VALOR")));
        Niveles.Parametros d = Niveles.Parametros.porDefecto();
        return new Niveles.Parametros(m.getOrDefault("OBJ_PESO_MEDIA", (int) d.pesoMedia()),
                m.getOrDefault("OBJ_PESO_MEJOR", (int) d.pesoMejor()), m.getOrDefault("OBJ_MIN_EQUIPO", (int) d.minEquipo()),
                m.getOrDefault("OBJ_MIN_OBJETIVO", (int) d.minObjetivo()));
    }

    /** Los cuatro en una sola sentencia (atómica también con autocommit): el primer cálculo de un mes, que lee
     *  {@link #parametros()} con un solo SELECT y los deja fijados para todo el mes (spec 2026-12-23-objetivo-por-racha §6),
     *  no puede ver unos valores viejos y otros nuevos. */
    public void guardarParametros(Niveles.Parametros p) {
        double[] v = {p.pesoMedia(), p.pesoMejor(), p.minEquipo(), p.minObjetivo()};
        Object[] args = new Object[2 * CLAVES_OBJ.size()];
        for (int i = 0; i < CLAVES_OBJ.size(); i++) {
            args[2 * i] = CLAVES_OBJ.get(i);
            args[2 * i + 1] = (int) Math.round(v[i]);
        }
        jdbc.update("INSERT INTO Parametro (CLAVE, VALOR) VALUES " + String.join(", ", Collections.nCopies(CLAVES_OBJ.size(),
                "(?, ?)")) + " ON DUPLICATE KEY UPDATE VALOR = VALUES(VALOR)", args);
    }

    // ── Calibración hecha este mes (spec 2026-12-22-calibracion-dias-mezclados §7) ──

    /** Ya se calibró este mes (Parametro CALIBRACION_MES = aaaamm), aunque no se aplicase nada: así la calibración y su línea
     *  del Log van una vez al mes y no cada hora. */
    public boolean calibracionIntentada(YearMonth mes) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM Parametro WHERE CLAVE = 'CALIBRACION_MES' AND VALOR = ?",
                Integer.class, aaaamm(mes));
        return n != null && n > 0;
    }

    /** Apunta la calibración del mes al terminarla (si falla, no se apunta y se reintenta en una hora). */
    public void apuntarCalibracion(YearMonth mes) {
        jdbc.update("INSERT INTO Parametro (CLAVE, VALOR) VALUES ('CALIBRACION_MES', ?) ON DUPLICATE KEY UPDATE VALOR = VALUES(VALOR)",
                aaaamm(mes));
    }

    private static int aaaamm(YearMonth mes) {
        return mes.getYear() * 100 + mes.getMonthValue();
    }

    // ── Igualación de glass, marco y láser (spec §10.3) ───────────────────────

    public boolean hayIgualacion(YearMonth mes) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM Igualacion_glass WHERE MES = ?", Integer.class, mes.toString());
        return n != null && n > 0;
    }

    public void guardarIgualacion(YearMonth mes, IgualacionGlass.Medida m) {
        jdbc.update("REPLACE INTO Igualacion_glass (MES, R, G, DIAS_R, DIAS_G, FACTOR, CALCULADO_AT) VALUES (?,?,?,?,?,?,NOW())",
                mes.toString(), m.r(), m.g(), m.diasR(), m.diasG(), m.factor());
    }

    /** La última medida (el mes más reciente); null si aún no hay ninguna. */
    public IgualacionGlass.Medida ultimaIgualacion() {
        List<IgualacionGlass.Medida> l = jdbc.query("SELECT R, G, DIAS_R, DIAS_G FROM Igualacion_glass ORDER BY MES DESC LIMIT 1",
                (rs, i) -> new IgualacionGlass.Medida(dbl(rs, "R"), dbl(rs, "G"), rs.getInt("DIAS_R"), rs.getInt("DIAS_G")));
        return l.isEmpty() ? null : l.get(0);
    }

    // ── Fotos de cada día (spec 2026-12-29-progreso-tecnicos §3) ──────────────

    /** Fotos entre dos días (incluidos), por fecha y técnico. */
    public List<FotoDia> fotos(LocalDate desde, LocalDate hasta) {
        return jdbc.query("SELECT ID_TEC, FECHA, PCT, PCT_PENDIENTE, CON_OBJETIVO, HORAS, PUNTOS, CIEN"
                        + " FROM Progreso_dia WHERE FECHA BETWEEN ? AND ? ORDER BY FECHA, ID_TEC",
                (rs, i) -> new FotoDia(rs.getInt("ID_TEC"), fecha(rs, "FECHA"), rs.getInt("PCT"), rs.getInt("PCT_PENDIENTE"),
                        rs.getBoolean("CON_OBJETIVO"), rs.getDouble("HORAS"), rs.getDouble("PUNTOS"), rs.getDouble("CIEN")),
                fecha(desde), fecha(hasta));
    }

    /** El primer día con alguna foto; null si no hay ninguna. */
    public LocalDate primeraFoto() {
        java.sql.Date d = jdbc.queryForObject("SELECT MIN(FECHA) FROM Progreso_dia", java.sql.Date.class);
        return d == null ? null : d.toLocalDate();
    }

    /** Último día cerrado (parámetro PROGRESO_CERRADO_HASTA); null si falta (sin la migración no se cierra nada). */
    public LocalDate cerradoHasta() {
        List<Integer> l = jdbc.queryForList("SELECT VALOR FROM Parametro WHERE CLAVE = 'PROGRESO_CERRADO_HASTA'", Integer.class);
        if (l.isEmpty()) return null;
        int v = l.get(0);
        return LocalDate.of(v / 10000, v / 100 % 100, v % 100);
    }

    /** Guarda las fotos de un día y lo da por cerrado, todo o nada. Repetirlo sustituye las fotos de ese día. */
    @Transactional
    public void cerrarDia(LocalDate dia, List<FotoDia> fotos) {
        jdbc.update("DELETE FROM Progreso_dia WHERE FECHA = ?", fecha(dia));
        for (FotoDia f : fotos)
            jdbc.update("INSERT INTO Progreso_dia (ID_TEC, FECHA, PCT, PCT_PENDIENTE, CON_OBJETIVO, HORAS, PUNTOS, CIEN)"
                            + " VALUES (?,?,?,?,?,?,?,?)",
                    f.idTec(), fecha(dia), smallint(f.pct()), smallint(f.pctPendiente()), f.conObjetivo(), f.horas(),
                    f.puntos(), f.cien());
        // GREATEST: repetir un día viejo no reabre los de después
        jdbc.update("INSERT INTO Parametro (CLAVE, VALOR) VALUES ('PROGRESO_CERRADO_HASTA', ?)"
                + " ON DUPLICATE KEY UPDATE VALOR = GREATEST(VALOR, VALUES(VALOR))", aaaammdd(dia));
    }

    /** Un día de minutos da porcentajes que no caben en la columna: sin tope, ese día no se cerraría nunca. */
    private static int smallint(int pct) {
        return Math.min(pct, Short.MAX_VALUE);
    }

    private static int aaaammdd(LocalDate dia) {
        return dia.getYear() * 10000 + dia.getMonthValue() * 100 + dia.getDayOfMonth();
    }

    /** Los niveles guardados de cada mes, de {@code desde} a {@code hasta} (incluidos): mes → técnico → nivel, en orden de mes. */
    public SortedMap<YearMonth, Map<Integer, NivelGuardado>> nivelesEntre(YearMonth desde, YearMonth hasta) {
        SortedMap<YearMonth, Map<Integer, NivelGuardado>> out = new TreeMap<>();
        jdbc.query("SELECT MES, " + COLUMNAS_NIVEL + " FROM Objetivo_mes WHERE MES BETWEEN ? AND ? ORDER BY MES, ID_TEC",
                (RowCallbackHandler) rs -> out.computeIfAbsent(YearMonth.parse(rs.getString("MES")), k -> new LinkedHashMap<>())
                        .put(rs.getInt("ID_TEC"), nivel(rs)),
                desde.toString(), hasta.toString());
        return out;
    }

    // ── Papeles y registro ────────────────────────────────────────────────────

    public Map<Integer, String> papeles() {
        Map<Integer, String> out = new HashMap<>();
        jdbc.query("SELECT ID_TEC, PAPEL_ESTADISTICA FROM Tecnico",
                (RowCallbackHandler) rs -> out.put(rs.getInt("ID_TEC"), rs.getString("PAPEL_ESTADISTICA")));
        return out;
    }

    /** Últimos cambios de las tablas, los objetivos, los papeles y los días que no viene (cambian niveles), con la calibración
     *  y la igualación del día 1 y los cambios desde Datos y método de Estadísticas (EDITAR_PUNTOS). Fechas como las de Logs. */
    public List<Cambio> registro(int limite) {
        return jdbc.query("SELECT FECHA, NOMBRE_USUARIO, ACCION, DETALLE FROM Log_Actividad WHERE ACCION IN"
                        + " ('PUNTOS_FILA','ESTIMACION_CARGA','OBJETIVOS_RENDIMIENTO','CALIBRACION_PUNTOS','PAPEL_ESTADISTICA',"
                        + "'IGUALACION_GLASS','AUSENCIA','EDITAR_PUNTOS')"
                        + " ORDER BY FECHA DESC, ID_LOG DESC LIMIT ?",
                (rs, i) -> new Cambio(rs.getTimestamp("FECHA").toLocalDateTime(), rs.getString("NOMBRE_USUARIO"),
                        rs.getString("ACCION"), rs.getString("DETALLE")), limite);
    }
}
