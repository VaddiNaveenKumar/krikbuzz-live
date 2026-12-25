CREATE TABLE matches (
    match_id text PRIMARY KEY CHECK (match_id ~ '[^[:space:]]'),
    last_seq bigint NOT NULL DEFAULT 0 CHECK (last_seq >= 0),
    current_innings_id text NOT NULL
);

CREATE TABLE innings (
    match_id text NOT NULL REFERENCES matches (match_id),
    innings_id text NOT NULL CHECK (innings_id ~ '[^[:space:]]'),
    starting_seq bigint NOT NULL CHECK (starting_seq >= 0),
    overs_limit integer NOT NULL CHECK (overs_limit > 0),
    target integer CHECK (target > 0),
    PRIMARY KEY (match_id, innings_id)
);

-- A match and its first innings are created in the same transaction.
ALTER TABLE matches ADD CONSTRAINT current_innings_fk
    FOREIGN KEY (match_id, current_innings_id) REFERENCES innings (match_id, innings_id)
    DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE deliveries (
    match_id text NOT NULL,
    innings_id text NOT NULL,
    seq bigint NOT NULL CHECK (seq > 0),
    striker_id text NOT NULL CHECK (striker_id ~ '[^[:space:]]'),
    bowler_id text NOT NULL CHECK (bowler_id ~ '[^[:space:]]'),
    outcome text NOT NULL,
    bat_runs integer NOT NULL,
    PRIMARY KEY (match_id, seq),
    FOREIGN KEY (match_id, innings_id) REFERENCES innings (match_id, innings_id),
    CHECK ((outcome IN ('WICKET', 'WIDE') AND bat_runs = 0)
        OR (outcome IN ('RUNS', 'NO_BALL') AND bat_runs IN (0, 1, 2, 3, 4, 6)))
);

CREATE INDEX deliveries_innings_order ON deliveries (match_id, innings_id, seq);
