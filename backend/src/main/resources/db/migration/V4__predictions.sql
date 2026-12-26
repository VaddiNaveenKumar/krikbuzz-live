-- A future ordinal can be known before its innings row exists.
CREATE TABLE predictions (
    match_id text NOT NULL REFERENCES matches(match_id),
    occurrence bigint NOT NULL CHECK (occurrence > 0),
    over_number integer NOT NULL CHECK (over_number > 0),
    user_id bigint NOT NULL REFERENCES users(id),
    bucket text NOT NULL CHECK (bucket IN ('0-5','6-10','11+')),
    status text NOT NULL DEFAULT 'pending',
    resolved_seq bigint,
    runs integer CHECK (runs >= 0),
    points integer CHECK (points IN (0,3,10)),
    PRIMARY KEY (match_id, occurrence, over_number, user_id),
    FOREIGN KEY (match_id, resolved_seq) REFERENCES deliveries(match_id, seq),
    CHECK ((status = 'pending' AND resolved_seq IS NULL AND runs IS NULL AND points IS NULL)
        OR (status = 'void' AND resolved_seq IS NOT NULL AND runs IS NULL AND points IS NULL)
        OR (status = 'scored' AND resolved_seq IS NOT NULL AND runs IS NOT NULL AND points IS NOT NULL))
);

CREATE INDEX pending_picks ON predictions (match_id, user_id) WHERE status = 'pending';
CREATE INDEX recent_picks ON predictions (match_id, user_id, resolved_seq DESC) WHERE resolved_seq IS NOT NULL;
CREATE INDEX prediction_delivery ON predictions (match_id, resolved_seq) WHERE resolved_seq IS NOT NULL;

CREATE TABLE prediction_totals (
    match_id text NOT NULL REFERENCES matches(match_id),
    user_id bigint NOT NULL REFERENCES users(id),
    points bigint NOT NULL CHECK (points >= 0),
    PRIMARY KEY (match_id, user_id)
);
CREATE INDEX leaderboard_order ON prediction_totals (match_id, points DESC, user_id);
