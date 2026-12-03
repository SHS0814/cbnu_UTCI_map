import os
from datetime import date, datetime, timedelta

import pytest

from app.services import sensor_api, sensor_live
from app.services.sensor_store import MemorySensorStore, PostgresSensorStore
from app.services.solar import SEOUL_TZ

# The PostGIS store runs the same tests when a throwaway database is given, e.g.
#   docker run --rm -d -p 55432:5432 -e POSTGRES_PASSWORD=test -e POSTGRES_USER=test postgis/postgis:17-3.5
#   TEST_DATABASE_URL=postgresql://test:test@127.0.0.1:55432/test pytest backend/tests/test_sensor_live.py
# Its sensor tables are emptied first. CI has no database and runs the in-memory store only.
TEST_DATABASE_URL = os.getenv("TEST_DATABASE_URL")


@pytest.fixture(params=["memory", "postgres"])
def new_store(request):
    def make():
        if request.param == "memory":
            return MemorySensorStore()
        if not TEST_DATABASE_URL:
            pytest.skip("TEST_DATABASE_URL not set")
        store = PostgresSensorStore(TEST_DATABASE_URL)
        with store._connect() as connection:
            connection.execute("TRUNCATE sensor_offsets, sensor_readings, sensors RESTART IDENTITY")
        return store
    return make

SITE = {"sensor": "sensor 01", "latitude": 36.626906, "longitude": 127.457722, "kind": "lab"}


def kst(*args) -> datetime:
    return datetime(*args, tzinfo=SEOUL_TZ)


def reading(stamp: datetime, temp: float, co2: int | None = 600, sensor: str = "sensor 01") -> sensor_api.Reading:
    return sensor_api.Reading(sensor, stamp, temp, co2, "D8:3A:DD:C1:89:79")


@pytest.mark.parametrize(
    ("raw", "name"),
    [("sensor 7", "sensor 07"), ("sensor07", "sensor 07"), ("Sensor 33", "sensor 33"), ("sensor1", "sensor 01"),
     ("pws01", None), ("vs02", None), ("opensrc1", None)],
)
def test_sensor_names_are_normalised(raw: str, name: str | None) -> None:
    assert sensor_api.normalize_name(raw) == name


def test_sites_prefer_direct_and_skip_unused_sensors() -> None:
    payload = [
        {"sensor": "sensor 07", "latitude": 36.0, "longitude": 127.0, "mode": "mobile"},
        {"sensor": "sensor 07", "latitude": 36.628895, "longitude": 127.457839, "mode": "direct"},
        {"sensor": "pws01", "latitude": 36.6, "longitude": 127.4, "mode": "direct"},
        {"sensor": "sensor 1", "latitude": 36.626906, "longitude": 127.457722, "mode": "direct"},
    ]
    sites = sensor_api.parse_sites(payload)
    assert [s.sensor for s in sites] == ["sensor 01", "sensor 07"]
    assert sites[1].latitude == 36.628895


def test_history_keeps_direct_rows_in_kst() -> None:
    rows = [
        {"timestamp": 1794668407.0288808, "sensor": "sensor 33", "mode": "direct", "temp": 19.598, "co2": 620,
         "mac": "D8:3A:DD:C1:89:5B"},
        {"timestamp": 1794668417.0, "sensor": "sensor 33", "mode": "mobile", "temp": 25.0, "co2": 600, "mac": "x"},
        {"timestamp": None, "sensor": "sensor 33", "mode": "direct", "temp": 19.0, "co2": 600},
    ]
    readings = sensor_api.parse_history(rows)
    assert len(readings) == 1
    assert readings[0].measured_at == kst(2026, 11, 15, 0, 0, 7, 28881)
    assert readings[0].temp_c == 19.598


