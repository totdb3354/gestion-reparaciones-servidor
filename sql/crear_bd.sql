-- ══════════════════════════════════════════════════════════════════════════════
-- crear_bd.sql  —  Reset completo + creación desde cero
-- Se puede relanzar cuantas veces se quiera — borra y recrea todo.
-- ══════════════════════════════════════════════════════════════════════════════

CREATE DATABASE IF NOT EXISTS gestion_reparaciones
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE gestion_reparaciones;
SET NAMES utf8mb4;

SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS Igualacion_glass;
DROP TABLE IF EXISTS Ausencia;
DROP TABLE IF EXISTS Objetivo_mes;
DROP TABLE IF EXISTS Carga_estimacion;
DROP TABLE IF EXISTS Horario_Dia;
DROP TABLE IF EXISTS Horario_Periodo;
DROP TABLE IF EXISTS Pedido_asociacion_revisar;
DROP TABLE IF EXISTS Pedido_asociacion_pasada;
DROP TABLE IF EXISTS Pedido_fila_cambio;
DROP TABLE IF EXISTS Pedido_fila;
DROP TABLE IF EXISTS Pedido_lectura;
DROP TABLE IF EXISTS Taller_descarte;
DROP TABLE IF EXISTS Taller_vuelta_ignorada;
DROP TABLE IF EXISTS Taller_hecho;
DROP TABLE IF EXISTS Taller_aviso;
DROP TABLE IF EXISTS Taller_cambio;
DROP TABLE IF EXISTS Nsys_evento;
DROP TABLE IF EXISTS Nsys_importacion;
DROP TABLE IF EXISTS Nsys_movil;
DROP TABLE IF EXISTS Nsys_producto;
DROP TABLE IF EXISTS Nsys_ubicacion;
DROP TABLE IF EXISTS Envio_Telefono;
DROP TABLE IF EXISTS Envio;
DROP TABLE IF EXISTS Movimiento_telefono;
DROP TABLE IF EXISTS Modelo_equivalencia;
DROP TABLE IF EXISTS Lote;
DROP TABLE IF EXISTS Log_Actividad;
DROP TABLE IF EXISTS Solicitud_Stock;
DROP TABLE IF EXISTS Reparacion_componente;
DROP TABLE IF EXISTS Compra_otro;
DROP TABLE IF EXISTS Compra_componente;
DROP TABLE IF EXISTS Proveedor_tipo_excluido;
DROP TABLE IF EXISTS Proveedor_tipo;
DROP TABLE IF EXISTS Bloque_compra;
DROP TABLE IF EXISTS Pantalla_rota;
DROP TABLE IF EXISTS Reparacion_borrador;
DROP TABLE IF EXISTS Reparacion;
DROP TABLE IF EXISTS Usuario;
DROP TABLE IF EXISTS TipoCambio;
DROP TABLE IF EXISTS Proveedor;
DROP TABLE IF EXISTS Componente;
DROP TABLE IF EXISTS Revision;
DROP TABLE IF EXISTS Telefono;
DROP TABLE IF EXISTS Cliente;
DROP TABLE IF EXISTS Parametro;
DROP TABLE IF EXISTS Tecnico;

SET FOREIGN_KEY_CHECKS = 1;

-- ── Tablas base (sin dependencias) ────────────────────────────────────────────

CREATE TABLE Componente (
    ID_COM         INT          NOT NULL AUTO_INCREMENT,
    TIPO           VARCHAR(100) NOT NULL UNIQUE,
    STOCK          INT          NOT NULL DEFAULT 0,
    STOCK_MINIMO   INT          NOT NULL DEFAULT 0,
    ACTIVO         BOOLEAN      NOT NULL DEFAULT TRUE,
    ID_COM_MASTER  INT          NULL,
    AUTO_PEDIDO    BOOLEAN      NOT NULL DEFAULT FALSE,
    FECHA_REGISTRO TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UPDATED_AT     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_COM),
    CONSTRAINT fk_componente_master FOREIGN KEY (ID_COM_MASTER) REFERENCES Componente (ID_COM)
);

CREATE TABLE Tecnico (
    ID_TEC         INT          NOT NULL AUTO_INCREMENT,
    NOMBRE         VARCHAR(100) NOT NULL,
    ACTIVO         BOOLEAN      NOT NULL DEFAULT TRUE,
    ES_ESTADISTICA BOOLEAN      NOT NULL DEFAULT TRUE,
    ES_GLASS       BOOLEAN      NOT NULL DEFAULT FALSE,
    -- Grupo (spec 2026-12-17-carga-por-puntos §9.3): un solo equipo, Taller, y el apoyo aparte (como las horas extra).
    PAPEL_ESTADISTICA ENUM('TALLER','APOYO') NOT NULL DEFAULT 'TALLER',
    PRIMARY KEY (ID_TEC)
);

-- Horario por técnico (1.11.0): periodos con fecha «desde»; sin periodos, el del taller.
CREATE TABLE Horario_Periodo (
    ID_PERIODO INT     NOT NULL AUTO_INCREMENT,
    ID_TEC     INT     NOT NULL,
    DESDE      DATE    NOT NULL,
    TALLER     BOOLEAN NOT NULL,          -- TRUE = como el taller (sin filas en Horario_Dia)
    PRIMARY KEY (ID_PERIODO),
    CONSTRAINT UQ_HORARIO_PERIODO UNIQUE (ID_TEC, DESDE),
    CONSTRAINT FK_HORARIO_PERIODO_TEC FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE
);

CREATE TABLE Horario_Dia (
    ID_PERIODO INT     NOT NULL,
    DIA_SEMANA TINYINT NOT NULL,          -- 1 = lunes … 7 = domingo (DayOfWeek.getValue())
    ENTRADA    TIME    NOT NULL,
    SALIDA     TIME    NOT NULL,
    PRIMARY KEY (ID_PERIODO, DIA_SEMANA),
    CONSTRAINT FK_HORARIO_DIA_PERIODO FOREIGN KEY (ID_PERIODO) REFERENCES Horario_Periodo (ID_PERIODO) ON DELETE CASCADE,
    CONSTRAINT CK_HORARIO_DIA CHECK (DIA_SEMANA BETWEEN 1 AND 7),
    CONSTRAINT CK_HORARIO_FRANJA CHECK (SALIDA > ENTRADA)
);

CREATE TABLE Cliente (
    ID_CLI     INT          NOT NULL AUTO_INCREMENT,
    NOMBRE     VARCHAR(150) NOT NULL,
    ACTIVO     BOOLEAN      NOT NULL DEFAULT TRUE,
    UPDATED_AT TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_CLI)
);

CREATE TABLE Telefono (
    IMEI                VARCHAR(15)  NOT NULL,
    MODELO              VARCHAR(100),
    OBSERVACION         TEXT,
    ID_CLI              INT          NULL,
    ID_LOTE             INT          NULL,
    ESTADO              ENUM('RECIBIDO','EN_REVISION','BLOQUEADO','OK','ENVIADO','DESGUACE') NULL,
    STORAGE_GB          INT          NULL,
    COLOR               VARCHAR(50)  NULL,
    GRADO_PROVEEDOR     VARCHAR(20)  NULL,
    GRADO_PROPIO        ENUM('C','B','A-','A') NULL,
    ES_ESIM             BOOLEAN      NOT NULL DEFAULT FALSE,
    PRECIO_COMPRA       DECIMAL(10,2) NULL,
    DIVISA              VARCHAR(3)   NULL,
    PRECIO_COMPRA_EUR   DECIMAL(10,2) NULL,
    ES_DEVOLUCION       BOOLEAN      NOT NULL DEFAULT FALSE,
    UPDATED_AT          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (IMEI),
    CONSTRAINT fk_telefono_cliente FOREIGN KEY (ID_CLI) REFERENCES Cliente (ID_CLI)
);

-- ── Tablas con dependencias ────────────────────────────────────────────────────

CREATE TABLE Usuario (
    ID_USU            INT          NOT NULL AUTO_INCREMENT,
    NOMBRE_USUARIO    VARCHAR(50)  NOT NULL UNIQUE,
    NOMBRE            VARCHAR(100) NOT NULL,
    ACTIVO            TINYINT(1)   NOT NULL DEFAULT 1,
    VERSION_ROLES     INT          NOT NULL DEFAULT 0,
    PASSWORD          VARCHAR(255) NOT NULL,
    -- Rol único de la 1.3.1: solo para poder volver atrás (los roles están en Usuario_Rol desde la 1.4.0).
    ROL               ENUM('ADMIN','SUPERTECNICO','TECNICO') NOT NULL,
    ID_TEC            INT          NULL,
    PASSWORD_TEMPORAL TINYINT(1)   NOT NULL DEFAULT 0,
    -- Color de la cuenta (spec 2026-12-18-color-cuenta): NULL = azul.
    COLOR             VARCHAR(20)  NULL,
    PRIMARY KEY (ID_USU),
    CONSTRAINT fk_usuario_tecnico FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC)
);

