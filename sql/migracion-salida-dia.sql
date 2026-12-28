-- 1.20.0 · «Sale hoy a las…» (spec 2026-12-28-salida-del-dia). Solo añade: una tabla vacía.
-- Sin filas, el panel de carga usa el horario de cada técnico (como hasta ahora).
-- Vuelta atrás (con el servidor anterior ya puesto): DROP TABLE Salida_dia;
-- Se lanza ANTES de arrancar el servidor nuevo (si no, la carga del panel sale con un warn y sin salidas).

CREATE TABLE IF NOT EXISTS Salida_dia (
    ID_TEC     INT      NOT NULL,
    FECHA      DATE     NOT NULL,
    SALIDA     TIME     NOT NULL,
    CREADO_POR INT      NULL,                              -- ID_USU de quien lo marcó
    CREADO_AT  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (ID_TEC, FECHA),
    KEY idx_salida_dia_fecha (FECHA),
    CONSTRAINT FK_SALIDA_DIA_TEC FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE
);
