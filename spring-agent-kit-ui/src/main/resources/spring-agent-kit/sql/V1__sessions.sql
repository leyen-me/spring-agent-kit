CREATE TABLE IF NOT EXISTS sak_sessions (
    id VARCHAR(36) PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL,
    agent_id VARCHAR(128) NOT NULL,
    title VARCHAR(256) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'idle',
    updated_at BIGINT NOT NULL,
    event_no BIGINT NOT NULL DEFAULT 0,
    pinned BOOLEAN NOT NULL DEFAULT FALSE,
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    model VARCHAR(128) NOT NULL DEFAULT '',
    reasoning_level VARCHAR(32) NOT NULL DEFAULT 'none'
);

CREATE TABLE IF NOT EXISTS sak_turns (
    id VARCHAR(36) PRIMARY KEY,
    session_id VARCHAR(36) NOT NULL REFERENCES sak_sessions(id),
    client_id VARCHAR(128) NOT NULL,
    seq BIGINT NOT NULL,
    state VARCHAR(32) NOT NULL DEFAULT 'queued',
    payload TEXT NOT NULL,
    prompt TEXT NOT NULL,
    result TEXT NULL,
    UNIQUE(session_id,client_id),
    UNIQUE(session_id,seq)
);

CREATE TABLE IF NOT EXISTS sak_events (
    session_id VARCHAR(36) NOT NULL REFERENCES sak_sessions(id),
    seq BIGINT NOT NULL,
    payload TEXT NOT NULL,
    PRIMARY KEY(session_id,seq)
);

CREATE TABLE IF NOT EXISTS sak_preferences (
    owner_id VARCHAR(64) PRIMARY KEY,
    reasoning_level VARCHAR(32) NOT NULL
);
