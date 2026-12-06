"""Whole-period analysis of the course sensor network (2026-07-01 .. 2026-12-06).

Reads the raw history downloaded to ``data/raw/sensors/history/<mode>/<sensor>/
<start>-<end>.jsonl.gz`` (gitignored; one JSON reading per line) and answers:

1. Per-sensor night offsets (sensor - 청주 ASOS, hours ending 00-05 KST,
   median) with exactly the method of ``sensor_live.night_offset``: the same
   quality flags (``sensors.flag_quality``), one reading per minute, hourly
   medians of at least 30 minutes, at least 12 night hours. Computed for the
   latest 7 nights, per 7-night week over the whole period, per MAC segment,
   and as the app would each morning (to measure how well the offset carries
   over to the next night).
2. Exploratory: coverage, bad-value rates (and proposed thresholds), daytime
   solar heating vs ASOS radiation / clearness / sun altitude and the
   ``analyze_sensors.py`` sunlit x G model, sun vs shade, diurnal cycles, CO2,
   the size of the corrected sensor - ASOS signal, and the v1 model's Tmrt/UTCI
   at the sensors on clear days.

ASOS is the reference wherever ``data/kma_asos_131_hourly.csv`` has the hour.
After its last hour the reference is Open-Meteo's ERA5 archive for the ASOS
site plus the median night difference ASOS - ERA5 of the last 30 overlapping
nights (cached in data/raw/reference/, fetched once; ``--no-fetch`` skips it).
Refreshing the ASOS CSV (scripts/fetch_kma_asos.py) and re-running replaces
the proxy automatically.

Writes only aggregates: data/cbnu_sensor_offsets.json and
reports/sensor_analysis_2026-12/*.png + stats.json. Raw MAC addresses are never
written; MAC changes are reported as per-sensor ordinals (A, B, ...).

    PYTHONPATH=backend python -I scripts/analyze_sensor_history.py [--raw data/raw/sensors/history]
"""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import subprocess
import sys
from datetime import date, datetime, timedelta
from pathlib import Path

import numpy as np
import pandas as pd

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend"))
sys.path.insert(0, str(ROOT / "scripts"))

from app.config import settings  # noqa: E402
from app.services import sensor_live, sensors  # noqa: E402
from app.services.solar import calculate_solar_position  # noqa: E402

TZ = "Asia/Seoul"
RAW_DEFAULT = ROOT / "data" / "raw" / "sensors" / "history"
CACHE = ROOT / "data" / "raw" / "sensors" / "history_dedup.parquet"
REFERENCE_CACHE = ROOT / "data" / "raw" / "reference" / "openmeteo_era5_cheongju.json"
OUT_JSON = ROOT / "data" / "cbnu_sensor_offsets.json"
OUT_DIR = ROOT / "reports" / "sensor_analysis_2026-12"
ASOS_LAT, ASOS_LON = 36.6392, 127.4407  # 청주 ASOS 131
OPEN_METEO = "https://archive-api.open-meteo.com/v1/archive"
PROXY_BIAS_NIGHTS = 30
OUTAGE = (date(2026, 7, 26), date(2026, 8, 1))

# Same night method as the app.
NIGHT_HOURS = sensor_live.NIGHT_HOUR_LABELS
MIN_MINUTES = sensor_live.MIN_MINUTES_PER_HOUR
MIN_NIGHT_HOURS = sensor_live.MIN_NIGHT_HOURS
OFFSET_NIGHTS = sensor_live.OFFSET_NIGHTS
TEMP_FLAGS = sensor_live.TEMP_FLAGS
EXPECTED_PER_DAY = 86400 / sensors.READING_INTERVAL_S

# Proposed validity thresholds (see report).
TEMP_SENTINELS = (-50.0, 150.0)
CO2_VALID = (400, 5000)  # 400 itself = clamped floor ("≤400"), kept apart
DAY_ALTITUDE = 5.0
CLEAR_KT = 0.6
CLOUDY_KT = 0.3

COLORS = ["#257de0", "#f47230", "#00b894", "#f2a600", "#ee7fac", "#008a17", "#6a4ce2", "#ec4647"]
GRAY = "#8a8a8a"


# ----------------------------------------------------------------------------- loading

def load_raw(raw: Path, cache: Path) -> pd.DataFrame:
    """Every reading, deduplicated by (sensor, mode, timestamp); MAC as a sha256 in memory/cache only."""
    files = sorted(p for p in raw.glob("*/*/*.jsonl.gz"))
    newest = max(p.stat().st_mtime for p in files)
    if cache.exists() and cache.stat().st_mtime > newest:
        return pd.read_parquet(cache)
    frames = []
    for path in files:
        if path.stat().st_size < 100:  # empty gzip (outage week, retired sensors)
            continue
        frame = pd.read_json(path, lines=True, compression="gzip", dtype=False)
        if frame.empty:
            continue
        frames.append(frame[["timestamp", "sensor", "mode", "temp", "co2", "mac", "sender"]])
    data = pd.concat(frames, ignore_index=True)
    n_all = len(data)
    data = data.drop_duplicates(["sensor", "mode", "timestamp"]).reset_index(drop=True)
    data["mac"] = data["mac"].astype(str).map(lambda m: hashlib.sha256(m.encode()).hexdigest()[:16])
    data["sender"] = np.where(data["sender"].astype(str) == "sensor", "sensor", "phone")
    data["temp"] = pd.to_numeric(data["temp"], errors="coerce")
    data["co2"] = pd.to_numeric(data["co2"], errors="coerce")
    data.attrs["n_before_dedup"] = n_all
    cache.parent.mkdir(parents=True, exist_ok=True)
    data.to_parquet(cache)
    (cache.with_suffix(".count")).write_text(str(n_all))
    return data


def load_asos() -> pd.DataFrame:
    asos = pd.read_csv(settings.weather_data_path)
    asos.index = pd.to_datetime(asos["tm"]).dt.tz_localize(TZ)
    asos["G"] = asos["icsr"] * 1e6 / 3600  # mean W/m² over the hour ending at tm
    return asos


def load_proxy(asos: pd.DataFrame, end: date, fetch: bool) -> tuple[pd.DataFrame | None, dict]:
    if not REFERENCE_CACHE.exists() or json.loads(REFERENCE_CACHE.read_text())["hourly"]["time"][-1][:10] < str(end):
        if not fetch:
            return None, {"source": None}
        REFERENCE_CACHE.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(
            ["curl", "-s", "--fail", "--max-time", "120", "-G", OPEN_METEO,
             "--data-urlencode", f"latitude={ASOS_LAT}", "--data-urlencode", f"longitude={ASOS_LON}",
             "--data-urlencode", "start_date=2026-06-01", "--data-urlencode", f"end_date={end}",
             "--data-urlencode", "hourly=temperature_2m,shortwave_radiation,cloud_cover",
             "--data-urlencode", f"timezone={TZ}", "-o", str(REFERENCE_CACHE)],
            check=True,
        )
    hourly = json.loads(REFERENCE_CACHE.read_text())["hourly"]
    proxy = pd.DataFrame(hourly)
    proxy.index = pd.to_datetime(proxy.pop("time")).dt.tz_localize(TZ, ambiguous="NaT", nonexistent="NaT")
    both = proxy.join(asos[["ta"]], how="inner").dropna(subset=["ta", "temperature_2m"])
    night = both[both.index.hour.isin(NIGHT_HOURS)]
    recent = night[night.index >= night.index.max() - pd.Timedelta(days=PROXY_BIAS_NIGHTS)]
    bias = float((recent["ta"] - recent["temperature_2m"]).median())
    diff = night["ta"] - night["temperature_2m"] - bias
    proxy["ta"] = proxy["temperature_2m"] + bias
    meta = {"source": "Open-Meteo ERA5 archive at 청주 ASOS (36.6392, 127.4407)",
            "bias_added_c": round(bias, 2), "bias_window_nights": PROXY_BIAS_NIGHTS,
            "night_residual_sd_c": round(float(diff.std()), 2),
            "night_bias_by_month": {int(k): round(float(v), 2) for k, v in
                                    (night["ta"] - night["temperature_2m"]).groupby(night.index.month).median().items()}}
    return proxy, meta


