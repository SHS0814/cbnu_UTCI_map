import asyncio
from contextlib import asynccontextmanager, suppress
from datetime import datetime, timedelta
import json
import logging

from fastapi import FastAPI
from fastapi.middleware.gzip import GZipMiddleware
import numpy as np
from shapely.geometry import shape

from app.access_log import AccessLogMiddleware
from app.api.routes import router
from app.config import settings
from app.db.repository import BuildingRepository
from app.friends import open_friends, router as friends_router
from app.services import kma_hub, sensor_api, sensor_live
from app.services.microclimate import MicroclimateModel
from app.services.routing import WalkNetwork
from app.services.sensor_store import MemorySensorStore, PostgresSensorStore, SensorStore
from app.services.solar import SEOUL_TZ
from app.services.surfaces import load_land_cover, load_street_trees
from app.services.terrain import Terrain
from app.services.thermal import utci
from app.services.weather import WeatherStore
from app.services.wind import WindField

logger = logging.getLogger(__name__)

REVISION_WINDOW = timedelta(hours=2)


def load_campus_boundary():
    collection = json.loads(settings.campus_boundary_path.read_text(encoding="utf-8"))
    return shape(collection["features"][0]["geometry"])


def load_sensor_sites() -> dict:
    """Sensor positions (scripts/build_sensor_sites.py); none until that file is built."""
    if not settings.sensors_data_path.exists():
        return {"type": "FeatureCollection", "features": []}
    collection = json.loads(settings.sensors_data_path.read_text(encoding="utf-8"))
    return {"type": "FeatureCollection", "features": collection["features"]}


async def keep_weather_current(store: WeatherStore, key: str) -> None:
    """Append API허브 hours after the snapshot, then poll for each new hour.

    Each round re-reads the last few hours too: an hour is first published with
    some values missing and corrected minutes later (청주 19:00 on 2026-09-27
    came out without a cloud amount, then with 6/10).
    """
    while True:
        now = datetime.now(SEOUL_TZ).replace(minute=0, second=0, microsecond=0)
        start = store.latest - REVISION_WINDOW
        added = 0
        # A week at a time, adding each as it comes: after a long gap (a new
        # server, or one that was down) a stalled week then costs only itself,
        # and the next round goes on from the last hour stored.
        while start <= now:
            end = min(now, start + kma_hub.MAX_SPAN)
            try:
                rows = await asyncio.to_thread(kma_hub.fetch_hours, key, start, end)
            except Exception:  # keep serving the last known weather; retry next round
                logger.exception("weather: API허브 refresh failed for %s..%s", start, end)
                break
            added += store.extend(rows)
            start = end + timedelta(hours=1)
        if added:
            logger.info("weather: +%d hours from API허브, latest %s", added, store.latest)
        await asyncio.sleep(settings.weather_refresh_seconds)


SITE_REFRESH = timedelta(hours=1)


async def keep_sensors_current(store: SensorStore, key: str, weather: WeatherStore, retention: timedelta) -> None:
    """Live sensor readings (SNS-03/04/07): sensor list hourly, readings each round,
    night offsets and clean-up once a day. Errors are logged and retried next round."""
    sites_at = None
    while True:
        now = datetime.now(SEOUL_TZ)
        try:
            if sites_at is None or now - sites_at >= SITE_REFRESH:
                sites = await asyncio.to_thread(sensor_api.fetch_sites)
                sensor_live.register_sites(store, sites)
                sites_at = now
            added = await asyncio.to_thread(sensor_live.collect_once, store, key, now)
            logger.info("sensors: +%d readings", added)
            today = now.date()
            if sensor_live.due_for_offsets(store, today, now, settings.sensor_offset_hour):
                saved = await asyncio.to_thread(sensor_live.compute_offsets, store, weather, today, now)
                removed = await asyncio.to_thread(store.purge, now - retention)
                logger.info("sensors: %d offsets for %s, %d old readings removed", saved, today, removed)
        except Exception:  # keep serving what is stored; retry next round
            logger.exception("sensors: refresh failed")
        await asyncio.sleep(settings.sensor_refresh_seconds)


@asynccontextmanager
async def lifespan(app: FastAPI):
    app.state.buildings = BuildingRepository(
        database_url=settings.database_url,
        snapshot_path=settings.building_data_path,
    )
    app.state.buildings.synchronize_snapshot()
    app.state.sensors = load_sensor_sites()
    # Opt-in friend location sharing (friends.py): off (503) without a database.
    app.state.friends = open_friends(settings.database_url)
    # Paths for shade-aware routing (scripts/build_walk_network.py); routing is off without them.
    app.state.walk_network = (
        WalkNetwork(settings.walk_network_data_path) if settings.walk_network_data_path.exists() else None
    )
    app.state.weather = WeatherStore(
        settings.weather_data_path, settings.campus_latitude, settings.campus_longitude
    )
    tasks = []
    if settings.kma_apihub_key:
        tasks.append(asyncio.create_task(keep_weather_current(app.state.weather, settings.kma_apihub_key)))
    # Live sensor readings: in PostGIS when there is a database, else in memory
    # (and then only the last backfill window is kept).
    if settings.database_url:
        app.state.sensor_store = PostgresSensorStore(settings.database_url)
        retention = sensor_live.RETENTION
    else:
        app.state.sensor_store = MemorySensorStore()
        retention = sensor_live.BACKFILL + timedelta(days=1)
    sensor_live.seed_sites(app.state.sensor_store, app.state.sensors)
    if settings.sensor_api_key:
        tasks.append(asyncio.create_task(
            keep_sensors_current(app.state.sensor_store, settings.sensor_api_key, app.state.weather, retention)
        ))
    # Builds the surface model (terrain, buildings, crowns) and the sky view
    # factor once; per request only the sun rays and radiation are computed.
    ground, canopies = load_land_cover(settings.landcover_data_path)
    app.state.microclimate = MicroclimateModel(
        load_campus_boundary(),
        app.state.buildings.list_buildings(),
        terrain=Terrain(settings.terrain_data_path),
        ground=ground,
        canopies=canopies
        + load_street_trees(settings.tree_canopy_data_path)
        + load_street_trees(settings.street_trees_data_path),
    )
    if settings.wind_field_enabled:
        app.state.microclimate.wind_field = WindField(app.state.microclimate.obstacles)
        if settings.wind_field_precompute:
            # Shelter for 16 sectors × leaf on/off (~12-19 s) and the 2D flow
            # (two sparse solves, ~0.6 s); every request then only combines maps.
            await asyncio.to_thread(app.state.microclimate.wind_field.precompute)
    # pythermalcomfort JIT-compiles UTCI on first use (~15 s); pay that here
    # rather than on the first user's request.
    utci(np.array([25.0]), np.array([25.0]), 1.0, np.array([50.0]))
    yield
    for task in tasks:
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task


app = FastAPI(
    title="Campus Shade Map API",
    version="0.1.0",
    lifespan=lifespan,
)
# The microclimate grid is a long list of repeating numbers; gzip shrinks it ~5x.
app.add_middleware(GZipMiddleware, minimum_size=1024)
# Added last so it wraps gzip too and sees every request (see access_log.py).
app.add_middleware(AccessLogMiddleware, salt=settings.visitor_hash_salt)
app.include_router(router)
app.include_router(friends_router)
