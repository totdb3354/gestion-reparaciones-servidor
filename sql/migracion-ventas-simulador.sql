-- Ventas · Simulador fase 2, entrega 1 (spec 2026-12-14-ventas-simulador-registro-design.md, plan entrega 1).
-- Solo añade tablas: la 1.5.5 sigue funcionando sobre esta base. Antes: /usr/local/sbin/backup-erp.sh. Se puede volver a ejecutar.
-- Orden de despliegue: esta migración, después el servidor y después la web (sin las tablas, la vista del Simulador da 500).

-- Cabecera de un pedido del «Registro actividad» (un Order id).
CREATE TABLE IF NOT EXISTS Venta_pedido (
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
    VISTO_EN        DATETIME     NOT NULL COMMENT 'Ultima lectura en la que salio',
    UPDATED_AT      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_VENTA),
    UNIQUE KEY uk_venta_pedido_order (ORDER_ID),
    CONSTRAINT fk_venta_pedido_espera_usu FOREIGN KEY (EN_ESPERA_USU) REFERENCES Usuario (ID_USU) ON DELETE SET NULL
);

-- Lo que el ERP sabe de una linea de movil frente a la hoja. Hace de cola de volcado: PENDIENTE_DESDE no nulo = falta escribir.
CREATE TABLE IF NOT EXISTS Venta_linea (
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

-- Lineas que no son moviles (GLS24, GLS72, 12M10, BoxIphoneSmall): solo para enseñarlas. Se reescriben en cada lectura.
CREATE TABLE IF NOT EXISTS Venta_complemento (
    ID_VENTA  INT           NOT NULL,
    ORDEN     INT           NOT NULL COMMENT 'Orden en el pedido (fila de la hoja)',
    SKU       VARCHAR(60)   NOT NULL,
    CANTIDAD  INT           NULL,
    PRECIO    DECIMAL(10,2) NULL,
    PRIMARY KEY (ID_VENTA, ORDEN),
    CONSTRAINT fk_venta_complemento_venta FOREIGN KEY (ID_VENTA) REFERENCES Venta_pedido (ID_VENTA) ON DELETE CASCADE
);

-- Bases donde una version anterior de esta migracion ya creo Venta_linea sin ULTIMO_INTENTO (en una base nueva no hace nada).
ALTER TABLE Venta_linea ADD COLUMN IF NOT EXISTS ULTIMO_INTENTO DATETIME NULL COMMENT 'Ultimo fallo al volcar: la siguiente espera 20 s, 40 s... hasta 30 min' AFTER ULTIMO_ERROR;

-- Comprobacion: las tres tablas existen (debe dar 3).
SELECT COUNT(*) AS tablas_ventas FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME IN ('Venta_pedido', 'Venta_linea', 'Venta_complemento');