-- Roles que se suman (1.4.0): los marcados de cada usuario. ADMIN incluye LOGISTICA en el servidor, no aquí.
CREATE TABLE Usuario_Rol (
    ID_USU INT NOT NULL,
    ROL    ENUM('TECNICO','LOGISTICA','ADMIN','RENDIMIENTO') NOT NULL,
    PRIMARY KEY (ID_USU, ROL),
    CONSTRAINT fk_usuario_rol_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE CASCADE
);

CREATE TABLE Revision (
    ID_REVISION      INT          NOT NULL AUTO_INCREMENT,
    IMEI             VARCHAR(15)  NOT NULL,
    FECHA_CREACION   DATETIME     NOT NULL,
    EST_GRADO        ENUM('C','B','A-','A') NULL,
    EST_PANT         ENUM('P','G') NULL,
    EST_ID_USU       INT          NULL,
    EST_FECHA        DATETIME     NULL,
    FUN_BATERIA_PCT  TINYINT UNSIGNED NULL,
    FUN_PANT_TACTIL  BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_PANT_QUEMADA BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_PANT_MAL     BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_CAM_MANCHA   BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_CAM_LENTE    BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_ALT_SUP      BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_ALT_INF      BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_MIC          BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_FACE_ID      BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_MS           BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_MS_TEXTO     VARCHAR(100) NULL,
    FUN_BLOQUEO_OP   BOOLEAN NOT NULL DEFAULT FALSE,
    FUN_OBSERVACION  VARCHAR(500) NULL,
    FUN_ID_USU       INT          NULL,
    FUN_FECHA        DATETIME     NULL,
    UPDATED_AT       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_REVISION),
    KEY idx_revision_imei (IMEI, ID_REVISION),
    CONSTRAINT fk_revision_telefono FOREIGN KEY (IMEI) REFERENCES Telefono (IMEI),
    CONSTRAINT fk_revision_usu_est  FOREIGN KEY (EST_ID_USU) REFERENCES Usuario (ID_USU),
    CONSTRAINT fk_revision_usu_fun  FOREIGN KEY (FUN_ID_USU) REFERENCES Usuario (ID_USU)
);

CREATE TABLE Envio (
    ID_ENVIO      INT          NOT NULL AUTO_INCREMENT,
    FECHA         DATETIME     NOT NULL,
    ID_CLI        INT          NULL,
    DESTINO_TEXTO VARCHAR(150) NULL,
    REFERENCIA    VARCHAR(100) NULL,
    ID_USU        INT          NOT NULL,
    UPDATED_AT    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_ENVIO),
    CONSTRAINT fk_envio_cliente FOREIGN KEY (ID_CLI) REFERENCES Cliente (ID_CLI),
    CONSTRAINT fk_envio_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU)
);

CREATE TABLE Envio_Telefono (
    ID_ET             INT          NOT NULL AUTO_INCREMENT,
    ID_ENVIO          INT          NOT NULL,
    IMEI              VARCHAR(15)  NOT NULL,
    DEVUELTO          BOOLEAN      NOT NULL DEFAULT FALSE,
    MOTIVO_DEVOLUCION VARCHAR(255) NULL,
    FECHA_DEVOLUCION  DATETIME     NULL,
    ID_USU_DEVOLUCION INT          NULL,
    UPDATED_AT        TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_ET),
    KEY idx_et_imei (IMEI, ID_ET),
    CONSTRAINT fk_et_envio    FOREIGN KEY (ID_ENVIO)          REFERENCES Envio (ID_ENVIO),
    CONSTRAINT fk_et_telefono FOREIGN KEY (IMEI)              REFERENCES Telefono (IMEI),
    CONSTRAINT fk_et_usu_dev  FOREIGN KEY (ID_USU_DEVOLUCION) REFERENCES Usuario (ID_USU)
);

CREATE TABLE Reparacion (
    ID_REP               VARCHAR(30)  NOT NULL,
    FECHA_ASIG           DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FECHA_FIN            DATETIME,
    IMEI                 VARCHAR(15)  NOT NULL,
    ID_TEC               INT          NOT NULL,
    ID_TEC_ASIGNA        INT          NULL,
    ID_REP_ANTERIOR      VARCHAR(30),
    COMENTARIO_ASIGNACION TEXT,
    URGENTE              BOOLEAN      NOT NULL DEFAULT FALSE,
    ES_CHASIS            BOOLEAN      NOT NULL DEFAULT FALSE,
    POR_CERRAR           BOOLEAN      NOT NULL DEFAULT FALSE,
    POR_CERRAR_AT        DATETIME     NULL COMMENT 'Cuándo se marcó «por cerrar» (0.9.36); NULL sin marca',
    ENTREGADO_AT         DATETIME     NULL,
    ENTREGADO_POR        INT          NULL,
    ID_REP_ABRIR         VARCHAR(30)  NULL COMMENT 'Solo filas AG: el R… del «Abrir» que creó su entrega (2026-10-13)',
    ID_CLI               INT          NULL COMMENT 'Cliente con el que se cerró el trabajo (0.9.8); abierto: NULL',
    UPDATED_AT           TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_REP),
    CONSTRAINT Reparacion_ibfk_1 FOREIGN KEY (IMEI)            REFERENCES Telefono  (IMEI),
    CONSTRAINT fk_rep_tecnico    FOREIGN KEY (ID_TEC)          REFERENCES Tecnico   (ID_TEC),
    CONSTRAINT Reparacion_ibfk_3 FOREIGN KEY (ID_REP_ANTERIOR) REFERENCES Reparacion(ID_REP),
    CONSTRAINT fk_rep_tec_asigna FOREIGN KEY (ID_TEC_ASIGNA)   REFERENCES Tecnico   (ID_TEC),
    CONSTRAINT fk_rep_entregado_por FOREIGN KEY (ENTREGADO_POR) REFERENCES Tecnico  (ID_TEC),
    CONSTRAINT fk_reparacion_cliente FOREIGN KEY (ID_CLI)       REFERENCES Cliente  (ID_CLI)
);

-- Marca «Pantalla rota» del IMEI (spec 2026-12-23-pantalla-rota-etiqueta): una fila por marca; las cerradas y quitadas se
-- quedan como rastro. IMEI_ABIERTA (UNIQUE) garantiza una sola ABIERTA por IMEI. ID_REP_CIERRE = la R… que puso la pantalla.
CREATE TABLE Pantalla_rota (
    ID_PR          INT          NOT NULL AUTO_INCREMENT,
    IMEI           VARCHAR(15)  NOT NULL,
    TIPO           ENUM('GLASS','ABRIR') NOT NULL,
    ID_TEC_CARGADO INT          NULL COMMENT 'A quién se carga la rotura, fijado al poner o cambiar la marca',
    ID_USU_PUESTA  INT          NULL COMMENT 'Quién la puso o cambió por última vez',
    PUESTA_AT      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ESTADO         ENUM('ABIERTA','CERRADA','QUITADA') NOT NULL DEFAULT 'ABIERTA',
    ID_REP_CIERRE  VARCHAR(30)  NULL,
    CERRADA_AT     DATETIME     NULL,
    ID_USU_QUITADA INT          NULL,
    QUITADA_AT     DATETIME     NULL,
    IMEI_ABIERTA   VARCHAR(15)  GENERATED ALWAYS AS (IF(ESTADO = 'ABIERTA', IMEI, NULL)) STORED,
    PRIMARY KEY (ID_PR),
    UNIQUE KEY uq_pantalla_rota_abierta (IMEI_ABIERTA),
    KEY idx_pantalla_rota_imei (IMEI),
    CONSTRAINT fk_pantalla_rota_tec    FOREIGN KEY (ID_TEC_CARGADO) REFERENCES Tecnico (ID_TEC),
    CONSTRAINT fk_pantalla_rota_puesta FOREIGN KEY (ID_USU_PUESTA)  REFERENCES Usuario (ID_USU) ON DELETE SET NULL,
    CONSTRAINT fk_pantalla_rota_quitada FOREIGN KEY (ID_USU_QUITADA) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- Borrador del modal de reparación por componente (1:0..1 con Reparacion, entidad débil).
CREATE TABLE Reparacion_borrador (
    ID_REP     VARCHAR(30) NOT NULL,
    CONTENIDO  LONGTEXT    NOT NULL COMMENT 'Borrador del modal serializado en JSON',
    UPDATED_AT TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_REP),
    CONSTRAINT fk_borrador_reparacion FOREIGN KEY (ID_REP)
        REFERENCES Reparacion (ID_REP) ON DELETE CASCADE
);

