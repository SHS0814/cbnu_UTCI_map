"""Where the live sensor data is kept (SNS-07): sensors, readings, night offsets.

PostgresSensorStore uses the three tables of the design document (infra/db/init.sql);
MemorySensorStore does the same in memory when there is no DATABASE_URL, so
the API and the tests run without a database. Readings are thinned to one per
sensor and minute before they get here (services/sensor_live.py).
"""

from __future__ import annotations

import threading
from bisect import bisect_left
from datetime import date, datetime
from typing import Protocol

READING_COLUMNS = ("sensor", "measured_at", "temp_raw_c", "co2_ppm", "fresh", "qc_flag", "source", "received_at")
OFFSET_COLUMNS = ("sensor", "period_start", "period_end", "offset_c", "night_hours", "spread_c", "method", "computed_at")


class SensorStore(Protocol):
    def upsert_sites(self, sites: list[dict]) -> None: ...
    def sites(self) -> list[dict]: ...
    def last_measured(self, sensor: str) -> datetime | None: ...
    def add_readings(self, rows: list[dict]) -> int: ...
    def readings(self, sensor: str, start: datetime, end: datetime) -> list[dict]: ...
    def latest_clean(self, sensor: str, since: datetime) -> dict | None: ...
    def add_offset(self, row: dict) -> None: ...
    def latest_offset(self, sensor: str) -> dict | None: ...
    def purge(self, before: datetime) -> int: ...


class MemorySensorStore:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._sites: dict[str, dict] = {}
        self._times: dict[str, list[datetime]] = {}
        # Rows as tuples in READING_COLUMNS order: a week of 27 sensors is ~300k of them.
        self._rows: dict[str, list[tuple]] = {}
        self._offsets: dict[str, dict[date, dict]] = {}

    def upsert_sites(self, sites: list[dict]) -> None:
        with self._lock:
            for site in sites:
                current = self._sites.get(site["sensor"], {})
                # Keep what is already known (team, mac) when a source does not have it.
                self._sites[site["sensor"]] = {**current, **{k: v for k, v in site.items() if v is not None}}

    def sites(self) -> list[dict]:
        with self._lock:
            return [dict(site) for _, site in sorted(self._sites.items())]

    def last_measured(self, sensor: str) -> datetime | None:
        with self._lock:
            times = self._times.get(sensor)
            return times[-1] if times else None

    def add_readings(self, rows: list[dict]) -> int:
        added = 0
        with self._lock:
            for row in sorted(rows, key=lambda r: (r["sensor"], r["measured_at"])):
                times = self._times.setdefault(row["sensor"], [])
                stored = self._rows.setdefault(row["sensor"], [])
                index = bisect_left(times, row["measured_at"])
                if index < len(times) and times[index] == row["measured_at"]:
                    continue  # (sensor, measured_at) is the key: first one wins
                times.insert(index, row["measured_at"])
                stored.insert(index, tuple(row.get(column) for column in READING_COLUMNS))
                added += 1
        return added

    def readings(self, sensor: str, start: datetime, end: datetime) -> list[dict]:
        with self._lock:
            times = self._times.get(sensor, [])
            chosen = self._rows.get(sensor, [])[bisect_left(times, start):bisect_left(times, end)]
            return [dict(zip(READING_COLUMNS, r)) for r in chosen]

    def latest_clean(self, sensor: str, since: datetime) -> dict | None:
        with self._lock:
            times = self._times.get(sensor, [])
            rows = self._rows.get(sensor, [])
            flag = READING_COLUMNS.index("qc_flag")
            for row in reversed(rows[bisect_left(times, since):]):
                if row[flag] is None:
                    return dict(zip(READING_COLUMNS, row))
        return None

    def add_offset(self, row: dict) -> None:
        with self._lock:
            self._offsets.setdefault(row["sensor"], {})[row["period_end"]] = {c: row.get(c) for c in OFFSET_COLUMNS}

    def latest_offset(self, sensor: str) -> dict | None:
        with self._lock:
            offsets = self._offsets.get(sensor)
            return dict(offsets[max(offsets)]) if offsets else None

    def purge(self, before: datetime) -> int:
        removed = 0
        with self._lock:
            for sensor, times in self._times.items():
                cut = bisect_left(times, before)
                if cut:
                    del times[:cut]
                    del self._rows[sensor][:cut]
                    removed += cut
        return removed


