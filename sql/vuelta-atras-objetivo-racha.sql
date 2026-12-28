-- ══════════════════════════════════════════════════════════════════════════════
-- vuelta-atras-objetivo-racha.sql — deshace sql/migracion-objetivo-racha.sql. Las columnas nuevas se quedan (la 1.18.3, o
-- la versión anterior a la 1.18.4 que haya, no las lee). El mes en curso se borra para que esa versión lo rehaga con su regla.
-- Si OBJ_PESO_MEJOR ya no está en 25 (se cambió en Objetivos), el UPDATE no lo toca: se queda el valor que se eligió.
-- ORDEN OBLIGATORIO:
--   a) PARAR el servidor NUEVO (el de la racha). Si sigue arrancado cuando se borra el mes, su siguiente tarea de cada hora
--      ve el mes sin niveles y lo vuelve a calcular con la regla por racha.
--   b) Con el servidor parado: este script (1) Vista previa, 2) Vuelta atrás, 3) Comprobación).
--   c) Arrancar la versión anterior: rehace el mes con su regla en su primera tarea de cada hora (unos 3 minutos después de arrancar).
--      Mientras tanto el panel no tiene niveles del mes y usa su respaldo.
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
