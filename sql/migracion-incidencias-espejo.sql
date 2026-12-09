-- 1.6.0 Posventa › Incidencias, etapa 1 (spec 2026-12-09-incidencias-espejo-design.md): el espejo de solo lectura de las
-- incidencias de la app externa. Solo añade tablas; se puede volver a ejecutar sin daño. La versión anterior no las usa.

CREATE TABLE IF NOT EXISTS Motivo_incidencia (
    CLAVE   VARCHAR(40)  NOT NULL,
    TEXTO   VARCHAR(80)  NOT NULL,
    ORIGEN  VARCHAR(10)  NOT NULL COMMENT 'FIJO o ANADIDO (añadido en la app externa)',
    ORDEN   INT          NOT NULL DEFAULT 999,
    PRIMARY KEY (CLAVE)
);

CREATE TABLE IF NOT EXISTS Reparador_externo (
    ID_EXT  INT          NOT NULL AUTO_INCREMENT,
    NOMBRE  VARCHAR(100) NOT NULL,
    ACTIVO  TINYINT(1)   NOT NULL DEFAULT 1,
    PRIMARY KEY (ID_EXT),
    UNIQUE KEY uq_ext_nombre (NOMBRE)
);

CREATE TABLE IF NOT EXISTS Incidencia (
    ID_INC               INT           NOT NULL COMMENT 'El mismo id que en la app externa',
    NUMERO               VARCHAR(20)   NOT NULL,
    CAJA                 VARCHAR(30)   NULL,
    CREADA               DATETIME      NULL,
    FECHA_APROX          TINYINT(1)    NOT NULL DEFAULT 0,
    AVISO                VARCHAR(20)   NULL COMMENT 'Como aviso el cliente: web, simulador, telefono, whatsapp, tienda o importada',
    CLIENTE              VARCHAR(200)  NULL,
    PEDIDO               VARCHAR(60)   NULL,
    COMPRA               DATE          NULL,
    SKU                  VARCHAR(60)   NULL,
    MODELO               VARCHAR(120)  NULL,
    IMEI                 VARCHAR(40)   NULL,
    IMEI_NUEVO           VARCHAR(40)   NULL,
    MOTIVO_TEXTO         TEXT          NULL,
    ESTADO               VARCHAR(20)   NOT NULL,
    ESTADO_DESDE         DATETIME      NULL,
    ATASCADA             TINYINT(1)    NOT NULL DEFAULT 0,
    ARCHIVO              TINYINT(1)    NOT NULL DEFAULT 0 COMMENT 'Hoja antigua: no sale en las pestañas',
    COMO_LLEGA           VARCHAR(30)   NULL,
    RECOGIDA_NUM         VARCHAR(60)   NULL,
    SEGUIMIENTO_LLEGADA  VARCHAR(80)   NULL,
    LLEGADA              DATETIME      NULL,
    LLEGADA_QUIEN        VARCHAR(100)  NULL,
    LLEGADA_ID_USU       INT           NULL,
    LLEGA_CAJA           TINYINT(1)    NOT NULL DEFAULT 0,
    LLEGA_COMPLEMENTOS   TINYINT(1)    NOT NULL DEFAULT 0,
    REPARADOR_ID_TEC     INT           NULL,
    REPARADOR_ID_EXT     INT           NULL,
    REPARADOR_TEXTO      VARCHAR(100)  NULL,
    SOLUCION             VARCHAR(30)   NULL,
    SOLUCION_MOTIVO      TEXT          NULL,
    PRESUPUESTO          DECIMAL(8,2)  NULL,
    ACEPTA               TINYINT(1)    NULL COMMENT 'NULL = sin respuesta',
    DIAGNOSTICO_TEXTO    TEXT          NULL,
    VUELTA_TRANSPORTISTA VARCHAR(60)   NULL,
    VUELTA_SEGUIMIENTO   VARCHAR(80)   NULL,
    VUELTA_FECHA         DATE          NULL,
    VUELTA_JUNTO         VARCHAR(20)   NULL COMMENT 'Numero de la incidencia con la que salio en el mismo paquete',
    CIERRE_MOTIVO        TEXT          NULL,
    DOC_TIPO             VARCHAR(20)   NULL,
    DOC_NUM              VARCHAR(30)   NULL,
    TELEFONO             VARCHAR(40)   NULL,
    EMAIL                VARCHAR(150)  NULL,
    DIRECCION            VARCHAR(300)  NULL,
    WEB_CASO_ID          INT           NULL,
    WEB_ENVIO            VARCHAR(40)   NULL,
    WEB_CLIENTE_ID       INT           NULL,
    WEB_EMAIL            VARCHAR(150)  NULL,
    WEB_TELEFONO         VARCHAR(40)   NULL,
    WEB_RECOGIDA         VARCHAR(200)  NULL,
    WEB_SEGUIMIENTO      VARCHAR(80)   NULL,
    EXCEL_ESTADO         TEXT          NULL,
    EXCEL_TECNICOS       VARCHAR(300)  NULL,
    EXCEL_CHECK_IMEI     VARCHAR(60)   NULL,
    EXCEL_RECEPCION      VARCHAR(40)   NULL,
    VERSION              INT           NOT NULL DEFAULT 0,
    PRIMARY KEY (ID_INC),
    UNIQUE KEY uq_inc_numero (NUMERO),
    KEY idx_inc_imei (IMEI),
    KEY idx_inc_imei_nuevo (IMEI_NUEVO),
    KEY idx_inc_estado (ESTADO),
    KEY idx_inc_caja (CAJA),
    CONSTRAINT fk_inc_tecnico FOREIGN KEY (REPARADOR_ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE SET NULL,
    CONSTRAINT fk_inc_externo FOREIGN KEY (REPARADOR_ID_EXT) REFERENCES Reparador_externo (ID_EXT) ON DELETE SET NULL,
    CONSTRAINT fk_inc_llegada_usu FOREIGN KEY (LLEGADA_ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS Incidencia_motivo (
    ID_INC  INT          NOT NULL,
    TIPO    VARCHAR(10)  NOT NULL COMMENT 'CLIENTE (lo que dice el cliente) o ENCONTRADO',
    CLAVE   VARCHAR(40)  NOT NULL,
    ORDEN   INT          NOT NULL,
    PRIMARY KEY (ID_INC, TIPO, ORDEN),
    CONSTRAINT fk_incmot_inc FOREIGN KEY (ID_INC) REFERENCES Incidencia (ID_INC) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS Incidencia_tecnico (
    ID_INC  INT          NOT NULL,
    ORDEN   INT          NOT NULL,
    ID_TEC  INT          NULL,
    ID_EXT  INT          NULL,
    NOMBRE  VARCHAR(100) NOT NULL COMMENT 'El nombre tal como venia',
    PRIMARY KEY (ID_INC, ORDEN),
    CONSTRAINT fk_inctec_inc FOREIGN KEY (ID_INC) REFERENCES Incidencia (ID_INC) ON DELETE CASCADE,
    CONSTRAINT fk_inctec_tec FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE SET NULL,
    CONSTRAINT fk_inctec_ext FOREIGN KEY (ID_EXT) REFERENCES Reparador_externo (ID_EXT) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS Incidencia_nota (
    ID_NOTA INT          NOT NULL AUTO_INCREMENT,
    ID_INC  INT          NOT NULL,
    FECHA   DATETIME     NULL,
    QUIEN   VARCHAR(100) NULL,
    ID_USU  INT          NULL,
    TEXTO   TEXT         NOT NULL,
    PRIMARY KEY (ID_NOTA),
    KEY idx_incnota_inc (ID_INC),
    CONSTRAINT fk_incnota_inc FOREIGN KEY (ID_INC) REFERENCES Incidencia (ID_INC) ON DELETE CASCADE,
    CONSTRAINT fk_incnota_usu FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS Incidencia_historial (
    ID_HIST INT          NOT NULL AUTO_INCREMENT,
    ID_INC  INT          NULL COMMENT 'NULL = cambio en una lista',
    FECHA   DATETIME     NULL,
    QUIEN   VARCHAR(100) NULL,
    ID_USU  INT          NULL,
    CAMPO   VARCHAR(60)  NOT NULL,
    ANTES   TEXT         NULL,
    DESPUES TEXT         NULL,
    PRIMARY KEY (ID_HIST),
    KEY idx_inchist_inc (ID_INC),
    CONSTRAINT fk_inchist_inc FOREIGN KEY (ID_INC) REFERENCES Incidencia (ID_INC) ON DELETE CASCADE,
    CONSTRAINT fk_inchist_usu FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

CREATE TABLE IF NOT EXISTS Incidencia_foto (
    ID_INC    INT          NOT NULL,
    ARCHIVO   VARCHAR(300) NOT NULL,
    PENDIENTE TINYINT(1)   NOT NULL DEFAULT 0 COMMENT '1 = la app externa aun no la habia descargado de la web',
    PRIMARY KEY (ID_INC, ARCHIVO),
    CONSTRAINT fk_incfoto_inc FOREIGN KEY (ID_INC) REFERENCES Incidencia (ID_INC) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS Incidencia_importacion (
    ID_IMP       INT          NOT NULL AUTO_INCREMENT,
    FICHERO      VARCHAR(120) NOT NULL,
    ID_DRIVE     VARCHAR(120) NULL,
    FECHA_COPIA  DATE         NOT NULL COMMENT 'La fecha del nombre del fichero',
    FECHA_DATOS  DATETIME     NULL COMMENT 'Cuando se modifico la copia en Drive (hora de Madrid)',
    INICIO       DATETIME     NOT NULL,
    FIN          DATETIME     NULL,
    RESULTADO    VARCHAR(10)  NOT NULL COMMENT 'EN_CURSO, OK, RECHAZADO o ERROR',
    TOTAL        INT          NULL,
    POR_ESTADO   TEXT         NULL COMMENT 'JSON {estado: n}',
    NO_TRADUCIDO TEXT         NULL COMMENT 'JSON [{tipo, valor, cuantas, ejemplo}]',
    MODO_PRUEBA  TINYINT(1)   NOT NULL DEFAULT 0,
    MOTIVO       VARCHAR(500) NULL,
    PRIMARY KEY (ID_IMP),
    KEY idx_incimp_fecha (FECHA_COPIA)
);

INSERT IGNORE INTO Motivo_incidencia (CLAVE, TEXTO, ORIGEN, ORDEN) VALUES
    ('bat', 'Batería', 'FIJO', 1), ('lcd', 'Pantalla', 'FIJO', 2), ('cam', 'Cámara', 'FIJO', 3),
    ('sonido', 'Sonido / micrófono', 'FIJO', 4), ('reinicia', 'Se reinicia', 'FIJO', 5), ('botones', 'Botones', 'FIJO', 6),
    ('red', 'Red / cobertura', 'FIJO', 7), ('FACE', 'Face ID / Touch ID', 'FIJO', 8), ('estetico', 'Estético', 'FIJO', 9),
    ('placa', 'Placa', 'FIJO', 10), ('rotura', 'Rotura', 'FIJO', 11), ('pieza', 'Pieza no original', 'FIJO', 12),
    ('ESIM', 'eSIM', 'FIJO', 13), ('Bloqueado', 'Bloqueado', 'FIJO', 14), ('software', 'Software', 'FIJO', 15),
    ('cliente', 'Del cliente', 'FIJO', 16), ('sinmotivo', 'Sin motivo', 'FIJO', 17), ('error', 'Error', 'FIJO', 18),
    ('Extravio', 'Extravío', 'FIJO', 19), ('otro', 'Otro', 'FIJO', 20), ('no_enciende', 'No enciende', 'FIJO', 21),
    ('carga', 'No carga', 'FIJO', 22);
