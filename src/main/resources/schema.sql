-- ============================================================
-- Lumière - Fase 2A
-- Esquema de la tabla de usuarios.
--
-- El proyecto NO usa Flyway. Hibernate está configurado con
-- spring.jpa.hibernate.ddl-auto=update, por lo que esta tabla
-- también se crea/actualiza desde la entidad User.
--
-- Este script es idempotente para instalaciones nuevas y sirve
-- como migración de referencia para la base existente.
-- ============================================================

CREATE TABLE IF NOT EXISTS users (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    email         VARCHAR(150) NOT NULL,
    password_hash VARCHAR(255) NULL,
    name          VARCHAR(100) NOT NULL,
    plan          VARCHAR(50)  NULL,
    role          VARCHAR(20)  NOT NULL DEFAULT 'CLIENTE',
    status        VARCHAR(30)  NOT NULL DEFAULT 'PENDING',
    age           INT          NULL,
    gender        VARCHAR(10)  NULL,
    created_at    TIMESTAMP    NULL,
    updated_at    TIMESTAMP    NULL,
    PRIMARY KEY (id),
    UNIQUE KEY idx_users_email (email),
    KEY idx_users_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Compatibilidad con registros creados por el modelo anterior.
-- Ejecutar después de que Hibernate haya añadido las columnas nuevas.
ALTER TABLE users MODIFY COLUMN password_hash VARCHAR(255) NULL;
ALTER TABLE users MODIFY COLUMN role VARCHAR(20) NOT NULL DEFAULT 'CLIENTE';
ALTER TABLE users MODIFY COLUMN status VARCHAR(30) NOT NULL DEFAULT 'PENDING';
UPDATE users SET role = 'CLIENTE' WHERE role = 'USER';
UPDATE users SET status = 'PENDING' WHERE status IS NULL OR status = '';