def test_history_follows_cursors_and_splits_into_weeks(monkeypatch) -> None:
    calls = []

    def fake_get_json(path, params=None, key=None):
        calls.append((path, dict(params), key))
        if "cursor" not in params:
            row = {"timestamp": params["start"], "sensor": "sensor 01", "mode": "direct", "temp": 10.0, "co2": 500}
            return {"rows": [row], "next_cursor": "page2"}
        row = {"timestamp": params["start"] + 10, "sensor": "sensor 01", "mode": "direct", "temp": 10.5, "co2": 500}
        return {"rows": [row], "next_cursor": None}

    monkeypatch.setattr(sensor_api, "get_json", fake_get_json)
    start, end = kst(2026, 11, 1), kst(2026, 11, 11)
    readings = sensor_api.fetch_history("test-team-key", "sensor 01", start, end)
    assert len(calls) == 4  # two weeks (7 + 3 days), two pages each
    assert {c[2] for c in calls} == {"test-team-key"}
    assert all(c[1]["mode"] == "direct" for c in calls)
    first_week_end = calls[0][1]["end"]
    assert first_week_end == (start + timedelta(days=7)).timestamp()
    assert calls[2][1]["start"] == first_week_end
    assert [r.temp_c for r in readings] == [10.0, 10.5, 10.0, 10.5]


def test_quality_rows_flag_on_raw_readings_and_keep_one_per_minute() -> None:
    start = kst(2026, 11, 20, 3, 0, 0)
    raw = [reading(start + timedelta(seconds=10 * i), 12.0 + 0.01 * i, co2=400 if i == 0 else 600) for i in range(18)]
    # a single bad sample at the start of the second minute
    raw[6] = reading(raw[6].measured_at, 20.0)
    rows = sensor_live.quality_rows(raw, SITE, received_at=start + timedelta(minutes=5))
    assert [r["measured_at"].minute for r in rows] == [0, 1, 2]
    assert rows[0]["qc_flag"] is None and rows[2]["qc_flag"] is None
    assert rows[1]["qc_flag"] == "spike"
    assert rows[0]["co2_ppm"] is None  # 400 ppm floor is not a measurement
    assert rows[2]["co2_ppm"] == 600
    assert all(r["fresh"] and r["source"] == "api5" for r in rows)


def test_quality_rows_mark_late_arrivals_not_fresh() -> None:
    stamp = kst(2026, 11, 20, 3, 0, 0)
    rows = sensor_live.quality_rows([reading(stamp, 12.0)], SITE, received_at=stamp + timedelta(hours=2))
    assert rows[0]["fresh"] is False


def row(stamp: datetime, temp: float, flag: str | None = None) -> dict:
    return {"sensor": "sensor 01", "measured_at": stamp, "temp_raw_c": temp, "co2_ppm": None, "fresh": True,
            "qc_flag": flag, "source": "api5", "received_at": stamp}


def test_store_keeps_one_row_per_minute_key_and_purges(new_store) -> None:
    store = new_store()
    store.upsert_sites([SITE])
    t0 = kst(2026, 11, 20, 3, 0)
    assert store.add_readings([row(t0, 10.0), row(t0 + timedelta(minutes=1), 11.0, "spike")]) == 2
    assert store.add_readings([row(t0, 99.0)]) == 0  # (sensor, measured_at) already stored
    assert store.last_measured("sensor 01") == t0 + timedelta(minutes=1)
    assert store.latest_clean("sensor 01", t0)["temp_raw_c"] == 10.0  # the later one is flagged
    assert len(store.readings("sensor 01", t0, t0 + timedelta(minutes=1))) == 1
    assert store.purge(t0 + timedelta(seconds=30)) == 1
    assert store.readings("sensor 01", t0, t0 + timedelta(hours=1))[0]["qc_flag"] == "spike"


def test_store_sites_keep_known_fields(new_store) -> None:
    store = new_store()
    store.upsert_sites([{**SITE, "team": 2}])
    store.upsert_sites([{**SITE, "team": None, "mac": "D8:3A:DD:C1:89:79"}])
    assert store.sites() == [{**SITE, "team": 2, "mac": "D8:3A:DD:C1:89:79"}]