# ----------------------------------------------------------------------------- per-sensor processing

def mac_segments(frame: pd.DataFrame) -> tuple[pd.Series, list[dict]]:
    """Ordinal MAC label per reading (A, B, ... by first appearance) and the change points."""
    order = {mac: chr(ord("A") + i) for i, mac in enumerate(pd.unique(frame["mac"]))}
    labels = frame["mac"].map(order)
    changed = labels != labels.shift()
    changes = [{"at": t.isoformat(timespec="minutes"), "mac_id": lab}
               for t, lab in zip(frame.loc[changed, "time"], labels[changed])]
    return labels, changes


def process_sensor(name: str, raw: pd.DataFrame) -> dict:
    """QC flags, bad-value counts, minute-thinned clean temps and hourly aggregates for one sensor."""
    frame = pd.DataFrame({
        "sensor": name,
        "mac": raw["mac"].to_numpy(),
        "time": pd.to_datetime(raw["timestamp"].to_numpy(), unit="s", utc=True).tz_convert(TZ),
        "temp": raw["temp"].to_numpy(),
        "co2": raw["co2"].to_numpy(),
        # history rows carry no position; the app uses the registered one, so 'location' never fires
        "lat": 36.6, "lon": 127.45,
    }).sort_values("time", kind="stable").reset_index(drop=True)
    flagged = sensors.flag_quality(frame)
    reasons = flagged["qc"].str.rstrip(";").str.split(";")
    temp_reason = reasons.map(lambda r: ";".join(x for x in r if x in TEMP_FLAGS))
    flagged["temp_qc"] = temp_reason
    flagged["mac_id"], changes = mac_segments(flagged)

    t, c = flagged["temp"], flagged["co2"]
    counts = {
        "rows": int(len(flagged)),
        "temp_sentinel_m50": int((t == -50).sum()),
        "temp_sentinel_150": int((t >= 100).sum()),
        "temp_50_100": int(((t > 50) & (t < 100)).sum()),
        "temp_range_flag": int(temp_reason.str.contains("range").sum()),
        "temp_spike_flag": int(temp_reason.str.contains("spike").sum()),
        "temp_stuck_flag": int(temp_reason.str.contains("stuck").sum()),
        "temp_duplicate_flag": int(temp_reason.str.contains("duplicate").sum()),
        "temp_any_flag": int((temp_reason != "").sum()),
        "co2_zero": int((c <= 0).sum()),
        "co2_1_399": int(((c > 0) & (c < 400)).sum()),
        "co2_400": int((c == 400).sum()),
        "co2_401_5000": int(((c > 400) & (c <= 5000)).sum()),
        "co2_5001_64999": int(((c > 5000) & (c < 65000)).sum()),
        "co2_ge_65000": int((c >= 65000).sum()),
    }
    # -50 arrives together with co2 = 0: a failed read of the whole sensor board.
    counts["m50_with_co2_zero"] = int(((t == -50) & (c <= 0)).sum())

    # The app: flags on raw readings, first reading of each minute, then only clean ones.
    flagged["minute"] = flagged["time"].dt.floor("min")
    kept = flagged.drop_duplicates("minute", keep="first")
    clean = kept[kept["temp_qc"] == ""].set_index("time")
    hourly = clean["temp"].resample("1h", label="right", closed="right").agg(["median", "count"])
    co2_ok = clean["co2"].where((clean["co2"] > CO2_VALID[0]) & (clean["co2"] <= CO2_VALID[1]))
    hourly["co2"] = co2_ok.resample("1h", label="right", closed="right").median()
    hourly["co2_floor_share"] = (clean["co2"] == 400).resample("1h", label="right", closed="right").mean()
    hourly["mac_id"] = clean["mac_id"].resample("1h", label="right", closed="right").agg(
        lambda s: s.mode().iloc[0] if len(s) else None)
    daily_rows = flagged.set_index("time")["temp"].resample("1D").size()
    return {
        "counts": counts,
        "changes": changes,
        "hourly": hourly.rename(columns={"median": "temp", "count": "minutes"}),
        "daily_rows": daily_rows,
        "first": flagged["time"].min(),
        "last": flagged["time"].max(),
    }


# ----------------------------------------------------------------------------- offsets

def night_differences(hourly: pd.DataFrame, reference: pd.Series) -> pd.Series:
    """(hourly sensor median - reference ta) for each usable night hour, as night_offset selects them."""
    night = hourly[(hourly.index.hour.isin(NIGHT_HOURS)) & (hourly["minutes"] >= MIN_MINUTES)]
    diff = night["temp"] - reference.reindex(night.index)
    return diff.dropna()


def offset_over(diffs: pd.Series, start: date, end: date) -> dict | None:
    """sensor_live.night_offset on precomputed differences: nights with start <= date <= end."""
    dates = diffs.index.date
    window = diffs[(dates >= start) & (dates <= end)]
    if len(window) < MIN_NIGHT_HOURS:
        return None
    q1, q3 = np.percentile(window, [25, 75])
    return {"offset_c": round(float(np.median(window)), 2), "night_hours": int(len(window)),
            "spread_c": round(float(q3 - q1), 2)}


def daily_app_offsets(diffs: pd.Series, days: list[date], nights: int) -> pd.Series:
    """The offset the app would hold on each day d (nights d-nights+1 .. d)."""
    out = {}
    for d in days:
        result = offset_over(diffs, d - timedelta(days=nights - 1), d)
        out[d] = result["offset_c"] if result else np.nan
    return pd.Series(out, dtype=float)


# ----------------------------------------------------------------------------- plotting helpers

def setup_matplotlib():
    import matplotlib

    matplotlib.use("Agg")
    import matplotlib.pyplot as plt
    from matplotlib import font_manager

    korean = False
    for path in ("/System/Library/Fonts/Supplemental/AppleGothic.ttf", "/System/Library/Fonts/AppleSDGothicNeo.ttc",
                 "/usr/share/fonts/truetype/nanum/NanumGothic.ttf"):
        if Path(path).exists():
            font_manager.fontManager.addfont(path)
            plt.rcParams["font.family"] = font_manager.FontProperties(fname=path).get_name()
            korean = True
            break
    plt.rcParams.update({"axes.unicode_minus": False, "axes.spines.top": False, "axes.spines.right": False,
                         "axes.grid": True, "grid.color": "#e6e6e6", "grid.linewidth": 0.6,
                         "axes.edgecolor": "#999999", "axes.titlesize": 12, "figure.dpi": 110,
                         "savefig.bbox": "tight", "legend.frameon": False})
    return plt, korean


def L(korean: bool, ko: str, en: str) -> str:
    return ko if korean else en


# ----------------------------------------------------------------------------- main analysis

