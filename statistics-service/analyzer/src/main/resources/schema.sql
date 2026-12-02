CREATE TABLE IF NOT EXISTS user_actions (
    user_id BIGINT NOT NULL CHECK (user_id > 0),
    event_id BIGINT NOT NULL CHECK (event_id > 0),
    weight NUMERIC(2, 1) NOT NULL CHECK (weight IN (0.4, 0.8, 1.0)),
    last_interaction_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, event_id)
);

CREATE INDEX IF NOT EXISTS user_actions_recent_idx
    ON user_actions (user_id, last_interaction_at DESC, event_id);

CREATE INDEX IF NOT EXISTS user_actions_event_idx
    ON user_actions (event_id);

CREATE TABLE IF NOT EXISTS event_similarity (
    event_a BIGINT NOT NULL CHECK (event_a > 0),
    event_b BIGINT NOT NULL CHECK (event_b > event_a),
    score DOUBLE PRECISION NOT NULL CHECK (score BETWEEN 0.0 AND 1.0),
    occurred_at TIMESTAMPTZ NOT NULL,
    source_offset BIGINT,
    kafka_offset BIGINT NOT NULL,
    PRIMARY KEY (event_a, event_b)
);

CREATE INDEX IF NOT EXISTS event_similarity_event_b_idx
    ON event_similarity (event_b, event_a);
