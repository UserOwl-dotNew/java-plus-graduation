CREATE TABLE IF NOT EXISTS event_views (
    user_id BIGINT NOT NULL,
    event_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, event_id)
);
