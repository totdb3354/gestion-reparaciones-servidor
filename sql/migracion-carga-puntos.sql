-- ══════════════════════════════════════════════════════════════════════════════
-- migracion-carga-puntos.sql — carga de técnicos por puntos (spec 2026-12-17-carga-por-puntos-design §11.1) sobre una
-- base que YA TIENE LA 1.15.0 (Estadísticas): Tecnico.PAPEL_ESTADISTICA de cinco valores, Dificultad_puntos DECIMAL(5,3)
-- con las 21 claves v7 y los festivos. Sin la 1.15.0 se para en la vista previa, antes de escribir (no existe la columna).
-- Lanzarla ENTERA y en UNA sesión (mariadb ... < sql/migracion-carga-puntos.sql): usa una tabla temporal. Con el
-- servidor PARADO: la 1.15.0 no entiende el papel convertido. El cliente sale con error (código 1) al primer fallo.
-- 0) Valores v7 de referencia (temporal). 1) Vista previa: COPIAR SU SALIDA AL GUION. 2) Migración. 3) Comprobación.
-- Lo primero que escribe son las copias Tecnico_papel_antes y Dificultad_puntos_antes (la vuelta atrás). Si ya existen, SE
-- PARA AHÍ sin tocar nada: ya se migró, o falta acabar una vuelta atrás (sql/vuelta-atras-carga-puntos.sql).
-- Si se para ENTRE las dos copias (Tecnico_papel_antes está y Dificultad_puntos_antes no): no ha cambiado nada más;
-- DROP TABLE Tecnico_papel_antes y relanzarla entera.
-- Si se para DESPUÉS de las copias (por ejemplo, Tecnico bloqueada: lock_wait_timeout), relanzar en una sesión NUEVA el
-- bloque 0) (la tabla temporal se pierde al salir) y todo desde «ALTER TABLE Usuario_Rol» (el awk del guion de preprod):
-- todo lo de después se puede repetir.
-- Nunca pisa un valor de Dificultad_puntos: añade las claves que falten y deja «a mano» lo que el admin cambió.
-- En cualquier momento, sql/comprobar-carga-puntos.sql (solo lee).
-- ══════════════════════════════════════════════════════════════════════════════
USE gestion_reparaciones;
-- Si Tecnico está bloqueada (consulta larga en horario), falla en 10 s en vez de poner en cola a todas las demás.
SET SESSION lock_wait_timeout = 10;

-- 0) Valores v7 de referencia (solo en esta sesión) ───────────────────────────
-- CLAVE se copia de Dificultad_puntos.CLAVE (CREATE ... AS SELECT conserva su intercalación): en las VMs esa columna es
-- utf8mb4_uca1400_ai_ci (la del MariaDB) y la base utf8mb4_unicode_ci, y con otra intercalación los JOIN dan ERROR 1267
-- (P1b de preprod, 21/12). Así vale sea cual sea la de cada base.
CREATE TEMPORARY TABLE Valores_v7 AS SELECT CLAVE, PUNTOS AS V7 FROM Dificultad_puntos WHERE 1 = 0;
ALTER TABLE Valores_v7 ADD PRIMARY KEY (CLAVE);
INSERT INTO Valores_v7 (CLAVE, V7) VALUES
    ('bateria', 1.000), ('chasis', 3.000), ('pantalla', 1.500), ('glass', 0.625), ('marco', 0.625),
    ('puerto_carga', 1.500), ('camara', 0.700), ('face_id', 1.000), ('digitalizador', 1.000), ('tapa', 1.000),
    ('otro', 0.750), ('pulido', 0.750), ('laser', 0.250), ('abrir', 0.375), ('cerrar', 0.375), ('revision', 0.200),
    ('comb_segunda', 0.500), ('comb_bateria_chasis', 0.250), ('comb_tope_otro', 1.500), ('comb_tope_telefono', 4.000),
    ('union_dias', 3.000);

-- 1) Vista previa (no cambia nada) ────────────────────────────────────────────
SELECT COLUMN_TYPE AS tipo_papel FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Tecnico' AND COLUMN_NAME = 'PAPEL_ESTADISTICA';   -- los cinco de la 1.15.0
SELECT PAPEL_ESTADISTICA, COUNT(*) AS N, SUM(ACTIVO) AS ACTIVOS FROM Tecnico GROUP BY PAPEL_ESTADISTICA ORDER BY PAPEL_ESTADISTICA;
SELECT CASE WHEN PAPEL_ESTADISTICA IN ('REPARACION','CRISTAL','TALLER') THEN 'TALLER' ELSE 'APOYO' END AS QUEDARA, COUNT(*) AS N
  FROM Tecnico GROUP BY QUEDARA ORDER BY QUEDARA;
