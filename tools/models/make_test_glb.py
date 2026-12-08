#!/usr/bin/env python3
"""Writes a small synthetic, clearly-labelled TEST GLB (not a product model) for upload/preview e2e:
a figure-like stack (round base, body, head) with a generated PNG texture, +Y up, standing on y=0,
about `--height-mm` tall. stdlib only.

  python tools/models/make_test_glb.py out.glb [--height-mm 180] [--broken]

--broken writes an invalid GLB (external URI) to exercise the server's rejection and the page's
image fallback.
"""
import argparse, json, math, struct, zlib


def png(w, h, pixel):
    raw = b''.join(b'\x00' + b''.join(bytes(pixel(x, y)) for x in range(w)) for y in range(h))
    def chunk(t, d): return struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)) + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')


def cylinder(r_bottom, r_top, y0, y1, seg=32, v0=0.0, v1=1.0):
    pos, nor, uv, idx = [], [], [], []
    for i in range(seg + 1):
        a = 2 * math.pi * i / seg; c, s = math.cos(a), math.sin(a)
        for r, y, v in ((r_bottom, y0, v0), (r_top, y1, v1)):
            pos.append((r * c, y, r * s)); nor.append((c, 0, s)); uv.append((i / seg, 1 - v))
    for i in range(seg):
        a, b, c2, d = 2 * i, 2 * i + 1, 2 * i + 2, 2 * i + 3
        idx += [a, b, c2, b, d, c2]
    # caps
    for y, r, up in ((y0, r_bottom, -1), (y1, r_top, 1)):
        center = len(pos); pos.append((0, y, 0)); nor.append((0, up, 0)); uv.append((0.5, 0.5))
        for i in range(seg + 1):
            a = 2 * math.pi * i / seg; pos.append((r * math.cos(a), y, r * math.sin(a))); nor.append((0, up, 0)); uv.append((0.5 + 0.5 * math.cos(a), 0.5 + 0.5 * math.sin(a)))
        for i in range(seg):
            p, q = center + 1 + i, center + 2 + i
            idx += [center, q, p] if up > 0 else [center, p, q]
    return pos, nor, uv, idx


def build(height_m):
    h = height_m
    parts = [cylinder(0.32 * h, 0.32 * h, 0.0, 0.06 * h, v0=0.0, v1=0.1),           # base
             cylinder(0.16 * h, 0.12 * h, 0.06 * h, 0.66 * h, v0=0.1, v1=0.66),     # body
             cylinder(0.13 * h, 0.13 * h, 0.66 * h, 1.0 * h, v0=0.66, v1=1.0)]      # head
    pos, nor, uv, idx = [], [], [], []
    for p, n, u, i in parts:
        base = len(pos); pos += p; nor += n; uv += u; idx += [base + k for k in i]
    return pos, nor, uv, idx


def main():
    ap = argparse.ArgumentParser(); ap.add_argument('out'); ap.add_argument('--height-mm', type=float, default=180); ap.add_argument('--broken', action='store_true')
    a = ap.parse_args()
    pos, nor, uv, idx = build(a.height_mm / 1000)
    tex = png(64, 64, lambda x, y: (40, 90, 200) if y < 22 else (230, 200, 160) if y > 44 else ((210, 60, 70) if (x // 8 + y // 8) % 2 else (240, 240, 240)))
    blobs = [struct.pack(f'<{len(pos)*3}f', *[c for p in pos for c in p]), struct.pack(f'<{len(nor)*3}f', *[c for p in nor for c in p]),
             struct.pack(f'<{len(uv)*2}f', *[c for p in uv for c in p]), struct.pack(f'<{len(idx)}I', *idx), tex]
    views, binary = [], b''
    for b in blobs:
        while len(binary) % 4: binary += b'\x00'
        views.append({'buffer': 0, 'byteOffset': len(binary), 'byteLength': len(b)}); binary += b
    while len(binary) % 4: binary += b'\x00'
    xs, ys, zs = zip(*pos)
    doc = {'asset': {'version': '2.0', 'generator': 'figura make_test_glb.py (synthetic TEST model, not a product)'},
           'scene': 0, 'scenes': [{'nodes': [0]}], 'nodes': [{'mesh': 0, 'name': 'figura-test-figure'}],
           'meshes': [{'primitives': [{'attributes': {'POSITION': 0, 'NORMAL': 1, 'TEXCOORD_0': 2}, 'indices': 3, 'material': 0}]}],
           'materials': [{'name': 'test', 'pbrMetallicRoughness': {'baseColorTexture': {'index': 0}, 'metallicFactor': 0, 'roughnessFactor': 0.8}}],
           'textures': [{'source': 0, 'sampler': 0}], 'samplers': [{}],
           'images': [{'bufferView': 4, 'mimeType': 'image/png'}],
           'buffers': [{'byteLength': len(binary)}], 'bufferViews': views,
           'accessors': [{'bufferView': 0, 'componentType': 5126, 'count': len(pos), 'type': 'VEC3', 'min': [min(xs), min(ys), min(zs)], 'max': [max(xs), max(ys), max(zs)]},
                         {'bufferView': 1, 'componentType': 5126, 'count': len(nor), 'type': 'VEC3'},
                         {'bufferView': 2, 'componentType': 5126, 'count': len(uv), 'type': 'VEC2'},
                         {'bufferView': 3, 'componentType': 5125, 'count': len(idx), 'type': 'SCALAR'}]}
    if a.broken: doc['images'][0] = {'uri': 'https://example.invalid/texture.png'}
    js = json.dumps(doc, separators=(',', ':')).encode()
    js += b' ' * (-len(js) % 4)
    out = struct.pack('<III', 0x46546C67, 2, 12 + 8 + len(js) + 8 + len(binary)) + struct.pack('<II', len(js), 0x4E4F534A) + js + struct.pack('<II', len(binary), 0x004E4942) + binary
    open(a.out, 'wb').write(out)
    print(f'wrote {a.out}: {len(out)} bytes, {len(idx)//3} triangles, height {a.height_mm} mm' + (' (BROKEN on purpose)' if a.broken else ''))


if __name__ == '__main__':
    main()
