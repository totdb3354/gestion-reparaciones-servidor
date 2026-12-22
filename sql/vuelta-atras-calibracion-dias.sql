-- ══════════════════════════════════════════════════════════════════════════════
-- vuelta-atras-calibracion-dias.sql — deja Dificultad_puntos como antes de migracion-calibracion-dias.sql. Lanzarla ENTERA,
-- con el servidor nuevo ya PARADO y antes de arrancar el anterior (si no, la tarea de cada hora vuelve a calibrar).
-- El cliente sale con error (código 1) al primer fallo. Sin la copia Dificultad_puntos_antes_cal falla en la primera
-- sentencia, sin tocar nada.
-- Partes: 1) Vista previa. 2) Vuelta atrás. 3) Comprobación.
-- Devuelve de la copia PUNTOS, PUNTOS_ERP, A_MANO, MINUTOS, CASOS y CALCULADO_AT de TODAS las filas (también glass, marco,
-- láser y las reglas): lo cambiado desde el despliegue se pierde (la vista previa lo enseña). Borra la marca
-- CALIBRACION_MES, quita MEDIDO y MARGEN y renombra la copia a Dificultad_puntos_cal_devuelta (así se puede volver a migrar).
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
SET SESSION lock_wait_timeout = 10;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT COUNT(*) AS FILAS_DE_LA_COPIA FROM Dificultad_puntos_antes_cal;         -- tiene que dar 21; con 0 no seguir. Si la tabla no existe: ERROR y el cliente sale aquí
SELECT d.CLAVE, d.PUNTOS AS AHORA, a.PUNTOS AS ANTES, d.A_MANO AS A_MANO_AHORA, a.A_MANO AS A_MANO_ANTES
  FROM Dificultad_puntos d JOIN Dificultad_puntos_antes_cal a ON a.CLAVE = d.CLAVE
 WHERE NOT (d.PUNTOS <=> a.PUNTOS AND d.PUNTOS_ERP <=> a.PUNTOS_ERP AND d.A_MANO <=> a.A_MANO
            AND d.MINUTOS <=> a.MINUTOS AND d.CASOS <=> a.CASOS AND d.CALCULADO_AT <=> a.CALCULADO_AT)
 ORDER BY d.CLAVE;                                                              -- lo que se devuelve (las seis columnas, comparadas con <=>)
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE = 'CALIBRACION_MES';

-- 2) Vuelta atrás ─────────────────────────────────────────────────────────────
UPDATE Dificultad_puntos d JOIN Dificultad_puntos_antes_cal a ON a.CLAVE = d.CLAVE
   SET d.PUNTOS = a.PUNTOS, d.PUNTOS_ERP = a.PUNTOS_ERP, d.A_MANO = a.A_MANO, d.MINUTOS = a.MINUTOS, d.CASOS = a.CASOS,
       d.CALCULADO_AT = a.CALCULADO_AT;
DELETE FROM Parametro WHERE CLAVE = 'CALIBRACION_MES';
-- Si el servidor nuevo ya igualó un mes nuevo, su fila de Igualacion_glass se queda: la 1.18.0 no vuelve a igualar ese mes
-- y glass, marco y láser quedan con los valores de la copia hasta el mes siguiente.
ALTER TABLE Dificultad_puntos DROP COLUMN IF EXISTS MEDIDO, DROP COLUMN IF EXISTS MARGEN;
RENAME TABLE Dificultad_puntos_antes_cal TO Dificultad_puntos_cal_devuelta;
-- (si Dificultad_puntos_cal_devuelta ya existía de otra vuelta atrás, este RENAME da error: lo de arriba ya está hecho;
--  borrar la vieja a mano y renombrar la copia a mano)

-- 3) Comprobación (solo lee) ─────────────────────────────────────────────────
SELECT CLAVE, PUNTOS, PUNTOS_ERP, A_MANO, MINUTOS, CASOS FROM Dificultad_puntos ORDER BY CLAVE;
