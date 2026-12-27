-- V22: keep every notification, so a user can see one that never reached a
-- device (signed out, no token, pushes off).
--
-- group_key collapses repeats into one row: chat uses 'chat:<senderId>'.
-- NULLs are distinct in PostgreSQL, so ungrouped rows are not constrained.
-- IF NOT EXISTS: aws runs with ddl-auto=update.

CREATE TABLE IF NOT EXISTS user_notifications (
    id             BIGSERIAL PRIMARY KEY,
    user_id        BIGINT        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type           VARCHAR(50)   NOT NULL,
    title          VARCHAR(255)  NOT NULL,
    body           VARCHAR(1000) NOT NULL,
    property_id    BIGINT,
    sender_id      BIGINT,
    application_id BIGINT,
    group_key      VARCHAR(80),
    is_read        BOOLEAN       NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_user_notifications_group UNIQUE (user_id, group_key)
);

CREATE INDEX IF NOT EXISTS idx_user_notifications_user_created
    ON user_notifications (user_id, created_at DESC);
