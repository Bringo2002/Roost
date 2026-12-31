-- V26: one row per signed-in device, so an account can receive pushes on
-- more than one. token is unique: a device belongs to one account.
-- users.device_token is no longer used; a later migration can drop it.

CREATE TABLE IF NOT EXISTS user_device_tokens (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT        NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token      VARCHAR(2048) NOT NULL,
    updated_at TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_user_device_tokens_token UNIQUE (token)
);

CREATE INDEX IF NOT EXISTS idx_user_device_tokens_user ON user_device_tokens (user_id);

INSERT INTO user_device_tokens (user_id, token, updated_at)
SELECT id, device_token, now() FROM users
WHERE device_token IS NOT NULL AND length(device_token) BETWEEN 1 AND 2048
ON CONFLICT (token) DO NOTHING;
