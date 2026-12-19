-- Color de la cuenta (spec 2026-12-18-color-cuenta). Solo añade una columna: NULL = azul (no ha elegido).
-- Va ANTES del servidor nuevo (el anterior la ignora).
-- Vuelta atrás (con el servidor anterior ya puesto): ALTER TABLE Usuario DROP COLUMN COLOR;

ALTER TABLE Usuario ADD COLUMN IF NOT EXISTS COLOR VARCHAR(20) NULL;
