-- ══════════════════════════════════════════════════════════════════════════════
-- migracion-carga-puntos.sql — carga de técnicos por puntos (spec 2026-12-17-carga-por-puntos-design §11.1).
-- Aditiva salvo los valores de Dificultad_puntos: la vista previa los saca antes, para poder volver atrás.
-- 1) Vista previa: COPIAR SU SALIDA AL GUION (son los valores de vuelta atrás).
-- 2) Migración. 3) Comprobación.
-- Los ALTER ... ADD COLUMN y CREATE TABLE dan error si ya existen: no relanzar entera.
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT CLAVE, PUNTOS FROM Dificultad_puntos ORDER BY CLAVE;
SELECT COLUMN_TYPE FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Usuario_Rol' AND COLUMN_NAME = 'ROL';        -- enum('TECNICO','LOGISTICA','ADMIN')
SELECT COUNT(*) AS YA_HAY_PAPEL FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = 'gestion_reparaciones' AND TABLE_NAME = 'Tecnico' AND COLUMN_NAME = 'PAPEL_ESTADISTICA';  -- 0
SELECT FECHA, NOMBRE FROM Calendario_festivo WHERE FECHA BETWEEN '2026-07-06' AND '2026-12-31' ORDER BY FECHA;

-- 2) Migración ────────────────────────────────────────────────────────────────
ALTER TABLE Usuario_Rol MODIFY ROL ENUM('TECNICO','LOGISTICA','ADMIN','RENDIMIENTO') NOT NULL;

ALTER TABLE Dificultad_puntos
    MODIFY PUNTOS DECIMAL(5,3) NOT NULL,
    ADD COLUMN PUNTOS_ERP   DECIMAL(5,3) NULL                  AFTER PUNTOS,
    ADD COLUMN A_MANO       BOOLEAN      NOT NULL DEFAULT FALSE AFTER PUNTOS_ERP,
    ADD COLUMN MINUTOS      DECIMAL(5,1) NULL                  AFTER A_MANO,
    ADD COLUMN CASOS        INT          NULL                  AFTER MINUTOS,
    ADD COLUMN CALCULADO_AT DATETIME     NULL                  AFTER CASOS;

UPDATE Dificultad_puntos SET PUNTOS = CASE CLAVE
    WHEN 'bateria'  THEN 1.000 WHEN 'chasis' THEN 3.000 WHEN 'pantalla' THEN 1.500 WHEN 'glass'  THEN 0.625
    WHEN 'marco'    THEN 0.625 WHEN 'camara' THEN 0.700 WHEN 'tapa'     THEN 1.000 WHEN 'otro'   THEN 0.750
    WHEN 'pulido'   THEN 0.750 WHEN 'abrir'  THEN 0.375 WHEN 'cerrar'   THEN 0.375
    ELSE PUNTOS END;

INSERT INTO Dificultad_puntos (CLAVE, PUNTOS) VALUES
    ('laser', 0.250), ('revision', 0.200), ('puerto_carga', 1.500), ('face_id', 1.000), ('digitalizador', 1.000),
    ('comb_segunda', 0.500), ('comb_bateria_chasis', 0.250), ('comb_tope_otro', 1.500), ('comb_tope_telefono', 4.000),
    ('union_dias', 3.000)
ON DUPLICATE KEY UPDATE PUNTOS = VALUES(PUNTOS);
INSERT IGNORE INTO Dificultad_puntos (CLAVE, PUNTOS) VALUES ('tapa', 1.000);

ALTER TABLE Tecnico ADD COLUMN PAPEL_ESTADISTICA
    ENUM('TALLER','APOYO') NOT NULL DEFAULT 'TALLER' AFTER ES_GLASS;
-- Todos empiezan en Taller; el apoyo se marca a mano en Gestión › Usuarios (spec §9.3, Imad 18/12).

-- Estimación por asignación (spec §6 y §10.2): PUNTOS es el vigente; PUNTOS_ERP, el último cálculo de la noche.
CREATE TABLE Carga_estimacion (
    TIPO         ENUM('NORMAL','CHASIS','GLASS','PULIDO') NOT NULL,
    PUNTOS       DECIMAL(5,3) NOT NULL,
    PUNTOS_ERP   DECIMAL(5,3) NULL,
    A_MANO       BOOLEAN      NOT NULL DEFAULT FALSE,
    CASOS        INT          NULL,
    CALCULADO_AT DATETIME     NULL,
    PRIMARY KEY (TIPO)
);
INSERT INTO Carga_estimacion (TIPO, PUNTOS) VALUES ('NORMAL', 1.140), ('CHASIS', 3.380), ('GLASS', 1.430), ('PULIDO', 0.750);

