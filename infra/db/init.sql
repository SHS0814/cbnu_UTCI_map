CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE IF NOT EXISTS buildings (
    id BIGINT PRIMARY KEY,
    name TEXT NOT NULL,
    geometry geometry(Geometry, 4326) NOT NULL,
    height_m DOUBLE PRECISION CHECK (height_m >= 0),
    source_geometry TEXT NOT NULL,
    source_height TEXT,
    osm_type TEXT,
    osm_id BIGINT,
    vworld_id TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS buildings_geometry_gix ON buildings USING GIST (geometry);
CREATE UNIQUE INDEX IF NOT EXISTS buildings_osm_identity_idx ON buildings (osm_type, osm_id);

-- Live sensor readings (SNS-07). backend/app/services/sensor_store.py creates the same
-- tables on start-up when an existing database lacks them.
CREATE TABLE IF NOT EXISTS sensors (
    sensor TEXT PRIMARY KEY,
    mac TEXT UNIQUE,
    team SMALLINT,
    geometry geometry(Point, 4326) NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('lab', 'opensrc')),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS sensors_geometry_gix ON sensors USING GIST (geometry);
CREATE TABLE IF NOT EXISTS sensor_readings (
    sensor TEXT NOT NULL REFERENCES sensors (sensor),
    measured_at TIMESTAMPTZ NOT NULL,
    temp_raw_c REAL NOT NULL,
    co2_ppm INTEGER,
    fresh BOOLEAN NOT NULL,
    qc_flag TEXT,
    source TEXT NOT NULL CHECK (source IN ('api1', 'api5')),
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (sensor, measured_at)
);
CREATE INDEX IF NOT EXISTS sensor_readings_measured_at_idx ON sensor_readings (measured_at);
CREATE TABLE IF NOT EXISTS sensor_offsets (
    id BIGSERIAL PRIMARY KEY,
    sensor TEXT NOT NULL REFERENCES sensors (sensor),
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    offset_c REAL NOT NULL,
    night_hours SMALLINT NOT NULL CHECK (night_hours >= 12),
    spread_c REAL,
    method TEXT NOT NULL,
    computed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (sensor, period_end)
);

-- 친구 위치 공유(선택 기능, backend/app/friends.py). 위치는 DB에 두지 않고 API 프로세스 메모리에만 최신 1개.
CREATE TABLE IF NOT EXISTS friend_users (
    id UUID PRIMARY KEY,
    nickname TEXT NOT NULL CHECK (char_length(nickname) BETWEEN 1 AND 20),
    token_sha256 TEXT NOT NULL UNIQUE,
    code TEXT NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE IF NOT EXISTS friend_requests (
    id BIGSERIAL PRIMARY KEY,
    from_user UUID NOT NULL REFERENCES friend_users (id) ON DELETE CASCADE,
    to_user UUID NOT NULL REFERENCES friend_users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (from_user, to_user),
    CHECK (from_user <> to_user)
);
CREATE INDEX IF NOT EXISTS friend_requests_to_idx ON friend_requests (to_user);
CREATE TABLE IF NOT EXISTS friendships (
    user_a UUID NOT NULL REFERENCES friend_users (id) ON DELETE CASCADE,
    user_b UUID NOT NULL REFERENCES friend_users (id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_a, user_b),
    CHECK (user_a < user_b)
);
CREATE INDEX IF NOT EXISTS friendships_b_idx ON friendships (user_b);
