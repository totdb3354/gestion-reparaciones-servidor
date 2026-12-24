-- ══════════════════════════════════════════════════════════════════════════════
-- migracion-objetivo-racha.sql — objetivo del mes por racha y mejor semana, a un año (spec
-- 2026-12-23-objetivo-por-racha-design §5 y §6) sobre una base que YA TIENE LA 1.18.2.
-- Aditiva: catorce columnas nuevas en Objetivo_mes (las cuatro P_ guardan los parámetros con que se calculó el mes, §6)
-- y el peso de la referencia de 20 a 25. Se puede relanzar.
-- Antes de arrancar el servidor nuevo: él rehace el mes en curso con la regla nueva en su primera tarea de cada hora
-- (ve que las filas del mes no tienen REGLA = 'RACHA' con sus cuatro P_).
-- Pasos, en orden: 1) Vista previa: COPIAR SU SALIDA AL GUION. 2) Migración. 3) Comprobación.
-- Vuelta atrás: sql/vuelta-atras-objetivo-racha.sql.
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
SET SESSION lock_wait_timeout = 10;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE LIKE 'OBJ\_%' ORDER BY CLAVE;   -- OBJ_PESO_MEJOR 20 o sin fila
SELECT COUNT(*) AS columnas_ya FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Objetivo_mes'
   AND COLUMN_NAME IN ('RACHA','RACHA_DESDE','RACHA_HASTA','RACHA_DIAS','SEMANA','SEMANA_DESDE','SEMANA_DIAS','REFERENCIA',
                       'ID_TEC_MEJOR','REGLA','P_PESO_MEDIA','P_PESO_REF','P_RACHA','P_MIN_EQUIPO');   -- 0 la primera vez, 14 si ya está
SELECT MES, PAPEL, COUNT(*) AS tecnicos, MIN(NIVEL) AS nivel_min, MAX(NIVEL) AS nivel_max, MIN(OBJETIVO) AS obj_min,
       MAX(OBJETIVO) AS obj_max, MAX(CALCULADO_AT) AS calculado
  FROM Objetivo_mes WHERE MES = DATE_FORMAT(CURDATE(), '%Y-%m') GROUP BY MES, PAPEL;   -- lo de antes, para el guion
-- Valores que la pestaña Objetivos no admite (pesos 0-100 y juntos menos de 100, racha de 5 a 120 jornadas, equipo de 1 a
-- 250). El peso de la referencia se cuenta ya con el paso de 20 a 25 de esta migración; sin fila, el valor de partida.
-- Si sale alguna fila, corregir el valor antes: si no, la pestaña Objetivos no deja guardar.
SELECT * FROM (
  SELECT COALESCE((SELECT VALOR FROM Parametro WHERE CLAVE = 'OBJ_PESO_MEDIA'), 10) AS peso_media,
         COALESCE(NULLIF((SELECT VALOR FROM Parametro WHERE CLAVE = 'OBJ_PESO_MEJOR'), 20), 25) AS peso_mejor_tras_migrar
) p WHERE peso_media + peso_mejor_tras_migrar >= 100 OR peso_media NOT BETWEEN 0 AND 100
       OR peso_mejor_tras_migrar NOT BETWEEN 0 AND 100;   -- ninguna fila
SELECT CLAVE, VALOR FROM Parametro
 WHERE (CLAVE = 'OBJ_MIN_OBJETIVO' AND VALOR NOT BETWEEN 5 AND 120)
    OR (CLAVE = 'OBJ_MIN_EQUIPO' AND VALOR NOT BETWEEN 1 AND 250);   -- ninguna fila

-- 2) Migración ────────────────────────────────────────────────────────────────
ALTER TABLE Objetivo_mes ADD COLUMN IF NOT EXISTS RACHA DECIMAL(5,2) NULL AFTER OBJETIVO,
                         ADD COLUMN IF NOT EXISTS RACHA_DESDE DATE NULL AFTER RACHA,
                         ADD COLUMN IF NOT EXISTS RACHA_HASTA DATE NULL AFTER RACHA_DESDE,
                         ADD COLUMN IF NOT EXISTS RACHA_DIAS SMALLINT NULL AFTER RACHA_HASTA,
                         ADD COLUMN IF NOT EXISTS SEMANA DECIMAL(5,2) NULL AFTER RACHA_DIAS,
                         ADD COLUMN IF NOT EXISTS SEMANA_DESDE DATE NULL AFTER SEMANA,
                         ADD COLUMN IF NOT EXISTS SEMANA_DIAS TINYINT NULL AFTER SEMANA_DESDE,
                         ADD COLUMN IF NOT EXISTS REFERENCIA DECIMAL(5,2) NULL AFTER SEMANA_DIAS,
                         ADD COLUMN IF NOT EXISTS ID_TEC_MEJOR INT NULL AFTER REFERENCIA,
                         ADD COLUMN IF NOT EXISTS REGLA VARCHAR(10) NULL AFTER ID_TEC_MEJOR,
                         ADD COLUMN IF NOT EXISTS P_PESO_MEDIA DECIMAL(5,2) NULL AFTER REGLA,
                         ADD COLUMN IF NOT EXISTS P_PESO_REF DECIMAL(5,2) NULL AFTER P_PESO_MEDIA,
                         ADD COLUMN IF NOT EXISTS P_RACHA SMALLINT NULL AFTER P_PESO_REF,
                         ADD COLUMN IF NOT EXISTS P_MIN_EQUIPO SMALLINT NULL AFTER P_RACHA;

-- El peso de la referencia del mejor arranca en 25 (spec §6); si alguien lo cambió, se queda el suyo.
UPDATE Parametro SET VALOR = 25 WHERE CLAVE = 'OBJ_PESO_MEJOR' AND VALOR = 20;

-- 3) Comprobación (solo lee) ─────────────────────────────────────────────────
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Objetivo_mes' ORDER BY ORDINAL_POSITION;
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE LIKE 'OBJ\_%' ORDER BY CLAVE;   -- OBJ_PESO_MEJOR 25 (o sin fila: el servidor usa 25)
