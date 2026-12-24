-- ══════════════════════════════════════════════════════════════════════════════
-- vuelta-atras-objetivo-racha.sql — deshace sql/migracion-objetivo-racha.sql. Con el servidor ANTERIOR (1.18.2) ya
-- desplegado o a punto de arrancar. Las columnas nuevas se quedan (la 1.18.2 no las lee). El mes en curso se borra para
-- que la 1.18.2 lo rehaga con su regla en su primera tarea de cada hora.
-- Pasos, en orden: 1) Vista previa. 2) Vuelta atrás. 3) Comprobación.
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
SET SESSION lock_wait_timeout = 10;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE LIKE 'OBJ\_%' ORDER BY CLAVE;
SELECT MES, COUNT(*) AS filas, SUM(REGLA = 'RACHA') AS con_racha FROM Objetivo_mes
 WHERE MES = DATE_FORMAT(CURDATE(), '%Y-%m') GROUP BY MES;

-- 2) Vuelta atrás ─────────────────────────────────────────────────────────────
UPDATE Parametro SET VALOR = 20 WHERE CLAVE = 'OBJ_PESO_MEJOR' AND VALOR = 25;
DELETE FROM Objetivo_mes WHERE MES = DATE_FORMAT(CURDATE(), '%Y-%m');

-- 3) Comprobación (solo lee) ─────────────────────────────────────────────────
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE LIKE 'OBJ\_%' ORDER BY CLAVE;
SELECT COUNT(*) AS filas_del_mes FROM Objetivo_mes WHERE MES = DATE_FORMAT(CURDATE(), '%Y-%m');   -- 0
