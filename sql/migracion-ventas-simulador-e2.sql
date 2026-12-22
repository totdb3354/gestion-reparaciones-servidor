-- Ventas · Simulador fase 2, entrega 2 (crear y editar). Aditiva. Orden: migración, después el servidor y después la web.
CREATE TABLE IF NOT EXISTS Venta_fila (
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

ALTER TABLE Venta_pedido ADD COLUMN IF NOT EXISTS CREADO_USU INT NULL;
ALTER TABLE Venta_pedido ADD COLUMN IF NOT EXISTS NUMERO_CAMBIADO_DE VARCHAR(30) NULL;
ALTER TABLE Venta_pedido ADD COLUMN IF NOT EXISTS CANCELADO_EN DATETIME NULL;
-- Minor-6 (2.ª ronda de revisión): por si Venta_fila ya se creó con la versión anterior de esta migración.
ALTER TABLE Venta_fila ADD COLUMN IF NOT EXISTS FORZAR_BORRADO TINYINT(1) NOT NULL DEFAULT 0;
