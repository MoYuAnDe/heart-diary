"""Extract WGS84 city areas and verified place centres from the local OSM PBF."""
import json
import pathlib
import sys
import time
import osmium
from shapely import LineString, polygonize, get_parts, simplify, set_precision, union_all, to_geojson

source, catalog, output = sys.argv[1:]
start = time.monotonic()
bits = osmium.osm.osm_entity_bits
cities, provinces, ways, nodes = {}, {}, {}, {}
roles = {"outer", "inner", ""}
municipalities = {"110000", "120000", "310000", "500000"}
# The coastal extract lacks some boundary ways, but includes these place=city nodes.
city_centre_fallbacks = {"350100": 244079717, "350200": 244082165, "350900": 244081341}
province_by_iso=dict(zip(
    "BJ TJ HE SX NM LN JL HL SH JS ZJ AH FJ JX SD HA HB HN GD GX HI CQ SC GZ YN XZ SN GS QH NX XJ".split(),
    "11 12 13 14 15 21 22 23 31 32 33 34 35 36 37 41 42 43 44 45 46 50 51 52 53 54 61 62 63 64 65".split()
))
expected={}
by_name={}
for province in json.loads(pathlib.Path(catalog).read_text(encoding="utf-8-sig")):
    for city in province["children"]:
        code=city["code"].ljust(6,"0")
        if not code.endswith("00") or province["code"] in {x[:2] for x in municipalities} or city["name"] in ("市辖区","省直辖县级行政区划","自治区直辖县级行政区划"):
            continue
        expected[code]=city["name"]
        by_name.setdefault(city["name"],[]).append(code)
aliases={"德宏州":"德宏傣族景颇族自治州","西双版纳州":"西双版纳傣族自治州","大理州":"大理白族自治州","怒江州":"怒江傈僳族自治州","迪庆州":"迪庆藏族自治州","红河州":"红河哈尼族彝族自治州","文山州":"文山壮族苗族自治州","楚雄州":"楚雄彝族自治州"}
for rel in osmium.FileProcessor(source, bits.RELATION).with_filter(osmium.filter.TagFilter(("boundary", "administrative"))):
    tags = rel.tags
    level = tags.get("admin_level")
    if level not in ("4", "5"):
        continue
    name = tags.get("name:zh-Hans") or tags.get("name:zh") or tags.get("name")
    if not name: continue
    if level == "4":
        prefix=province_by_iso.get(tags.get("ISO3166-2","")[3:])
        if not prefix or not tags.get("ISO3166-2","").startswith("CN-"): continue
        code=prefix+"0000"
    else:
        options=by_name.get(aliases.get(name,name),[])
        if not options:
            options=by_name.get(name.split()[0],[])
        ref=next((v.ljust(6,"0") for k,v in tags if k.startswith("ref:admin:CN") and v.ljust(6,"0") in expected),None)
        if ref in options:
            code=ref
        elif len(options)==1:
            code=options[0]
        else:
            continue
        name=expected[code]
    members = [(m.ref, m.role) for m in rel.members if m.type=="w" and m.role in roles]
    centre = next((m.ref for m in rel.members if m.type=="n" and m.role=="admin_centre"), None)
    if not members:
        continue
    bucket = provinces if level=="4" else cities
    if code in bucket: print("Duplicate",code,bucket[code][0],name,flush=True)
    bucket[code]=(name, rel.id, members, centre)
print("relations",len(provinces),len(cities),round(time.monotonic()-start,2),flush=True)
print("Unmatched",[(k,v) for k,v in expected.items() if k not in cities],flush=True)
way_refs = osmium.IdTracker()
node_refs = osmium.IdTracker()
for centre in city_centre_fallbacks.values():
    node_refs.add_node(centre)
for name, relid, members, centre in list(provinces.values())+list(cities.values()):
    for w,_ in members: way_refs.add_way(w)
    if centre: node_refs.add_node(centre)
for way in osmium.FileProcessor(source,bits.WAY).with_filter(way_refs.id_filter()):
    refs = [n.ref for n in way.nodes]
    ways[way.id] = refs
    for n in refs: node_refs.add_node(n)
print("ways",len(ways),round(time.monotonic()-start,2),flush=True)
for node in osmium.FileProcessor(source,bits.NODE).with_filter(node_refs.id_filter()):
    nodes[node.id]=(node.lon,node.lat)
print("nodes",len(nodes),round(time.monotonic()-start,2),flush=True)
def polygon(members):
    if any(w not in ways or any(n not in nodes for n in ways[w]) for w,_ in members):
        return None
    outer,inner=[],[]
    for w,role in members:
        points=[nodes[n] for n in ways[w]]
        if len(points)>1:
            (inner if role=="inner" else outer).append(LineString(points))
    areas=get_parts(polygonize(outer))
    if not len(areas): return None
    result=union_all(areas)
    if inner:
        holes=get_parts(polygonize(inner))
        if len(holes): result=result.difference(union_all(holes))
    return result if result.is_valid and result.geom_type in ("Polygon","MultiPolygon") else None
def geometry(area,tolerance):
    return json.loads(to_geojson(set_precision(simplify(area,tolerance,preserve_topology=True),0.0001)))
def feature(geom, props):
    return {"type":"Feature","properties":props,"geometry":geom}
def collection(features):
    return {"type":"FeatureCollection","features":features}
out = pathlib.Path(output)
out.mkdir(parents=True,exist_ok=True)
for name,bucket,tolerance in [("provinces",provinces,0.018),("cities",{**cities,**{k:v for k,v in provinces.items() if k in municipalities}},0.001)]:
    features=[]
    count=0
    for code,(label,relid,members,centre) in sorted(bucket.items()):
        province=provinces.get(code[:2]+"0000")
        if province is None: continue
        area=polygon(members)
        if area is None:
            print("Missing polygon",code,label,relid,flush=True)
        p=nodes.get(centre) or nodes.get(city_centre_fallbacks.get(code))
        if p is None and area is not None:
            inside=area.representative_point()
            p=(inside.x,inside.y)
        if name=="provinces" and area is None or name=="cities" and p is None:
            continue
        properties={"code":code,"name":label,"province":province[0],"osmId":relid}
        if name=="cities": properties.update({"longitude":round(p[0],6),"latitude":round(p[1],6)})
        geom=geometry(area,tolerance) if area is not None else None
        features.append(feature(geom,properties))
        count+=geom is not None
    target=out/(name+".geojson")
    target.write_text(json.dumps(collection(features),separators=(",",":"),ensure_ascii=False),encoding="utf8")
    print(name,len(features),count,target.stat().st_size,round(time.monotonic()-start,2),flush=True)