-- Nivel y objetivo de cada técnico, fijados el día 1 de cada mes (spec §7 y §8). PUNTOS y JORNADAS son los de la ventana
-- (en horario laboral): con ellos se rehace la vista previa de los objetivos sin volver a leer 6 meses.
CREATE TABLE Objetivo_mes (
    MES          CHAR(7)      NOT NULL,              -- '2026-12'
    ID_TEC       INT          NOT NULL,
    PAPEL        VARCHAR(12)  NOT NULL,
    PUNTOS       DECIMAL(8,2) NOT NULL,
    JORNADAS     DECIMAL(6,2) NOT NULL,
    NIVEL        DECIMAL(5,2) NOT NULL,              -- el suyo o, si USA_MEDIANA, la mediana del taller
    USA_MEDIANA  BOOLEAN      NOT NULL,
    MEDIA_GRUPO  DECIMAL(5,2) NULL,
    MEJOR_GRUPO  DECIMAL(5,2) NULL,
    OBJETIVO     DECIMAL(5,2) NULL,
    CALCULADO_AT DATETIME     NOT NULL,
    PRIMARY KEY (MES, ID_TEC),
    CONSTRAINT FK_OBJETIVO_MES_TEC FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE
);

INSERT IGNORE INTO Parametro (CLAVE, VALOR) VALUES
    ('OBJ_PESO_MEDIA', 10), ('OBJ_PESO_MEJOR', 20), ('OBJ_MIN_EQUIPO', 60), ('OBJ_MIN_OBJETIVO', 20);

-- Festivos de Madrid de la ventana (desde el 06/07/2026) que faltan; los mismos que trae la 1.13.0.
INSERT IGNORE INTO Calendario_festivo (FECHA, NOMBRE, AMBITO) VALUES
    ('2026-08-15', 'Asuncion de la Virgen', 'COMUNIDAD'),
    ('2026-10-12', 'Fiesta Nacional de Espana', 'COMUNIDAD'),
    ('2026-11-02', 'Traslado de Todos los Santos', 'COMUNIDAD'),
    ('2026-11-09', 'La Almudena', 'COMUNIDAD');

-- Días enteros que no viene un técnico (spec §17). Se marcan a mano en Gestión › Usuarios › ⏱.
CREATE TABLE Ausencia (
    ID_TEC     INT      NOT NULL,
    FECHA      DATE     NOT NULL,
    CREADO_POR INT      NULL,                              -- ID_USU de quien lo marcó
    CREADO_AT  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_TEC, FECHA),
    KEY idx_ausencia_fecha (FECHA),
    CONSTRAINT FK_AUSENCIA_TEC FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE
);

-- Igualación de glass, marco y láser del día 1 (spec §10.3): la medida de cada mes, para la pestaña «Puntos por fila».
CREATE TABLE Igualacion_glass (
    MES          CHAR(7)      NOT NULL PRIMARY KEY,   -- '2026-12'
    R            DECIMAL(6,3) NULL,                   -- puntos por jornada de los días de reparación
    G            DECIMAL(6,3) NULL,                   -- lo mismo en los días de glass (con la v7)
    DIAS_R       INT          NOT NULL,
    DIAS_G       INT          NOT NULL,
    FACTOR       DECIMAL(6,4) NULL,                   -- NULL: pocos días; se quedó el valor anterior
    CALCULADO_AT DATETIME     NOT NULL
);

-- 3) Comprobación ─────────────────────────────────────────────────────────────
SELECT CLAVE, PUNTOS, PUNTOS_ERP, A_MANO FROM Dificultad_puntos ORDER BY CLAVE;   -- 21 filas, valores v7, A_MANO 0
SELECT PAPEL_ESTADISTICA, COUNT(*) AS N FROM Tecnico GROUP BY PAPEL_ESTADISTICA;  -- todos TALLER
SELECT * FROM Carga_estimacion;                                                   -- 4 filas
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE LIKE 'OBJ_%';                      -- 4 filas
SELECT FECHA, NOMBRE FROM Calendario_festivo WHERE FECHA BETWEEN '2026-07-06' AND '2026-12-31' ORDER BY FECHA;
SELECT COUNT(*) AS AUSENCIAS FROM Ausencia;  -- 0
SELECT COUNT(*) AS IGUALACIONES FROM Igualacion_glass;  -- 0 (la primera la hace la tarea de cada hora)

-- Vuelta atrás a la versión anterior (solo si hace falta):
--   1. DELETE FROM Usuario_Rol WHERE ROL = 'RENDIMIENTO';   -- la versión anterior no conoce el rol y esa persona no podría entrar
--      (si alguien SOLO tenía RENDIMIENTO, darle antes LOGISTICA o desactivarlo);
--   2. poner a mano los valores de la vista previa en Dificultad_puntos.
-- Lo demás (columnas y tablas nuevas, papel, festivos) no molesta a la versión anterior.
