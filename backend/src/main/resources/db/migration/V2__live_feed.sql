-- V1 recorded the order of innings but had no game numbers or recording clock.
ALTER TABLE innings ADD COLUMN ordinal bigint;

WITH numbered AS (
    SELECT match_id, innings_id,
           row_number() OVER w + (first_value(target) OVER w IS NOT NULL)::integer AS n
    FROM innings
    WINDOW w AS (PARTITION BY match_id ORDER BY starting_seq)
)
UPDATE innings i SET ordinal = n
FROM numbered WHERE i.match_id = numbered.match_id AND i.innings_id = numbered.innings_id;

ALTER TABLE innings ALTER COLUMN ordinal SET NOT NULL,
    ADD UNIQUE (match_id, ordinal), ADD CHECK (ordinal > 0);

ALTER TABLE deliveries
    ADD COLUMN recorded_at_ms bigint,
    ADD COLUMN total_runs integer,
    ADD COLUMN wickets integer,
    ADD COLUMN legal_balls integer,
    ADD COLUMN started_over boolean;

-- One ordered pass per legacy innings, including extras before the first legal ball.
WITH totals AS (
    SELECT match_id, seq,
           sum(bat_runs + (outcome IN ('WIDE','NO_BALL'))::integer) OVER w AS runs,
           count(*) FILTER (WHERE outcome = 'WICKET') OVER w AS outs,
           count(*) FILTER (WHERE outcome IN ('RUNS','WICKET')) OVER w AS legal,
           lag(outcome IN ('RUNS','WICKET')) OVER w AS previous_legal,
           outcome IN ('RUNS','WICKET') AS is_legal
    FROM deliveries
    WINDOW w AS (PARTITION BY match_id, innings_id ORDER BY seq)
)
UPDATE deliveries d SET total_runs = runs, wickets = outs, legal_balls = legal,
    started_over = previous_legal IS NULL OR (previous_legal AND (legal - is_legal::integer) % 6 = 0)
FROM totals WHERE d.match_id = totals.match_id AND d.seq = totals.seq;

ALTER TABLE deliveries
    ALTER COLUMN total_runs SET NOT NULL,
    ALTER COLUMN wickets SET NOT NULL,
    ALTER COLUMN legal_balls SET NOT NULL,
    ALTER COLUMN started_over SET NOT NULL;

CREATE INDEX over_starts ON deliveries (match_id, innings_id, seq) WHERE started_over;
