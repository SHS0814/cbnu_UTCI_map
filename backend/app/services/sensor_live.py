"""Live campus sensor readings with a per-device night offset (SNS-03, SNS-04, SNS-07).

The sensors read 5-10 °C above the air because of their own heat, by a
different amount each (설계 문서 변경사항). They are therefore not used to
correct the air temperature on the map. What the app can show is each
sensor's reading minus its own offset against 청주 ASOS:

1. register sensors: the committed ``cbnu_sensors.geojson`` (team numbers) plus
   every sensor the public map API lists with a position;
2. collect: each round, every sensor's direct readings since the last stored one
   (public history API, team key), quality-flagged with ``sensors.flag_quality``
   and thinned to one per minute;
3. offsets: once a day, per sensor, the median over the last 7 nights of
   (hourly sensor median - ASOS temperature) for the hours ending 00-05 KST,
   the same night window as scripts/analyze_sensors.py;
4. answer: the latest clean reading of the last 30 minutes minus the latest
   offset, marked as an estimate, or nothing when either is missing.
"""

from __future__ import annotations

import logging
from datetime import date, datetime, time, timedelta

import numpy as np
import pandas as pd

from . import sensor_api, sensors
from .sensor_store import SensorStore
from .solar import SEOUL_TZ

logger = logging.getLogger(__name__)

OPENSRC = {"sensor 07", "sensor 15", "sensor 31", "sensor 32", "sensor 33"}  # 공용 API 부록 B
BACKFILL = timedelta(days=8)  # a full offset window (7 nights) and a day to spare
RETENTION = timedelta(days=35)
FRESH_WITHIN = timedelta(hours=1)  # the public API's own meaning of "fresh"
READING_MAX_AGE = timedelta(minutes=30)
OFFSET_NIGHTS = 7
NIGHT_HOUR_LABELS = range(0, 6)  # hourly bins labelled at their end: 23-24h ... 04-05h
MIN_MINUTES_PER_HOUR = 30
MIN_NIGHT_HOURS = 12
OFFSET_METHOD = "night_median_00_06"
TEMP_FLAGS = ("missing", "range", "duplicate", "spike", "stuck", "location")


def kind_of(sensor: str) -> str:
    return "opensrc" if sensor in OPENSRC else "lab"


def seed_sites(store: SensorStore, collection: dict) -> None:
    """Sensors of the committed snapshot, with the team numbers only it has."""
    sites = []
    for feature in collection.get("features", []):
        name = sensor_api.normalize_name(feature.get("properties", {}).get("sensor") or feature.get("id") or "")
        if name is None:
            continue
        lon, lat = feature["geometry"]["coordinates"][:2]
        sites.append({"sensor": name, "latitude": lat, "longitude": lon, "kind": kind_of(name),
                      "team": feature["properties"].get("team")})
    store.upsert_sites(sites)


def register_sites(store: SensorStore, api_sites: list[sensor_api.SensorSite]) -> None:
    store.upsert_sites([{"sensor": s.sensor, "latitude": s.latitude, "longitude": s.longitude,
                         "kind": kind_of(s.sensor)} for s in api_sites])


def quality_rows(readings: list[sensor_api.Reading], site: dict, received_at: datetime) -> list[dict]:
    """One stored row per sensor and minute, with SNS-04's temperature flags.

    Flags are computed on the raw 10-second readings of the batch (spikes and
    stuck runs need the neighbours), then the first reading of each minute is
    kept. The history API carries no position, so the registered one is used.
    """
    if not readings:
        return []
    frame = pd.DataFrame({
        "sensor": [r.sensor for r in readings],
        "mac": [r.mac for r in readings],
        "time": pd.to_datetime([r.measured_at for r in readings]),
        "temp": [r.temp_c for r in readings],
        "co2": [r.co2_ppm for r in readings],
        "lat": site["latitude"],
        "lon": site["longitude"],
    }).sort_values("time", kind="stable").reset_index(drop=True)
    flagged = sensors.flag_quality(frame)
    flagged["minute"] = flagged["time"].dt.floor("min")
    kept = flagged.drop_duplicates(["sensor", "minute"], keep="first")
    rows = []
    for record in kept.itertuples(index=False):
        reasons = [reason for reason in record.qc.rstrip(";").split(";") if reason in TEMP_FLAGS]
        measured_at = record.time.to_pydatetime()
        rows.append({
            "sensor": record.sensor,
            "measured_at": measured_at,
            "temp_raw_c": float(record.temp),
            "co2_ppm": int(record.co2) if record.co2_ok else None,
            "fresh": received_at - measured_at <= FRESH_WITHIN,
            "qc_flag": ";".join(reasons) or None,
            "source": "api5",
            "received_at": received_at,
        })
    return rows