def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--raw", type=Path, default=RAW_DEFAULT)
    parser.add_argument("--no-fetch", action="store_true", help="do not download the ERA5 proxy reference")
    parser.add_argument("--no-model", action="store_true", help="skip the v1 model comparison")
    args = parser.parse_args()
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    plt, korean = setup_matplotlib()
    stats: dict = {"generated_at": datetime.now().astimezone().isoformat(timespec="seconds")}

    data = load_raw(args.raw.resolve(), CACHE)
    count_file = CACHE.with_suffix(".count")
    stats["rows_before_dedup"] = int(count_file.read_text()) if count_file.exists() else None
    stats["rows_after_dedup"] = int(len(data))
    mobile = data[data["mode"] == "mobile"]
    stats["mobile"] = {"rows": int(len(mobile)), "sensors": int(mobile["sensor"].nunique()),
                       "note": "phone-relayed (BLE) readings; too few for offsets, excluded"}
    direct = data[data["mode"] == "direct"]

    asos = load_asos()
    end_ts = pd.to_datetime(direct["timestamp"].max(), unit="s", utc=True).tz_convert(TZ)
    last_day = end_ts.date()
    asos_last = asos["ta"].last_valid_index()
    proxy, proxy_meta = load_proxy(asos, last_day, not args.no_fetch)
    reference = asos["ta"].dropna()
    ref_source = pd.Series("asos", index=reference.index)
    if proxy is not None:
        extra = proxy.loc[proxy.index > asos_last, "ta"].dropna()
        reference = pd.concat([reference, extra])
        ref_source = pd.concat([ref_source, pd.Series("era5_proxy", index=extra.index)])
    reference = reference[~reference.index.duplicated()].sort_index()
    stats["reference"] = {"asos_last_hour": asos_last.isoformat(), "proxy": proxy_meta}

    # Per sensor ------------------------------------------------------------
    processed = CACHE.with_name("history_processed.pkl")
    if processed.exists() and processed.stat().st_mtime > CACHE.stat().st_mtime:
        results = pd.read_pickle(processed)
    else:
        results = {}
        for name, rows in direct.groupby("sensor"):
            print(f"{name}: {len(rows)} rows", flush=True)
            results[name] = process_sensor(name, rows)
        pd.to_pickle(results, processed)
    names = sorted(results)

    all_days = [d.date() for d in pd.date_range("2026-07-01", last_day, freq="D")]
    asos_days = [d for d in all_days if d <= asos_last.date()]
    latest_start = last_day - timedelta(days=OFFSET_NIGHTS - 1)
    week_ends = []
    d = last_day
    while d - timedelta(days=OFFSET_NIGHTS - 1) >= date(2026, 7, 1):
        week_ends.append(d)
        d -= timedelta(days=OFFSET_NIGHTS)
    week_ends.reverse()

    asos_only = asos["ta"].dropna()
    proxy_only = proxy["ta"].dropna() if proxy is not None else None
    offsets_json, weekly_table, proxy_check, window_eval = {}, {}, [], []
    app_daily = {}
    for name in names:
        res = results[name]
        hourly = res["hourly"]
        diffs = night_differences(hourly, reference)
        res["diffs"] = diffs
        latest = offset_over(diffs, latest_start, last_day)
        weekly = {}
        for we in week_ends:
            ws = we - timedelta(days=OFFSET_NIGHTS - 1)
            r = offset_over(diffs, ws, we)
            weekly[we] = r["offset_c"] if r else np.nan
        weekly = pd.Series(weekly, dtype=float)
        weekly_table[name] = weekly

        # proxy validation: the same week with ASOS and with the ERA5 proxy
        if proxy_only is not None:
            d_asos = night_differences(hourly, asos_only)
            d_proxy = night_differences(hourly, proxy_only)
            for we in week_ends:
                if we > asos_last.date():
                    continue
                ws = we - timedelta(days=OFFSET_NIGHTS - 1)
                a, p = offset_over(d_asos, ws, we), offset_over(d_proxy, ws, we)
                if a and p:
                    proxy_check.append(p["offset_c"] - a["offset_c"])

        # The app's morning offset, and how it carries to the next 24 h.
        for nights in (2, 3, 7, 14, 28):
            daily = daily_app_offsets(diffs, all_days, nights)
            if nights == OFFSET_NIGHTS:
                app_daily[name] = daily
            nxt = diffs.copy()
            prev_day = pd.Series([d - timedelta(days=1) for d in nxt.index.date], index=nxt.index)
            err = nxt - prev_day.map(daily).astype(float).to_numpy()
            err = err.dropna()
            window_eval.append({"sensor": name, "nights": nights, "n": int(len(err)),
                                "mae": float(err.abs().mean()) if len(err) else np.nan,
                                "rmse": float(np.sqrt((err ** 2).mean())) if len(err) else np.nan})

        # MAC segments
        seg_offsets = []
        changes = res["changes"]
        for i, ch in enumerate(changes):
            s = pd.Timestamp(ch["at"]).date()
            e = pd.Timestamp(changes[i + 1]["at"]).date() if i + 1 < len(changes) else last_day
            r = offset_over(diffs, s + timedelta(days=1), e)
            seg_offsets.append({"mac_id": ch["mac_id"], "from": ch["at"],
                                "offset_c": r["offset_c"] if r else None,
                                "night_hours": r["night_hours"] if r else 0})
        current_mac = changes[-1]["mac_id"]
        current_from = pd.Timestamp(changes[-1]["at"]).date()
        current_weeks = weekly[[we >= current_from + timedelta(days=OFFSET_NIGHTS) for we in weekly.index]].dropna()
        iqr = (float(np.subtract(*np.percentile(current_weeks, [75, 25]))) if len(current_weeks) >= 3 else None)
        last_valid = weekly.dropna()
        stale = None
        if latest is None and len(last_valid):
            we = last_valid.index[-1]
            stale = {"offset_c": float(last_valid.iloc[-1]),
                     "period": [str(we - timedelta(days=OFFSET_NIGHTS - 1)), str(we)]}
        latest_ref = sorted(set(ref_source.reindex(diffs[(diffs.index.date >= latest_start)].index).dropna()))
        offsets_json[name] = {
            "offset_c": latest["offset_c"] if latest else None,
            "nights": OFFSET_NIGHTS,
            "night_hours": latest["night_hours"] if latest else 0,
            "night_spread_c": latest["spread_c"] if latest else None,
            "period": [str(latest_start), str(last_day)],
            "reference": "+".join(latest_ref) if latest else None,
            "status": "current" if latest else ("stale" if stale else "no_offset"),
            "last_offset": stale,
            "mac": {"current": current_mac, "segments": seg_offsets},
            "n_rows": res["counts"]["rows"],
            "stability_iqr_c": round(iqr, 2) if iqr is not None else None,
            "weekly_median_c": round(float(current_weeks.median()), 2) if len(current_weeks) else None,
            "weeks": int(len(current_weeks)),
            "first_seen": res["first"].isoformat(timespec="seconds"),
            "last_seen": res["last"].isoformat(timespec="seconds"),
        }

    weekly_df = pd.DataFrame(weekly_table)
    window_df = pd.DataFrame(window_eval)
    stats["proxy_vs_asos_weekly_offset"] = ({"n": len(proxy_check), "mean_c": round(float(np.mean(proxy_check)), 2),
                                             "rmse_c": round(float(np.sqrt(np.mean(np.square(proxy_check)))), 2),
                                             "max_abs_c": round(float(np.max(np.abs(proxy_check))), 2)}
                                            if proxy_check else None)
    stats["window_eval"] = (window_df.groupby("nights")
                            .apply(lambda g: pd.Series({"mae": np.average(g["mae"].fillna(0), weights=g["n"]),
                                                        "rmse": math.sqrt(np.average(g["rmse"].fillna(0) ** 2, weights=g["n"])),
                                                        "n": int(g["n"].sum())}), include_groups=False)
                            .round(3).to_dict(orient="index"))

    # Seasonal dependence of the offset: weekly offset (demeaned per sensor) vs weekly night reference temp.
    night_ref = reference[reference.index.hour.isin(NIGHT_HOURS)]
    wk_ref = {we: float(night_ref[(night_ref.index.date >= we - timedelta(days=6)) & (night_ref.index.date <= we)].mean())
              for we in week_ends}
    long = weekly_df.stack().rename("offset").reset_index().rename(columns={"level_0": "week", "level_1": "sensor"})
    long["ref"] = long["week"].map(wk_ref)
    long["dev"] = long["offset"] - long.groupby("sensor")["offset"].transform("median")
    long = long.dropna()
    slope, intercept = np.polyfit(long["ref"], long["dev"], 1)
    stats["offset_vs_night_temp"] = {"slope_c_per_c": round(float(slope), 3),
                                     "r": round(float(np.corrcoef(long["ref"], long["dev"])[0, 1]), 2),
                                     "n_sensor_weeks": int(len(long))}
    stats["weekly_offsets"] = {n: {str(k): (None if np.isnan(v) else v) for k, v in weekly_df[n].items()} for n in names}

    # Bad values ------------------------------------------------------------
    counts = pd.DataFrame({n: results[n]["counts"] for n in names}).T
    total = counts.sum()
    stats["bad_values_total"] = {k: int(v) for k, v in total.items()}
    stats["bad_values_rate_pct"] = {k: round(100 * float(v) / total["rows"], 3) for k, v in total.items() if k != "rows"}
    stats["bad_values_by_sensor_pct"] = (100 * counts.drop(columns="rows").div(counts["rows"], axis=0)).round(3).to_dict(orient="index")
    stats["mac_changes"] = {n: results[n]["changes"] for n in names if len(results[n]["changes"]) > 1}

    # Coverage chart ---------------------------------------------------------
    cov = pd.DataFrame({n: results[n]["daily_rows"] for n in names}).T
    cov.columns = [c.date() for c in cov.columns]
    cov = cov.reindex(columns=all_days).fillna(0) / EXPECTED_PER_DAY
    stats["coverage_days_over_50pct"] = {n: int((cov.loc[n] >= 0.5).sum()) for n in names}
    fig, ax = plt.subplots(figsize=(13, 7.5))
    im = ax.imshow(cov.clip(0, 1).to_numpy(), aspect="auto", cmap="Blues", vmin=0, vmax=1, interpolation="nearest")
    ax.set_yticks(range(len(names)), [n.replace("sensor ", "S") for n in names])
    ticks = [i for i, d in enumerate(all_days) if d.day == 1 or d.day == 15]
    ax.set_xticks(ticks, [all_days[i].strftime("%m-%d") for i in ticks])
    ax.grid(False)
    o0 = all_days.index(OUTAGE[0])
    ax.axvspan(o0 - 0.5, o0 + 6.5, color="#ec4647", alpha=0.12, lw=0)
    ax.text(o0 + 3, -1.0, L(korean, "서버 중단", "outage"), ha="center", fontsize=9, color="#b02a2b")
    fig.colorbar(im, ax=ax, fraction=0.025, pad=0.01, label=L(korean, "하루 수신률 (10초 간격 기준)", "daily share of expected readings"))
    ax.set_title(L(korean, "센서별 일별 데이터 수신률 (2026-07-01 ~ 12-06)", "Daily data coverage per sensor"))
    fig.savefig(OUT_DIR / "01_coverage.png")
    plt.close(fig)

    # Weekly offsets (small multiples) ---------------------------------------
    cols = 6
    rows_n = math.ceil(len(names) / cols)
    fig, axes = plt.subplots(rows_n, cols, figsize=(16, 2.4 * rows_n), sharex=True)
    x = [pd.Timestamp(w) for w in weekly_df.index]
    for ax, name in zip(axes.flat, names):
        y = weekly_df[name]
        is_proxy = [w > asos_last.date() for w in weekly_df.index]
        ax.plot(x, y, color=COLORS[0], lw=1.6, marker="o", ms=3.5)
        yp = y.where(is_proxy)
        ax.plot(x, yp, color=COLORS[1], lw=0, marker="o", ms=4)
        if offsets_json[name]["offset_c"] is not None:
            ax.axhline(offsets_json[name]["offset_c"], color=GRAY, lw=0.8, ls="--")
        for ch in results[name]["changes"][1:]:
            ax.axvline(pd.Timestamp(ch["at"]).tz_localize(None), color="#ec4647", lw=1)
        med = y.median()
        if np.isnan(med):
            ax.text(0.5, 0.5, L(korean, "7일 창 오프셋 없음\n(밤 데이터 부족)", "no 7-night offset"), transform=ax.transAxes,
                    ha="center", va="center", color=GRAY, fontsize=9)
            ax.set_yticks([])
        else:
            ax.set_ylim(med - 4, med + 4)
        ax.set_title(f"{name}  (IQR {offsets_json[name]['stability_iqr_c']})", fontsize=9)
        ax.tick_params(labelsize=7)
    for ax in list(axes.flat)[len(names):]:
        ax.axis("off")
    fig.suptitle(L(korean, "주별 야간 오프셋 (센서 - ASOS, 00–06시 중앙값, 7일 창). 파랑: ASOS 기준, 주황: ERA5 보정 대체 기준, "
                           "빨간 선: MAC 변경, 점선: 최근 7일 오프셋 (y축 ±4 °C)",
                   "Weekly night offsets (sensor - ASOS). blue: ASOS, orange: ERA5 proxy, red: MAC change"), fontsize=11)
    fig.tight_layout()
    fig.savefig(OUT_DIR / "02_weekly_offsets.png")
    plt.close(fig)

    # Window length vs next-night error --------------------------------------
    we_df = pd.DataFrame(stats["window_eval"]).T
    fig, axes = plt.subplots(1, 2, figsize=(12, 4.2))
    ax = axes[0]
    ax.plot(we_df.index.astype(int), we_df["mae"], marker="o", color=COLORS[0], lw=2, label="MAE")
    ax.plot(we_df.index.astype(int), we_df["rmse"], marker="o", color=COLORS[1], lw=2, label="RMSE")
    ax.set_xscale("log")
    ax.set_xticks([2, 3, 7, 14, 28], ["2", "3", "7", "14", "28"])
    ax.set_xlabel(L(korean, "오프셋 계산에 쓴 밤 수", "nights in offset window"))
    ax.set_ylabel("°C")
    ax.set_title(L(korean, "다음 날 밤 보정 오차 (시간별, 전 센서)", "Error on the following night"))
    ax.legend()
    ax = axes[1]
    ax.scatter(long["ref"], long["dev"], s=10, alpha=0.5, color=COLORS[0], edgecolor="none")
    xx = np.linspace(long["ref"].min(), long["ref"].max(), 10)
    ax.plot(xx, intercept + slope * xx, color=COLORS[7], lw=2)
    ax.set_xlabel(L(korean, "그 주 밤 평균 기온 (ASOS/대체, °C)", "week's mean night temperature (°C)"))
    ax.set_ylabel(L(korean, "주별 오프셋 - 센서 중앙값 (°C)", "weekly offset - sensor median (°C)"))
    ax.set_title(L(korean, f"오프셋의 계절 의존성: 기울기 {slope:+.2f} °C/°C", f"Offset vs night temperature: slope {slope:+.2f}"))
    fig.tight_layout()
    fig.savefig(OUT_DIR / "03_offset_window_and_season.png")
    plt.close(fig)

    # Daytime / diurnal (ASOS period) ----------------------------------------
    asos_period = asos.loc[:asos_last]
    rows = []
    for name in names:
        hourly = results[name]["hourly"]
        h = hourly[(hourly["minutes"] >= MIN_MINUTES) & (hourly.index <= asos_last)].copy()
        if h.empty:
            continue
        # hour-mean reference: mean of the observations bounding the hour
        ta = asos_period["ta"]
        h["ta"] = ((ta.reindex(h.index) + ta.reindex(h.index - pd.Timedelta(hours=1)).to_numpy()) / 2)
        h["ta_end"] = ta.reindex(h.index)
        h["G"] = asos_period["G"].reindex(h.index).fillna(0)
        h["cloud"] = asos_period["cloud"].reindex(h.index)
        offs = app_daily[name]
        h["offset"] = [offs.get(d, np.nan) for d in h.index.date]
        h["sensor"] = name
        rows.append(h)
    hourly_all = pd.concat(rows).dropna(subset=["ta", "offset"])
    stamps = sorted(set(hourly_all.index))
    alt = {}
    for s in stamps:
        mid = (s - pd.Timedelta(minutes=30)).to_pydatetime()
        alt[s] = calculate_solar_position(mid, settings.campus_latitude, settings.campus_longitude).altitude
    hourly_all["alt"] = hourly_all.index.map(alt)
    doy = hourly_all.index.dayofyear
    toa = 1361 * (1 + 0.033 * np.cos(2 * np.pi * doy / 365)) * np.sin(np.radians(hourly_all["alt"].clip(lower=0.1)))
    hourly_all["kt"] = (hourly_all["G"] / toa).where(hourly_all["alt"] > DAY_ALTITUDE).clip(0, 1.2)
    hourly_all["dT"] = hourly_all["temp"] - hourly_all["ta"]
    hourly_all["res"] = hourly_all["dT"] - hourly_all["offset"]
    hourly_all["hour"] = hourly_all.index.hour
    hourly_all = hourly_all.reset_index().rename(columns={"index": "stamp", "time": "stamp"})
    day = hourly_all[hourly_all["alt"] > DAY_ALTITUDE]
    night = hourly_all[hourly_all["hour"].isin(NIGHT_HOURS)]

    # Per-sensor solar fit and held-out comparison
    solar_rows = []
    for name, g in day.groupby("sensor"):
        if len(g) < 100:
            continue
        b, a = np.polyfit(g["G"] / 100, g["res"], 1)
        pred = a + b * g["G"] / 100
        # time split: fit on July-August, test on September-October
        tr, te = g[g["stamp"].dt.month <= 8], g[g["stamp"].dt.month >= 9]
        c3 = np.nan
        c0_te = np.nan
        if len(tr) > 50 and len(te) > 50:
            bb, aa = np.polyfit(tr["G"] / 100, tr["res"], 1)
            c3 = float(np.sqrt(np.mean((te["res"] - aa - bb * te["G"] / 100) ** 2)))
            c0_te = float(np.sqrt(np.mean(te["res"] ** 2)))
        clear_mid = g[(g["kt"] >= CLEAR_KT) & g["hour"].between(11, 15)]
        solar_rows.append({"sensor": name, "n": len(g), "a": a, "b_per_100Wm2": b,
                           "r": float(np.corrcoef(g["G"], g["res"])[0, 1]),
                           "rmse_raw": float(np.sqrt(np.mean(g["res"] ** 2))),
                           "rmse_fit": float(np.sqrt(np.mean((g["res"] - pred) ** 2))),
                           "rmse_test_none": c0_te, "rmse_test_fit": c3,
                           "clear_midday_res": float(clear_mid["res"].median()) if len(clear_mid) else np.nan,
                           "clear_midday_dT": float(clear_mid["dT"].median()) if len(clear_mid) else np.nan,
                           "night_res_sd": float(night[night["sensor"] == name]["res"].std())})
    solar = pd.DataFrame(solar_rows).set_index("sensor")

    # Leave-one-sensor-out pooled model on G (no geometry)
    loso = []
    for name in solar.index:
        tr, te = day[day["sensor"] != name], day[day["sensor"] == name]
        b, a = np.polyfit(tr["G"] / 100, tr["res"], 1)
        loso.append({"sensor": name, "C0": float(np.sqrt(np.mean(te["res"] ** 2))),
                     "C1": float(np.sqrt(np.mean((te["res"] - tr["res"].mean()) ** 2))),
                     "C2": float(np.sqrt(np.mean((te["res"] - a - b * te["G"] / 100) ** 2)))})
    loso = pd.DataFrame(loso).set_index("sensor")
    pb, pa = np.polyfit(day["G"] / 100, day["res"], 1)
    stats["solar"] = {
        "pooled_fit": {"a": round(float(pa), 2), "b_per_100Wm2": round(float(pb), 3)},
        "loso_rmse_mean": loso.mean().round(2).to_dict(),
        "per_sensor": solar.round(3).to_dict(orient="index"),
        "time_split_rmse_mean": {"none": round(float(solar["rmse_test_none"].mean()), 2),
                                 "fit": round(float(solar["rmse_test_fit"].mean()), 2)},
    }
    # Binned residual by G, kt, altitude
    gbins = [-1, 50, 200, 400, 600, 800, 1100]
    stats["solar"]["res_by_G"] = day.groupby(pd.cut(day["G"], gbins), observed=True)["res"].describe()[["count", "25%", "50%", "75%"]].round(2).astype(object).to_dict(orient="index")
    stats["solar"]["res_by_G"] = {str(k): v for k, v in stats["solar"]["res_by_G"].items()}
    altbins = [5, 15, 30, 45, 60, 80]
    hi = day[day["kt"] >= CLEAR_KT]
    stats["solar"]["clear_res_by_alt"] = {str(k): v for k, v in hi.groupby(pd.cut(hi["alt"], altbins), observed=True)["res"].median().round(2).items()}
    ktbins = [0, 0.2, 0.4, 0.6, 0.8, 1.2]
    stats["solar"]["res_by_kt"] = {str(k): v for k, v in day.groupby(pd.cut(day["kt"], ktbins), observed=True)["res"].median().round(2).items()}

    fig, axes = plt.subplots(1, 3, figsize=(16, 4.6))
    ax = axes[0]
    centers, med, q1, q3 = [], [], [], []
    for lo in range(0, 1000, 50):
        sel = day[(day["G"] >= lo) & (day["G"] < lo + 50)]["res"]
        if len(sel) > 30:
            centers.append(lo + 25)
            med.append(sel.median())
            q1.append(sel.quantile(0.25))
            q3.append(sel.quantile(0.75))
    ax.fill_between(centers, q1, q3, color=COLORS[0], alpha=0.18, lw=0, label=L(korean, "사분위 범위", "IQR"))
    ax.plot(centers, med, color=COLORS[0], lw=2, label=L(korean, "중앙값 (전 센서)", "median"))
    xx = np.array([0, 1000])
    ax.plot(xx, pa + pb * xx / 100, color=COLORS[7], lw=1.5, ls="--", label=L(korean, f"선형 {pa:+.2f}{pb:+.2f}·G/100", "linear fit"))
    ax.axhline(0, color=GRAY, lw=0.8)
    ax.set_xlabel(L(korean, "ASOS 일사 G (W/m², 시간 평균)", "ASOS global radiation G (W/m²)"))
    ax.set_ylabel(L(korean, "주간 잔차 = 센서 - ASOS - 야간 오프셋 (°C)", "daytime residual (°C)"))
    ax.set_title(L(korean, "일사량에 따른 주간 잔차", "Residual vs radiation"))
    ax.legend(fontsize=8)
    ax = axes[1]
    for i, (lo, hi_) in enumerate([(0, CLOUDY_KT), (CLOUDY_KT, CLEAR_KT), (CLEAR_KT, 1.3)]):
        sel = day[(day["kt"] >= lo) & (day["kt"] < hi_)]
        g = sel.groupby(pd.cut(sel["alt"], range(5, 80, 5)), observed=True)["res"].median()
        ax.plot([iv.mid for iv in g.index], g.to_numpy(), marker="o", ms=4, lw=2, color=COLORS[i],
                label=[L(korean, "흐림 kt<0.3", "cloudy"), L(korean, "구름 조금 0.3–0.6", "partly"), L(korean, "맑음 kt≥0.6", "clear")][i])
    ax.axhline(0, color=GRAY, lw=0.8)
    ax.set_xlabel(L(korean, "태양 고도 (°)", "sun altitude (°)"))
    ax.set_ylabel("°C")
    ax.set_title(L(korean, "태양 고도·청명도별 주간 잔차 (중앙값)", "Residual by sun altitude and clearness"))
    ax.legend(fontsize=8)
    ax = axes[2]
    order = solar.sort_values("b_per_100Wm2").index
    ax.barh([n.replace("sensor ", "S") for n in order], solar.loc[order, "b_per_100Wm2"], color=COLORS[0], height=0.7)
    ax.set_xlabel(L(korean, "기울기 b (°C / 100 W/m²)", "slope b (°C per 100 W/m²)"))
    ax.set_title(L(korean, "센서별 일사 계수 (잔차 = a + b·G)", "Per-sensor solar coefficient"))
    ax.tick_params(axis="y", labelsize=8)
    fig.tight_layout()
    fig.savefig(OUT_DIR / "05_solar_residual.png")
    plt.close(fig)

    # Diurnal heatmap & profile
    clear_days = hourly_all.groupby(hourly_all["stamp"].dt.date)["kt"].mean()
    hourly_all["daytype"] = hourly_all["stamp"].dt.date.map(
        lambda d: "clear" if clear_days.get(d, 0) >= CLEAR_KT else ("cloudy" if clear_days.get(d, 1) < CLOUDY_KT else "mixed"))
    diurnal = hourly_all.pivot_table(index="sensor", columns="hour", values="res", aggfunc="median")
    stats["diurnal_res_median_by_hour"] = hourly_all.groupby("hour")["res"].median().round(2).to_dict()
    stats["diurnal_clear_res_by_hour"] = hourly_all[hourly_all["daytype"] == "clear"].groupby("hour")["res"].median().round(2).to_dict()
    stats["n_clear_days"] = int((clear_days >= CLEAR_KT).sum())
    fig, axes = plt.subplots(1, 2, figsize=(16, 7), gridspec_kw={"width_ratios": [1.3, 1]})
    ax = axes[0]
    lim = 4
    im = ax.imshow(diurnal.to_numpy(), aspect="auto", cmap="RdBu_r", vmin=-lim, vmax=lim)
    ax.set_yticks(range(len(diurnal)), [n.replace("sensor ", "S") for n in diurnal.index])
    ax.set_xticks(range(0, 24, 2), [str(h) for h in range(0, 24, 2)])
    ax.set_xlabel(L(korean, "시 (KST, 구간 끝)", "hour (KST, end of bin)"))
    ax.grid(False)
    fig.colorbar(im, ax=ax, fraction=0.03, label="°C")
    ax.set_title(L(korean, "시간대별 잔차 중앙값 (7–10월, 야간 오프셋 보정 후)", "Median residual by hour"))
    ax = axes[1]
    for i, dt in enumerate(["clear", "mixed", "cloudy"]):
        g = hourly_all[hourly_all["daytype"] == dt].groupby("hour")["res"]
        ax.plot(g.median().index, g.median().to_numpy(), lw=2, marker="o", ms=3.5, color=COLORS[i],
                label={"clear": L(korean, "맑은 날", "clear"), "mixed": L(korean, "구름 조금", "mixed"), "cloudy": L(korean, "흐린 날", "cloudy")}[dt]
                + f" ({(hourly_all['daytype'] == dt).groupby(hourly_all['stamp'].dt.date).first().sum()}{L(korean, '일', 'd')})")
    ax.axhline(0, color=GRAY, lw=0.8)
    ax.set_xlabel(L(korean, "시 (KST)", "hour"))
    ax.set_ylabel("°C")
    ax.set_xticks(range(0, 24, 3))
    ax.set_title(L(korean, "일 유형별 일변화 (전 센서 중앙값)", "Diurnal residual by day type"))
    ax.legend()
    fig.tight_layout()
    fig.savefig(OUT_DIR / "04_diurnal.png")
    plt.close(fig)

    # Signal vs noise: distribution of corrected - ASOS, inter-sensor spread
    spread = hourly_all.groupby("stamp").agg(sd=("res", "std"), n=("res", "size"), G=("G", "first"), hour=("hour", "first"))
    spread = spread[spread["n"] >= 8]
    stats["signal"] = {
        "night_res_abs_p50_p90": [round(float(night["res"].abs().quantile(q)), 2) for q in (0.5, 0.9)],
        "night_res_sd_mean_per_sensor": round(float(solar["night_res_sd"].mean()), 2),
        "day_res_p10_p50_p90": [round(float(day["res"].quantile(q)), 2) for q in (0.1, 0.5, 0.9)],
        "clear_midday_res_p10_p50_p90": [round(float(day[(day["kt"] >= CLEAR_KT) & day["hour"].between(11, 15)]["res"].quantile(q)), 2) for q in (0.1, 0.5, 0.9)],
        "intersensor_sd_night": round(float(spread[spread["hour"].isin(NIGHT_HOURS)]["sd"].median()), 2),
        "intersensor_sd_day_G_gt_600": round(float(spread[spread["G"] > 600]["sd"].median()), 2),
        "intersensor_sd_day_G_lt_200": round(float(spread[(spread["G"] < 200) & (spread["hour"].between(9, 17))]["sd"].median()), 2),
    }
    fig, axes = plt.subplots(1, 2, figsize=(13, 4.4))
    ax = axes[0]
    bins = np.arange(-6, 12.25, 0.25)
    ax.hist(night["res"].clip(-6, 12), bins=bins, color=COLORS[0], alpha=0.6, density=True, label=L(korean, "밤 00–06시", "night"))
    ax.hist(day[(day["kt"] >= CLEAR_KT) & day["hour"].between(11, 15)]["res"].clip(-6, 12), bins=bins, color=COLORS[1], alpha=0.6,
            density=True, label=L(korean, "맑은 날 11–15시", "clear midday"))
    ax.set_xlabel(L(korean, "보정 센서 기온 - ASOS (°C)", "corrected sensor - ASOS (°C)"))
    ax.set_ylabel(L(korean, "밀도", "density"))
    ax.set_title(L(korean, "보정 후 남는 차이의 분포", "Distribution after offset correction"))
    ax.legend()
    ax = axes[1]
    g = spread.groupby(pd.cut(spread["G"], [-1, 0, 100, 200, 400, 600, 800, 1100]), observed=True)["sd"]
    labels_ = ["0", "0–100", "100–200", "200–400", "400–600", "600–800", "800+"][: len(g.median())]
    ax.bar(labels_, g.median().to_numpy(), color=COLORS[0], width=0.7)
    ax.set_xlabel(L(korean, "ASOS 일사 (W/m²)", "ASOS radiation (W/m²)"))
    ax.set_ylabel("°C")
    ax.set_title(L(korean, "같은 시각 센서 간 표준편차 (보정 후, 중앙값)", "Inter-sensor SD at the same hour"))
    fig.tight_layout()
    fig.savefig(OUT_DIR / "06_signal_vs_noise.png")
    plt.close(fig)

    # CO2 ---------------------------------------------------------------------
    co2_rows = []
    for name in names:
        h = results[name]["hourly"][["co2", "co2_floor_share", "minutes"]].copy()
        h = h[h["minutes"] >= MIN_MINUTES]
        h["sensor"] = name
        co2_rows.append(h)
    co2 = pd.concat(co2_rows)
    co2["hour"] = co2.index.hour
    co2["weekend"] = co2.index.dayofweek >= 5
    co2["term"] = np.where(co2.index.month >= 9, "semester", "vacation")
    co2["dev"] = co2["co2"] - co2.groupby("sensor")["co2"].transform("median")
    stats["co2"] = {
        "median_by_sensor": co2.groupby("sensor")["co2"].median().round(0).to_dict(),
        "floor_share_by_sensor": co2.groupby("sensor")["co2_floor_share"].mean().round(3).to_dict(),
        "weekday_minus_weekend_10_17h": round(float(co2[co2["hour"].between(10, 17) & ~co2["weekend"]]["dev"].median()
                                                    - co2[co2["hour"].between(10, 17) & co2["weekend"]]["dev"].median()), 1),
        "night_minus_afternoon": round(float(co2[co2["hour"].isin(range(2, 7))]["dev"].median()
                                             - co2[co2["hour"].between(13, 17)]["dev"].median()), 1),
        "semester_minus_vacation": round(float(co2[co2["term"] == "semester"]["dev"].median()
                                               - co2[co2["term"] == "vacation"]["dev"].median()), 1),
    }
    fig, axes = plt.subplots(1, 3, figsize=(17, 4.6))
    ax = axes[0]
    for i, (lab, sel) in enumerate([(L(korean, "평일", "weekday"), ~co2["weekend"]), (L(korean, "주말", "weekend"), co2["weekend"])]):
        g = co2[sel].groupby("hour")["dev"]
        ax.plot(g.median().index, g.median().to_numpy(), lw=2, marker="o", ms=3.5, color=COLORS[i], label=lab)
    ax.axhline(0, color=GRAY, lw=0.8)
    ax.set_xlabel(L(korean, "시 (KST)", "hour"))
    ax.set_ylabel(L(korean, "센서 중앙값 대비 CO₂ (ppm)", "CO₂ minus sensor median (ppm)"))
    ax.set_title(L(korean, "CO₂ 일변화: 평일 vs 주말", "CO₂ diurnal: weekday vs weekend"))
    ax.set_xticks(range(0, 24, 3))
    ax.legend()
    ax = axes[1]
    for i, term in enumerate(["vacation", "semester"]):
        g = co2[(co2["term"] == term) & ~co2["weekend"]].groupby("hour")["dev"]
        ax.plot(g.median().index, g.median().to_numpy(), lw=2, marker="o", ms=3.5, color=COLORS[i + 2],
                label=L(korean, "방학 (7–8월)" if term == "vacation" else "학기 (9–12월)", term))
    ax.axhline(0, color=GRAY, lw=0.8)
    ax.set_xlabel(L(korean, "시 (KST)", "hour"))
    ax.set_title(L(korean, "평일 CO₂ 일변화: 방학 vs 학기", "Weekday CO₂: vacation vs semester"))
    ax.set_xticks(range(0, 24, 3))
    ax.legend()
    ax = axes[2]
    shares = pd.DataFrame({
        L(korean, "0 (오류)", "0"): counts["co2_zero"] + counts["co2_1_399"],
        L(korean, "=400 (하한 고정)", "=400 floor"): counts["co2_400"],
        "401–5000": counts["co2_401_5000"],
        "5001–64999": counts["co2_5001_64999"],
        L(korean, "≥65000 (포화)", "≥65000"): counts["co2_ge_65000"],
    }).div(counts["rows"], axis=0) * 100
    left = np.zeros(len(shares))
    seg_colors = [COLORS[7], GRAY, COLORS[0], COLORS[3], COLORS[1]]
    for col, color in zip(shares.columns, seg_colors):
        ax.barh([n.replace("sensor ", "S") for n in shares.index], shares[col], left=left, color=color, label=col, height=0.75,
                edgecolor="white", linewidth=0.6)
        left += shares[col].to_numpy()
    ax.set_xlabel("%")
    ax.set_title(L(korean, "센서별 CO₂ 값 구간 비율", "CO₂ value classes per sensor"))
    ax.legend(fontsize=7, loc="upper center", bbox_to_anchor=(0.5, -0.12), ncol=3)
    ax.tick_params(axis="y", labelsize=7)
    ax.set_xlim(0, 100)
    fig.tight_layout()
    fig.savefig(OUT_DIR / "07_co2.png")
    plt.close(fig)

    # Temperature bad values chart
    tshare = pd.DataFrame({
        "-50": counts["temp_sentinel_m50"], "150": counts["temp_sentinel_150"], "50–100": counts["temp_50_100"],
        "spike": counts["temp_spike_flag"], "stuck": counts["temp_stuck_flag"],
    }).div(counts["rows"], axis=0) * 100
    fig, ax = plt.subplots(figsize=(11, 6))
    left = np.zeros(len(tshare))
    for col, color in zip(tshare.columns, [COLORS[7], COLORS[1], COLORS[3], COLORS[0], COLORS[6]]):
        ax.barh([n.replace("sensor ", "S") for n in tshare.index], tshare[col], left=left, color=color, label=col, height=0.75,
                edgecolor="white", linewidth=0.6)
        left += tshare[col].to_numpy()
    ax.set_xscale("symlog", linthresh=0.01)
    ax.set_xlabel(L(korean, "전체 읽기 대비 비율 (%) — 로그 축", "% of readings (symlog)"))
    ax.set_title(L(korean, "센서별 온도 오류값 비율 (-50/150 센티널, 50–100 °C, 스파이크, 고착)", "Temperature bad-value rates"))
    ax.legend(ncol=5, loc="upper center", bbox_to_anchor=(0.5, -0.1))
    fig.savefig(OUT_DIR / "08_temp_bad_values.png")
    plt.close(fig)

    # v1 model: sun at the sensors, analyze_sensors' sunlit×G, clear days ----
    if not args.no_model:
        stats["model"] = model_comparison(plt, korean, hourly_all, day, asos_last)

    OUT_JSON.write_text(json.dumps({
        "generated_by": "scripts/analyze_sensor_history.py",
        "generated_at": stats["generated_at"],
        "method": sensor_live.OFFSET_METHOD,
        "method_note": "median over the nights of (hourly median of clean minute readings - reference ta) for hourly "
                       "bins ending 00-05 KST with >=30 minutes; >=12 night hours (same as backend sensor_live.night_offset)",
        "reference": {"asos_until": asos_last.isoformat(), "after": proxy_meta},
        "period": [str(date(2026, 7, 1)), str(last_day)],
        "sensors": offsets_json,
    }, ensure_ascii=False, indent=1), encoding="utf-8")
    (OUT_DIR / "stats.json").write_text(json.dumps(stats, ensure_ascii=False, indent=1, default=str), encoding="utf-8")
    print(json.dumps({k: v for k, v in stats.items() if k not in ("weekly_offsets", "bad_values_by_sensor_pct")},
                     ensure_ascii=False, indent=1, default=str)[:20000])