-- ── Tablas de stock ───────────────────────────────────────────────────────────

CREATE TABLE Proveedor (
    ID_PROV    INT          NOT NULL AUTO_INCREMENT,
    NOMBRE     VARCHAR(100) NOT NULL,
    ACTIVO     BOOLEAN      NOT NULL DEFAULT TRUE,
    DIVISA     VARCHAR(3)   NOT NULL DEFAULT 'EUR',
    TIPO       ENUM('COMPONENTES','TELEFONOS') NOT NULL DEFAULT 'COMPONENTES',
    COMENTARIO TEXT,
    PRIMARY KEY (ID_PROV)
);

CREATE TABLE Lote (
    ID_LOTE      INT          NOT NULL AUTO_INCREMENT,
    BATCH_NUMBER VARCHAR(100) NOT NULL,
    ID_PROV      INT          NOT NULL,
    FECHA_IMPORT DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    NOTA         TEXT,
    UPDATED_AT   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_LOTE),
    UNIQUE KEY uq_lote_batch_prov (BATCH_NUMBER, ID_PROV),
    CONSTRAINT fk_lote_proveedor FOREIGN KEY (ID_PROV) REFERENCES Proveedor (ID_PROV)
);

ALTER TABLE Telefono ADD CONSTRAINT fk_telefono_lote FOREIGN KEY (ID_LOTE) REFERENCES Lote (ID_LOTE);

CREATE TABLE TipoCambio (
    DIVISA   VARCHAR(3)    NOT NULL,
    FECHA    DATE          NOT NULL,
    TASA     DECIMAL(10,6) NOT NULL,
    PRIMARY KEY (DIVISA, FECHA)
);

CREATE TABLE Dificultad_puntos (
    CLAVE        VARCHAR(20)  NOT NULL,
    PUNTOS       DECIMAL(5,3) NOT NULL,
    PUNTOS_ERP   DECIMAL(5,3) NULL,
    A_MANO       BOOLEAN      NOT NULL DEFAULT FALSE,
    MINUTOS      DECIMAL(5,1) NULL,
    CASOS        INT          NULL,
    MEDIDO       DECIMAL(5,3) NULL,
    MARGEN       DECIMAL(5,1) NULL,
    CALCULADO_AT DATETIME     NULL,
    UPDATED_AT   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (CLAVE)
);

INSERT INTO Dificultad_puntos (CLAVE, PUNTOS) VALUES
    ('bateria',              1.000),
    ('chasis',               3.000),
    ('pantalla',             1.500),
    ('glass',                0.625),
    ('marco',                0.625),
    ('puerto_carga',         1.200),
    ('camara',               0.700),
    ('face_id',              1.000),
    ('digitalizador',        1.000),
    ('tapa',                 1.000),
    ('otro',                 0.750),
    ('pulido',               0.750),
    ('laser',                0.250),
    ('abrir',                0.375),
    ('cerrar',               0.375),
    ('revision',             0.200),
    ('comb_segunda',         0.500),
    ('comb_bateria_chasis',  0.250),
    ('comb_tope_otro',       1.500),
    ('comb_tope_telefono',   4.000),
    ('union_dias',           3.000);

CREATE TABLE Parametro (
    CLAVE      VARCHAR(50) NOT NULL,
    VALOR      INT         NOT NULL,
    UPDATED_AT TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (CLAVE)
);

INSERT INTO Parametro (CLAVE, VALOR) VALUES
    ('PREVISION_PESO_1', 50),
    ('PREVISION_PESO_2', 30),
    ('PREVISION_PESO_3', 20);

INSERT INTO Parametro (CLAVE, VALOR) VALUES
    ('OBJ_PESO_MEDIA', 10),
    ('OBJ_PESO_MEJOR', 25),
    ('OBJ_MIN_EQUIPO', 60),
    ('OBJ_MIN_OBJETIVO', 20);

CREATE TABLE Bloque_compra (
    ID_BLOQUE    INT          NOT NULL AUTO_INCREMENT,
    ID_PROV      INT          NOT NULL,
    FECHA        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    NOTA         VARCHAR(200),
    RECONSTRUIDO BOOLEAN      NOT NULL DEFAULT FALSE,
    UPDATED_AT   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_BLOQUE),
    CONSTRAINT fk_bloque_proveedor FOREIGN KEY (ID_PROV) REFERENCES Proveedor (ID_PROV)
);

CREATE TABLE Proveedor_tipo (
    ID_PROV INT         NOT NULL,
    PREFIJO VARCHAR(10) NOT NULL,
    PRIMARY KEY (ID_PROV, PREFIJO),
    CONSTRAINT fk_provtipo_proveedor FOREIGN KEY (ID_PROV) REFERENCES Proveedor (ID_PROV) ON DELETE CASCADE
);

CREATE TABLE Proveedor_tipo_excluido (
    ID_PROV INT         NOT NULL,
    PREFIJO VARCHAR(10) NOT NULL,
    MODELO  VARCHAR(20) NOT NULL,
    PRIMARY KEY (ID_PROV, PREFIJO, MODELO),
    CONSTRAINT fk_provexcl_tipo FOREIGN KEY (ID_PROV, PREFIJO) REFERENCES Proveedor_tipo (ID_PROV, PREFIJO) ON DELETE CASCADE
);

CREATE TABLE Compra_componente (
    ID_COMPRA            INT           NOT NULL AUTO_INCREMENT,
    ID_COM               INT           NOT NULL,
    ID_PROV              INT           NOT NULL,
    ID_BLOQUE            INT,
    CANTIDAD             INT           NOT NULL,
    CANTIDAD_RECIBIDA    INT,
    ES_URGENTE           BOOLEAN       NOT NULL DEFAULT FALSE,
    FECHA_PEDIDO         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FECHA_LLEGADA        DATETIME,
    PRECIO_UNIDAD_PEDIDO DECIMAL(10,2) NOT NULL,
    DIVISA               VARCHAR(3)    NOT NULL DEFAULT 'EUR',
    PRECIO_EUR           DECIMAL(10,2) NOT NULL,
    ESTADO               ENUM('pendiente','en_camino','parcial','recibido','cancelado') NOT NULL DEFAULT 'pendiente',
    UPDATED_AT           TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_COMPRA),
    CONSTRAINT fk_compra_componente FOREIGN KEY (ID_COM)    REFERENCES Componente    (ID_COM),
    CONSTRAINT fk_compra_proveedor  FOREIGN KEY (ID_PROV)   REFERENCES Proveedor     (ID_PROV),
    CONSTRAINT fk_compra_bloque     FOREIGN KEY (ID_BLOQUE) REFERENCES Bloque_compra (ID_BLOQUE),
    INDEX idx_compra_bloque (ID_BLOQUE)
);

CREATE TABLE Compra_otro (
    ID_COMPRA_OTRO       INT           NOT NULL AUTO_INCREMENT,
    ID_PROV              INT           NOT NULL,
    ID_BLOQUE            INT,
    CONCEPTO             VARCHAR(255)  NOT NULL,
    CANTIDAD             INT           NOT NULL,
    CANTIDAD_RECIBIDA    INT,
    ES_URGENTE           BOOLEAN       NOT NULL DEFAULT FALSE,
    FECHA_PEDIDO         DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FECHA_LLEGADA        DATETIME,
    PRECIO_UNIDAD_PEDIDO DECIMAL(10,2) NOT NULL DEFAULT 0,
    DIVISA               VARCHAR(3)    NOT NULL DEFAULT 'EUR',
    PRECIO_EUR           DECIMAL(10,2) NOT NULL DEFAULT 0,
    ESTADO               ENUM('pendiente','en_camino','parcial','recibido','cancelado') NOT NULL DEFAULT 'pendiente',
    UPDATED_AT           TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_COMPRA_OTRO),
    CONSTRAINT fk_compra_otro_proveedor FOREIGN KEY (ID_PROV)   REFERENCES Proveedor     (ID_PROV),
    CONSTRAINT fk_compra_otro_bloque    FOREIGN KEY (ID_BLOQUE) REFERENCES Bloque_compra (ID_BLOQUE),
    INDEX idx_compra_otro_bloque (ID_BLOQUE)
);

-- ── Tablas de reparaciones ────────────────────────────────────────────────────