def collect_once(store: SensorStore, key: str, now: datetime) -> int:
    """Fetch every registered sensor's readings since the last stored one; returns rows added."""
    added = 0
    macs = []
    for site in store.sites():
        last = store.last_measured(site["sensor"])
        start = max(last + timedelta(microseconds=1), now - BACKFILL) if last else now - BACKFILL
        if start >= now:
            continue
        try:
            readings = sensor_api.fetch_history(key, site["sensor"], start, now)
        except sensor_api.SensorApiError as error:  # an unregistered sensor must not stop the round
            logger.warning("sensors: %s skipped: %s", site["sensor"], error)
            continue
        added += store.add_readings(quality_rows(readings, site, now))
        mac = next((r.mac for r in reversed(readings) if r.mac), None)
        if mac and mac != site.get("mac"):
            macs.append({**site, "mac": mac})
    if macs:
        store.upsert_sites(macs)
    return added


def night_offset(rows: list[dict], weather, period_start: date, period_end: date) -> dict | None:
    """Median of (hourly sensor median - ASOS) over the nights in [period_start, period_end]."""
    clean = [r for r in rows if r["qc_flag"] is None]
    if not clean:
        return None
    series = pd.Series([r["temp_raw_c"] for r in clean],
                       index=pd.DatetimeIndex([r["measured_at"] for r in clean]).tz_convert(SEOUL_TZ))
    hourly = series.resample("1h", label="right", closed="right").agg(["median", "count"])
    differences = []
    for stamp, row in hourly.iterrows():
        if stamp.hour not in NIGHT_HOUR_LABELS or row["count"] < MIN_MINUTES_PER_HOUR:
            continue
        if not period_start <= stamp.date() <= period_end:
            continue
        asos = weather.observed(stamp.to_pydatetime(), "ta")
        if asos is not None:
            differences.append(row["median"] - asos)
    if len(differences) < MIN_NIGHT_HOURS:
        return None
    q1, q3 = np.percentile(differences, [25, 75])
    return {"offset_c": round(float(np.median(differences)), 2), "night_hours": len(differences),
            "spread_c": round(float(q3 - q1), 2)}


def compute_offsets(store: SensorStore, weather, today: date, now: datetime) -> int:
    """One offset per sensor for the 7 nights up to this morning; returns how many were saved."""
    period_start = today - timedelta(days=OFFSET_NIGHTS - 1)
    start = datetime.combine(period_start, time(0), SEOUL_TZ) - timedelta(hours=1)
    end = datetime.combine(today, time(6), SEOUL_TZ)
    saved = 0
    for site in store.sites():
        result = night_offset(store.readings(site["sensor"], start, end), weather, period_start, today)
        if result is None:
            continue
        store.add_offset({"sensor": site["sensor"], "period_start": period_start, "period_end": today,
                          "method": OFFSET_METHOD, "computed_at": now, **result})
        saved += 1
    return saved


def reading_for(store: SensorStore, sensor: str, now: datetime) -> dict | None:
    """The API's ``reading``: latest clean value of the last 30 minutes minus the latest offset."""
    latest = store.latest_clean(sensor, now - READING_MAX_AGE)
    offset = store.latest_offset(sensor)
    if latest is None or offset is None:
        return None
    measured_at = latest["measured_at"].astimezone(SEOUL_TZ)
    return {
        "measured_at": measured_at.isoformat(timespec="seconds"),
        "fresh": bool(latest["fresh"]),
        "temp_raw_c": round(latest["temp_raw_c"], 1),
        "offset_c": round(offset["offset_c"], 1),
        "offset_period": [offset["period_start"].isoformat(), offset["period_end"].isoformat()],
        "temp_c": round(latest["temp_raw_c"] - offset["offset_c"], 1),
        "estimate": True,
    }


def feature_collection(store: SensorStore, snapshot: dict, now: datetime) -> dict:
    """/api/sensors: the snapshot's sensors (with their record statistics), every other
    registered sensor, and each one's ``reading`` (null until there is one)."""
    features = []
    seen = set()
    for feature in snapshot.get("features", []):
        name = sensor_api.normalize_name(feature.get("properties", {}).get("sensor") or feature.get("id") or "")
        properties = dict(feature.get("properties", {}))
        properties["reading"] = reading_for(store, name, now) if name else None
        features.append({**feature, "properties": properties})
        if name:
            seen.add(name)
    for site in store.sites():
        if site["sensor"] in seen:
            continue
        features.append({
            "type": "Feature",
            "id": site["sensor"],
            "geometry": {"type": "Point", "coordinates": [round(site["longitude"], 6), round(site["latitude"], 6)]},
            "properties": {"sensor": site["sensor"], "team": site.get("team"), "kind": site["kind"],
                           "reading": reading_for(store, site["sensor"], now)},
        })
    return {"type": "FeatureCollection", "features": features}


def due_for_offsets(store: SensorStore, today: date, now: datetime, offset_hour: int) -> bool:
    """After offset_hour each day, or right away when no sensor has an offset yet."""
    latest = [store.latest_offset(s["sensor"]) for s in store.sites()]
    done_today = any(o and o["period_end"] == today for o in latest)
    have_any = any(latest)
    return not done_today and (now.hour >= offset_hour or not have_any)
