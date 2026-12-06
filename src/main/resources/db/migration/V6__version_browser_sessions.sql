ALTER TABLE http_user
    ADD COLUMN session_revision BIGINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_http_session_revision CHECK (session_revision >= 0);
