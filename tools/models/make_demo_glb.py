#!/usr/bin/env python3
"""Self-made demo 3D model for the public sandbox (item G): a stylised figure on a round display base.

- Made entirely by this script from geometric primitives: no third-party assets, no textures, no network.
- License: CC0-1.0 (dedicated to the public domain by the author of this repository).
- Real scale in metres (glTF): about 0.18 m tall, so AR shows it at a plausible figure size.
- Deterministic: the same script always writes byte-identical output. Check with
  `python tools/models/make_demo_glb.py out.glb && cmp out.glb tools/models/figura-demo-figure.glb`.
- Only core glTF 2.0 (no compression extensions), so the viewer never needs an external decoder.

Usage: python tools/models/make_demo_glb.py tools/models/figura-demo-figure.glb
"""
import json, math, struct, sys

def cylinder(r_bottom, r_top, y0, y1, seg=32):
    pos, nrm, idx = [], [], []
    slope = (r_bottom - r_top) / (y1 - y0)
    for i in range(seg + 1):
        a = 2 * math.pi * i / seg; c, s = math.cos(a), math.sin(a)
        n = (c, slope, s); l = math.sqrt(sum(v * v for v in n)); n = tuple(v / l for v in n)
        pos += [(r_bottom * c, y0, r_bottom * s), (r_top * c, y1, r_top * s)]; nrm += [n, n]
    for i in range(seg):
        a, b, c2, d = 2 * i, 2 * i + 1, 2 * i + 2, 2 * i + 3
        idx += [a, b, c2, b, d, c2]
    for y, r, ny in ((y1, r_top, 1.0), (y0, r_bottom, -1.0)):      # caps
        if r <= 0: continue
        centre = len(pos); pos.append((0.0, y, 0.0)); nrm.append((0.0, ny, 0.0))
        for i in range(seg + 1):
            a = 2 * math.pi * i / seg; pos.append((r * math.cos(a), y, r * math.sin(a))); nrm.append((0.0, ny, 0.0))
        for i in range(seg):
            p, q = centre + 1 + i, centre + 2 + i
            idx += ([centre, q, p] if ny > 0 else [centre, p, q])
    return pos, nrm, idx

def sphere(r, cy, rings=16, seg=32):
    pos, nrm, idx = [], [], []
    for j in range(rings + 1):
        t = math.pi * j / rings
        for i in range(seg + 1):
            p = 2 * math.pi * i / seg
            n = (math.sin(t) * math.cos(p), math.cos(t), math.sin(t) * math.sin(p))
            pos.append((r * n[0], cy + r * n[1], r * n[2])); nrm.append(n)
    for j in range(rings):
        for i in range(seg):
            a = j * (seg + 1) + i; b = a + seg + 1
            idx += [a, a + 1, b, b, a + 1, b + 1]   # counter-clockwise seen from outside (front faces outward)
    return pos, nrm, idx

# (name, geometry, base colour RGBA, metallic, roughness)
PARTS = [
    ("base",  cylinder(0.060, 0.055, 0.000, 0.012), (0.10, 0.12, 0.23, 1.0), 0.2, 0.6),
    ("legs",  cylinder(0.022, 0.026, 0.012, 0.070), (0.26, 0.30, 0.55, 1.0), 0.0, 0.7),
    ("body",  cylinder(0.030, 0.022, 0.070, 0.125), (0.93, 0.55, 0.30, 1.0), 0.0, 0.6),
    ("head",  sphere(0.028, 0.152),                (0.98, 0.86, 0.74, 1.0), 0.0, 0.8),
    ("hat",   cylinder(0.030, 0.000, 0.168, 0.182), (0.80, 0.18, 0.22, 1.0), 0.0, 0.5),
]

def build():
    blob = bytearray(); views, accessors, materials, primitives = [], [], [], []
    def add(data, target):
        while len(blob) % 4: blob.append(0)
        off = len(blob); blob.extend(data); views.append({"buffer": 0, "byteOffset": off, "byteLength": len(data), "target": target})
        return len(views) - 1
    for name, (pos, nrm, idx), colour, metal, rough in PARTS:
        p = add(b"".join(struct.pack("<3f", *v) for v in pos), 34962)
        n = add(b"".join(struct.pack("<3f", *v) for v in nrm), 34962)
        i = add(b"".join(struct.pack("<H", v) for v in idx), 34963)
        mins = [round(min(v[k] for v in pos), 6) for k in range(3)]; maxs = [round(max(v[k] for v in pos), 6) for k in range(3)]
        accessors += [
            {"bufferView": p, "componentType": 5126, "count": len(pos), "type": "VEC3", "min": mins, "max": maxs},
            {"bufferView": n, "componentType": 5126, "count": len(nrm), "type": "VEC3"},
            {"bufferView": i, "componentType": 5123, "count": len(idx), "type": "SCALAR"},
        ]
        materials.append({"name": name, "pbrMetallicRoughness": {"baseColorFactor": list(colour), "metallicFactor": metal, "roughnessFactor": rough}})
        a = len(accessors) - 3
        primitives.append({"attributes": {"POSITION": a, "NORMAL": a + 1}, "indices": a + 2, "material": len(materials) - 1})
    while len(blob) % 4: blob.append(0)
    doc = {"asset": {"version": "2.0", "generator": "figura tools/models/make_demo_glb.py",
                     "copyright": "CC0-1.0 (public domain dedication), self-made demo model"},
           "scene": 0, "scenes": [{"nodes": [0]}], "nodes": [{"name": "figura-demo-figure", "mesh": 0}],
           "meshes": [{"name": "figure", "primitives": primitives}], "materials": materials,
           "buffers": [{"byteLength": len(blob)}], "bufferViews": views, "accessors": accessors}
    js = json.dumps(doc, separators=(",", ":"), sort_keys=True).encode("utf-8")
    js += b" " * ((4 - len(js) % 4) % 4)
    total = 12 + 8 + len(js) + 8 + len(blob)
    return (struct.pack("<III", 0x46546C67, 2, total) + struct.pack("<II", len(js), 0x4E4F534A) + js
            + struct.pack("<II", len(blob), 0x004E4942) + bytes(blob))

if __name__ == "__main__":
    out = build()
    open(sys.argv[1], "wb").write(out)
    print(f"{sys.argv[1]}: {len(out)} bytes")
