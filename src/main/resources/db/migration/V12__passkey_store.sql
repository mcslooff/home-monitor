-- Additive only: account IDs, passwords, measurements and MQTT remain unchanged.
-- Handles/credential IDs are permanent reservations, including after account deletion.
CREATE TABLE passkey_user (
    user_handle VARBINARY(32) NOT NULL PRIMARY KEY,
    account_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uq_passkey_account UNIQUE (account_id),
    CONSTRAINT fk_passkey_account FOREIGN KEY (account_id) REFERENCES http_user (id) ON DELETE SET NULL,
    CONSTRAINT ck_passkey_handle CHECK (OCTET_LENGTH(user_handle) = 32)
) ENGINE=InnoDB;

CREATE TABLE passkey_credential (
    credential_id VARBINARY(1023) NOT NULL PRIMARY KEY,
    user_handle VARBINARY(32) NOT NULL,
    public_key BLOB NULL,
    attestation_object BLOB NULL,
    attestation_client_data_json BLOB NULL,
    transports VARCHAR(64) CHARACTER SET ascii COLLATE ascii_nopad_bin NULL,
    signature_count BIGINT NOT NULL,
    uv_initialized BOOLEAN NOT NULL,
    backup_eligible BOOLEAN NOT NULL,
    backup_state BOOLEAN NOT NULL,
    label VARCHAR(256) CHARACTER SET utf8mb4 COLLATE utf8mb4_nopad_bin NULL,
    created_at DATETIME(6) NOT NULL,
    last_used_at DATETIME(6) NULL,
    revoked_at DATETIME(6) NULL,
    version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT fk_passkey_handle FOREIGN KEY (user_handle) REFERENCES passkey_user (user_handle),
    CONSTRAINT ck_passkey_id CHECK (OCTET_LENGTH(credential_id) BETWEEN 1 AND 1023),
    CONSTRAINT ck_passkey_counter CHECK (signature_count BETWEEN 0 AND 4294967295),
    CONSTRAINT ck_passkey_flags CHECK (
        uv_initialized IN (0, 1) AND backup_eligible IN (0, 1) AND backup_state IN (0, 1)
    ),
    CONSTRAINT ck_passkey_version CHECK (version >= 0),
    CONSTRAINT ck_passkey_material CHECK (
        (revoked_at IS NULL
            AND public_key IS NOT NULL AND OCTET_LENGTH(public_key) BETWEEN 1 AND 4096
            AND attestation_object IS NOT NULL AND OCTET_LENGTH(attestation_object) BETWEEN 1 AND 32768
            AND attestation_client_data_json IS NOT NULL AND OCTET_LENGTH(attestation_client_data_json) BETWEEN 1 AND 8192
            AND transports IS NOT NULL AND label IS NOT NULL AND CHAR_LENGTH(label) BETWEEN 1 AND 64)
        OR
        (revoked_at IS NOT NULL AND public_key IS NULL AND attestation_object IS NULL
            AND attestation_client_data_json IS NULL AND transports IS NULL AND label IS NULL)
    ),
    INDEX ix_passkey_active (user_handle, revoked_at)
) ENGINE=InnoDB;
