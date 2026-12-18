-- ============================================================
--  Automatic updates (design of 17-Dec-2026): published desktop
--  releases and the PCs that use them. Safe to run repeatedly.
-- ============================================================

CREATE TABLE IF NOT EXISTS app_releases (
    id           INT AUTO_INCREMENT PRIMARY KEY,
    version      VARCHAR(20)  NOT NULL,
    release_date DATE         NOT NULL,
    min_version  VARCHAR(20)  NULL,
    file_name    VARCHAR(200) NOT NULL,
    file_size    BIGINT       NOT NULL,
    sha256       CHAR(64)     NOT NULL,
    signature    VARCHAR(200) NOT NULL,
    notes_en     TEXT         NULL,
    notes_ur     TEXT         NULL,
    rollout      VARCHAR(500) NULL,
    active       TINYINT(1)   NOT NULL DEFAULT 1,
    created_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uq_app_release_version (version)
);

CREATE TABLE IF NOT EXISTS app_clients (
    pc_id       VARCHAR(64)  NOT NULL PRIMARY KEY,
    pc_name     VARCHAR(100) NULL,
    branch_code VARCHAR(20)  NULL,
    user_id     VARCHAR(50)  NULL,
    version     VARCHAR(20)  NULL,
    last_seen   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);
