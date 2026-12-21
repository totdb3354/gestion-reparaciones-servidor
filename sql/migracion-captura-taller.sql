-- ══════════════════════════════════════════════════════════════════════════════
-- migracion-captura-taller.sql — marca «Pantalla rota» del formulario de glass (spec 2026-12-21-captura-taller).
-- Aditiva: el servidor anterior no lee estas columnas, así que volver atrás es solo volver al código anterior.
-- ORDEN DE APLICACIÓN: migración → servidor → web. Antes de aplicar, hacer una copia de la base.
-- REEJECUCIÓN: NO idempotente (el ALTER falla si ya está hecha): mirar antes la vista previa (1).
-- El ADD CONSTRAINT … FOREIGN KEY puede copiar la tabla y bloquear la escritura en Reparacion unos segundos (como en
-- migracion-cliente-por-trabajo.sql): aplicarla en un momento sin actividad y cronometrarla antes en preprod.
-- 1) Vista previa. 2) Migración. 3) Comprobación.
-- Vuelta atrás (solo si hace falta quitar las columnas; el servidor anterior funciona con ellas puestas):
-- ALTER TABLE Reparacion DROP FOREIGN KEY fk_rep_pantalla_rota_tec, DROP COLUMN PANTALLA_ROTA_TEC, DROP COLUMN PANTALLA_ROTA;
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT COUNT(*) AS YA_HAY_PANTALLA_ROTA FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Reparacion'
   AND COLUMN_NAME IN ('PANTALLA_ROTA', 'PANTALLA_ROTA_TEC');                     -- 0

-- 2) Migración ────────────────────────────────────────────────────────────────
ALTER TABLE Reparacion
    ADD COLUMN PANTALLA_ROTA     ENUM('GLASS','ABRIR') NULL
        COMMENT 'Solo filas AG: cómo se rompió la pantalla según el técnico de glass (2026-12-21)' AFTER ID_REP_ABRIR,
    ADD COLUMN PANTALLA_ROTA_TEC INT NULL
        COMMENT 'Solo filas AG: a quién se carga la rotura, fijado al guardar' AFTER PANTALLA_ROTA,
    ADD CONSTRAINT fk_rep_pantalla_rota_tec FOREIGN KEY (PANTALLA_ROTA_TEC) REFERENCES Tecnico (ID_TEC);

-- 3) Comprobación ─────────────────────────────────────────────────────────────
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Reparacion'
   AND COLUMN_NAME IN ('PANTALLA_ROTA', 'PANTALLA_ROTA_TEC');                     -- 2 filas, YES
SELECT COUNT(*) AS CON_MARCA FROM Reparacion WHERE PANTALLA_ROTA IS NOT NULL;     -- 0
