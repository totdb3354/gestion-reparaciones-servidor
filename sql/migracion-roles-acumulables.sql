-- 1.3.0 Roles que se suman (spec 2026-12-03-roles-acumulables-design.md).
-- Solo añade: la 1.2.1 sigue funcionando sobre esta base porque lee Usuario.ROL, que la 1.3.0 mantiene al día.
-- Antes: copia de seguridad. Ejecutar entero; se puede volver a ejecutar sin daño.

-- 1) Columnas de la persona: nombre visible, si puede entrar y versión de sus roles (cierra sesiones con roles viejos).
ALTER TABLE Usuario
    ADD COLUMN IF NOT EXISTS NOMBRE        VARCHAR(100) NULL AFTER NOMBRE_USUARIO,
    ADD COLUMN IF NOT EXISTS ACTIVO        TINYINT(1)   NOT NULL DEFAULT 1 AFTER NOMBRE,
    ADD COLUMN IF NOT EXISTS VERSION_ROLES INT          NOT NULL DEFAULT 0 AFTER ACTIVO;

-- 2) Roles marcados de cada usuario (ADMIN se guarda solo como ADMIN: que incluye LOGISTICA lo decide el servidor).
CREATE TABLE IF NOT EXISTS Usuario_Rol (
    ID_USU INT NOT NULL,
    ROL    ENUM('TECNICO','LOGISTICA','ADMIN') NOT NULL,
    PRIMARY KEY (ID_USU, ROL),
    CONSTRAINT fk_usuario_rol_usuario FOREIGN KEY (ID_USU) REFERENCES Usuario (ID_USU) ON DELETE CASCADE
);

-- 3) Nombre y estado de la persona desde su ficha de técnico; sin ficha, el nombre de usuario y activa.
UPDATE Usuario u
  LEFT JOIN Tecnico t ON u.ID_TEC = t.ID_TEC
   SET u.ACTIVO = CASE WHEN t.ID_TEC IS NULL THEN 1 ELSE t.ACTIVO END,
       u.NOMBRE = COALESCE(t.NOMBRE, u.NOMBRE_USUARIO)
 WHERE u.NOMBRE IS NULL;

ALTER TABLE Usuario MODIFY COLUMN NOMBRE VARCHAR(100) NOT NULL;

-- 4) Roles desde el rol único de antes: TECNICO → TECNICO; SUPERTECNICO → TECNICO + LOGISTICA; ADMIN → ADMIN.
INSERT IGNORE INTO Usuario_Rol (ID_USU, ROL) SELECT ID_USU, 'TECNICO'   FROM Usuario WHERE ROL IN ('TECNICO', 'SUPERTECNICO');
INSERT IGNORE INTO Usuario_Rol (ID_USU, ROL) SELECT ID_USU, 'LOGISTICA' FROM Usuario WHERE ROL = 'SUPERTECNICO';
INSERT IGNORE INTO Usuario_Rol (ID_USU, ROL) SELECT ID_USU, 'ADMIN'     FROM Usuario WHERE ROL = 'ADMIN';

-- Comprobaciones
-- (a) Nadie sin rol: debe dar 0.
SELECT COUNT(*) AS usuarios_sin_rol
  FROM Usuario u
 WHERE NOT EXISTS (SELECT 1 FROM Usuario_Rol r WHERE r.ID_USU = u.ID_USU);

-- (b) Rol de antes y roles nuevos, por combinación. Esperado: TECNICO → TECNICO; SUPERTECNICO → LOGISTICA,TECNICO;
--     ADMIN → ADMIN.
SELECT x.rol_antiguo, x.roles_nuevos, COUNT(*) AS usuarios
  FROM (SELECT u.ID_USU, u.ROL AS rol_antiguo, GROUP_CONCAT(r.ROL ORDER BY r.ROL) AS roles_nuevos
          FROM Usuario u JOIN Usuario_Rol r ON r.ID_USU = u.ID_USU
         GROUP BY u.ID_USU, u.ROL) x
 GROUP BY x.rol_antiguo, x.roles_nuevos;

-- (c) Admins con ficha de técnico ACTIVA: si sale alguno, decidir a mano ANTES de desplegar la 1.3.0 si se queda
--     solo ADMIN o recibe también TECNICO (spec §3.1).
SELECT u.ID_USU, u.NOMBRE_USUARIO
  FROM Usuario u JOIN Tecnico t ON t.ID_TEC = u.ID_TEC
 WHERE u.ROL = 'ADMIN' AND t.ACTIVO = 1;