SCHEMA = """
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
"""


class PostgresSensorStore:
    def __init__(self, database_url: str):
        import psycopg  # imported here so the in-memory store needs no driver

        self._psycopg = psycopg
        self.database_url = database_url
        with self._connect() as connection:
            connection.execute(SCHEMA)

    def _connect(self):
        return self._psycopg.connect(self.database_url)

    def upsert_sites(self, sites: list[dict]) -> None:
        with self._connect() as connection, connection.cursor() as cursor:
            for site in sites:
                cursor.execute(
                    """
                    INSERT INTO sensors (sensor, mac, team, geometry, kind, updated_at)
                    VALUES (%s, %s, %s, ST_SetSRID(ST_MakePoint(%s, %s), 4326), %s, now())
                    ON CONFLICT (sensor) DO UPDATE SET
                        mac = COALESCE(EXCLUDED.mac, sensors.mac),
                        team = COALESCE(EXCLUDED.team, sensors.team),
                        geometry = EXCLUDED.geometry,
                        kind = EXCLUDED.kind,
                        updated_at = now()
                    """,
                    (site["sensor"], site.get("mac"), site.get("team"), site["longitude"], site["latitude"],
                     site["kind"]),
                )

    def sites(self) -> list[dict]:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute("SELECT sensor, mac, team, ST_Y(geometry), ST_X(geometry), kind FROM sensors ORDER BY sensor")
            return [dict(zip(("sensor", "mac", "team", "latitude", "longitude", "kind"), row))
                    for row in cursor.fetchall()]

    def last_measured(self, sensor: str) -> datetime | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute("SELECT max(measured_at) FROM sensor_readings WHERE sensor = %s", (sensor,))
            return cursor.fetchone()[0]

    def add_readings(self, rows: list[dict]) -> int:
        if not rows:
            return 0
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.executemany(
                f"INSERT INTO sensor_readings ({', '.join(READING_COLUMNS)}) "
                f"VALUES ({', '.join(['%s'] * len(READING_COLUMNS))}) ON CONFLICT DO NOTHING",
                [tuple(row.get(c) for c in READING_COLUMNS) for row in rows],
            )
            # psycopg 3 sums the affected rows of every statement in executemany.
            return max(cursor.rowcount, 0)

    def readings(self, sensor: str, start: datetime, end: datetime) -> list[dict]:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                f"SELECT {', '.join(READING_COLUMNS)} FROM sensor_readings "
                "WHERE sensor = %s AND measured_at >= %s AND measured_at < %s ORDER BY measured_at",
                (sensor, start, end),
            )
            return [dict(zip(READING_COLUMNS, row)) for row in cursor.fetchall()]

    def latest_clean(self, sensor: str, since: datetime) -> dict | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                f"SELECT {', '.join(READING_COLUMNS)} FROM sensor_readings "
                "WHERE sensor = %s AND measured_at >= %s AND qc_flag IS NULL ORDER BY measured_at DESC LIMIT 1",
                (sensor, since),
            )
            row = cursor.fetchone()
            return dict(zip(READING_COLUMNS, row)) if row else None

    def add_offset(self, row: dict) -> None:
        with self._connect() as connection:
            connection.execute(
                f"INSERT INTO sensor_offsets ({', '.join(OFFSET_COLUMNS)}) "
                f"VALUES ({', '.join(['%s'] * len(OFFSET_COLUMNS))}) "
                "ON CONFLICT (sensor, period_end) DO UPDATE SET "
                + ", ".join(f"{c} = EXCLUDED.{c}" for c in OFFSET_COLUMNS if c not in ("sensor", "period_end")),
                tuple(row.get(c) for c in OFFSET_COLUMNS),
            )

    def latest_offset(self, sensor: str) -> dict | None:
        with self._connect() as connection, connection.cursor() as cursor:
            cursor.execute(
                f"SELECT {', '.join(OFFSET_COLUMNS)} FROM sensor_offsets WHERE sensor = %s "
                "ORDER BY period_end DESC LIMIT 1",
                (sensor,),
            )
            row = cursor.fetchone()
            return dict(zip(OFFSET_COLUMNS, row)) if row else None

    def purge(self, before: datetime) -> int:
        with self._connect() as connection:
            return connection.execute("DELETE FROM sensor_readings WHERE measured_at < %s", (before,)).rowcount
