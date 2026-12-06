CREATE TABLE http_user_reservation (
    username VARCHAR(64) CHARACTER SET ascii COLLATE ascii_nopad_bin NOT NULL PRIMARY KEY,
    CONSTRAINT ck_reserved_http_username CHECK (
        CHAR_LENGTH(username) BETWEEN 1 AND 64 AND username NOT REGEXP '[^A-Za-z0-9_.@-]'
    )
) ENGINE=InnoDB;
