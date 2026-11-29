"""The committed walk network and tree crowns (data/cbnu_walk_network.geojson, cbnu_tree_canopy.geojson)."""

import json

from shapely.geometry import box, shape

from app.config import DATA_DIR
from app.services.surfaces import load_street_trees


def load(name: str) -> dict:
    return json.loads((DATA_DIR / name).read_text(encoding="utf-8"))


def campus_bounds(margin_deg: float) -> tuple[float, float, float, float]:
    west, south, east, north = shape(load("cbnu_campus_boundary.geojson")["features"][0]["geometry"]).bounds
    return west - margin_deg, south - margin_deg, east + margin_deg, north + margin_deg


def test_walk_network_is_walkable_lines_around_campus() -> None:
    features = load("cbnu_walk_network.geojson")["features"]
    area = box(*campus_bounds(0.0016))  # the script's 0.0015° margin; ways may run on past it

    assert len(features) > 500
    assert len({feature["properties"]["osm_id"] for feature in features}) == len(features)
    for feature in features:
        line = shape(feature["geometry"])
        assert line.geom_type == "LineString" and line.is_valid
        assert feature["properties"]["highway"] not in {"motorway", "trunk", "construction"}
        assert line.intersects(area)


def test_tree_crowns_load_as_canopies_with_size_based_heights() -> None:
    crowns = load_street_trees(DATA_DIR / "cbnu_tree_canopy.geojson")

    assert len(crowns) == len(load("cbnu_tree_canopy.geojson")["features"]) > 400
    assert {crown.canopy.height_m for crown in crowns} <= {7.0, 10.0, 13.0}
    assert all(crown.geometry.is_valid and crown.geometry.area > 0 for crown in crowns)


def test_hand_entered_street_trees_start_empty_but_documented() -> None:
    collection = load("cbnu_street_trees.geojson")
    assert collection["features"] == [] and "example" in collection["metadata"]
    assert load_street_trees(DATA_DIR / "cbnu_street_trees.geojson") == []
