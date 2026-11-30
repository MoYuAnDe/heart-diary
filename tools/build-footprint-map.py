"""Build the public map and private-lookup boundary files from local inputs."""
import gzip
import json
from pathlib import Path
import sys

import shapefile
from shapely import make_valid, set_precision, simplify, to_geojson
from shapely.geometry import shape

source, natural_earth, destination = map(Path, sys.argv[1:])
destination.mkdir(parents=True, exist_ok=True)
public = destination / "public"
public.mkdir(exist_ok=True)

def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":")).encode()

def collection(features):
    return {"type": "FeatureCollection", "features": features}

def load(name):
    return json.loads((source / name).read_text(encoding="utf8"))["features"]

raw_cities = load("cities.geojson")
cities = [feature["properties"] for feature in raw_cities]
boundaries = []
for feature in raw_cities:
    if feature["geometry"] is None:
        continue
    polygon = shape(feature["geometry"])
    if not polygon.is_valid or polygon.is_empty:
        continue
    feature["bbox"] = polygon.bounds
    feature["properties"] = {"code": feature["properties"]["code"]}
    boundaries.append(feature)

# Natural Earth gives all mainland provinces the same overview scale.
overview = []
for feature in shapefile.Reader(str(natural_earth)).iterShapeRecords():
    if feature.record["adm0_a3"] != "CHN":
        continue
    polygon = make_valid(shape(feature.shape.__geo_interface__))
    polygon = set_precision(simplify(polygon, 0.012, preserve_topology=True), 0.002)
    if polygon.geom_type not in {"Polygon", "MultiPolygon"}:
        raise ValueError(f"Unexpected overview geometry: {polygon.geom_type}")
    overview.append({"type": "Feature", "properties": {"name": feature.record["name_zh"]},
                     "geometry": json.loads(to_geojson(polygon))})

(public / "overview.geojson").write_bytes(encode(collection(overview)))
(public / "cities.json").write_bytes(encode(cities))
(destination / "boundaries.geojson.gz").write_bytes(gzip.compress(encode(collection(boundaries)), mtime=0))
print(f"{len(overview)} provinces, {len(cities)} cities, {len(boundaries)} city boundaries")
