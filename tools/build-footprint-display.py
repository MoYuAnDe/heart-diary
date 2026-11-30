"""Derive the app's small WGS84 city outlines from the matching geometry."""

from collections import defaultdict
import gzip
import json
from math import sqrt
from pathlib import Path
import sys

from shapely import set_precision, simplify, to_geojson
from shapely.geometry import shape


def build(map_root: Path) -> None:
    source = json.loads(gzip.decompress((map_root / "boundaries.geojson.gz").read_bytes()))
    release = map_root / "public" / "regions"
    groups = defaultdict(list)
    for feature in source["features"]:
        code = feature["properties"]["code"]
        original = shape(feature["geometry"])
        tolerance = min(0.024, 0.018 * sqrt(original.area))
        geometry = set_precision(simplify(original, tolerance, preserve_topology=True), 0.001)
        if geometry.is_empty or not geometry.is_valid or geometry.geom_type not in {"Polygon", "MultiPolygon"}:
            raise ValueError(f"Invalid display geometry for {code}")
        groups[code[:2]].append({
            "type": "Feature", "properties": {"code": code},
            "geometry": json.loads(to_geojson(geometry)),
        })

    release.mkdir(parents=True, exist_ok=True)
    for province, features in sorted(groups.items()):
        collection = {
            "type": "FeatureCollection",
            "features": sorted(features, key=lambda item: item["properties"]["code"]),
        }
        data = json.dumps(collection, separators=(",", ":"), allow_nan=False).encode()
        (release / f"{province}.geojson").write_bytes(data)
    print(f"{len(source['features'])} cities in {len(groups)} display files")


if __name__ == "__main__":
    build(Path(sys.argv[1]))
