"""GeometryField on the committed campus data: the contracts the atmosphere side reads."""

import json
from dataclasses import dataclass
from datetime import date

import numpy as np
import pytest
from shapely.geometry import shape

from app.config import DATA_DIR
from app.services.geometry_field import GeometryField
from app.services.solar import SolarPosition
from app.services.surfaces import load_land_cover, load_street_trees
from app.services.terrain import Terrain

SUMMER_NOON = SolarPosition(altitude=70.0, azimuth=180.0)


@dataclass
class Building:
    geometry: object  # WGS84
    height_m: float | None


def load(name: str) -> dict:
    return json.loads((DATA_DIR / name).read_text(encoding="utf-8"))


@pytest.fixture(scope="module")
def campus() -> GeometryField:  # about 3 s, so built once
    ground, canopies = load_land_cover(DATA_DIR / "cbnu_landcover.geojson")
    canopies += load_street_trees(DATA_DIR / "cbnu_tree_canopy.geojson")
    canopies += load_street_trees(DATA_DIR / "cbnu_street_trees.geojson")
    return GeometryField(
        shape(load("cbnu_campus_boundary.geojson")["features"][0]["geometry"]),
        [Building(shape(f["geometry"]), f["properties"]["height_m"]) for f in load("cbnu_buildings.geojson")["features"]],
        terrain=Terrain(DATA_DIR / "cbnu_dtm_5m.npz"),
        ground=ground,
        canopies=canopies,
    )


def test_geometry_fields_cover_the_campus_with_values_in_range(campus: GeometryField) -> None:
    fields = campus.at(SUMMER_NOON, date(2026, 7, 15))
    shape_ = (campus.grid.rows, campus.grid.cols)
    valid = fields.valid

    for array in (fields.valid, fields.sunlit, fields.sky_view, fields.albedo, fields.heating):
        assert array.shape == shape_
    assert valid.sum() > 40_000  # 4 m cells of open campus ground (~88 ha in all)
    for values in (fields.sunlit[valid], fields.sky_view[valid]):
        assert np.isfinite(values).all() and (values >= 0).all() and (values <= 1).all()
    assert np.isnan(fields.sunlit[~valid]).all()
    # Midsummer noon: most open ground is sunny, but buildings and trees shade some of it.
    assert 0.5 < fields.sunlit[valid].mean() < 0.95
    assert (fields.sunlit[valid] < 0.1).mean() > 0.02


def test_night_has_no_sun_anywhere(campus: GeometryField) -> None:
    fields = campus.at(SolarPosition(altitude=-10.0, azimuth=0.0), date(2026, 7, 15))
    assert (fields.sunlit[fields.valid] == 0).all()


def test_obstacle_raster_matches_the_fine_grid(campus: GeometryField) -> None:
    obstacles = campus.obstacles
    fine = campus.grid.fine_shape

    for array in (obstacles.footprint, obstacles.building_height, obstacles.crown_height, obstacles.crown_kind):
        assert array.shape == fine
    assert obstacles.footprint.any() and obstacles.building_height.max() > 10
    assert not (obstacles.footprint & (obstacles.crown_kind >= 0)).any()
    assert len(obstacles.transmissivity(leaf_on=True)) == len(obstacles.transmissivity_leaf_on) + 1
