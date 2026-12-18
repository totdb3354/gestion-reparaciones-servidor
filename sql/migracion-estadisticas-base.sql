-- ══════════════════════════════════════════════════════════════════════════════
-- migracion-estadisticas-base.sql — 1.14.0, Estadísticas subproyecto 1
-- (spec 2026-12-15-estadisticas-base-design §7). Aditiva salvo los valores de puntos: la vista previa los saca antes,
-- para poder volver atrás. Se puede relanzar: los valores v7 y el papel inicial solo se ponen si la columna
-- PAPEL_ESTADISTICA aún no existe (la marca de «ya migrada»), así que una segunda pasada no pisa lo que el admin haya
-- cambiado después. Hay que lanzarla entera y en una sola sesión (usa la variable @ya_migrada; si se lanza sentencia a
-- sentencia en otra sesión, la variable queda vacía y no toca ni valores ni papeles).
-- 1) Vista previa: COPIAR SU SALIDA AL GUION (son los valores de vuelta atrás).
-- 2) Migración.
-- 3) Comprobación.
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
-- Si Tecnico está bloqueada (consulta larga en horario), falla en 10 s en vez de poner en cola a todas las demás consultas.
SET SESSION lock_wait_timeout = 10;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT CLAVE, PUNTOS FROM Dificultad_puntos ORDER BY CLAVE;
SELECT COLUMN_TYPE FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Dificultad_puntos' AND COLUMN_NAME = 'PUNTOS';  -- decimal(4,2)
SELECT COUNT(*) AS YA_HAY_PAPEL FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Tecnico' AND COLUMN_NAME = 'PAPEL_ESTADISTICA';  -- 0 la primera vez
SELECT ID_TEC, ACTIVO, ES_ESTADISTICA, ES_GLASS FROM Tecnico WHERE ACTIVO = 0 AND ES_ESTADISTICA = 1;  -- fichas de quien se fue
SELECT ES_ESTADISTICA, ES_GLASS, COUNT(*) AS N FROM Tecnico GROUP BY ES_ESTADISTICA, ES_GLASS;
SELECT FECHA, NOMBRE FROM Calendario_festivo WHERE FECHA BETWEEN '2026-06-11' AND '2026-12-31' ORDER BY FECHA;

-- 2) Migración ────────────────────────────────────────────────────────────────
-- 1 si ya se migró (la columna existe): entonces no se vuelven a poner valores ni papeles.
SET @ya_migrada = (SELECT COUNT(*) FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Tecnico' AND COLUMN_NAME = 'PAPEL_ESTADISTICA');

ALTER TABLE Dificultad_puntos MODIFY PUNTOS DECIMAL(5,3) NOT NULL;

UPDATE Dificultad_puntos SET PUNTOS = CASE CLAVE
    WHEN 'bateria'  THEN 1.000 WHEN 'chasis' THEN 3.000 WHEN 'pantalla' THEN 1.500 WHEN 'glass'  THEN 0.625
    WHEN 'marco'    THEN 0.625 WHEN 'camara' THEN 0.700 WHEN 'tapa'     THEN 1.000 WHEN 'otro'   THEN 0.750
    WHEN 'pulido'   THEN 0.750 WHEN 'abrir'  THEN 0.375 WHEN 'cerrar'   THEN 0.375
    ELSE PUNTOS END
 WHERE @ya_migrada = 0;

INSERT INTO Dificultad_puntos (CLAVE, PUNTOS) VALUES
    ('laser', 0.250), ('revision', 0.200), ('puerto_carga', 1.500), ('face_id', 1.000), ('digitalizador', 1.000),
    ('comb_segunda', 0.500), ('comb_bateria_chasis', 0.250), ('comb_tope_otro', 1.500), ('comb_tope_telefono', 4.000),
    ('union_dias', 3.000)
ON DUPLICATE KEY UPDATE PUNTOS = IF(@ya_migrada = 0, VALUES(PUNTOS), PUNTOS);
-- 'tapa' ya existe desde la 0.9.7 (datos-tapa-trasera.sql); si faltara, se añade aquí sin tocar las demás:
INSERT IGNORE INTO Dificultad_puntos (CLAVE, PUNTOS) VALUES ('tapa', 1.000);

ALTER TABLE Tecnico ADD COLUMN IF NOT EXISTS PAPEL_ESTADISTICA
    ENUM('REPARACION','CRISTAL','POSVENTA','APOYO','NO_CUENTA') NOT NULL DEFAULT 'REPARACION' AFTER ES_GLASS;
UPDATE Tecnico SET PAPEL_ESTADISTICA = CASE
    WHEN ES_ESTADISTICA = 0 THEN 'NO_CUENTA'
    WHEN ES_GLASS = 1       THEN 'CRISTAL'
    ELSE 'REPARACION' END
 WHERE @ya_migrada = 0;

-- Festivos de Madrid desde que empieza el ERP (11/06/2026) que faltan; el 07/12/2026 ya está y se queda (Imad, 15/12).
INSERT IGNORE INTO Calendario_festivo (FECHA, NOMBRE, AMBITO) VALUES
    ('2026-08-15', 'Asuncion de la Virgen', 'COMUNIDAD'),
    ('2026-10-12', 'Fiesta Nacional de Espana', 'COMUNIDAD'),
    ('2026-11-02', 'Traslado de Todos los Santos', 'COMUNIDAD'),
    ('2026-11-09', 'La Almudena', 'COMUNIDAD');

-- 3) Comprobación ─────────────────────────────────────────────────────────────
SELECT CLAVE, PUNTOS FROM Dificultad_puntos ORDER BY CLAVE;       -- 21 filas, con los valores v7
SELECT PAPEL_ESTADISTICA, COUNT(*) AS N FROM Tecnico GROUP BY PAPEL_ESTADISTICA;
SELECT FECHA, NOMBRE FROM Calendario_festivo WHERE FECHA BETWEEN '2026-06-11' AND '2026-12-31' ORDER BY FECHA;

-- Vuelta atrás (solo si hace falta): poner a mano los valores de la vista previa y
--   ALTER TABLE Dificultad_puntos MODIFY PUNTOS DECIMAL(4,2) NOT NULL;
-- PAPEL_ESTADISTICA, las claves nuevas y los festivos no molestan al servidor anterior.
