"""Terrain heights: bilinear sampling, and the committed campus DTM (data/cbnu_dtm_5m.npz)."""

import json

import numpy as np
import pytest
from shapely.geometry import shape

from app.config import DATA_DIR
from app.services.geometry import to_projected
from app.services.terrain import Terrain


def test_terrain_samples_bilinearly(tmp_path) -> None:
    path = tmp_path / "dtm.npz"
    np.savez(path, terrain=np.array([[0.0, 10.0], [20.0, 30.0]], dtype=np.float32),
             origin_x=0.0, origin_y=10.0, cell_size=5.0, crs="EPSG:5179")
    terrain = Terrain(path)
    assert terrain.sample(np.array([2.5]), np.array([7.5]))[0] == pytest.approx(0.0)
    assert terrain.sample(np.array([5.0]), np.array([5.0]))[0] == pytest.approx(15.0)
    assert terrain.sample(np.array([-100.0]), np.array([7.5]))[0] == pytest.approx(0.0)


def test_campus_dtm_covers_the_campus_with_plausible_heights() -> None:
    terrain = Terrain(DATA_DIR / "cbnu_dtm_5m.npz")
    boundary = shape(json.loads(
        (DATA_DIR / "cbnu_campus_boundary.geojson").read_text(encoding="utf-8"))["features"][0]["geometry"])
    west, south, east, north = to_projected(boundary).bounds
    rows, cols = terrain.heights.shape

    assert terrain.cell_size == 5.0 and np.isfinite(terrain.heights).all()
    assert terrain.origin_x <= west and terrain.origin_x + cols * terrain.cell_size >= east
    assert terrain.origin_y >= north and terrain.origin_y - rows * terrain.cell_size <= south
    assert 40 < terrain.heights.min() and terrain.heights.max() < 200  # 청주 basin floor to campus hills, m
