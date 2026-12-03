import json
from datetime import datetime

from app.services.kma_hub import parse_rows
from app.services.solar import SEOUL_TZ

# Trimmed from a real kma_sfctm3.php?disp=1 response for 청주 at 2026-09-26 12:00.
SAMPLE = [
    {"TM": "202609261200", "STN_ID": "131", "WD": "7", "WS": "2.8", "TA": "23.8",
     "TD": "15.8", "HM": "61", "PV": "18.0", "CA_TOT": "7", "SS": "0.6", "SI": "2.68",
     "TS": "29.8"},
    {"TM": "202609262300", "STN_ID": "131", "WD": "0", "WS": "0.3", "TA": "18.1",
     "TD": "15.2", "HM": "83", "PV": "17.3", "CA_TOT": "0", "SS": "-9", "SI": "-9",
     "TS": "-99.0"},
]


def test_rows_use_snapshot_columns_and_kst() -> None:
    stamp, row = parse_rows(SAMPLE)[0]
    assert stamp == datetime(2026, 9, 26, 12, tzinfo=SEOUL_TZ)
    assert row["ta"] == 23.8
    assert row["icsr"] == 2.68
    assert row["cloud"] == 7
    # WD comes in tens of degrees; the snapshot says 70 for this hour.
    assert row["wd"] == 70


def test_negative_sentinels_become_missing() -> None:
    _, row = parse_rows(SAMPLE)[1]
    assert row["icsr"] is None
    assert row["ss"] is None
    assert row["ts"] is None
    assert row["wd"] == 0


class _Response:
    def __init__(self, body: bytes):
        self.body = body

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False

    def read(self) -> bytes:
        return self.body


def test_a_stalled_request_is_tried_again(monkeypatch) -> None:
    from app.services import kma_hub

    calls = []

    def urlopen(url, timeout, context):
        calls.append(url)
        if len(calls) < 3:
            raise TimeoutError("The read operation timed out")
        return _Response(json.dumps(SAMPLE).encode("euc-kr"))

    monkeypatch.setattr(kma_hub.urllib.request, "urlopen", urlopen)
    monkeypatch.setattr(kma_hub.time, "sleep", lambda s: None)
    rows = kma_hub.fetch_hours("key", datetime(2026, 9, 26, 12, tzinfo=SEOUL_TZ), datetime(2026, 9, 26, 23, tzinfo=SEOUL_TZ))
    assert len(calls) == 3
    assert [stamp.hour for stamp, _ in rows] == [12, 23]


def test_gives_up_after_the_last_attempt(monkeypatch) -> None:
    import pytest

    from app.services import kma_hub

    calls = []

    def urlopen(url, timeout, context):
        calls.append(url)
        raise TimeoutError("The read operation timed out")

    monkeypatch.setattr(kma_hub.urllib.request, "urlopen", urlopen)
    monkeypatch.setattr(kma_hub.time, "sleep", lambda s: None)
    with pytest.raises(TimeoutError):
        kma_hub.fetch_hours("key", datetime(2026, 9, 26, 12, tzinfo=SEOUL_TZ), datetime(2026, 9, 26, 23, tzinfo=SEOUL_TZ))
    assert len(calls) == kma_hub.ATTEMPTS


def test_a_client_error_is_not_retried(monkeypatch) -> None:
    import urllib.error

    import pytest

    from app.services import kma_hub

    calls = []

    def urlopen(url, timeout, context):
        calls.append(url)
        raise urllib.error.HTTPError(url, 403, "Forbidden", None, None)

    monkeypatch.setattr(kma_hub.urllib.request, "urlopen", urlopen)
    with pytest.raises(urllib.error.HTTPError):
        kma_hub.fetch_hours("key", datetime(2026, 9, 26, 12, tzinfo=SEOUL_TZ), datetime(2026, 9, 26, 23, tzinfo=SEOUL_TZ))
    assert len(calls) == 1
