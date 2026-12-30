-- ══════════════════════════════════════════════════════════════════════════════
-- migracion-progreso-dia.sql — la foto de cada día de cada técnico (spec 2026-12-29-progreso-tecnicos-design §3) sobre una
-- base que YA TIENE LA 1.20.0. Solo añade: una tabla vacía y un parámetro. Se puede relanzar.
-- No lanzarla entre las 00:00 y las 02:00 de Madrid (la base va en UTC).
-- Antes de arrancar el servidor nuevo. El histórico empieza el día en que se lanza: lo de antes se da por cerrado.
-- Pasos, en orden: 1) Vista previa: COPIAR SU SALIDA AL GUION. 2) Migración. 3) Comprobación.
-- Vuelta atrás: no hace falta (el servidor anterior no lee ni la tabla ni el parámetro). Si se quieren quitar, con el servidor
-- anterior ya puesto: DROP TABLE Progreso_dia; DELETE FROM Parametro WHERE CLAVE = 'PROGRESO_CERRADO_HASTA';
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
SET SESSION lock_wait_timeout = 10;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT COUNT(*) AS tabla_ya FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Progreso_dia';                        -- 0 la primera vez, 1 si ya está
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE = 'PROGRESO_CERRADO_HASTA';               -- vacío la primera vez

-- 2) Migración ────────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS Progreso_dia (
    ID_TEC        INT          NOT NULL,
    FECHA         DATE         NOT NULL,
    PCT           SMALLINT     NOT NULL,                   -- «% hecho» del panel, ya redondeado
    PCT_PENDIENTE SMALLINT     NOT NULL,                   -- lo que le quedaba, ya redondeado
    CON_OBJETIVO  BOOLEAN      NOT NULL,                   -- false: medido contra su nivel o la mediana
    HORAS         DECIMAL(4,2) NOT NULL,                   -- las del día, con la salida marcada
    PUNTOS        DECIMAL(7,2) NOT NULL,                   -- internos: nunca viajan a la vista del técnico
    CIEN          DECIMAL(7,2) NOT NULL,                   -- los puntos que eran su 100 % ese día
    CERRADO_AT    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_TEC, FECHA),
    KEY idx_progreso_dia_fecha (FECHA),
    CONSTRAINT FK_PROGRESO_DIA_TEC FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE
);
INSERT IGNORE INTO Parametro (CLAVE, VALOR) VALUES
    ('PROGRESO_CERRADO_HASTA', DATE_FORMAT(CURDATE() - INTERVAL 1 DAY, '%Y%m%d'));

-- 3) Comprobación (solo lee) ─────────────────────────────────────────────────
SELECT COUNT(*) AS columnas FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Progreso_dia';                        -- 9
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE = 'PROGRESO_CERRADO_HASTA';               -- ayer, como 20261229
SELECT COUNT(*) AS fotos FROM Progreso_dia;                                              -- 0 la primera vez
