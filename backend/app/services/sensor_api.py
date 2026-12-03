"""Client for the course sensor server's public API (센서 공용 API v2).

Two endpoints are used:

- 1번 ``/sensor/api/map`` (no key): every sensor with a registered position and
  its latest value. The temperature there is truncated to a whole degree, so it
  is used only for the sensor list and positions.
- 5번 ``/sensor/api/history`` (team key in ``X-API-Key``): one sensor's raw
  readings over a period, full precision, oldest first, 5,000 rows a page and
  at most 7 days a request. A key may make 30 requests a minute; the server
  answers 429/503 with ``Retry-After`` when it wants us to wait.

Only ``direct`` readings (the sensor's own Wi-Fi uploads) are taken from the
history: ``mobile`` rows are phones relaying BLE packets, with phone-typed fields.
"""

from __future__ import annotations

import json
import re
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from datetime import datetime, timedelta

from .solar import SEOUL_TZ

BASE_URL = "http://203.255.81.72:10021/sensor/api"
PAGE_ROWS = 5000
MAX_SPAN = timedelta(days=7)
# 30 requests a minute per key; stay just under it instead of bouncing off 429.
MIN_INTERVAL_S = 2.1
MAX_RETRIES = 20
TIMEOUT_S = 60

_NAME = re.compile(r"^sensor\s*0*(\d{1,2})$", re.IGNORECASE)


class SensorApiError(RuntimeError):
    pass


def normalize_name(raw: str) -> str | None:
    """'sensor 7', 'sensor07', 'Sensor 07' -> 'sensor 07'; None for anything else (pws01, vs01, ...)."""
    match = _NAME.match(str(raw).strip())
    return f"sensor {int(match.group(1)):02d}" if match else None


@dataclass(frozen=True)
class SensorSite:
    sensor: str
    latitude: float
    longitude: float


@dataclass(frozen=True)
class Reading:
    sensor: str
    measured_at: datetime  # KST
    temp_c: float
    co2_ppm: int | None
    mac: str | None


class _Throttle:
    """Spaces requests MIN_INTERVAL_S apart across threads."""

    def __init__(self, interval: float):
        self.interval = interval
        self._last = 0.0
        self._lock = threading.Lock()

    def wait(self) -> None:
        with self._lock:
            delay = self.interval - (time.monotonic() - self._last)
            if delay > 0:
                time.sleep(delay)
            self._last = time.monotonic()


_throttle = _Throttle(MIN_INTERVAL_S)


def get_json(path: str, params: dict | None = None, key: str | None = None):
    url = f"{BASE_URL}/{path}"
    if params:
        url += "?" + urllib.parse.urlencode(params)
    headers = {"X-API-Key": key} if key else {}
    for _ in range(MAX_RETRIES):
        _throttle.wait()
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=TIMEOUT_S) as response:
                return json.load(response)
        except urllib.error.HTTPError as error:
            if error.code in (429, 503):
                time.sleep(float(error.headers.get("Retry-After") or 5))
                continue
            body = error.read().decode(errors="replace")[:200]
            raise SensorApiError(f"{error.code} from {path}: {body}") from error
    raise SensorApiError(f"{path}: still throttled after {MAX_RETRIES} tries")


def parse_sites(payload: list[dict]) -> list[SensorSite]:
    """Sensors with a position, one per name; a ``direct`` entry wins over ``mobile``."""
    best: dict[str, dict] = {}
    for item in payload:
        name = normalize_name(item.get("sensor", ""))
        lat, lon = item.get("latitude"), item.get("longitude")
        if name is None or lat is None or lon is None:
            continue
        if name not in best or (item.get("mode") == "direct" and best[name].get("mode") != "direct"):
            best[name] = item
    return [SensorSite(name, float(item["latitude"]), float(item["longitude"])) for name, item in sorted(best.items())]


def fetch_sites() -> list[SensorSite]:
    return parse_sites(get_json("map"))


def parse_history(rows: list[dict]) -> list[Reading]:
    readings = []
    for row in rows:
        name = normalize_name(row.get("sensor", ""))
        if name is None or row.get("mode", "direct") != "direct":
            continue
        try:
            stamp = datetime.fromtimestamp(float(row["timestamp"]), SEOUL_TZ)
            temp = float(row["temp"])
        except (KeyError, TypeError, ValueError):
            continue
        co2 = row.get("co2")
        readings.append(Reading(name, stamp, temp, int(co2) if isinstance(co2, (int, float)) else None,
                                (row.get("mac") or None)))
    return readings


def fetch_history(key: str, sensor: str, start: datetime, end: datetime) -> list[Reading]:
    """``sensor``'s direct readings in [start, end), oldest first, in 7-day requests."""
    readings: list[Reading] = []
    chunk_start = start
    while chunk_start < end:
        chunk_end = min(end, chunk_start + MAX_SPAN)
        params = {"sensor": sensor, "start": chunk_start.timestamp(), "end": chunk_end.timestamp(),
                  "mode": "direct", "limit": PAGE_ROWS}
        while True:
            body = get_json("history", params, key)
            readings.extend(parse_history(body.get("rows", [])))
            cursor = body.get("next_cursor")
            if not cursor:
                break
            params["cursor"] = cursor
        chunk_start = chunk_end
    return readings
