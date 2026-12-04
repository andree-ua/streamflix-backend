-- ============================================================
-- Lumière — Esquema de referencia (Arquitectura final)
--
-- IMPORTANTE: este archivo NO se ejecuta automáticamente.
-- El proyecto usa spring.jpa.hibernate.ddl-auto=update, por lo que
-- Hibernate crea/actualiza tablas y columnas nuevas. Este script sirve
-- como migración manual para bases ya existentes y como documentación.
--
-- Para MySQL 8 ejecuta los bloques en orden UNA vez. Si una columna ya
-- existe, el ALTER fallará: es esperado en instalaciones nuevas, donde
-- Hibernate ya la habrá creado.
-- ============================================================

-- 1. Planes editables por el Admin
CREATE TABLE IF NOT EXISTS plans (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    name             VARCHAR(60)  NOT NULL,
    price            DECIMAL(10,2) NOT NULL,
    duration_in_days INT          NOT NULL,
    max_profiles     INT          NOT NULL,
    features         TEXT         NULL,
    created_at       TIMESTAMP    NULL,
    updated_at       TIMESTAMP    NULL,
    PRIMARY KEY (id),
    UNIQUE KEY idx_plans_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. Perfiles: relación 1 cuenta (users) -> N perfiles
CREATE TABLE IF NOT EXISTS profiles (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    user_id    BIGINT       NOT NULL,
    name       VARCHAR(40)  NOT NULL,
    avatar_url VARCHAR(1000) NULL,
    pin_hash   VARCHAR(255) NULL,
    is_kids    BIT(1)       NOT NULL DEFAULT b'0',
    created_at TIMESTAMP    NULL,
    updated_at TIMESTAMP    NULL,
    PRIMARY KEY (id),
    KEY idx_profiles_user (user_id),
    CONSTRAINT fk_profiles_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. Cuenta: plan, WhatsApp, expiración, clave temporal y voucher
ALTER TABLE users ADD COLUMN plan_id BIGINT NULL;
ALTER TABLE users ADD COLUMN phone_number VARCHAR(30) NULL;
ALTER TABLE users ADD COLUMN expiration_date DATETIME NULL;
ALTER TABLE users ADD COLUMN requires_password_change BIT(1) NOT NULL DEFAULT b'0';
ALTER TABLE users ADD COLUMN payment_method VARCHAR(20) NULL;
ALTER TABLE users ADD COLUMN voucher_url LONGTEXT NULL;
ALTER TABLE users ADD CONSTRAINT fk_users_plan FOREIGN KEY (plan_id) REFERENCES plans (id);

-- El status ahora incluye EXPIRED (lo marca el cron horario).
ALTER TABLE users MODIFY COLUMN status VARCHAR(30) NOT NULL DEFAULT 'PENDING';

-- 4. Planes por defecto (el seeder de Spring es idempotente; esto es respaldo)
INSERT IGNORE INTO plans (name, price, duration_in_days, max_profiles, features, created_at, updated_at)
VALUES
 ('Básico',  4.99, 30, 2, 'Catálogo completo\nCalidad Full HD\n2 perfiles\nRecomendaciones esenciales', NOW(), NOW()),
 ('Estándar',8.99, 30, 4, 'Catálogo completo\nCalidad 4K HDR\n4 perfiles\nDescargas offline\nRecomendaciones personalizadas', NOW(), NOW()),
 ('Premium',12.99, 30, 6, 'Catálogo completo\nCalidad 4K HDR + Dolby Atmos\n6 perfiles\nDescargas offline\nLos tres modelos de IA', NOW(), NOW());

-- 5. Compatibilidad con cuentas antiguas que guardaban el código en users.plan
UPDATE users u
JOIN plans p ON UPPER(u.plan) = CASE p.name
    WHEN 'Básico' THEN 'BASIC'
    WHEN 'Estándar' THEN 'STANDARD'
    WHEN 'Premium' THEN 'PREMIUM'
    ELSE UPPER(p.name)
END
SET u.plan_id = p.id
WHERE u.plan_id IS NULL AND u.plan IS NOT NULL;

-- 6. Historial y recomendaciones POR PERFIL
ALTER TABLE watch_history ADD COLUMN profile_id BIGINT NULL;
ALTER TABLE watch_history MODIFY COLUMN user_id BIGINT NULL; -- legado: ya no se escribe
ALTER TABLE watch_history ADD CONSTRAINT fk_watch_history_profile
    FOREIGN KEY (profile_id) REFERENCES profiles (id);
CREATE INDEX idx_watch_history_profile ON watch_history (profile_id);

ALTER TABLE recommendations_log ADD COLUMN profile_id BIGINT NULL;
ALTER TABLE recommendations_log MODIFY COLUMN user_id BIGINT NULL; -- legado: ya no se escribe
ALTER TABLE recommendations_log ADD CONSTRAINT fk_recommendations_profile
    FOREIGN KEY (profile_id) REFERENCES profiles (id);
CREATE INDEX idx_recommendations_profile ON recommendations_log (profile_id);

-- 7. Backfill: un perfil principal por cuenta y asignación del historial previo
INSERT INTO profiles (user_id, name, is_kids, created_at, updated_at)
SELECT u.id, LEFT(COALESCE(NULLIF(u.name, ''), 'Principal'), 40), 0, NOW(), NOW()
FROM users u
WHERE NOT EXISTS (SELECT 1 FROM profiles p WHERE p.user_id = u.id);

UPDATE watch_history wh
JOIN profiles p ON p.user_id = wh.user_id
SET wh.profile_id = p.id
WHERE wh.profile_id IS NULL;

UPDATE recommendations_log rl
JOIN profiles p ON p.user_id = rl.user_id
SET rl.profile_id = p.id
WHERE rl.profile_id IS NULL;
