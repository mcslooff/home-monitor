CREATE TABLE mqtt_identity_reservation (
    username VARCHAR(64) CHARACTER SET ascii COLLATE ascii_nopad_bin NOT NULL PRIMARY KEY,
    device_id VARCHAR(64) CHARACTER SET ascii COLLATE ascii_nopad_bin,
    CONSTRAINT uq_reserved_mqtt_device UNIQUE (device_id),
    CONSTRAINT ck_reserved_mqtt_username CHECK (
        CHAR_LENGTH(username) BETWEEN 1 AND 64 AND username NOT REGEXP '[^A-Za-z0-9_.@-]'
    ),
    CONSTRAINT ck_reserved_mqtt_device CHECK (
        device_id IS NULL OR (
            CHAR_LENGTH(device_id) BETWEEN 1 AND 64 AND device_id NOT REGEXP '[^A-Za-z0-9_-]'
        )
    )
) ENGINE=InnoDB;
