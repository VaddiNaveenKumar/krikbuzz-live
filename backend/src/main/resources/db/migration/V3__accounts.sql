CREATE TABLE users (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    email varchar(254) NOT NULL CONSTRAINT users_email_unique UNIQUE,
    name varchar(80) NOT NULL CHECK (btrim(name) <> ''),
    password_hash text NOT NULL,
    role text NOT NULL DEFAULT 'fan' CHECK (role IN ('fan', 'admin')),
    created_at timestamptz NOT NULL DEFAULT current_timestamp,
    CHECK (email = lower(btrim(email)) AND email <> '')
);

CREATE TABLE fan_sessions (
    token_digest bytea PRIMARY KEY CHECK (octet_length(token_digest) = 32),
    user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at)
);

CREATE INDEX fan_sessions_expiry ON fan_sessions (expires_at);
