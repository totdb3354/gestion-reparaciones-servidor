-- ══════════════════════════════════════════════════════════════════════════════
-- migracion-calibracion-dias.sql — calibración de la tabla de puntos por «días mezclados» (spec
-- 2026-12-22-calibracion-dias-mezclados-design §6) sobre una base que YA TIENE LA 1.18.0 (carga por puntos).
-- Aditiva: dos columnas nuevas y una copia. Lanzarla ENTERA y en UNA sesión
-- (mariadb ... < sql/migracion-calibracion-dias.sql): usa una tabla temporal. Antes de arrancar el servidor nuevo.
-- 0) Valores v7 de referencia (temporal). 1) Vista previa: COPIAR SU SALIDA AL GUION. 2) Migración. 3) Comprobación.
-- Se puede relanzar mientras el servidor nuevo no haya calibrado: la copia Dificultad_puntos_antes_cal se llena solo la
-- primera vez y todas las decisiones salen de ella. Después de la primera calibración, NO: borraría la medida.
-- Vuelta atrás: sql/vuelta-atras-calibracion-dias.sql.
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
SET SESSION lock_wait_timeout = 10;

-- 0) Valores v7 de referencia (solo en esta sesión) ───────────────────────────
-- CLAVE copia la intercalación de Dificultad_puntos.CLAVE (si no, los JOIN dan ERROR 1267; ver migracion-carga-puntos.sql).
CREATE TEMPORARY TABLE Valores_v7 AS SELECT CLAVE, PUNTOS AS V7 FROM Dificultad_puntos WHERE 1 = 0;
ALTER TABLE Valores_v7 ADD PRIMARY KEY (CLAVE);
INSERT INTO Valores_v7 (CLAVE, V7) VALUES
    ('bateria', 1.000), ('chasis', 3.000), ('pantalla', 1.500), ('puerto_carga', 1.500), ('camara', 0.700),
    ('face_id', 1.000), ('digitalizador', 1.000), ('tapa', 1.000), ('otro', 0.750), ('pulido', 0.750);

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT d.CLAVE, d.PUNTOS, d.PUNTOS_ERP, d.A_MANO, v.V7, d.PUNTOS <> v.V7 AS DISTINTO_DE_V7
  FROM Dificultad_puntos d JOIN Valores_v7 v ON v.CLAVE = d.CLAVE ORDER BY d.CLAVE;
-- ↑ las calibrables con DISTINTO_DE_V7 1 quedarán «a mano»; puerto_carga en 1,5 pasa a 1,2 (si no, se queda y va a mano)
SELECT COUNT(*) AS copia_ya FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Dificultad_puntos_antes_cal';                 -- 0 la primera vez
SELECT COUNT(*) AS columnas_ya FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Dificultad_puntos' AND COLUMN_NAME IN ('MEDIDO','MARGEN');   -- 0 la primera vez
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE = 'CALIBRACION_MES';                              -- vacío en producción
-- MEDIDO no existe antes de la primera pasada: se mira solo si la columna está. Glass, marco y láser quedan fuera:
-- conservan su CALCULADO_AT (lo pone la igualación) y la migración no lo toca.
SET @ya_calibradas = IF((SELECT COUNT(*) FROM information_schema.COLUMNS
                          WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Dificultad_puntos' AND COLUMN_NAME = 'MEDIDO') > 0,
    'SELECT COUNT(*) AS ya_calibradas FROM Dificultad_puntos WHERE MEDIDO IS NOT NULL OR (CALCULADO_AT IS NOT NULL AND CLAVE NOT IN (''glass'',''marco'',''laser''))',
    'SELECT COUNT(*) AS ya_calibradas FROM Dificultad_puntos WHERE CALCULADO_AT IS NOT NULL AND CLAVE NOT IN (''glass'',''marco'',''laser'')');
PREPARE ya_calibradas FROM @ya_calibradas;
EXECUTE ya_calibradas;      -- tiene que dar 0: si no, la migración ya se aplicó y el servidor ha calibrado; volver a pasarla pisaría esos valores — parar
DEALLOCATE PREPARE ya_calibradas;

-- 2) Migración ────────────────────────────────────────────────────────────────
-- Copia de antes, una sola vez: la vuelta atrás y las decisiones de abajo salen de ella.
CREATE TABLE IF NOT EXISTS Dificultad_puntos_antes_cal AS
    SELECT CLAVE, PUNTOS, PUNTOS_ERP, A_MANO, MINUTOS, CASOS, CALCULADO_AT FROM Dificultad_puntos WHERE 1 = 0;
INSERT INTO Dificultad_puntos_antes_cal (CLAVE, PUNTOS, PUNTOS_ERP, A_MANO, MINUTOS, CASOS, CALCULADO_AT)
    SELECT CLAVE, PUNTOS, PUNTOS_ERP, A_MANO, MINUTOS, CASOS, CALCULADO_AT FROM Dificultad_puntos
     WHERE NOT EXISTS (SELECT 1 FROM Dificultad_puntos_antes_cal);

ALTER TABLE Dificultad_puntos ADD COLUMN IF NOT EXISTS MEDIDO DECIMAL(5,3) NULL AFTER CASOS,
                              ADD COLUMN IF NOT EXISTS MARGEN DECIMAL(5,1) NULL AFTER MEDIDO;

-- Puerto de carga (§6.3): en la v7 sin tocar (1,5) pasa a 1,2; si alguien lo cambió, se queda su valor y va «a mano».
UPDATE Dificultad_puntos d JOIN Dificultad_puntos_antes_cal a ON a.CLAVE = d.CLAVE
   SET d.PUNTOS = IF(a.PUNTOS = 1.5, 1.2, a.PUNTOS), d.PUNTOS_ERP = 1.2, d.A_MANO = (a.PUNTOS <> 1.5)
 WHERE d.CLAVE = 'puerto_carga';

-- Filas calibrables (§6.4): en su v7, valor del ERP = el vigente y sin marca; cambiadas a mano con la 1.18.0, «a mano»
-- (para que la calibración no las pise), con la v7 como valor del ERP hasta la primera calibración.
UPDATE Dificultad_puntos d JOIN Dificultad_puntos_antes_cal a ON a.CLAVE = d.CLAVE JOIN Valores_v7 v ON v.CLAVE = d.CLAVE
   SET d.PUNTOS = a.PUNTOS, d.PUNTOS_ERP = IF(a.PUNTOS = v.V7, a.PUNTOS, v.V7), d.A_MANO = (a.PUNTOS <> v.V7)
 WHERE d.CLAVE IN ('chasis','pantalla','tapa','camara','face_id','digitalizador','otro','pulido');

-- Lo que dejó la calibración por tiempo (apagada el 22/12) se quita de la batería y las calibrables: lo llena la primera
-- calibración. Glass, marco y láser conservan su CALCULADO_AT (lo pone la igualación).
UPDATE Dificultad_puntos SET MINUTOS = NULL, CASOS = NULL, CALCULADO_AT = NULL, MEDIDO = NULL, MARGEN = NULL
 WHERE CLAVE IN ('bateria','chasis','pantalla','tapa','camara','puerto_carga','face_id','digitalizador','otro','pulido');

-- 3) Comprobación (solo lee) ─────────────────────────────────────────────────
SELECT CLAVE, PUNTOS, PUNTOS_ERP, A_MANO, MEDIDO, MARGEN, MINUTOS, CASOS, CALCULADO_AT FROM Dificultad_puntos ORDER BY CLAVE;
SELECT COUNT(*) AS filas_copiadas FROM Dificultad_puntos_antes_cal;                              -- 21