CREATE TABLE Reparacion_componente (
    ID_RC                 INT          NOT NULL AUTO_INCREMENT,
    ID_REP                VARCHAR(30)  NOT NULL,
    ID_COM                INT,
    ES_REUTILIZADO        BOOLEAN      NOT NULL DEFAULT FALSE,
    ES_INCIDENCIA         BOOLEAN      NOT NULL DEFAULT FALSE,
    ES_RESUELTO           BOOLEAN      NOT NULL DEFAULT FALSE,
    INCIDENCIA            TEXT,
    OBSERVACIONES         TEXT,
    ES_SOLICITUD          BOOLEAN      NOT NULL DEFAULT FALSE,
    DESCRIPCION_SOLICITUD TEXT,
    ESTADO_SOLICITUD      ENUM('PENDIENTE','GESTIONADA','RECHAZADA') NOT NULL DEFAULT 'PENDIENTE',
    CANTIDAD              INT          NOT NULL DEFAULT 1,
    UPDATED_AT            TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_RC),
    CONSTRAINT fk_rc_reparacion FOREIGN KEY (ID_REP) REFERENCES Reparacion (ID_REP),
    CONSTRAINT fk_rc_componente FOREIGN KEY (ID_COM) REFERENCES Componente  (ID_COM)
);

-- ── Solicitudes de stock preventivas ─────────────────────────────────────────

CREATE TABLE Solicitud_Stock (
    ID_SOL      INT          NOT NULL AUTO_INCREMENT,
    ID_COM      INT          NOT NULL,
    ID_USU      INT          NOT NULL,
    DESCRIPCION TEXT,
    ESTADO      ENUM('PENDIENTE','GESTIONADA','RECHAZADA') NOT NULL DEFAULT 'PENDIENTE',
    FECHA       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UPDATED_AT  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_SOL),
    CONSTRAINT fk_sol_componente FOREIGN KEY (ID_COM) REFERENCES Componente (ID_COM),
    CONSTRAINT fk_sol_usuario    FOREIGN KEY (ID_USU) REFERENCES Usuario    (ID_USU)
);

-- ── Log de actividad ──────────────────────────────────────────────────────────

