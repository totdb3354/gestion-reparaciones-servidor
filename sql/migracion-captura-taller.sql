-- ══════════════════════════════════════════════════════════════════════════════
-- migracion-captura-taller.sql — marca «Pantalla rota» del IMEI (spec 2026-12-23-pantalla-rota-etiqueta).
-- Aditiva: el servidor anterior no usa la tabla nueva, así que volver atrás es solo volver al código anterior.
-- ORDEN DE APLICACIÓN: migración → servidor → web. Antes de aplicar, hacer una copia de la base.
-- REEJECUCIÓN: idempotente (CREATE TABLE IF NOT EXISTS); la vista previa (1) dice si la tabla ya está.
-- 1) Vista previa. 2) Migración. 3) Comprobación.
-- Vuelta atrás (solo si hace falta quitar la tabla; el servidor anterior funciona con ella puesta):
-- DROP TABLE Pantalla_rota;
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
-- Si Tecnico/Usuario están bloqueadas (consulta larga en horario; las FK las bloquean), falla en 10 s en vez de poner en cola a todas las demás.
SET SESSION lock_wait_timeout = 10;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT COUNT(*) AS YA_HAY_TABLA FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Pantalla_rota';      -- 0

-- 2) Migración ────────────────────────────────────────────────────────────────
-- La tabla se crea con el MISMO juego de caracteres e intercalación que Reparacion.IMEI, sea cual sea en cada base: en las VMs
-- esa columna es utf8mb4_uca1400_ai_ci y la base utf8mb4_unicode_ci, y con otra intercalación la subconsulta
-- pr.IMEI = r.IMEI da ERROR 1267 y tumba las listas de asignaciones. Por eso el CREATE va en SQL dinámico (PREPARE).
-- El DDL es el de sql/crear_bd.sql; solo se añade DEFAULT CHARSET / COLLATE al final (IMEI e IMEI_ABIERTA lo heredan).
SET @cs := (SELECT CHARACTER_SET_NAME FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Reparacion' AND COLUMN_NAME = 'IMEI');
SET @co := (SELECT COLLATION_NAME FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Reparacion' AND COLUMN_NAME = 'IMEI');
SET @ddl := CONCAT('CREATE TABLE IF NOT EXISTS Pantalla_rota (
    ID_PR          INT          NOT NULL AUTO_INCREMENT,
    IMEI           VARCHAR(15)  NOT NULL,
    TIPO           ENUM(''GLASS'',''ABRIR'') NOT NULL,
    ID_TEC_CARGADO INT          NULL COMMENT ''A quién se carga la rotura, fijado al poner o cambiar la marca'',
    ID_USU_PUESTA  INT          NULL COMMENT ''Quién la puso o cambió por última vez'',
    PUESTA_AT      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ESTADO         ENUM(''ABIERTA'',''CERRADA'',''QUITADA'') NOT NULL DEFAULT ''ABIERTA'',
    ID_REP_CIERRE  VARCHAR(30)  NULL,
    CERRADA_AT     DATETIME     NULL,
    ID_USU_QUITADA INT          NULL,
    QUITADA_AT     DATETIME     NULL,
    IMEI_ABIERTA   VARCHAR(15)  GENERATED ALWAYS AS (IF(ESTADO = ''ABIERTA'', IMEI, NULL)) STORED,
    PRIMARY KEY (ID_PR),
    UNIQUE KEY uq_pantalla_rota_abierta (IMEI_ABIERTA),
    KEY idx_pantalla_rota_imei (IMEI),
    CONSTRAINT fk_pantalla_rota_tec    FOREIGN KEY (ID_TEC_CARGADO) REFERENCES Tecnico (ID_TEC),
    CONSTRAINT fk_pantalla_rota_puesta FOREIGN KEY (ID_USU_PUESTA)  REFERENCES Usuario (ID_USU) ON DELETE SET NULL,
    CONSTRAINT fk_pantalla_rota_quitada FOREIGN KEY (ID_USU_QUITADA) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
) DEFAULT CHARSET = ', @cs, ' COLLATE = ', @co);
PREPARE s_pr FROM @ddl;
EXECUTE s_pr;
DEALLOCATE PREPARE s_pr;

-- 3) Comprobación ─────────────────────────────────────────────────────────────
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Pantalla_rota' ORDER BY ORDINAL_POSITION;  -- 12 filas
SELECT COUNT(*) AS MARCAS FROM Pantalla_rota;                                                           -- 0
-- Las dos intercalaciones TIENEN QUE SER IGUALES (si no, PARAR: ERROR 1267 en las listas de asignaciones).
SELECT 'Reparacion.IMEI' AS COLUMNA, CHARACTER_SET_NAME, COLLATION_NAME FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Reparacion' AND COLUMN_NAME = 'IMEI'
UNION ALL
SELECT CONCAT('Pantalla_rota.', COLUMN_NAME), CHARACTER_SET_NAME, COLLATION_NAME FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Pantalla_rota' AND COLUMN_NAME IN ('IMEI','IMEI_ABIERTA');  -- 3 filas iguales

-- ¿Existen las 2 columnas de la versión del 21/12 en Reparacion? 2 → ejecutar el bloque de abajo (solo preprod); 0 → saltarlo.
SELECT COUNT(*) AS COLUMNAS_VIEJAS FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Reparacion' AND COLUMN_NAME IN ('PANTALLA_ROTA','PANTALLA_ROTA_TEC');

-- ── SOLO PREPROD (comentado): quitar lo de la versión del 21/12, que guardaba la marca en Reparacion ─────────────────
-- Nunca llegó a producción: en prod estas columnas no existen y este bloque NO se ejecuta.
-- ALTER TABLE Reparacion DROP FOREIGN KEY fk_rep_pantalla_rota_tec, DROP COLUMN PANTALLA_ROTA_TEC, DROP COLUMN PANTALLA_ROTA;