SELECT ID_TEC, ACTIVO, PAPEL_ESTADISTICA FROM Tecnico ORDER BY ID_TEC;   -- reparto por técnico: vuelta atrás si faltara la copia
SELECT d.CLAVE, d.PUNTOS, v.V7, d.PUNTOS <> v.V7 AS DISTINTO_DE_V7
  FROM Dificultad_puntos d LEFT JOIN Valores_v7 v ON v.CLAVE = d.CLAVE ORDER BY d.CLAVE;
-- ↑ los DISTINTO_DE_V7 1 quedarán «a mano» si la clave la calcula el ERP (todas menos revision, comb_* y union_dias)
SELECT v.CLAVE AS FALTA FROM Valores_v7 v LEFT JOIN Dificultad_puntos d ON d.CLAVE = v.CLAVE WHERE d.CLAVE IS NULL;  -- vacío
SELECT COLUMN_TYPE AS roles FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'Usuario_Rol' AND COLUMN_NAME = 'ROL';            -- sin RENDIMIENTO
SELECT COUNT(*) AS tablas_ya FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()
   AND TABLE_NAME IN ('Tecnico_papel_antes','Dificultad_puntos_antes','Carga_estimacion','Objetivo_mes','Ausencia','Igualacion_glass');  -- 0

-- 2) Migración ────────────────────────────────────────────────────────────────
-- Copias de antes. SIN «IF NOT EXISTS» a propósito: si ya están, el cliente se para aquí y no toca nada.
CREATE TABLE Tecnico_papel_antes AS SELECT ID_TEC, PAPEL_ESTADISTICA, NOW() AS GUARDADO_AT FROM Tecnico;
CREATE TABLE Dificultad_puntos_antes AS SELECT CLAVE, PUNTOS FROM Dificultad_puntos;

ALTER TABLE Usuario_Rol MODIFY ROL ENUM('TECNICO','LOGISTICA','ADMIN','RENDIMIENTO') NOT NULL;

-- Grupo (spec §9.3; Imad 18/12 y 21/12): un solo equipo. Primero se añade TALLER, después se convierte y al final quedan dos.
ALTER TABLE Tecnico MODIFY PAPEL_ESTADISTICA
    ENUM('REPARACION','CRISTAL','POSVENTA','APOYO','NO_CUENTA','TALLER') NOT NULL DEFAULT 'TALLER';
UPDATE Tecnico SET PAPEL_ESTADISTICA = CASE
    WHEN PAPEL_ESTADISTICA IN ('REPARACION','CRISTAL','TALLER') THEN 'TALLER'
    WHEN PAPEL_ESTADISTICA IN ('APOYO','POSVENTA','NO_CUENTA') THEN 'APOYO'
    ELSE PAPEL_ESTADISTICA END;
ALTER TABLE Tecnico MODIFY PAPEL_ESTADISTICA ENUM('TALLER','APOYO') NOT NULL DEFAULT 'TALLER';

-- Valor del ERP y valor a mano (spec §10). PUNTOS ya es DECIMAL(5,3) desde la 1.15.0.
ALTER TABLE Dificultad_puntos
    ADD COLUMN IF NOT EXISTS PUNTOS_ERP   DECIMAL(5,3) NULL                   AFTER PUNTOS,
    ADD COLUMN IF NOT EXISTS A_MANO       BOOLEAN      NOT NULL DEFAULT FALSE AFTER PUNTOS_ERP,
    ADD COLUMN IF NOT EXISTS MINUTOS      DECIMAL(5,1) NULL                   AFTER A_MANO,
    ADD COLUMN IF NOT EXISTS CASOS        INT          NULL                   AFTER MINUTOS,
    ADD COLUMN IF NOT EXISTS CALCULADO_AT DATETIME     NULL                   AFTER CASOS;

-- Las claves que falten, con su v7. Las que están no se tocan.
INSERT IGNORE INTO Dificultad_puntos (CLAVE, PUNTOS) SELECT CLAVE, V7 FROM Valores_v7;