CREATE TABLE Log_Actividad (
    ID_LOG         INT          NOT NULL AUTO_INCREMENT,
    FECHA          TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ID_USU         INT          NULL,
    NOMBRE_USUARIO VARCHAR(50)  NULL,
    ACCION         VARCHAR(50)  NOT NULL,
    DETALLE        TEXT,
    MOTIVO         TEXT,
    PRIMARY KEY (ID_LOG),
    CONSTRAINT fk_log_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- ── Trazabilidad de movimientos telefónicos ────────────────────────────────────

CREATE TABLE Movimiento_telefono (
    ID_MOV            INT          NOT NULL AUTO_INCREMENT,
    IMEI              VARCHAR(15)  NOT NULL,
    UBICACION_ORIGEN  VARCHAR(30)  NULL,
    UBICACION_DESTINO VARCHAR(30)  NOT NULL,
    FECHA             DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ID_USU            INT          NOT NULL,
    MOTIVO            VARCHAR(255) NULL,
    REFERENCIA        VARCHAR(100) NULL,
    PRIMARY KEY (ID_MOV),
    KEY idx_mov_imei (IMEI),
    CONSTRAINT fk_mov_telefono FOREIGN KEY (IMEI)   REFERENCES Telefono (IMEI),
    CONSTRAINT fk_mov_usuario  FOREIGN KEY (ID_USU) REFERENCES Usuario  (ID_USU)
);

-- ── Equivalencias de modelos ──────────────────────────────────────────────────

CREATE TABLE Modelo_equivalencia (
    TEXTO_EXTERNO  VARCHAR(100) NOT NULL,
    MODELO_INTERNO VARCHAR(100) NOT NULL,
    UPDATED_AT     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (TEXTO_EXTERNO)
);

-- ── Equivalencias de colores ──────────────────────────────────────────────────

CREATE TABLE Color_equivalencia (
    TEXTO_EXTERNO  VARCHAR(100) NOT NULL,
    COLOR_OFICIAL  VARCHAR(50)  NOT NULL,
    UPDATED_AT     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (TEXTO_EXTERNO)
);

-- ── Seed data ─────────────────────────────────────────────────────────────────

INSERT INTO Cliente (NOMBRE, ACTIVO) VALUES ('WEB', TRUE), ('OTRO', TRUE);

-- 0.9.17: espejo de NSYS (pieza 1 del módulo de teléfonos; ver sql/migracion-nsys-espejo.sql)
-- Un registro por fichero procesado. FICHERO no es único: un fichero que da ERROR se reintenta.
CREATE TABLE Nsys_importacion (
    ID_IMPORTACION    INT          NOT NULL AUTO_INCREMENT,
    FICHERO           VARCHAR(120) NOT NULL,
    FECHA_EXPORTACION DATETIME     NOT NULL COMMENT 'Items: la del nombre del fichero; maestro: su modifiedTime',
    ORIGEN            ENUM('ACTUAL','HISTORICO','MAESTRO') NOT NULL,
    EMPEZADA          DATETIME     NOT NULL,
    TERMINADA         DATETIME     NULL,
    FILAS             INT          NOT NULL DEFAULT 0,
    CAMBIOS           INT          NOT NULL DEFAULT 0,
    RESULTADO         ENUM('EN_CURSO','OK','RECHAZADO','ERROR') NOT NULL DEFAULT 'EN_CURSO',
    MENSAJE           VARCHAR(500) NULL,
    PRIMARY KEY (ID_IMPORTACION),
    KEY idx_nsys_importacion (ORIGEN, RESULTADO, FECHA_EXPORTACION)
);

-- La foto actual: una fila por móvil y lote, como en la última exportación. Con el coste de NSYS de cada lote
-- (COSTE, 0.9.22, solo para la plantilla de color); sin precios de venta.
CREATE TABLE Nsys_movil (
    IMEI_SN          VARCHAR(40)  NOT NULL COMMENT '«IMEI/SN» de NSYS: puede ser un número de serie',
    BATCH            VARCHAR(40)  NOT NULL,
    GOODS            VARCHAR(150) NULL,
    GRADE            VARCHAR(20)  NULL,
    STATUS           VARCHAR(30)  NULL,
    LOCATION         VARCHAR(80)  NOT NULL DEFAULT '' COMMENT 'Caja de NSYS tal cual; vacía = sin caja',
    SUPPLIER         VARCHAR(80)  NULL,
    COSTE            DECIMAL(10,2) NULL COMMENT '«Total cost» de NSYS de este lote (0.9.22)',
    RECEIVING_DATE   DATE         NULL,
    SOLD_DATE        DATE         NULL,
    SKU              VARCHAR(60)  NULL,
    MODELO           VARCHAR(20)  NULL COMMENT 'Código de modelo del ERP (13pro…); NULL si no está en el catálogo',
    MODELO_MAESTRO   VARCHAR(40)  NULL,
    CAPACIDAD        VARCHAR(20)  NULL,
    COLOR            VARCHAR(40)  NULL,
    GRADO_DETALLE    VARCHAR(20)  NULL,
    ES_ESIM          BOOLEAN      NOT NULL DEFAULT FALSE,
    UBICACION        VARCHAR(40)  NULL COMMENT 'Ubicación del ERP; NULL si la caja no se trae',
    UBICACION_ULTIMA VARCHAR(40)  NULL COMMENT 'Última ubicación del ERP antes de «Pedidos realizados»',
    ESTADO           ENUM('STOCK','DE_PEDIDO','NO_CUENTA','VENDIDO','BAJA') NOT NULL,
    VISTO_PRIMERO    DATETIME     NOT NULL,
    CAMBIADO         DATETIME     NOT NULL,
    PRIMARY KEY (IMEI_SN, BATCH),
    KEY idx_nsys_movil_estado (ESTADO),
    KEY idx_nsys_movil_modelo (MODELO, CAPACIDAD)
);

-- El historial para el rastro: solo se añade, nunca se modifica.
CREATE TABLE Nsys_evento (
    ID_EVENTO      BIGINT       NOT NULL AUTO_INCREMENT,
    IMEI_SN        VARCHAR(40)  NOT NULL,
    BATCH          VARCHAR(40)  NOT NULL,
    FECHA          DATETIME     NOT NULL COMMENT 'Hora de la exportación en que se vio el cambio',
    SOLO_DIA       BOOLEAN      NOT NULL DEFAULT FALSE COMMENT 'Esqueleto: fecha de NSYS sin hora',
    TIPO           ENUM('ENTRADA','UBICACION','GRADO','PRODUCTO','ESTADO','VENTA','VENTA_DESHECHA','REENTRADA') NOT NULL,
    DE             VARCHAR(150) NULL,
    A              VARCHAR(150) NULL,
    A_NSYS         VARCHAR(80)  NULL COMMENT 'En UBICACION: la caja de NSYS tal cual',
    ID_IMPORTACION INT          NULL,
    PRIMARY KEY (ID_EVENTO),
    KEY idx_nsys_evento_imei (IMEI_SN, FECHA),
    CONSTRAINT fk_nsys_evento_importacion FOREIGN KEY (ID_IMPORTACION) REFERENCES Nsys_importacion (ID_IMPORTACION)
);

-- El maestro de productos: se recarga entero cuando cambia en Drive.
CREATE TABLE Nsys_producto (
    CLAVE           VARCHAR(160) NOT NULL COMMENT '«Product Name Calidad» sin espacios y en minúsculas',
    NOMBRE          VARCHAR(150) NULL COMMENT '«Product Name» del maestro tal cual (0.9.22)',
    MODELO          VARCHAR(20)  NULL COMMENT 'Código de modelo del ERP; NULL si no está en el catálogo',
    MODELO_MAESTRO  VARCHAR(40)  NULL,
    CAPACIDAD       VARCHAR(20)  NULL,
    COLOR           VARCHAR(40)  NULL,
    CALIDAD_DETALLE VARCHAR(20)  NULL,
    SKU_WEB         VARCHAR(60)  NULL,
    SKU_AMAZON      VARCHAR(60)  NULL,
    SKU_SIN_GRADO   VARCHAR(60)  NULL,
    ES_ESIM         BOOLEAN      NOT NULL DEFAULT FALSE,
    SKU_AMAZON_ESIM  VARCHAR(60) NULL COMMENT '«SKU (Amazon) con eSIM» del maestro',
    SKU_PARTICULARES VARCHAR(60) NULL COMMENT '«SKU (stock fonestore.es) Conjunto»',
    SKU_BACKIPHONE   VARCHAR(60) NULL COMMENT '«SKU BackiPhone»',
    PRIMARY KEY (CLAVE)
);

-- Traducción de cajas de NSYS a ubicaciones del ERP. Es una tabla, no código: se ajusta sin programar.
CREATE TABLE Nsys_ubicacion (
    LOCATION     VARCHAR(80) NOT NULL COMMENT 'Caja de NSYS, texto exacto; vacía = sin caja',
    UBICACION    VARCHAR(40) NULL COMMENT 'Ubicación del ERP; NULL = no se trae',
    CUENTA_STOCK BOOLEAN     NOT NULL DEFAULT FALSE,
    ES_PEDIDO    BOOLEAN     NOT NULL DEFAULT FALSE,
    ORDEN        INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (LOCATION)
);

-- Propuesta del 16/10/2026 (spec §4.5), pendiente de que el usuario la confirme: solo cambia esta carga.
INSERT INTO Nsys_ubicacion (LOCATION, UBICACION, CUENTA_STOCK, ES_PEDIDO, ORDEN) VALUES
    ('',                                                 'En revisión',            TRUE,  FALSE,  10),
    ('Funcionalidad pendiente',                          'Devolución',             TRUE,  FALSE,  20),
    ('CAJA PULIR',                                       'Caja · Pulir',           TRUE,  FALSE,  30),
    ('CAJA GLASS',                                       'Caja · Glass',           TRUE,  FALSE,  40),
    ('CAJA REP. OFICINA',                                'Caja · Reparación',      TRUE,  FALSE,  50),
    ('C.R. Pantalla Rota',                               'Caja · Pantalla rota',   TRUE,  FALSE,  60),
    ('CAJA LISTOS',                                      'Caja · Listos',          TRUE,  FALSE,  70),
    ('AFaltaRepuestos',                                  'Esperando pieza',        FALSE, FALSE,  80),
    ('CF021',                                            'No vendible',            FALSE, FALSE,  90),
    ('Pedidos realizados',                               NULL,                     FALSE, TRUE,  100),
    ('Desguace',                                         NULL,                     FALSE, FALSE, 200),
    ('Pendiente revisar si hay error de inventario',     NULL,                     FALSE, FALSE, 210),
    ('CF018',                                            NULL,                     FALSE, FALSE, 220),
    ('CF029',                                            NULL,                     FALSE, FALSE, 230),
    ('Incidencia (pérdida, robo, transportista)',        NULL,                     FALSE, FALSE, 240),
    ('MV CF018',                                         NULL,                     FALSE, FALSE, 250),
    ('MV CF021',                                         NULL,                     FALSE, FALSE, 260),
    ('MV Desguace',                                      NULL,                     FALSE, FALSE, 270),
    ('MV Pedidos Realizados',                            NULL,                     FALSE, FALSE, 280),
    ('MV Pendiente revisar si hay error de inventario',  NULL,                     FALSE, FALSE, 290);

-- 0.9.21: SKU del taller (pieza 1; ver sql/migracion-sku-taller.sql)
-- Lo del taller por encima de NSYS, por IMEI (no por lote): un cambio por fila. Como mucho un VIGENTE por IMEI y dato (lo
-- garantiza el servidor). QUITADO: un cambio a mano que vuelve a lo de NSYS (nace cerrado). SUSTITUIDO: lo tapó otro cambio
-- del mismo dato, que apunta a él con ID_CAMBIO_ANTERIOR.
CREATE TABLE Taller_cambio (
    ID_CAMBIO          INT          NOT NULL AUTO_INCREMENT,
    IMEI_SN            VARCHAR(40)  NOT NULL COMMENT 'Como Nsys_movil.IMEI_SN',
    DATO               ENUM('COLOR','GRADO') NOT NULL,
    VALOR              VARCHAR(40)  NULL COMMENT 'Lo del taller: color del maestro o grado como NSYS ([Ms]<letra>[100]); NULL solo al volver a un NSYS sin ese dato',
    VALOR_NSYS         VARCHAR(40)  NULL COMMENT 'Lo que NSYS tenía al hacer el cambio',
    ORIGEN             ENUM('MANO','REPARACION') NOT NULL DEFAULT 'MANO',
    ID_REP             VARCHAR(30)  NULL COMMENT 'Pieza 2: la reparación que lo cambió',
    ID_USU             INT          NULL,
    MOTIVO             VARCHAR(500) NULL,
    FECHA              DATETIME     NOT NULL,
    ESTADO             ENUM('VIGENTE','PASADO','MANDA_NSYS','QUITADO','SUSTITUIDO') NOT NULL DEFAULT 'VIGENTE',
    CERRADO_EN         DATETIME     NULL,
    VALOR_CIERRE       VARCHAR(40)  NULL COMMENT 'PASADO y MANDA_NSYS: lo que NSYS tenía al cerrarse',
    ID_CAMBIO_ANTERIOR INT          NULL COMMENT 'El VIGENTE del mismo IMEI y dato al que sustituye (pasa a SUSTITUIDO)',
    PRIMARY KEY (ID_CAMBIO),
    KEY idx_taller_cambio_imei (IMEI_SN, DATO, ESTADO),
    KEY idx_taller_cambio_estado (ESTADO),
    KEY idx_taller_cambio_rep (ID_REP),
    CONSTRAINT fk_taller_cambio_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL,
    CONSTRAINT fk_taller_cambio_anterior FOREIGN KEY (ID_CAMBIO_ANTERIOR) REFERENCES Taller_cambio (ID_CAMBIO)
);

-- Pieza 2 (lo automático desde las reparaciones): lo que el taller avisa al guardar, editar o borrar una reparación sin
-- cambiar el dato (el color de un chasis que no se puede deducir, un grado que no se puede calcular, un cambio que se
-- deshace y uno que ya no se puede deshacer). Solo se añade; lo lee el rastro del IMEI.
CREATE TABLE Taller_aviso (
    ID_AVISO   INT          NOT NULL AUTO_INCREMENT,
    IMEI_SN    VARCHAR(40)  NOT NULL COMMENT 'Como Nsys_movil.IMEI_SN',
    ID_REP     VARCHAR(30)  NOT NULL COMMENT 'La reparación R… (puede estar ya borrada)',
    TIPO       ENUM('SIN_COLOR','SIN_GRADO','DESHECHO','SIN_DESHACER') NOT NULL,
    CAUSA      ENUM('BORRADA','EDITADA') NULL COMMENT 'DESHECHO y SIN_DESHACER: por qué',
    DATO       ENUM('COLOR','GRADO') NOT NULL,
    DE         VARCHAR(100) NULL COMMENT 'SIN_COLOR: el SKU; SIN_GRADO: el grado; DESHECHO y SIN_DESHACER: lo que puso la reparación',
    A          VARCHAR(40)  NULL COMMENT 'DESHECHO: lo que vuelve a valer',
    MOTIVO     VARCHAR(500) NULL COMMENT 'La pieza: «chasis chai13red nuevo»',
    ID_USU     INT          NULL,
    FECHA      DATETIME     NOT NULL,
    REVISADO_POR INT          NULL COMMENT '«Revisado» (0.9.22): quién',
    REVISADO_EN  DATETIME     NULL COMMENT '«Revisado» (0.9.22): cuándo, hora de Madrid',
    PRIMARY KEY (ID_AVISO),
    KEY idx_taller_aviso_imei (IMEI_SN, FECHA),
    KEY idx_taller_aviso_rep (ID_REP),
    CONSTRAINT fk_taller_aviso_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL,
    CONSTRAINT fk_taller_aviso_revisado FOREIGN KEY (REVISADO_POR) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- 0.9.22 pieza 2 («Por pasar a NSYS» con cuatro tarjetas): la marca «Hecho» de cada fila, una por IMEI y tarjeta. Se borra sola
-- cuando la importación ve NSYS al día; si no, «vuelve» (VOLVIO) y la fila sale otra vez.
CREATE TABLE Taller_hecho (
    IMEI_SN  VARCHAR(40) NOT NULL COMMENT 'Como Nsys_movil.IMEI_SN; en ALTA, el IMEI del taller',
    TARJETA  ENUM('COLOR','GRADO','ALTA') NOT NULL,
    ID_USU   INT         NULL,
    FECHA    DATETIME    NOT NULL COMMENT 'Cuándo se marcó (hora de Madrid)',
    VOLVIO   DATETIME    NULL COMMENT 'La importación vio NSYS igual tras marcarlo: la marca deja de valer',
    PRIMARY KEY (IMEI_SN, TARJETA),
    CONSTRAINT fk_taller_hecho_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- 0.9.22 pieza 3 («descartar» en «No está en NSYS»): un IMEI del taller que no va a NSYS, con quién, cuándo y por qué. Vale
-- mientras el taller no le haga un trabajo nuevo; el repaso tras cada importación lo borra cuando NSYS ya conoce el IMEI.
CREATE TABLE Taller_descarte (
    IMEI_SN  VARCHAR(40)  NOT NULL COMMENT 'El IMEI del taller, como Taller_hecho',
    ID_USU   INT          NULL,
    FECHA    DATETIME     NOT NULL COMMENT 'Cuándo se descartó (hora de Madrid)',
    MOTIVO   VARCHAR(500) NOT NULL,
    PRIMARY KEY (IMEI_SN),
    CONSTRAINT fk_taller_descarte_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- «ignorar» (0.9.27, spec §3): un vendido o de baja de NSYS que salía en ámbar en «Por pasar a NSYS» y no ha vuelto, con quién
-- y cuándo. Vale mientras el taller no le haga un trabajo nuevo; se borra sola cuando NSYS lo vuelve a tener en la empresa.
CREATE TABLE Taller_vuelta_ignorada (
    IMEI_SN  VARCHAR(40)  NOT NULL COMMENT 'El IMEI del espejo, como Taller_hecho',
    ID_USU   INT          NULL,
    FECHA    DATETIME     NOT NULL COMMENT 'Cuándo se ignoró (hora de Madrid)',
    PRIMARY KEY (IMEI_SN),
    CONSTRAINT fk_taller_vuelta_ignorada_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- Pedidos: calendario laboral (festivos de la Comunidad de Madrid)
CREATE TABLE Calendario_festivo (
    FECHA  DATE         NOT NULL,
    NOMBRE VARCHAR(100) NOT NULL,
    AMBITO VARCHAR(20)  NOT NULL COMMENT 'COMUNIDAD (festivos de la Comunidad de Madrid); los locales no se cargan',
    PRIMARY KEY (FECHA)
);
INSERT IGNORE INTO Calendario_festivo (FECHA, NOMBRE, AMBITO) VALUES
 ('2026-08-15', 'Asuncion de la Virgen', 'COMUNIDAD'),
 ('2026-10-12', 'Fiesta Nacional de Espana', 'COMUNIDAD'),
 ('2026-11-02', 'Traslado de Todos los Santos', 'COMUNIDAD'),
 ('2026-11-09', 'La Almudena', 'COMUNIDAD'),
 ('2026-12-07', 'Traslado del Dia de la Constitucion', 'COMUNIDAD'),
 ('2026-12-08', 'Inmaculada Concepcion', 'COMUNIDAD'),
 ('2026-12-25', 'Natividad del Senor', 'COMUNIDAD'),
 ('2027-01-01', 'Ano Nuevo', 'COMUNIDAD'),
 ('2027-01-06', 'Epifania del Senor', 'COMUNIDAD'),
 ('2027-03-19', 'San Jose', 'COMUNIDAD'),
 ('2027-03-25', 'Jueves Santo', 'COMUNIDAD'),
 ('2027-03-26', 'Viernes Santo', 'COMUNIDAD'),
 ('2027-05-01', 'Fiesta del Trabajo', 'COMUNIDAD'),
 ('2027-08-16', 'Traslado de la Asuncion de la Virgen', 'COMUNIDAD'),
 ('2027-10-12', 'Fiesta Nacional de Espana', 'COMUNIDAD'),
 ('2027-11-01', 'Todos los Santos', 'COMUNIDAD'),
 ('2027-12-06', 'Dia de la Constitucion Espanola', 'COMUNIDAD'),
 ('2027-12-08', 'Inmaculada Concepcion', 'COMUNIDAD'),
 ('2027-12-25', 'Natividad del Senor', 'COMUNIDAD');

-- Pedidos como la hoja: una fila por unidad pedida (la lectura de ShippyPro y el historico de la hoja), sus cambios de IMEI
-- y las lecturas de ShippyPro. Los tres SKU de los canales nuevos van en Nsys_producto.
CREATE TABLE Pedido_fila (
    ID_FILA      INT          NOT NULL AUTO_INCREMENT,
    FECHA        DATE         NOT NULL COMMENT 'El dia en que el ERP ve el pedido (hora de Madrid)',
    PLATAFORMA   VARCHAR(150) NOT NULL COMMENT 'AMZ, FNSK o el cliente de la web; en el historico, lo de la hoja',
    SKU          VARCHAR(60)  NULL,
    IMEI         VARCHAR(60)  NULL COMMENT 'En el historico, el texto de la hoja tal cual',
    PEDIDO       VARCHAR(60)  NULL,
    FECHA_COMPRA DATE         NULL,
    ORIGEN       VARCHAR(10)  NOT NULL COMMENT 'SHIPPYPRO o HISTORICO',
    CANAL        VARCHAR(20)  NULL COMMENT 'AMAZON, AMAZON_STOCKROOM, DISTRIBUIDORES, PARTICULARES o BACKIPHONE',
    POSICION     INT          NULL,
    CERRADA_EN   DATETIME     NULL COMMENT 'Cuando dejo de estar pendiente; NULL = pendiente',
    ENVIO_FECHA  DATETIME     NULL COMMENT 'Cuando ShippyPro creo el envio (hora de Madrid); NULL = sin envio conocido',
    TRANSPORTISTA VARCHAR(40) NULL,
    SEGUIMIENTO  VARCHAR(60)  NULL,
    ENVIO_ID     BIGINT       NULL COMMENT 'Id del envio en ShippyPro',
    IMPRESA_EN   DATETIME     NULL COMMENT 'Cuando se imprimio la etiqueta segun ShippyPro (hora de Madrid); NULL = sin imprimir',
    REABIERTA_EN DATETIME     NULL COMMENT 'Cuando el pedido volvio a estar pendiente',
    FALTA_ENVIAR_EN  DATETIME NULL COMMENT 'Cuando una persona marco que el movil falta por enviar (envio parcial de un pedido de web); NULL = sin marca',
    FALTA_ENVIAR_USU INT      NULL COMMENT 'Quien puso la marca',
    SINCRONIZADA_EN  DATETIME NULL COMMENT 'Ultima vez que el plugin de la web aviso de que el pedido ya lleva este movil; NULL = nunca',
    MARCA        VARCHAR(20)  NULL COMMENT 'ESPERA_STOCK, EN_REVISION, PENDIENTE_COLOR o CANCELADO; NULL = sin marca',
    MARCA_NOTA   VARCHAR(200) NULL COMMENT 'Nota libre de la marca',
    MARCA_EN     DATETIME     NULL COMMENT 'Cuando se puso la marca',
    MARCA_USU    INT          NULL COMMENT 'Quien puso la marca',
    ASOCIADA_EN     DATETIME    NULL COMMENT 'Amazon: cuando se confirmo el pedido del IMEI (libro de ventas o historico); NULL = sin asociar',
    ASOCIADA_ORIGEN VARCHAR(20) NULL COMMENT 'LIBRO (libro de ventas) o HISTORICO (carga del historico de la hoja); NULL = sin asociar',
    VALIDADA_IMEI VARCHAR(20) NULL COMMENT 'El IMEI para el que una persona dio por bueno el aviso de SKU; solo vale mientras sea el IMEI de la fila',
    VALIDADA_EN   DATETIME    NULL COMMENT 'Cuando se valido',
    VALIDADA_USU  INT         NULL COMMENT 'Quien valido',
    FECHA_SALIDA  DATE        NULL COMMENT 'Ultimo dia para enviar el pedido (Amazon: Latest ship de ShippyPro; webs: entrada + 2 o 3 dias laborables)',
    PAIS          VARCHAR(2)  NULL COMMENT 'Pais de destino (ISO de ShippyPro)',
    IMEI_RESERVADO VARCHAR(20) NULL COMMENT 'IMEI que el ERP aparta para la fila (reserva); NULL = sin reserva. Cuenta como sin IMEI',
    RESERVADA_EN  DATETIME    NULL COMMENT 'Cuando se reservo',
    SIN_STOCK_EN  DATETIME    NULL COMMENT 'Cuando se apunto «sin stock» (una vez hasta que reserve)',
    PRIMARY KEY (ID_FILA),
    UNIQUE KEY uq_fila_pedido (CANAL, PEDIDO, POSICION),
    KEY idx_fila_fecha (FECHA, ID_FILA),
    KEY idx_fila_viva (CERRADA_EN),
    KEY idx_fila_imei (IMEI),
    KEY idx_fila_reservado (IMEI_RESERVADO),
    KEY idx_fila_pedido (PEDIDO),
    CONSTRAINT fk_fila_falta_usuario FOREIGN KEY (FALTA_ENVIAR_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL,
    CONSTRAINT fk_fila_marca_usuario FOREIGN KEY (MARCA_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL,
    CONSTRAINT fk_fila_validada_usuario FOREIGN KEY (VALIDADA_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);
CREATE TABLE Pedido_fila_cambio (
    ID_CAMBIO     INT         NOT NULL AUTO_INCREMENT,
    ID_FILA       INT         NOT NULL,
    ID_USU        INT         NULL,
    FECHA         DATETIME    NOT NULL,
    IMEI_ANTERIOR VARCHAR(60) NULL,
    IMEI_NUEVO    VARCHAR(60) NULL,
    TIPO          VARCHAR(20) NOT NULL DEFAULT 'IMEI' COMMENT 'IMEI, FALTA_ENVIAR (se marco que el movil falta por enviar), YA_ENVIADO (se quito esa marca), MARCA, MARCA_QUITADA, ASOCIADA, IMEI_INTERCAMBIADO, VALIDADA, VALIDACION_QUITADA, RESERVADO, RESERVA_CONFIRMADA, RESERVA_SUSTITUIDA, RESERVA_QUITADA, SIN_STOCK, DEVUELTO, NO_DEVUELTO o SIN_DESTINO (devoluciones del bot)',
    DETALLE       VARCHAR(250) NULL COMMENT 'Marca y nota en MARCA y MARCA_QUITADA; LIBRO o HISTORICO en ASOCIADA; con la fila <id> en IMEI_INTERCAMBIADO; el motivo del aviso en VALIDADA; el destino y el motivo en DEVUELTO, NO_DEVUELTO y SIN_DESTINO',
    PRIMARY KEY (ID_CAMBIO),
    KEY idx_cambio_fila (ID_FILA),
    KEY idx_cambio_imei_anterior (IMEI_ANTERIOR),
    KEY idx_cambio_imei_nuevo (IMEI_NUEVO),
    CONSTRAINT fk_cambio_fila FOREIGN KEY (ID_FILA) REFERENCES Pedido_fila (ID_FILA) ON DELETE CASCADE,
    CONSTRAINT fk_cambio_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- Lo que el bot de NSYS informa que ha movido (spec 2026-11-24-bot-devoluciones §4.1). Solo se añade.
CREATE TABLE Bot_movimiento (
    ID           BIGINT      NOT NULL AUTO_INCREMENT,
    RUN_ID       VARCHAR(40) NOT NULL COMMENT 'La vuelta del bot',
    IMEI         VARCHAR(40) NOT NULL,
    ACCION       VARCHAR(20) NOT NULL COMMENT 'DESCONTADO o DEVUELTO',
    RESULTADO    VARCHAR(20) NOT NULL COMMENT 'OK, NO_APARECE, ERROR o VENDIDO_PANEL',
    ORIGEN_NSYS  VARCHAR(80) NULL COMMENT 'Location que leyo el bot antes de mover, tal cual',
    DESTINO_NSYS VARCHAR(80) NULL,
    MOTIVO       VARCHAR(30) NULL COMMENT 'En DEVUELTO: el motivo de la lista (IMEI_CORREGIDO, RESERVA_LIBERADA)',
    FECHA        DATETIME    NOT NULL COMMENT 'Hora de Madrid del bot',
    RECIBIDO     DATETIME    NOT NULL COMMENT 'Hora de Madrid en que lo guardo el ERP',
    PRIMARY KEY (ID),
    UNIQUE KEY uq_bot_movimiento (RUN_ID, IMEI, ACCION),
    KEY idx_bot_movimiento_imei (IMEI, ACCION, FECHA)
);

-- Asociacion de IMEI y pedido en Amazon («plan B»): lo que la ultima pasada de los libros de ventas de cada canal dejo «para revisar»
-- (se rehace en cada pasada) y la ultima pasada de cada canal con sus recuentos.
CREATE TABLE Pedido_asociacion_revisar (
    ID       INT         NOT NULL AUTO_INCREMENT,
    CANAL    VARCHAR(30) NOT NULL COMMENT 'AMAZON o AMAZON_STOCKROOM',
    PEDIDO   VARCHAR(60) NOT NULL COMMENT 'El numero del libro, normalizado como lo guarda la lectura de ShippyPro',
    IMEI     VARCHAR(20) NOT NULL,
    MOTIVO   VARCHAR(30) NOT NULL COMMENT 'SIN_HUECO, YA_SALIO, PEDIDO_AJENO, CANCELADO, REPETIDO_EN_LIBRO, NO_EN_NSYS u OTRO_MODELO',
    DETALLE  VARCHAR(250) NULL COMMENT 'OTRO_MODELO: «el pedido es X y el movil es Y»; nulo en los demas',
    VISTO_EN DATETIME    NOT NULL COMMENT 'La pasada que lo dejo para revisar (hora de Madrid)',
    PRIMARY KEY (ID),
    KEY idx_asociacion_revisar_canal (CANAL)
);
CREATE TABLE Pedido_asociacion_pasada (
    CANAL          VARCHAR(30) NOT NULL COMMENT 'AMAZON o AMAZON_STOCKROOM',
    CUANDO         DATETIME    NOT NULL COMMENT 'La ultima pasada de ese canal (hora de Madrid)',
    CONFIRMADAS    INT         NOT NULL,
    INTERCAMBIADAS INT         NOT NULL,
    PUESTAS        INT         NOT NULL,
    YA_ESTABAN     INT         NOT NULL,
    PARA_REVISAR   INT         NOT NULL,
    DESCARTADAS    INT         NOT NULL,
    LIBRO_MODIFICADO DATETIME   NULL COMMENT 'Lector de los libros: fecha de modificacion en Drive del libro de su ultima lectura buena, en hora de Madrid; NULL = nunca leido',
    ERROR          VARCHAR(500) NULL COMMENT 'Lector de los libros: el fallo de su ultima vuelta; NULL si la ultima fue buena',
    ERROR_EN       DATETIME    NULL COMMENT 'Cuando fallo esa vuelta (hora de Madrid)',
    PRIMARY KEY (CANAL)
);
CREATE TABLE Pedido_lectura (
    ID_LECTURA       INT           NOT NULL AUTO_INCREMENT,
    INICIO           DATETIME      NOT NULL,
    FIN              DATETIME      NULL,
    RESULTADO        VARCHAR(12)   NOT NULL DEFAULT 'EN_CURSO' COMMENT 'EN_CURSO, OK, ERROR o RECHAZADA',
    FILAS            INT           NOT NULL DEFAULT 0,
    SKU_DESCONOCIDOS VARCHAR(500)  NULL,
    MENSAJE          VARCHAR(1000) NULL,
    PRIMARY KEY (ID_LECTURA),
    KEY idx_lectura_inicio (INICIO)
);

-- ── Ventas · Simulador fase 2, entrega 1 ──
CREATE TABLE Venta_pedido (
    ID_VENTA        INT          NOT NULL AUTO_INCREMENT,
    ORDER_ID        VARCHAR(30)  NOT NULL COMMENT 'Columna A del Registro',
    CLIENTE         VARCHAR(150) NOT NULL COMMENT 'Columna F, tal cual',
    FECHA           DATE         NULL     COMMENT 'Columna D',
    LINEA_FACT      VARCHAR(10)  NULL     COMMENT 'Columna B (la manda la hoja)',
    FORMA_PAGO      VARCHAR(40)  NULL     COMMENT 'Columna C (la manda la hoja)',
    ORIGEN          VARCHAR(12)  NOT NULL COMMENT 'ERP, MARKETPLACE, WEB u HOJA',
    ID_MARKETPLACE  VARCHAR(60)  NULL     COMMENT 'Columna N de la primera fila, si la hay',
    FACTURADO_EN    DATE         NULL     COMMENT 'Columna E (fecha de factura); NULL = abierto',
    EN_ESPERA_EN    DATETIME     NULL     COMMENT 'Cuando se puso en espera; NULL = no',
    EN_ESPERA_USU   INT          NULL,
    NOTA            VARCHAR(200) NULL,
    CREADO_USU      INT          NULL,
    NUMERO_CAMBIADO_DE VARCHAR(30) NULL,
    CANCELADO_EN    DATETIME     NULL,
    VISTO_EN        DATETIME     NOT NULL COMMENT 'Ultima lectura en la que salio',
    UPDATED_AT      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_VENTA),
    UNIQUE KEY uk_venta_pedido_order (ORDER_ID),
    CONSTRAINT fk_venta_pedido_espera_usu FOREIGN KEY (EN_ESPERA_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

CREATE TABLE Venta_linea (
    ID_FILA          INT          NOT NULL,
    ID_VENTA         INT          NOT NULL,
    SKU              VARCHAR(60)  NOT NULL COMMENT 'Para la huella: pedido + SKU + orden',
    ORDEN_SKU        INT          NOT NULL COMMENT 'Orden entre las lineas del mismo pedido y SKU en la hoja (1 = la primera)',
    L_HOJA           VARCHAR(60)  NULL     COMMENT 'Ultimo valor de la L que vio o escribio el ERP',
    OK_HOJA          TINYINT(1)   NOT NULL DEFAULT 0 COMMENT 'Ultimo valor de la M (OK) que vio o escribio el ERP',
    L_ERP            VARCHAR(60)  NULL     COMMENT 'Lo que el ERP quiere en la L (IMEI o nota); NULL = el ERP no la ha tocado',
    OK_ERP           TINYINT(1)   NULL     COMMENT 'Lo que el ERP quiere en la M; NULL = el ERP no la ha tocado',
    OK_EN            DATETIME     NULL     COMMENT 'Hora del OK puesto en el ERP (va a la R)',
    OK_USU           INT          NULL,
    PENDIENTE_DESDE  DATETIME     NULL     COMMENT 'NULL = volcado; si no, desde cuando falta escribir',
    INTENTOS         INT          NOT NULL DEFAULT 0,
    ULTIMO_ERROR     VARCHAR(200) NULL,
    ULTIMO_INTENTO   DATETIME     NULL     COMMENT 'Ultimo fallo al volcar: la siguiente espera 20 s, 40 s... hasta 30 min',
    CONFLICTO_EN     DATETIME     NULL     COMMENT 'Cambiada en el Simulador: cuando se vio; NULL = sin conflicto',
    CONFLICTO_HOJA   VARCHAR(60)  NULL     COMMENT 'Lo que habia en la hoja (L, o «OK»/«» si fue la M)',
    CONFLICTO_COL    CHAR(1)      NULL     COMMENT 'L o M',
    AVISO_PRECIO     VARCHAR(250) NULL     COMMENT 'Nota de la celda G si es el aviso de tarifa',
    PRECIO           DECIMAL(10,2) NULL    COMMENT 'Columna J (la manda la hoja)',
    PRIMARY KEY (ID_FILA),
    KEY idx_venta_linea_venta (ID_VENTA),
    KEY idx_venta_linea_pendiente (PENDIENTE_DESDE),
    CONSTRAINT fk_venta_linea_fila FOREIGN KEY (ID_FILA) REFERENCES Pedido_fila (ID_FILA) ON DELETE CASCADE,
    CONSTRAINT fk_venta_linea_venta FOREIGN KEY (ID_VENTA) REFERENCES Venta_pedido (ID_VENTA),
    CONSTRAINT fk_venta_linea_ok_usu FOREIGN KEY (OK_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

CREATE TABLE Venta_complemento (
    ID_VENTA  INT           NOT NULL,
    ORDEN     INT           NOT NULL COMMENT 'Orden en el pedido (fila de la hoja)',
    SKU       VARCHAR(60)   NOT NULL,
    CANTIDAD  INT           NULL,
    PRECIO    DECIMAL(10,2) NULL,
    PRIMARY KEY (ID_VENTA, ORDEN),
    CONSTRAINT fk_venta_complemento_venta FOREIGN KEY (ID_VENTA) REFERENCES Venta_pedido (ID_VENTA) ON DELETE CASCADE
);

CREATE TABLE Venta_fila (
    ID_VFILA        INT AUTO_INCREMENT PRIMARY KEY,
    ID_VENTA        INT NOT NULL,
    ID_FILA         INT NULL,                         -- móvil: su Pedido_fila; complemento: NULL
    SKU             VARCHAR(60) NOT NULL,
    CANTIDAD        INT NOT NULL DEFAULT 1,
    ORDEN           INT NOT NULL,                     -- posición deseada dentro del pedido (1 = primera)
    ESTADO          VARCHAR(10) NOT NULL,             -- CREAR, EN_HOJA, BORRAR, BORRADA
    SKU_HOJA        VARCHAR(60) NULL,                 -- último G visto o escrito por el ERP
    CANTIDAD_HOJA   INT NULL,                         -- último H visto o escrito por el ERP
    PENDIENTE_DESDE DATETIME NULL,                    -- no nulo = falta llevarla a la hoja
    INTENTOS        INT NOT NULL DEFAULT 0,
    ULTIMO_INTENTO  DATETIME NULL,
    ULTIMO_ERROR    VARCHAR(200) NULL,
    CONFLICTO_EN    DATETIME NULL,
    CONFLICTO_HOJA  VARCHAR(60) NULL,
    CONFLICTO_COL   CHAR(1) NULL,                     -- A, G, H, L, M o * (posible fila equivocada)
    FORZAR_BORRADO  TINYINT(1) NOT NULL DEFAULT 0,    -- 1 = una persona la volvió a quitar sin encontrarse su marca
    CREADO_EN       DATETIME NOT NULL,
    CREADO_USU      INT NULL,
    UNIQUE KEY uk_venta_fila_fila (ID_FILA),
    KEY idx_venta_fila_venta (ID_VENTA),
    KEY idx_venta_fila_pendiente (PENDIENTE_DESDE),
    CONSTRAINT fk_venta_fila_venta FOREIGN KEY (ID_VENTA) REFERENCES Venta_pedido (ID_VENTA),
    CONSTRAINT fk_venta_fila_fila FOREIGN KEY (ID_FILA) REFERENCES Pedido_fila (ID_FILA) ON DELETE SET NULL,
    CONSTRAINT fk_venta_fila_usu FOREIGN KEY (CREADO_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- Carga por puntos: estimación por asignación (PUNTOS es el vigente; PUNTOS_ERP, el último cálculo de la noche).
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

-- Nivel y objetivo de cada técnico, fijados el día 1 de cada mes.
-- PUNTOS y JORNADAS son los del último año (en horario laboral); RACHA y SEMANA, sus mejores tramos (spec 2026-12-23-objetivo-por-racha).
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
    RACHA        DECIMAL(5,2) NULL,
    RACHA_DESDE  DATE NULL,
    RACHA_HASTA  DATE NULL,
    RACHA_DIAS   SMALLINT NULL,
    SEMANA       DECIMAL(5,2) NULL,
    SEMANA_DESDE DATE NULL,
    SEMANA_DIAS  TINYINT NULL,
    REFERENCIA   DECIMAL(5,2) NULL,
    ID_TEC_MEJOR INT NULL,
    REGLA        VARCHAR(10) NULL,
    P_PESO_MEDIA DECIMAL(5,2) NULL,                  -- P_: parámetros con los que se calculó el mes (entran el día 1)
    P_PESO_REF   DECIMAL(5,2) NULL,
    P_RACHA      SMALLINT NULL,
    P_MIN_EQUIPO SMALLINT NULL,
    CALCULADO_AT DATETIME     NOT NULL,
    PRIMARY KEY (MES, ID_TEC),
    CONSTRAINT FK_OBJETIVO_MES_TEC FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE
);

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
