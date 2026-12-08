#!/usr/bin/env python3
"""Catalog translation export / import through Figura's own API (no DB access).

Subcommands
  export   --base URL [--admin] --out source.json
           Public mode reads /api/catalog/products (published products only, no login).
           --admin reads /api/admin/products and master options (drafts included; staff login).
  import   --base URL --file translations.json [--apply] [--report report.json]
           [--locales en,ja] [--overwrite-existing] [--require-reviewed]
           Dry-run by default. Writes go through PUT /api/admin/.../translations/{locale}.

Matching never relies on database IDs, so one translation file works for the sandbox and
production: a product entry is matched by the SHA-256 of its current Traditional Chinese
title, description and specNote ("sourceSha"); a master entry by kind + exact Chinese name.
When the Chinese source changed after translation, the entry is reported SOURCE_CHANGED
and nothing is written for that product.

Safety
  * HTTPS required unless the host is loopback.
  * Credentials: FIGURA_STAFF_USERNAME, then FIGURA_STAFF_PASSWORD or an interactive prompt;
    TOTP from FIGURA_STAFF_TOTP or a prompt. Never printed or written to the report.
  * Existing staff translations are not overwritten unless --overwrite-existing.
  * expectedVersion comes from a fresh GET; a 409 is reported, never retried with a new version.
  * requestId is a UUIDv5 of target + locale + content + expectedVersion, so re-running after an
    unknown result replays the same command instead of writing twice.
Exit code: 0 when no entry ended in an error state (dry-run included), 1 otherwise.
"""
import argparse, getpass, hashlib, http.cookiejar, json, os, sys, time, urllib.error, urllib.parse, urllib.request, uuid

NS = uuid.UUID('6f1c9a52-3c1e-4f0b-9a55-1c8c2b6c7e10')
LOCALES = ('en', 'ja')
LIMITS = {'title': 120, 'description': 8000, 'specNote': 2000, 'name': 100}
OK_STATES = {'WRITTEN', 'WOULD_WRITE', 'SAME', 'SKIP_EXISTING', 'NO_TRANSLATION'}


def source_sha(title, description, spec_note):
    payload = json.dumps([title or '', description or '', spec_note or ''], ensure_ascii=False, separators=(',', ':'))
    return hashlib.sha256(payload.encode('utf-8')).hexdigest()


def utf16_len(s):
    return len((s or '').encode('utf-16-le')) // 2


class Client:
    def __init__(self, base):
        u = urllib.parse.urlparse(base)
        if u.scheme not in ('http', 'https') or not u.hostname:
            raise SystemExit('base URL must be http(s)://host[:port]')
        if u.scheme == 'http' and u.hostname not in ('127.0.0.1', 'localhost', '::1'):
            raise SystemExit('refusing plain HTTP to a non-loopback host')
        self.base = base.rstrip('/')
        self.jar = http.cookiejar.CookieJar()
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        self.csrf = None

    def call(self, method, path, body=None, form=None):
        data, headers = None, {'Accept': 'application/json', 'User-Agent': 'figura-catalog-i18n/1'}
        if form is not None:
            data = urllib.parse.urlencode(form).encode(); headers['Content-Type'] = 'application/x-www-form-urlencoded'
        elif body is not None:
            data = json.dumps(body, ensure_ascii=False).encode('utf-8'); headers['Content-Type'] = 'application/json'
        if method != 'GET':
            headers['X-XSRF-TOKEN'] = self.token()
        req = urllib.request.Request(self.base + path, data=data, method=method, headers=headers)
        for attempt in range(3):
            try:
                with self.http.open(req, timeout=30) as r:
                    return r.status, json.loads(r.read() or b'{}')
            except urllib.error.HTTPError as e:
                try: payload = json.loads(e.read() or b'{}')
                except ValueError: payload = {}
                return e.code, payload
            except (urllib.error.URLError, TimeoutError):
                if attempt == 2: raise
                time.sleep(2 * (attempt + 1))

    def token(self):
        if not self.csrf:
            status, body = self.call('GET', '/api/auth/csrf')
            if status != 200 or not body.get('data', {}).get('token'):
                raise SystemExit('cannot obtain CSRF token')
            self.csrf = body['data']['token']
        return self.csrf

    def login(self):
        user = os.environ.get('FIGURA_STAFF_USERNAME') or input('staff username: ').strip()
        password = os.environ.get('FIGURA_STAFF_PASSWORD') or getpass.getpass('staff password: ')
        status, body = self.call('POST', '/api/admin/login', form={'username': user, 'password': password, 'deviceId': str(uuid.uuid4())})
        data = body.get('data') or {}
        if status != 200 or not data.get('mfaRequired'):
            raise SystemExit(f'login failed ({status}); the account must already have MFA bound')
        code = os.environ.get('FIGURA_STAFF_TOTP') or getpass.getpass('TOTP code: ')
        status, body = self.call('POST', '/api/admin/login/mfa', body={'challenge': data['mfaChallenge'], 'code': code.strip()})
        if status != 200 or body.get('code') != 0:
            raise SystemExit(f'MFA failed ({status})')
        self.csrf = None  # session cookies changed; fetch a fresh token for writes

    def pages(self, path, size):
        page = 1
        while True:
            status, body = self.call('GET', f'{path}{"&" if "?" in path else "?"}page={page}&pageSize={size}')
            if status != 200 or body.get('code') != 0:
                raise SystemExit(f'GET {path} failed ({status})')
            items = body['data']['items']
            yield from items
            if page * size >= body['data']['total'] or not items:
                return
            page += 1


