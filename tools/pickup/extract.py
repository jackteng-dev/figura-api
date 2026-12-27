"""Build the Figura store directory from a Geofabrik Taiwan extract. OSM data © OpenStreetMap contributors, ODbL."""
import argparse
import collections
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import re
import tempfile
import unicodedata

import osmium as osm
import shapely as geo

SOURCE = "https://download.geofabrik.de/asia/taiwan-latest.osm.pbf"
BRANDS = {"7-Eleven": ("SEVEN", "7-ELEVEN"), "全家便利商店": ("FAMILY", "全家"),
          "萊爾富": ("HILIFE", "萊爾富"), "OK超商": ("OK", "OK mart")}
CITIES = "臺北市 新北市 桃園市 臺中市 臺南市 高雄市 基隆市 新竹市 嘉義市 新竹縣 苗栗縣 彰化縣 南投縣 雲林縣 嘉義縣 屏東縣 宜蘭縣 花蓮縣 臺東縣 澎湖縣 金門縣 連江縣".split()
# The coastal extent of a parent relation can exceed the extract. Use the
# contained administrative district geometry for the missing Kaohsiung boundary.
KAO = set("鹽埕 鼓山 左營 楠梓 三民 新興 前金 苓雅 前鎮 旗津 小港 鳳山 林園 大寮 大樹 大社 仁武 鳥松 岡山 橋頭 燕巢 田寮 阿蓮 路竹 湖內 茄萣 永安 彌陀 梓官 旗山 美濃 六龜 甲仙 杉林 內門 茂林 桃源 那瑪夏".split())


def clean(s, limit=40):
    s = (s or "").strip()
    if len(s) > limit or any(unicodedata.category(c)[0] == "C" or c in '<>{}' for c in s):
        return ""
    return s


def parse(path):
    source = osm.FileProcessor(str(path)).with_locations().with_areas(
        osm.filter.TagFilter(("boundary", "administrative")),
        osm.filter.TagFilter(*[("admin_level", n) for n in ("4","7","8")])
    ).with_filter(osm.filter.TagFilter(("shop","convenience"), ("boundary","administrative")))
    stamp = source.header.get("osmosis_replication_timestamp")
    features, bounds = [], []
    factory = osm.geom.WKBFactory()
    for x in source:
        tags = x.tags
        if x.is_way() or x.is_relation():
            continue
        if x.is_area() and tags.get("boundary") == "administrative" and tags.get("admin_level") in ("4","7","8"):
            name = clean(tags.get("name:zh-Hant") or tags.get("name:zh") or tags.get("name"))
            if name:
                bounds.append((name, tags.get("admin_level"), geo.from_wkb(bytes.fromhex(factory.create_multipolygon(x)))))
        if tags.get("shop") != "convenience" or tags.get("brand") not in BRANDS:
            continue
        if tags.get("disused") == "yes" or tags.get("access") == "private":
            continue
        if x.is_node():
            point, code = geo.Point(x.location.lon,x.location.lat), "N"+str(x.id)
        else:
            area = geo.from_wkb(bytes.fromhex(factory.create_multipolygon(x)))
            point, code = area.representative_point(), ("W" if x.from_way() else "R")+str(x.orig_id())
        features.append((code,point,dict(tags)))
    return stamp, features, bounds


def boundary(rows):
    names = [r[0] for r in rows]
    tree = geo.STRtree([r[2] for r in rows])

    def lookup(point):
        hits = tree.query(point, predicate="within")
        return names[hits[0]] if len(hits) else ""
    return lookup


def stores(features, bounds):
    cities = boundary([r for r in bounds if r[1]=="4" and r[0] in CITIES])
    districts = boundary([r for r in bounds if r[1] in ("7","8")])
    found = {}
    for key,p,t in features:
        city, district = cities(p), districts(p) or clean(t.get("addr:district"))
        if not city and 22.45 < p.y < 23.5 and 120.1 < p.x < 121.1:
            if district.removesuffix("區") in KAO or t.get("addr:city") == "高雄市":
                city = "高雄市"
        if not city or not district or not 117.8 < p.x < 122.2 or not 21.7 < p.y < 26.5:
            continue
        brand, label = BRANDS[t["brand"]]
        name = clean(t.get("branch"))
        prefix = city + district
        full = re.sub(r"^\d{3,6}\s*", "", clean(t.get("addr:full"),110)).replace("台","臺")
        if full.startswith(prefix):
            detail = full[len(prefix):].strip()
        elif not full and t.get("addr:street") and t.get("addr:housenumber"):
            detail = clean(t["addr:street"] + t["addr:housenumber"].removesuffix("號")+"號",80)
        else:
            detail = ""
        ref = t.get("ref","")
        data = dict(brand=brand, brandName=label, city=city, district=district, storeName=name,
                    address=prefix+detail, lat=round(p.y,6), lng=round(p.x,6),
                    storeNumber=ref if re.fullmatch(r"\d{3,10}",ref) else "", osmId=key)
        # Bind selection to the version of this specific location, not the whole file.
        revision = hashlib.sha256(json.dumps(data,sort_keys=True).encode()).hexdigest()[:10]
        data["storeId"] = key+"-"+revision
        signature=(brand,round(p.y,5),round(p.x,5))
        score=(bool(name),bool(detail),bool(ref))
        if signature not in found or score>found[signature][0]:
            found[signature]=(score,data)
    return sorted([r[1] for r in found.values()], key=lambda s:(CITIES.index(s["city"]),s["district"],not s["storeName"],s["storeName"],s["osmId"]))


def check(doc, previous):
    rows = doc["stores"]
    stamp = dt.datetime.fromisoformat(doc["sourceTime"])
    age = dt.datetime.now(dt.timezone.utc)-stamp
    if not -1 <= age.days < 14:
        raise ValueError("invalid extract timestamp")
    counts = collections.Counter(s["brand"] for s in rows)
    if not 9000<=len(rows)<=30000 or len({s["storeId"] for s in rows})!=len(rows):
        raise ValueError("invalid size or duplicate ids")
    if {s["city"] for s in rows}!=set(CITIES) or any(counts[b]<200 for b,_ in BRANDS.values()):
        raise ValueError("incomplete coverage")
    if previous:
        if doc["sourceTime"] < previous["sourceTime"]:
            raise ValueError("older snapshot")
        for key in ("brand","city"):
            old=collections.Counter(s[key] for s in previous["stores"])
            new=collections.Counter(s[key] for s in rows)
            if any(new[k] < n*.80 for k,n in old.items()):
                raise ValueError("unexpected loss by "+key)
    print(doc["sourceTime"],len(rows),dict(counts),"cities",len(set(s["city"] for s in rows)))


def build(path, output):
    stamp,features,bounds=parse(path)
    doc=dict(sourceTime=stamp,attribution="© OpenStreetMap contributors, ODbL 1.0",source=SOURCE,stores=stores(features,bounds))
    previous=json.loads(output.read_text(encoding="utf8")) if output.exists() else None
    check(doc, previous)
    raw=json.dumps(doc,ensure_ascii=False,separators=(",",":")).encode()
    if len(raw)>10_000_000:
        raise ValueError("snapshot too large")
    with tempfile.NamedTemporaryFile(dir=output.parent,delete=False) as tmp:
        tmp.write(raw)
        tmp.flush()
        os.fsync(tmp.fileno())
    os.replace(tmp.name,output)


if __name__ == "__main__":
    args=argparse.ArgumentParser()
    args.add_argument("extract",type=Path)
    args.add_argument("output",type=Path)
    opts=args.parse_args()
    build(opts.extract,opts.output)