-- Lo que el admin cambió desde la 1.15.0 (ni v7 ni último valor del ERP) queda «a mano» en las claves que calcula el ERP
-- (medibles por tiempo y las tres igualadas): si no, la primera calibración o igualación lo pisaría (spec §10).
UPDATE Dificultad_puntos d JOIN Valores_v7 v ON v.CLAVE = d.CLAVE
   SET d.A_MANO = TRUE
 WHERE d.CLAVE IN ('bateria','chasis','pantalla','camara','tapa','puerto_carga','face_id','digitalizador','otro','pulido',
                   'abrir','cerrar','glass','marco','laser')
   AND d.PUNTOS <> v.V7 AND (d.PUNTOS_ERP IS NULL OR d.PUNTOS <> d.PUNTOS_ERP);

-- Carga por puntos: estimación por asignación (PUNTOS es el vigente; PUNTOS_ERP, el último cálculo de la noche).
CREATE TABLE IF NOT EXISTS Carga_estimacion (
    TIPO         ENUM('NORMAL','CHASIS','GLASS','PULIDO') NOT NULL,
    PUNTOS       DECIMAL(5,3) NOT NULL,
    PUNTOS_ERP   DECIMAL(5,3) NULL,
    A_MANO       BOOLEAN      NOT NULL DEFAULT FALSE,
    CASOS        INT          NULL,
    CALCULADO_AT DATETIME     NULL,
    PRIMARY KEY (TIPO)
);
INSERT IGNORE INTO Carga_estimacion (TIPO, PUNTOS) VALUES ('NORMAL', 1.140), ('CHASIS', 3.380), ('GLASS', 1.430), ('PULIDO', 0.750);

-- Nivel y objetivo de cada técnico, fijados el día 1 de cada mes. PUNTOS y JORNADAS son los de la ventana
-- (en horario laboral): con ellos se rehace la vista previa de los objetivos sin volver a leer 6 meses.
CREATE TABLE IF NOT EXISTS Objetivo_mes (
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

-- Días enteros que no viene un técnico (spec §17). Se marcan a mano en Gestión › Usuarios › ⏱.
CREATE TABLE IF NOT EXISTS Ausencia (
    ID_TEC     INT      NOT NULL,
    FECHA      DATE     NOT NULL,
    CREADO_POR INT      NULL,                              -- ID_USU de quien lo marcó
    CREADO_AT  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_TEC, FECHA),
    KEY idx_ausencia_fecha (FECHA),
    CONSTRAINT FK_AUSENCIA_TEC FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE
);

-- Igualación de glass, marco y láser del día 1 (spec §10.3): la medida de cada mes, para la pestaña «Puntos por fila».
CREATE TABLE IF NOT EXISTS Igualacion_glass (
    MES          CHAR(7)      NOT NULL PRIMARY KEY,   -- '2026-12'
    R            DECIMAL(6,3) NULL,                   -- puntos por jornada de los días de reparación
    G            DECIMAL(6,3) NULL,                   -- lo mismo en los días de glass (con la v7)
    DIAS_R       INT          NOT NULL,
    DIAS_G       INT          NOT NULL,
    FACTOR       DECIMAL(6,4) NULL,                   -- NULL: pocos días; se quedó el valor anterior
    CALCULADO_AT DATETIME     NOT NULL
);

INSERT IGNORE INTO Parametro (CLAVE, VALOR) VALUES
    ('OBJ_PESO_MEDIA', 10), ('OBJ_PESO_MEJOR', 20), ('OBJ_MIN_EQUIPO', 60), ('OBJ_MIN_OBJETIVO', 20);
-- Sin festivos: ya los trae la 1.15.0 (migracion-estadisticas-base.sql).

-- 3) Comprobación ─────────────────────────────────────────────────────────────
SELECT PAPEL_ESTADISTICA, COUNT(*) AS N FROM Tecnico GROUP BY PAPEL_ESTADISTICA;   -- solo TALLER y APOYO, con los N de «QUEDARA»
SELECT COUNT(*) AS GUARDADOS FROM Tecnico_papel_antes;                             -- = técnicos de la vista previa
SELECT CLAVE, PUNTOS, PUNTOS_ERP, A_MANO FROM Dificultad_puntos ORDER BY CLAVE;    -- 21; PUNTOS como en la vista previa; A_MANO 1 solo con DISTINTO_DE_V7 1 (y clave del ERP)
SELECT COUNT(*) AS CARGA_ESTIMACION FROM Carga_estimacion;                         -- 4
SELECT CLAVE, VALOR FROM Parametro WHERE CLAVE LIKE 'OBJ_%' ORDER BY CLAVE;        -- 4
SELECT COUNT(*) AS AUSENCIAS FROM Ausencia;                                         -- 0
SELECT COUNT(*) AS IGUALACIONES FROM Igualacion_glass;                              -- 0 (la primera la hace la tarea de cada hora)