class FakeWeather:
    """ASOS hours at a constant temperature, optionally with gaps."""

    def __init__(self, temp: float, missing: set[datetime] | None = None):
        self.temp = temp
        self.missing = missing or set()

    def observed(self, stamp: datetime, column: str):
        assert column == "ta"
        return None if stamp in self.missing else self.temp


def night_rows(nights: list[date], offset: float, asos: float, spike_every: int = 0) -> list[dict]:
    rows = []
    for day in nights:
        for minute in range(-60, 6 * 60):  # 23:00 the evening before to 06:00
            stamp = datetime(day.year, day.month, day.day, tzinfo=SEOUL_TZ) + timedelta(minutes=minute)
            rows.append(row(stamp, asos + offset + (0.1 if minute % 2 else -0.1)))
    return rows


def test_night_offset_is_the_median_hourly_difference() -> None:
    today = date(2026, 11, 20)
    nights = [today - timedelta(days=d) for d in range(7)]
    rows = night_rows(nights, offset=7.0, asos=3.0)
    result = sensor_live.night_offset(rows, FakeWeather(3.0), nights[-1], today)
    assert result["offset_c"] == pytest.approx(7.0, abs=0.05)
    assert result["night_hours"] == 7 * 6  # hours ending 00..05 on each of the 7 nights
    assert result["spread_c"] == pytest.approx(0.0, abs=0.05)


def test_night_offset_needs_twelve_night_hours() -> None:
    today = date(2026, 11, 20)
    rows = night_rows([today], offset=7.0, asos=3.0)  # one night = 6 hours
    assert sensor_live.night_offset(rows, FakeWeather(3.0), today - timedelta(days=6), today) is None


def test_night_offset_skips_hours_without_asos_or_with_flagged_readings() -> None:
    today = date(2026, 11, 20)
    nights = [today - timedelta(days=d) for d in range(3)]
    rows = night_rows(nights, offset=7.0, asos=3.0)
    for r in rows:
        if r["measured_at"].date() == today:
            r["qc_flag"] = "stuck"
    missing = {kst(2026, 11, 19, h) for h in range(6)}
    assert sensor_live.night_offset(rows, FakeWeather(3.0, missing), nights[-1], today) is None
    # 6 + 6 hours on the 18th and 19th, plus the hour ending 00:00 on the 20th
    # (23:00-24:00 of the 19th, not flagged); the 20th's own night is all flagged.
    assert sensor_live.night_offset(rows, FakeWeather(3.0), nights[-1], today)["night_hours"] == 13


def stocked_store(now: datetime, store=None):
    store = store or MemorySensorStore()
    store.upsert_sites([SITE])
    today = now.date()
    store.add_readings(night_rows([today - timedelta(days=d) for d in range(7)], offset=7.0, asos=3.0))
    store.add_readings([row(now - timedelta(minutes=5), 16.0)])
    return store


def test_compute_offsets_and_reading(new_store) -> None:
    now = kst(2026, 11, 20, 8, 0)
    store = stocked_store(now, new_store())
    assert sensor_live.due_for_offsets(store, now.date(), now, offset_hour=7)
    assert sensor_live.compute_offsets(store, FakeWeather(3.0), now.date(), now) == 1
    assert not sensor_live.due_for_offsets(store, now.date(), now, offset_hour=7)
    reading = sensor_live.reading_for(store, "sensor 01", now)
    assert reading == {
        "measured_at": "2026-11-20T07:55:00+09:00",
        "fresh": True,
        "temp_raw_c": 16.0,
        "offset_c": 7.0,
        "offset_period": ["2026-11-14", "2026-11-20"],
        "temp_c": 9.0,
        "estimate": True,
    }
    # 40 minutes later the newest reading is too old to show
    assert sensor_live.reading_for(store, "sensor 01", now + timedelta(minutes=40)) is None