def export(args):
    c = Client(args.base)
    products, masters = [], []
    if args.admin:
        c.login()
        for p in c.pages('/api/admin/products', 50):
            spec = (p.get('specs') or {}).get('specNote')
            products.append({'sourceSha': source_sha(p['title'], p.get('description'), spec), 'title': p['title'], 'description': p.get('description'), 'specNote': spec,
                             'brand': p.get('brand'), 'work': p.get('work'), 'category': p.get('category'), 'status': p.get('status')})
        for kind in ('BRAND', 'WORK', 'CATEGORY'):
            for m in c.pages(f'/api/admin/masters/options?kind={kind}', 50):
                masters.append({'kind': kind, 'name': m['name']})
    else:
        seen = set()
        for p in c.pages('/api/catalog/products', 48):
            spec = (p.get('specs') or {}).get('specNote')
            products.append({'sourceSha': source_sha(p['title'], p.get('description'), spec), 'title': p['title'], 'description': p.get('description'), 'specNote': spec,
                             'brand': p.get('brand'), 'work': p.get('work'), 'category': p.get('category'), 'status': 'PUBLISHED'})
            for kind, key in (('BRAND', 'brand'), ('WORK', 'work'), ('CATEGORY', 'category')):
                if p.get(key) and (kind, p[key]) not in seen:
                    seen.add((kind, p[key])); masters.append({'kind': kind, 'name': p[key]})
    out = {'schema': 'figura-catalog-source/1', 'exportedFrom': urllib.parse.urlparse(args.base).hostname, 'exportedAt': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
           'products': products, 'masters': masters}
    json.dump(out, open(args.out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(f'exported {len(products)} products, {len(masters)} masters -> {args.out}')


def validate_entry(fields, allowed):
    problems = []
    for k, v in fields.items():
        if k not in allowed: problems.append(f'unknown field {k}')
        elif v is not None and utf16_len(v) > LIMITS[k]: problems.append(f'{k} longer than {LIMITS[k]}')
    return problems


def plan_write(c, get_path, put_path, locale, desired, overwrite, apply, target):
    status, body = c.call('GET', get_path)
    if status != 200 or body.get('code') != 0:
        return {'state': 'READ_FAILED', 'http': status}
    rows = body['data'] if isinstance(body['data'], list) else body['data'].get('items', body['data'])
    current = next((r for r in rows if r.get('locale') == locale), None) or {'version': 0}
    version = int(current.get('version') or 0)
    existing = {k: current.get(k) for k in desired}
    if all((existing[k] or '') == (desired[k] or '') for k in desired):
        return {'state': 'SAME', 'version': version}
    if version > 0 and any(existing[k] for k in desired) and not overwrite:
        return {'state': 'SKIP_EXISTING', 'version': version}
    fingerprint = json.dumps([target, locale, desired, version], ensure_ascii=False, sort_keys=True)
    request_id = str(uuid.uuid5(NS, fingerprint))
    if not apply:
        return {'state': 'WOULD_WRITE', 'version': version, 'requestId': request_id}
    status, body = c.call('PUT', put_path, body={'requestId': request_id, 'expectedVersion': version, **desired})
    if status == 200 and body.get('code') == 0:
        return {'state': 'WRITTEN', 'from': version, 'to': body['data'].get('version'), 'requestId': request_id}
    if status == 409:
        return {'state': 'CONFLICT', 'http': 409, 'message': body.get('msg') or body.get('message'), 'requestId': request_id}
    return {'state': 'WRITE_FAILED', 'http': status, 'message': body.get('msg') or body.get('message'), 'requestId': request_id}


def do_import(args):
    data = json.load(open(args.file, encoding='utf-8'))
    if data.get('schema') != 'figura-catalog-i18n/1':
        raise SystemExit('unexpected translation file schema')
    locales = [l for l in args.locales.split(',') if l in LOCALES]
    by_sha = {}
    for e in data.get('products', []):
        by_sha.setdefault(e['sourceSha'], e)
    masters = {(m['kind'], m['sourceName']): m for m in data.get('masters', [])}
    c = Client(args.base); c.login()
    report = {'base': urllib.parse.urlparse(args.base).hostname, 'apply': args.apply, 'startedAt': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()), 'products': [], 'masters': []}
    for p in c.pages('/api/admin/products', 50):
        if p.get('status') == 'ARCHIVED':
            continue
        spec = (p.get('specs') or {}).get('specNote')
        sha = source_sha(p['title'], p.get('description'), spec)
        entry = by_sha.get(sha)
        row = {'productId': p['id'], 'title': p['title'], 'sourceSha': sha, 'locales': {}}
        if not entry:
            stale = next((e for e in data.get('products', []) if e.get('sourceTitle') == p['title']), None)
            row['state'] = 'SOURCE_CHANGED' if stale else 'NO_TRANSLATION'
            report['products'].append(row); continue
        if args.require_reviewed and entry.get('review') != 'REVIEWED':
            row['state'] = 'NOT_REVIEWED'; report['products'].append(row); continue
        for loc in locales:
            t = entry.get(loc)
            if not t:
                row['locales'][loc] = {'state': 'NO_TRANSLATION'}; continue
            desired = {'title': t.get('title'), 'description': t.get('description'), 'specNote': t.get('specNote')}
            bad = validate_entry(desired, ('title', 'description', 'specNote'))
            row['locales'][loc] = {'state': 'INVALID', 'problems': bad} if bad else plan_write(
                c, f"/api/admin/products/{p['id']}/translations", f"/api/admin/products/{p['id']}/translations/{loc}", loc, desired, args.overwrite_existing, args.apply, p['id'])
        report['products'].append(row)
    for kind in ('BRAND', 'WORK', 'CATEGORY'):
        for m in c.pages(f'/api/admin/masters/options?kind={kind}', 50):
            entry = masters.get((kind, m['name']))
            row = {'kind': kind, 'masterId': m['id'], 'name': m['name'], 'locales': {}}
            if not entry:
                row['state'] = 'NO_TRANSLATION'; report['masters'].append(row); continue
            for loc in locales:
                name = (entry.get(loc) or {}).get('name')
                if not name:
                    row['locales'][loc] = {'state': 'NO_TRANSLATION'}; continue
                desired = {'name': name}
                bad = validate_entry(desired, ('name',))
                row['locales'][loc] = {'state': 'INVALID', 'problems': bad} if bad else plan_write(
                    c, f"/api/admin/masters/{m['id']}/translations", f"/api/admin/masters/{m['id']}/translations/{loc}", loc, desired, args.overwrite_existing, args.apply, m['id'])
            report['masters'].append(row)
    states = {}
    for group in ('products', 'masters'):
        for row in report[group]:
            for s in [row.get('state')] + [v['state'] for v in row['locales'].values()]:
                if s: states[s] = states.get(s, 0) + 1
    report['summary'] = states
    report['finishedAt'] = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
    if args.report:
        json.dump(report, open(args.report, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(('APPLY' if args.apply else 'DRY-RUN'), json.dumps(states, ensure_ascii=False))
    failed = [s for s in states if s not in OK_STATES]
    return 1 if failed else 0


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest='cmd', required=True)
    e = sub.add_parser('export'); e.add_argument('--base', required=True); e.add_argument('--admin', action='store_true'); e.add_argument('--out', required=True)
    i = sub.add_parser('import'); i.add_argument('--base', required=True); i.add_argument('--file', required=True); i.add_argument('--apply', action='store_true')
    i.add_argument('--report'); i.add_argument('--locales', default='en,ja'); i.add_argument('--overwrite-existing', action='store_true'); i.add_argument('--require-reviewed', action='store_true')
    args = ap.parse_args()
    if args.cmd == 'export':
        export(args); return 0
    return do_import(args)


if __name__ == '__main__':
    sys.exit(main())
