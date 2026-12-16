-- 1.11.0 · Horario por técnico (spec 2026-12-15-horario-por-tecnico). Solo añade: dos tablas vacías.
-- Sin periodos, cada técnico usa el horario del taller (como hasta ahora).
-- Vuelta atrás (con el servidor anterior ya puesto): DROP TABLE Horario_Dia; DROP TABLE Horario_Periodo;

CREATE TABLE IF NOT EXISTS Horario_Periodo (
    ID_PERIODO INT     NOT NULL AUTO_INCREMENT,
    ID_TEC     INT     NOT NULL,
    DESDE      DATE    NOT NULL,
    TALLER     BOOLEAN NOT NULL,          -- TRUE = como el taller (sin filas en Horario_Dia)
    PRIMARY KEY (ID_PERIODO),
    CONSTRAINT UQ_HORARIO_PERIODO UNIQUE (ID_TEC, DESDE),
    CONSTRAINT FK_HORARIO_PERIODO_TEC FOREIGN KEY (ID_TEC) REFERENCES Tecnico (ID_TEC) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS Horario_Dia (
    ID_PERIODO INT     NOT NULL,
    DIA_SEMANA TINYINT NOT NULL,          -- 1 = lunes … 7 = domingo (DayOfWeek.getValue())
    ENTRADA    TIME    NOT NULL,
    SALIDA     TIME    NOT NULL,
    PRIMARY KEY (ID_PERIODO, DIA_SEMANA),
    CONSTRAINT FK_HORARIO_DIA_PERIODO FOREIGN KEY (ID_PERIODO) REFERENCES Horario_Periodo (ID_PERIODO) ON DELETE CASCADE,
    CONSTRAINT CK_HORARIO_DIA CHECK (DIA_SEMANA BETWEEN 1 AND 7),
    CONSTRAINT CK_HORARIO_FRANJA CHECK (SALIDA > ENTRADA)
);
