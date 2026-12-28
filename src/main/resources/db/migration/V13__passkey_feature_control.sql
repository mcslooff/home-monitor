CREATE TABLE passkey_feature_control (
    id TINYINT NOT NULL PRIMARY KEY,
    registration_enabled BOOLEAN NOT NULL,
    login_enabled BOOLEAN NOT NULL,
    revision BIGINT NOT NULL,
    CONSTRAINT chk_passkey_feature_singleton CHECK (id = 1),
    CONSTRAINT chk_passkey_feature_revision CHECK (revision >= 0)
) ENGINE=InnoDB;