def test_no_reading_without_an_offset() -> None:
    now = kst(2026, 11, 20, 8, 0)
    assert sensor_live.reading_for(stocked_store(now), "sensor 01", now) is None


def test_offsets_wait_for_the_morning_once_any_exist() -> None:
    now = kst(2026, 11, 20, 8, 0)
    store = stocked_store(now)
    sensor_live.compute_offsets(store, FakeWeather(3.0), now.date(), now)
    tomorrow_night = kst(2026, 11, 21, 3, 0)
    assert not sensor_live.due_for_offsets(store, tomorrow_night.date(), tomorrow_night, offset_hour=7)
    assert sensor_live.due_for_offsets(store, tomorrow_night.date(), kst(2026, 11, 21, 7, 5), offset_hour=7)


def test_collect_once_fetches_since_the_last_reading(monkeypatch, new_store) -> None:
    now = kst(2026, 11, 20, 8, 0)
    store = new_store()
    store.upsert_sites([SITE])
    store.add_readings([row(now - timedelta(minutes=20), 15.0)])
    asked = []

    def fake_history(key, sensor, start, end):
        asked.append((sensor, start, end))
        return [reading(now - timedelta(minutes=10) + timedelta(seconds=10 * i), 15.5) for i in range(12)]

    monkeypatch.setattr(sensor_api, "fetch_history", fake_history)
    assert sensor_live.collect_once(store, "test-team-key", now) == 2  # 12 readings over 2 minutes
    sensor, start, end = asked[0]
    assert start > now - timedelta(minutes=20) and end == now
    assert store.sites()[0]["mac"] == "D8:3A:DD:C1:89:79"


def test_collect_once_skips_a_sensor_the_server_refuses(monkeypatch) -> None:
    now = kst(2026, 11, 20, 8, 0)
    store = MemorySensorStore()
    store.upsert_sites([SITE, {**SITE, "sensor": "sensor 02"}])

    def fake_history(key, sensor, start, end):
        if sensor == "sensor 01":
            raise sensor_api.SensorApiError("400 from history: 등록되지 않은 센서")
        return [reading(now - timedelta(minutes=1), 15.5, sensor="sensor 02")]

    monkeypatch.setattr(sensor_api, "fetch_history", fake_history)
    assert sensor_live.collect_once(store, "key", now) == 1


def test_feature_collection_adds_readings_and_registered_sensors(new_store) -> None:
    now = kst(2026, 11, 20, 8, 0)
    store = stocked_store(now, new_store())
    sensor_live.compute_offsets(store, FakeWeather(3.0), now.date(), now)
    store.upsert_sites([{"sensor": "sensor 07", "latitude": 36.628895, "longitude": 127.457839, "kind": "opensrc"}])
    snapshot = {"type": "FeatureCollection", "features": [{
        "type": "Feature", "id": "sensor 01",
        "geometry": {"type": "Point", "coordinates": [127.457722, 36.626906]},
        "properties": {"sensor": "sensor 01", "team": 2, "readings": 52020},
    }]}
    payload = sensor_live.feature_collection(store, snapshot, now)
    first, second = payload["features"]
    assert first["properties"]["team"] == 2 and first["properties"]["readings"] == 52020
    assert first["properties"]["reading"]["temp_c"] == 9.0
    assert second["id"] == "sensor 07" and second["properties"]["kind"] == "opensrc"
    assert second["properties"]["reading"] is None
    assert "reading" not in snapshot["features"][0]["properties"]  # the snapshot itself is not changed


def test_seed_sites_from_the_committed_snapshot() -> None:
    store = MemorySensorStore()
    snapshot = {"features": [{"id": "sensor 33", "geometry": {"coordinates": [127.454222, 36.630931]},
                              "properties": {"sensor": "sensor 33", "team": 7}}]}
    sensor_live.seed_sites(store, snapshot)
    assert store.sites() == [{"sensor": "sensor 33", "latitude": 36.630931, "longitude": 127.454222,
                              "kind": "opensrc", "team": 7}]