def model_comparison(plt, korean, hourly_all: pd.DataFrame, day: pd.DataFrame, asos_last) -> dict:
    """The v1 model at the committed sensor positions: sunlit fraction (analyze_sensors' sun_load),
    and Ta/Tmrt/UTCI on the clearest days, against the device-corrected sensor temperature."""
    import analyze_sensors as A
    from shapely.geometry import Point

    from app.db.repository import BuildingRepository
    from app.services.geometry import to_projected
    from app.services.weather import WeatherStore, WeatherUnavailable

    buildings = BuildingRepository(database_url=None, snapshot_path=settings.building_data_path).list_buildings()
    model = A.build_model(buildings)
    store = WeatherStore(settings.weather_data_path, settings.campus_latitude, settings.campus_longitude)
    sites = json.loads(settings.sensor_data_path.read_text(encoding="utf-8")) if hasattr(settings, "sensor_data_path") \
        else json.loads((ROOT / "data" / "cbnu_sensors.geojson").read_text(encoding="utf-8"))
    pts, cells = {}, {}
    for f in sites["features"]:
        name = f["properties"]["sensor"]
        lon, lat = f["geometry"]["coordinates"][:2]
        p = to_projected(Point(lon, lat))
        pts[name] = (p.x, p.y)
        cells[name] = A.open_cell(model, sensors.grid_cell(model.grid, lon, lat))
    names = [n for n in pts if cells[n] is not None and n in set(day["sensor"])]
    xs = np.array([pts[n][0] for n in names])
    ys = np.array([pts[n][1] for n in names])

    # sunlit at each sensor pixel, hour midpoint, for every daytime stamp
    sub = day[day["sensor"].isin(names)].copy()
    sunlit = {}
    for stamp in sorted(set(sub["stamp"])):
        mid = (stamp - pd.Timedelta(minutes=30)).to_pydatetime()
        solar = calculate_solar_position(mid, settings.campus_latitude, settings.campus_longitude)
        values = model.geometry.sunlit_at(solar, mid.date(), xs, ys)
        for n, v in zip(names, values):
            sunlit[(stamp, n)] = float(v)
    sub["sunlit"] = [sunlit[(s, n)] for s, n in zip(sub["stamp"], sub["sensor"])]
    sub["sun_load"] = sub["sunlit"] * sub["G"]
    out = {"sensors": names}
    loso = []
    for n in names:
        tr, te = sub[sub["sensor"] != n], sub[sub["sensor"] == n]
        b, a = np.polyfit(tr["sun_load"] / 100, tr["res"], 1)
        bg, ag = np.polyfit(tr["G"] / 100, tr["res"], 1)
        loso.append({"sensor": n, "C0": float(np.sqrt(np.mean(te["res"] ** 2))),
                     "C2_G": float(np.sqrt(np.mean((te["res"] - ag - bg * te["G"] / 100) ** 2))),
                     "C2_sunlitG": float(np.sqrt(np.mean((te["res"] - a - b * te["sun_load"] / 100) ** 2))),
                     "midday_sunlit": float(te[te["hour"].between(11, 15)]["sunlit"].mean()),
                     "r_res_sunload": float(np.corrcoef(te["sun_load"], te["res"])[0, 1]),
                     "r_res_G": float(np.corrcoef(te["G"], te["res"])[0, 1])})
    loso = pd.DataFrame(loso).set_index("sensor")
    b, a = np.polyfit(sub["sun_load"] / 100, sub["res"], 1)
    out["sunlitG_fit"] = {"a": round(float(a), 2), "b_per_100Wm2": round(float(b), 3)}
    out["loso"] = loso.round(3).to_dict(orient="index")
    out["loso_mean"] = loso[["C0", "C2_G", "C2_sunlitG"]].mean().round(2).to_dict()
    # sunlit vs shaded hours of the same sensor at high G: does the model's shade show up?
    hiG = sub[sub["G"] > 500]
    out["res_hiG_sunlit_vs_shaded"] = {
        "sunlit_ge_0.8": round(float(hiG[hiG["sunlit"] >= 0.8]["res"].median()), 2),
        "sunlit_le_0.2": round(float(hiG[hiG["sunlit"] <= 0.2]["res"].median()), 2),
        "n": [int((hiG["sunlit"] >= 0.8).sum()), int((hiG["sunlit"] <= 0.2).sum())]}

    # three clearest days with most sensors
    daily = sub.groupby(sub["stamp"].dt.date).agg(kt=("kt", "mean"), n=("sensor", "nunique"))
    daily = daily[(daily["n"] >= max(3, len(names) - 2))]
    clear = daily.sort_values("kt", ascending=False).head(3).index.tolist()
    out["clear_days"] = [str(d) for d in sorted(clear)]
    recs = []
    for d in sorted(clear):
        for hour in range(7, 20):
            when = datetime(d.year, d.month, d.day, hour, 0, tzinfo=pd.Timestamp(d).tz_localize(TZ).tzinfo)
            try:
                weather = store.at(when)
            except WeatherUnavailable:
                continue
            solar = calculate_solar_position(when, settings.campus_latitude, settings.campus_longitude)
            fields = model.fields(when, solar, weather)
            for n in names:
                r, c = cells[n]
                recs.append({"date": d, "hour": hour, "sensor": n, "ta": weather.air_temp_c,
                             "mrt": float(fields.mrt[r, c]), "utci": float(fields.utci[r, c])})
    mod = pd.DataFrame(recs)
    # sensor: hourly bin ending at hour+0.5 is not available; use mean of the two bins around the instant
    sensor_h = hourly_all[hourly_all["sensor"].isin(names)].set_index(["sensor", "stamp"])["temp"]
    off = hourly_all[hourly_all["sensor"].isin(names)].groupby(["sensor", hourly_all["stamp"].dt.date])["offset"].first()

    def sensor_at(n, d, hour):
        t = pd.Timestamp(datetime(d.year, d.month, d.day, hour)).tz_localize(TZ)
        vals = [sensor_h.get((n, t), np.nan), sensor_h.get((n, t + pd.Timedelta(hours=1)), np.nan)]
        v = np.nanmean(vals) if not all(np.isnan(vals)) else np.nan
        return v - off.get((n, d), np.nan)

    mod["sensor_corr"] = [sensor_at(n, d, h) for n, d, h in zip(mod["sensor"], mod["date"], mod["hour"])]
    mod = mod.dropna()
    mod["dsens"] = mod["sensor_corr"] - mod["ta"]
    mod["dmrt"] = mod["mrt"] - mod["ta"]
    out["clear_day_r_dsensor_dmrt"] = round(float(np.corrcoef(mod["dsens"], mod["dmrt"])[0, 1]), 2)
    out["clear_day_dsensor_median_10_16"] = round(float(mod[mod["hour"].between(10, 16)]["dsens"].median()), 2)
    out["clear_day_utci_minus_ta_median_10_16"] = round(float((mod["utci"] - mod["ta"])[mod["hour"].between(10, 16)].median()), 2)
    per = mod[mod["hour"].between(10, 16)].groupby("sensor")[["dsens", "dmrt"]].mean()
    out["clear_day_per_sensor_10_16"] = per.round(2).to_dict(orient="index")
    out["clear_day_r_between_sensors"] = round(float(np.corrcoef(per["dsens"], per["dmrt"])[0, 1]), 2) if len(per) > 2 else None

    fig, axes = plt.subplots(1, len(clear) + 1, figsize=(5 * (len(clear) + 1), 4.4))
    for ax, d in zip(axes, sorted(clear)):
        m = mod[mod["date"] == d]
        g = m.groupby("hour")
        ax.plot(g["ta"].first().index, g["ta"].first(), color="#191919", lw=2, label=L(korean, "ASOS 기온 = 모델 Ta", "ASOS = model Ta"))
        ax.fill_between(g["sensor_corr"].min().index, g["sensor_corr"].min(), g["sensor_corr"].max(), color=COLORS[0], alpha=0.2, lw=0)
        ax.plot(g["sensor_corr"].median().index, g["sensor_corr"].median(), color=COLORS[0], lw=2,
                label=L(korean, "보정 센서 (중앙값, 범위)", "corrected sensors"))
        ax.plot(g["utci"].median().index, g["utci"].median(), color=COLORS[1], lw=2, label=L(korean, "모델 UTCI (센서 셀)", "model UTCI"))
        ax.set_title(f"{d}  kt={daily.loc[d, 'kt']:.2f}")
        ax.set_xlabel(L(korean, "시 (KST)", "hour"))
        ax.set_ylabel("°C")
        ax.legend(fontsize=7)
    ax = axes[-1]
    ax.scatter(mod["dmrt"], mod["dsens"], s=12, alpha=0.6, color=COLORS[0], edgecolor="none")
    ax.axhline(0, color=GRAY, lw=0.8)
    ax.set_xlabel(L(korean, "모델 Tmrt - Ta (센서 셀, °C)", "model Tmrt - Ta (°C)"))
    ax.set_ylabel(L(korean, "보정 센서 - ASOS (°C)", "corrected sensor - ASOS (°C)"))
    ax.set_title(L(korean, f"맑은 날 시간별: r = {out['clear_day_r_dsensor_dmrt']}", f"clear days: r = {out['clear_day_r_dsensor_dmrt']}"))
    fig.tight_layout()
    fig.savefig(OUT_DIR / "09_model_clear_days.png")
    plt.close(fig)

    # sun vs shade bar (all sensors from data, model sunlit where known)
    fig, ax = plt.subplots(figsize=(10, 6))
    per_sensor = day.groupby("sensor").apply(lambda g: g[(g["kt"] >= CLEAR_KT) & g["hour"].between(11, 15)]["res"].median(),
                                             include_groups=False).dropna().sort_values()
    colors = []
    for n in per_sensor.index:
        if n in loso.index:
            colors.append(COLORS[1] if loso.loc[n, "midday_sunlit"] >= 0.6 else (COLORS[0] if loso.loc[n, "midday_sunlit"] <= 0.3 else COLORS[3]))
        else:
            colors.append(GRAY)
    ax.barh([n.replace("sensor ", "S") for n in per_sensor.index], per_sensor.to_numpy(), color=colors, height=0.7)
    from matplotlib.patches import Patch
    ax.legend(handles=[Patch(color=COLORS[1], label=L(korean, "모델: 양지 (11–15시 일조율 ≥0.6)", "model sunny")),
                       Patch(color=COLORS[3], label=L(korean, "모델: 중간", "model mixed")),
                       Patch(color=COLORS[0], label=L(korean, "모델: 그늘 (≤0.3)", "model shaded")),
                       Patch(color=GRAY, label=L(korean, "위치 미등록 (모델 없음)", "no position"))], loc="upper left")
    ax.set_xlabel(L(korean, "맑은 날 11–15시 잔차 중앙값 (°C)", "clear-midday residual (°C)"))
    ax.set_title(L(korean, "양지 vs 그늘: 맑은 날 한낮 보정 잔차", "Sun vs shade: clear-midday residual"))
    fig.savefig(OUT_DIR / "10_sun_vs_shade.png")
    plt.close(fig)
    out["clear_midday_res_by_sensor"] = per_sensor.round(2).to_dict()
    return out


if __name__ == "__main__":
    main()
