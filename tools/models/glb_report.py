#!/usr/bin/env python3
"""Pre-upload quality report for a product GLB (stdlib only).

  python tools/models/glb_report.py model.glb [--height-mm 240] [--json]

Checks mirror the server's GlbValidator where it matters for acceptance, plus product-display checks
the server cannot judge:
  * container: glTF 2.0 binary, JSON + BIN chunks, no external URIs, <= 15 MiB
  * images <= 16, PNG/JPEG only; materials/meshes/nodes within server limits
  * triangle count (warn > 300k: heavy on phones), texture presence (warn if untextured)
  * bounding box from POSITION min/max (root node transforms ignored: keep transforms baked)
  * orientation: glTF is +Y up; warns when the tallest extent is not Y
  * placement: warns when the model's lowest point is far from y=0 (it should stand on the floor)
  * scale: with --height-mm, compares model height (metres in glTF) to the product's real height;
    real-scale AR must only be enabled when this matches.
Exit 0 = no errors (warnings allowed), 1 = errors.
"""
import argparse, json, struct, sys

MAX_BYTES = 15 * 1024 * 1024
LIMITS = {'nodes': 2000, 'meshes': 500, 'materials': 200, 'images': 16, 'animations': 50}


def report(path, height_mm=None):
    errors, warnings, info = [], [], {}
    data = open(path, 'rb').read()
    info['bytes'] = len(data)
    if len(data) > MAX_BYTES: errors.append(f'file is {len(data)} bytes > 15 MiB')
    if len(data) < 20 or data[:4] != b'glTF':
        return {'errors': ['not a binary glTF (missing glTF magic)'], 'warnings': [], 'info': info}
    version, length = struct.unpack_from('<II', data, 4)
    if version != 2: errors.append(f'glTF version {version}, expected 2')
    if length != len(data): errors.append('header length does not match file size')
    off, chunks = 12, []
    while off + 8 <= len(data):
        clen, ctype = struct.unpack_from('<II', data, off)
        chunks.append((ctype, data[off + 8: off + 8 + clen])); off += 8 + clen
    if not chunks or chunks[0][0] != 0x4E4F534A:
        return {'errors': errors + ['first chunk is not JSON'], 'warnings': warnings, 'info': info}
    doc = json.loads(chunks[0][1].decode('utf-8'))
    bin_chunk = next((c for t, c in chunks[1:] if t == 0x004E4942), None)
    for b in doc.get('buffers', []):
        if 'uri' in b: errors.append('buffer has an external/data URI (server rejects)')
    for im in doc.get('images', []):
        if 'uri' in im: errors.append('image has an external/data URI (server rejects)')
        if im.get('mimeType') not in ('image/png', 'image/jpeg'): errors.append(f"image mimeType {im.get('mimeType')} not PNG/JPEG")
    for k, lim in LIMITS.items():
        n = len(doc.get(k, []))
        info[k] = n
        if n > lim: errors.append(f'{k}: {n} > {lim}')
    if bin_chunk is None and doc.get('buffers'): errors.append('BIN chunk missing')
    acc = doc.get('accessors', [])
    tris, lo, hi = 0, [float('inf')] * 3, [float('-inf')] * 3
    for mesh in doc.get('meshes', []):
        for p in mesh.get('primitives', []):
            mode = p.get('mode', 4)
            pos = acc[p['attributes']['POSITION']] if 'POSITION' in p.get('attributes', {}) else None
            if pos is None: errors.append('primitive without POSITION'); continue
            if 'min' in pos and 'max' in pos:
                lo = [min(a, b) for a, b in zip(lo, pos['min'])]; hi = [max(a, b) for a, b in zip(hi, pos['max'])]
            else:
                warnings.append('POSITION accessor without min/max (bounds unknown)')
            count = acc[p['indices']]['count'] if 'indices' in p else pos['count']
            if mode == 4: tris += count // 3
    info['triangles'] = tris
    info['textured'] = bool(doc.get('textures')) and any('baseColorTexture' in (m.get('pbrMetallicRoughness') or {}) for m in doc.get('materials', []))
    if tris > 300_000: warnings.append(f'{tris} triangles: heavy for phones (aim < 150k)')
    if tris == 0: errors.append('no triangles')
    if not info['textured']: warnings.append('no base colour texture (model will look untextured/grey)')
    if lo[0] != float('inf'):
        size = [h - l for h, l in zip(hi, lo)]
        info['bbox_min'], info['bbox_max'], info['size_m'] = lo, hi, size
        if max(size) <= 0: errors.append('zero-size bounds')
        elif size[1] < max(size[0], size[2]) * 0.6:
            warnings.append('Y (up) is not the tallest axis: check orientation (glTF is +Y up)')
        if abs(lo[1]) > 0.05 * max(size[1], 1e-9):
            warnings.append(f'lowest point y={lo[1]:.4f}: model should stand on y=0')
        if height_mm:
            ratio = (size[1] * 1000) / height_mm
            info['height_ratio_to_product'] = round(ratio, 3)
            if not 0.95 <= ratio <= 1.05:
                warnings.append(f'model height {size[1]*1000:.1f} mm vs product {height_mm} mm (ratio {ratio:.2f}): do not enable real-scale AR')
    if any(n.get('matrix') or n.get('scale') or n.get('rotation') for n in doc.get('nodes', [])):
        warnings.append('nodes carry transforms: bounds above ignore them; bake transforms before checking scale')
    gen = (doc.get('asset') or {}).get('generator')
    info['generator'] = gen
    return {'errors': errors, 'warnings': warnings, 'info': info}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('glb'); ap.add_argument('--height-mm', type=float); ap.add_argument('--json', action='store_true')
    a = ap.parse_args()
    r = report(a.glb, a.height_mm)
    if a.json:
        print(json.dumps(r, ensure_ascii=False, indent=1))
    else:
        for k, v in r['info'].items(): print(f'  {k}: {v}')
        for w in r['warnings']: print('WARN ', w)
        for e in r['errors']: print('ERROR', e)
        print('OK' if not r['errors'] else 'REJECT')
    return 1 if r['errors'] else 0


if __name__ == '__main__':
    sys.exit(main())
