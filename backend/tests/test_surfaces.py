"""Ground surfaces and canopies: the committed land cover and the street-tree loader."""

import json
from datetime import date

import pytest

from app.config import DATA_DIR
from app.services.surfaces import CANOPIES, SURFACES, load_land_cover, load_street_trees


def test_campus_land_cover_loads_into_known_surfaces_and_canopies() -> None:
    ground, canopies = load_land_cover(DATA_DIR / "cbnu_landcover.geojson")

    assert len(ground) == 434
    assert {patch.surface for patch in ground} <= SURFACES.keys()
    assert all(patch.geometry.is_valid for patch in ground)
    # Every forest patch is ground (its floor) and a canopy (its crowns).
    assert len(canopies) == sum(patch.surface in CANOPIES for patch in ground) > 0


def test_broadleaf_crowns_let_more_sun_through_out_of_leaf() -> None:
    broadleaf = CANOPIES["tree_broadleaf"]
    assert broadleaf.transmissivity(date(2026, 7, 1)) == pytest.approx(0.20)
    assert broadleaf.transmissivity(date(2026, 1, 15)) == pytest.approx(0.60)


def test_street_tree_rows_are_buffered_by_canopy_width(tmp_path) -> None:
    path = tmp_path / "trees.geojson"
    row = {"type": "LineString", "coordinates": [[127.4560, 36.6280], [127.4570, 36.6280]]}
    path.write_text(json.dumps({"type": "FeatureCollection", "features": [
        {"type": "Feature", "properties": {"canopy_width_m": 10, "height_m": 9}, "geometry": row},
    ]}), encoding="utf-8")

    (patch,) = load_street_trees(path)
    length = patch.geometry.length / 2  # the buffered outline runs both sides of the row
    assert patch.canopy.height_m == 9
    assert patch.geometry.area == pytest.approx(length * 10, rel=0.1)


def test_missing_street_tree_file_means_no_street_trees(tmp_path) -> None:
    assert load_street_trees(tmp_path / "absent.geojson") == []
