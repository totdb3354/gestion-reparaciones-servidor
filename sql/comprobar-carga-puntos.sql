-- ══════════════════════════════════════════════════════════════════════════════
-- comprobar-carga-puntos.sql — solo lee. Vale antes de la migración de la carga por puntos (base de la 1.15.0), después
-- y tras la vuelta atrás. Lo que puede no existir (tablas y columnas nuevas) se pregunta a information_schema, porque un
-- SELECT sobre una tabla que no existe para el cliente y no sale nada de lo de después. Dificultad_puntos va con SELECT *
-- (salen las columnas que tenga).
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;

-- Papel: tipo de la columna (1.15.0: los cinco; migrada: TALLER y APOYO) y técnicos por valor.
SELECT COLUMN_TYPE AS tipo_papel FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Tecnico' AND COLUMN_NAME = 'PAPEL_ESTADISTICA';
SELECT PAPEL_ESTADISTICA, COUNT(*) AS N, SUM(ACTIVO) AS ACTIVOS FROM Tecnico GROUP BY PAPEL_ESTADISTICA ORDER BY PAPEL_ESTADISTICA;

-- Roles: el ENUM (con o sin RENDIMIENTO) y cuántos lo tienen.
SELECT COLUMN_TYPE AS roles FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Usuario_Rol' AND COLUMN_NAME = 'ROL';
SELECT COUNT(*) AS CON_RENDIMIENTO FROM Usuario_Rol WHERE ROL = 'RENDIMIENTO';

-- Tablas de la carga por puntos y copias de la migración que existen (1.15.0: ninguna).
SELECT TABLE_NAME AS tabla, TABLE_ROWS AS filas_aprox, CREATE_TIME AS creada FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME IN ('Tecnico_papel_antes','Dificultad_puntos_antes','Tecnico_papel_devuelto','Dificultad_puntos_devuelto',
                      'Carga_estimacion','Objetivo_mes','Ausencia','Igualacion_glass')
 ORDER BY TABLE_NAME;

-- Dificultad_puntos: sus columnas (1.15.0: CLAVE, PUNTOS, UPDATED_AT; migrada: + PUNTOS_ERP, A_MANO, MINUTOS, CASOS,
-- CALCULADO_AT) y la tabla entera.
SELECT COLUMN_NAME AS columna, COLUMN_TYPE AS tipo FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Dificultad_puntos' ORDER BY ORDINAL_POSITION;
SELECT * FROM Dificultad_puntos ORDER BY CLAVE;

-- La última igualación de glass, si existe la tabla (sin tabla: solo un aviso).
SET @hay_igualacion = (SELECT COUNT(*) FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Igualacion_glass');
SET @sql_igualacion = IF(@hay_igualacion = 1,
    'SELECT * FROM Igualacion_glass ORDER BY MES DESC LIMIT 1',
    'SELECT ''sin tabla Igualacion_glass'' AS IGUALACION');
PREPARE ver_igualacion FROM @sql_igualacion;
EXECUTE ver_igualacion;
DEALLOCATE PREPARE ver_igualacion;
