-- ══════════════════════════════════════════════════════════════════════════════
-- vuelta-atras-carga-puntos.sql — deja la base como la quiere el servidor de la 1.15.0. Lanzarla ENTERA, con el servidor
-- nuevo ya parado o justo antes de arrancar el anterior (si no, la tarea de cada hora vuelve a escribir).
-- Sin la copia Tecnico_papel_antes SE PARA en la primera sentencia sin tocar nada (entonces, el reparto de la vista previa
-- de la migración, a mano, en el mismo orden de abajo).
-- Partes: 1) Vista previa. 2) Vuelta atrás. 3) Comprobación.
-- Se quedan (el servidor de la 1.15.0 no las mira; si la migración se vuelve a lanzar, las reutiliza con lo que tengan):
-- Carga_estimacion, Objetivo_mes, Ausencia, Igualacion_glass, las columnas nuevas de Dificultad_puntos, los Parametro
-- OBJ_* y CALIBRACION_MES. Las copias se renombran a *_devuelto: así la migración se puede volver a lanzar.
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
SET SESSION lock_wait_timeout = 10;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT COUNT(*) AS GUARDADOS FROM Tecnico_papel_antes;                  -- si no existe: ERROR y se para aquí
SELECT COUNT(*) AS VALORES_GUARDADOS FROM Dificultad_puntos_antes;
SELECT PAPEL_ESTADISTICA, COUNT(*) AS N FROM Tecnico GROUP BY PAPEL_ESTADISTICA;
SELECT ID_USU AS SOLO_RENDIMIENTO FROM Usuario_Rol GROUP BY ID_USU HAVING SUM(ROL = 'RENDIMIENTO') = COUNT(*);
-- ↑ si sale alguien, se queda sin roles y no podrá entrar: darle LOGISTICA o desactivarlo ANTES (desde la web)
SELECT d.CLAVE, d.PUNTOS AS AHORA, a.PUNTOS AS ANTES FROM Dificultad_puntos d JOIN Dificultad_puntos_antes a ON a.CLAVE = d.CLAVE
 WHERE d.PUNTOS <> a.PUNTOS ORDER BY d.CLAVE;                           -- lo que cambió desde el despliegue (se pierde)

-- 2) Vuelta atrás ─────────────────────────────────────────────────────────────
DELETE FROM Usuario_Rol WHERE ROL = 'RENDIMIENTO';
ALTER TABLE Usuario_Rol MODIFY ROL ENUM('TECNICO','LOGISTICA','ADMIN') NOT NULL;
UPDATE Dificultad_puntos d JOIN Dificultad_puntos_antes a ON a.CLAVE = d.CLAVE SET d.PUNTOS = a.PUNTOS;
-- Papel: primero el tipo (con TALLER, para poder escribir los cinco), después los datos, y al final los cinco de la 1.15.0.
ALTER TABLE Tecnico MODIFY PAPEL_ESTADISTICA
    ENUM('REPARACION','CRISTAL','POSVENTA','APOYO','NO_CUENTA','TALLER') NOT NULL DEFAULT 'REPARACION';
UPDATE Tecnico t JOIN Tecnico_papel_antes a ON a.ID_TEC = t.ID_TEC SET t.PAPEL_ESTADISTICA = a.PAPEL_ESTADISTICA;
UPDATE Tecnico SET PAPEL_ESTADISTICA = 'REPARACION' WHERE PAPEL_ESTADISTICA = 'TALLER';   -- altas de después del despliegue
ALTER TABLE Tecnico MODIFY PAPEL_ESTADISTICA
    ENUM('REPARACION','CRISTAL','POSVENTA','APOYO','NO_CUENTA') NOT NULL DEFAULT 'REPARACION';
RENAME TABLE Tecnico_papel_antes TO Tecnico_papel_devuelto, Dificultad_puntos_antes TO Dificultad_puntos_devuelto;
-- (si *_devuelto ya existía de otra vuelta atrás, este RENAME da error: lo de arriba ya está hecho; borrar las viejas a mano)

-- 3) Comprobación ─────────────────────────────────────────────────────────────
SELECT COLUMN_TYPE AS tipo_papel FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Tecnico' AND COLUMN_NAME = 'PAPEL_ESTADISTICA';   -- los cinco, sin TALLER
SELECT PAPEL_ESTADISTICA, COUNT(*) AS N FROM Tecnico GROUP BY PAPEL_ESTADISTICA;  -- = vista previa de la migración (+ altas en REPARACION)
SELECT COUNT(*) AS CON_RENDIMIENTO FROM Usuario_Rol WHERE ROL = 'RENDIMIENTO';    -- 0
SELECT CLAVE, PUNTOS FROM Dificultad_puntos ORDER BY CLAVE;                       -- = vista previa de la migración

-- 4) Solo si NO se va a volver a intentar (borra días que no viene y niveles guardados). No se lanza con el resto:
-- DROP TABLE Igualacion_glass, Ausencia, Objetivo_mes, Carga_estimacion;
-- ALTER TABLE Dificultad_puntos DROP COLUMN PUNTOS_ERP, DROP COLUMN A_MANO, DROP COLUMN MINUTOS, DROP COLUMN CASOS, DROP COLUMN CALCULADO_AT;
-- DELETE FROM Parametro WHERE CLAVE IN ('OBJ_PESO_MEDIA','OBJ_PESO_MEJOR','OBJ_MIN_EQUIPO','OBJ_MIN_OBJETIVO','CALIBRACION_MES');
