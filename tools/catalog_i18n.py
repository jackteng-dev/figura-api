#!/usr/bin/env python3
"""Catalog translation export / import through Figura's own API (no DB access).

Subcommands
  export   --base URL [--admin] --out source.json
           Public mode reads /api/catalog/products (published products only, no login).
           --admin reads /api/admin/products and master options (drafts included; staff login).
  import   --base URL --file translations.json [--apply] [--report report.json]
           [--locales en,ja] [--overwrite-existing] [--require-reviewed] [--allow-unmatched]
           Dry-run by default. Writes go through PUT /api/admin/.../translations/{locale}.

Matching never relies on database IDs, so one translation file works for the sandbox and
production: a product entry is matched by the SHA-256 of its current Traditional Chinese
title, description and specNote ("sourceSha"); a master entry by kind + exact Chinese name.
Every write also sends that source (expectedSourceSha256 / expectedSourceName) and the API
re-checks it under the row lock, so a Chinese edit made during the run is never translated over.

Safety
  * HTTPS required unless the host is loopback; redirects are refused (no header can leave the origin).
  * Credentials: FIGURA_STAFF_USERNAME, then FIGURA_STAFF_PASSWORD or an interactive prompt;
    TOTP from FIGURA_STAFF_TOTP or a prompt. Never printed or written to the report.
  * Any existing translation row (version > 0, even if staff cleared it) is a staff decision and is
    kept unless --overwrite-existing.
  * expectedVersion comes from a fresh GET; a 409 is reported, never retried with a new version.
  * requestId is a UUIDv5 of target + locale + content + source + expectedVersion: re-running after an
    unknown result replays the same command instead of writing twice. The report is written after
    every target and on failure, including the requestId of any write whose result is UNKNOWN.
Exit code: 0 when every entry ended in an OK state (dry-run included), 1 otherwise.
Input entries that matched nothing on the server are errors (UNMATCHED_INPUT) unless --allow-unmatched.
"""
import argparse, getpass, hashlib, http.cookiejar, json, os, sys, time, urllib.error, urllib.parse, urllib.request, uuid

NS = uuid.UUID('6f1c9a52-3c1e-4f0b-9a55-1c8c2b6c7e10')
LOCALES = ('en', 'ja')
LIMITS = {'title': 120, 'description': 8000, 'specNote': 2000, 'name': 100}
OK_STATES = {'WRITTEN', 'WOULD_WRITE', 'SAME', 'SKIP_EXISTING', 'NO_TRANSLATION'}


def source_sha(title, description, spec_note):
    """Must match CatalogTranslationService.currentSource: compact JSON array, nulls as ''."""
    payload = json.dumps([title or '', description or '', spec_note or ''], ensure_ascii=False, separators=(',', ':'))
    return hashlib.sha256(payload.encode('utf-8')).hexdigest()


def utf16_len(s):
    return len((s or '').encode('utf-16-le')) // 2


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise urllib.error.HTTPError(req.full_url, code, 'redirect refused', headers, fp)


class Unknown(Exception):
    """A write whose outcome is not known (transport failure after sending)."""


class Client:
    def __init__(self, base):
        u = urllib.parse.urlparse(base)
        if u.scheme not in ('http', 'https') or not u.hostname:
            raise SystemExit('base URL must be http(s)://host[:port]')
        if u.scheme == 'http' and u.hostname not in ('127.0.0.1', 'localhost', '::1'):
            raise SystemExit('refusing plain HTTP to a non-loopback host')
        self.base = base.rstrip('/')
        self.jar = http.cookiejar.CookieJar()
        self.http = urllib.request.build_opener(NoRedirect(), urllib.request.HTTPCookieProcessor(self.jar))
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
        # Reads are retried; a write is sent once and a transport failure is surfaced as Unknown.
        attempts = 3 if method == 'GET' else 1
        for attempt in range(attempts):
            try:
                with self.http.open(req, timeout=30) as r:
                    return r.status, json.loads(r.read() or b'{}')
            except urllib.error.HTTPError as e:
                try: payload = json.loads(e.read() or b'{}')
                except ValueError: payload = {}
                return e.code, payload
            except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
                if method != 'GET':
                    raise Unknown(type(e).__name__)
                if attempt == attempts - 1: raise
                time.sleep(2 * (attempt + 1))

    def token(self):
        if not self.csrf:
            status, body = self.call('GET', '/api/auth/csrf')
            if status != 200 or not (body.get('data') or {}).get('token'):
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


def plan_write(c, get_path, put_path, locale, desired, source, overwrite, apply, target):
    status, body = c.call('GET', get_path)
    if status != 200 or body.get('code') != 0:
        return {'state': 'READ_FAILED', 'http': status}
    rows = body['data'] if isinstance(body['data'], list) else []
    current = next((r for r in rows if r.get('locale') == locale), None) or {'version': 0}
    version = int(current.get('version') or 0)
    existing = {k: current.get(k) for k in desired}
    if all((existing[k] or '') == (desired[k] or '') for k in desired):
        return {'state': 'SAME', 'version': version}
    if version > 0 and not overwrite:
        # Any existing row, including one a person cleared on purpose, is a staff decision.
        return {'state': 'SKIP_EXISTING', 'version': version}
    fingerprint = json.dumps([target, locale, desired, source, version], ensure_ascii=False, sort_keys=True)
    request_id = str(uuid.uuid5(NS, fingerprint))
    if not apply:
        return {'state': 'WOULD_WRITE', 'version': version, 'requestId': request_id}
    payload = {'requestId': request_id, 'expectedVersion': version, **desired, **source}
    try:
        status, body = c.call('PUT', put_path, body=payload)
    except Unknown as e:
        return {'state': 'UNKNOWN', 'requestId': request_id, 'expectedVersion': version, 'transport': str(e),
                'retry': 'run the same command again; the same requestId replays instead of writing twice'}
    if status == 200 and body.get('code') == 0:
        after = ((body.get('data') or {}).get('translation') or {}).get('version')
        return {'state': 'WRITTEN', 'from': version, 'to': after, 'requestId': request_id, 'replayed': (body.get('data') or {}).get('replayed')}
    message = body.get('message') or body.get('msg')
    if status == 409 and message == 'SOURCE_CHANGED':
        return {'state': 'SOURCE_CHANGED', 'http': 409, 'requestId': request_id}
    if status == 409:
        return {'state': 'CONFLICT', 'http': 409, 'message': message, 'requestId': request_id}
    return {'state': 'WRITE_FAILED', 'http': status, 'message': message, 'requestId': request_id}


def parse_locales(raw):
    items = [l.strip() for l in raw.split(',')]
    if not items or any(l not in LOCALES for l in items) or len(set(items)) != len(items):
        raise SystemExit(f'--locales must be a comma-separated subset of {",".join(LOCALES)} without repeats')
    return items


def summarize(report):
    states = {}
    for group in ('products', 'masters', 'unmatched'):
        for row in report[group]:
            for s in [row.get('state')] + [v['state'] for v in row.get('locales', {}).values()]:
                if s: states[s] = states.get(s, 0) + 1
    report['summary'] = states
    return states


def do_import(args):
    data = json.load(open(args.file, encoding='utf-8'))
    if data.get('schema') != 'figura-catalog-i18n/1':
        raise SystemExit('unexpected translation file schema')
    locales = parse_locales(args.locales)
    products_in = data.get('products', [])
    masters_in = {(m['kind'], m['sourceName']): m for m in data.get('masters', [])}
    by_sha = {}
    for e in products_in:
        by_sha.setdefault(e['sourceSha'], e)
    matched_products, matched_masters = set(), set()
    report = {'base': urllib.parse.urlparse(args.base).hostname, 'apply': args.apply, 'startedAt': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
              'products': [], 'masters': [], 'unmatched': [], 'finished': False}

    def save():
        if args.report:
            tmp = args.report + '.tmp'
            json.dump(report, open(tmp, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
            os.replace(tmp, args.report)

    def reviewed(entry):
        return not args.require_reviewed or entry.get('review') == 'REVIEWED'

    c = Client(args.base)
    try:
        c.login()
        for p in c.pages('/api/admin/products', 50):
            if p.get('status') == 'ARCHIVED':
                continue
            spec = (p.get('specs') or {}).get('specNote')
            sha = source_sha(p['title'], p.get('description'), spec)
            entry = by_sha.get(sha)
            row = {'productId': p['id'], 'title': p['title'], 'sourceSha': sha, 'locales': {}}
            if not entry:
                row['state'] = 'NO_TRANSLATION'; report['products'].append(row); continue
            matched_products.add(sha)
            if not reviewed(entry):
                row['state'] = 'NOT_REVIEWED'; report['products'].append(row); save(); continue
            for loc in locales:
                t = entry.get(loc)
                if not t:
                    row['locales'][loc] = {'state': 'NO_TRANSLATION'}; continue
                desired = {'title': t.get('title'), 'description': t.get('description'), 'specNote': t.get('specNote')}
                bad = validate_entry(desired, ('title', 'description', 'specNote'))
                row['locales'][loc] = {'state': 'INVALID', 'problems': bad} if bad else plan_write(
                    c, f"/api/admin/products/{p['id']}/translations", f"/api/admin/products/{p['id']}/translations/{loc}", loc, desired,
                    {'expectedSourceSha256': sha}, args.overwrite_existing, args.apply, p['id'])
            report['products'].append(row); save()
        for kind in ('BRAND', 'WORK', 'CATEGORY'):
            for m in c.pages(f'/api/admin/masters/options?kind={kind}', 50):
                entry = masters_in.get((kind, m['name']))
                row = {'kind': kind, 'masterId': m['id'], 'name': m['name'], 'locales': {}}
                if not entry:
                    row['state'] = 'NO_TRANSLATION'; report['masters'].append(row); continue
                matched_masters.add((kind, m['name']))
                if not reviewed(entry):
                    row['state'] = 'NOT_REVIEWED'; report['masters'].append(row); save(); continue
                for loc in locales:
                    name = (entry.get(loc) or {}).get('name')
                    if not name:
                        row['locales'][loc] = {'state': 'NO_TRANSLATION'}; continue
                    desired = {'name': name}
                    bad = validate_entry(desired, ('name',))
                    row['locales'][loc] = {'state': 'INVALID', 'problems': bad} if bad else plan_write(
                        c, f"/api/admin/masters/{m['id']}/translations", f"/api/admin/masters/{m['id']}/translations/{loc}", loc, desired,
                        {'expectedSourceName': m['name']}, args.overwrite_existing, args.apply, m['id'])
                report['masters'].append(row); save()
        # Reconcile from the input side: an entry nothing matched means a renamed/edited source or a wrong file.
        for e in products_in:
            if e['sourceSha'] not in matched_products:
                report['unmatched'].append({'type': 'PRODUCT', 'sourceTitle': e.get('sourceTitle'), 'sourceSha': e['sourceSha'],
                                            'state': 'UNMATCHED_ALLOWED' if args.allow_unmatched else 'UNMATCHED_INPUT'})
        for key in masters_in:
            if key not in matched_masters:
                report['unmatched'].append({'type': 'MASTER', 'kind': key[0], 'sourceName': key[1],
                                            'state': 'UNMATCHED_ALLOWED' if args.allow_unmatched else 'UNMATCHED_INPUT'})
        report['finished'] = True
    except BaseException as e:
        report['abortedBy'] = type(e).__name__
        raise
    finally:
        states = summarize(report)
        report['finishedAt'] = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
        save()
    print(('APPLY' if args.apply else 'DRY-RUN'), json.dumps(states, ensure_ascii=False))
    failed = [s for s in states if s not in OK_STATES | {'UNMATCHED_ALLOWED'}]
    return 1 if failed or not report['finished'] else 0


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest='cmd', required=True)
    e = sub.add_parser('export'); e.add_argument('--base', required=True); e.add_argument('--admin', action='store_true'); e.add_argument('--out', required=True)
    i = sub.add_parser('import'); i.add_argument('--base', required=True); i.add_argument('--file', required=True); i.add_argument('--apply', action='store_true')
    i.add_argument('--report'); i.add_argument('--locales', default='en,ja'); i.add_argument('--overwrite-existing', action='store_true')
    i.add_argument('--require-reviewed', action='store_true'); i.add_argument('--allow-unmatched', action='store_true')
    args = ap.parse_args()
    if args.cmd == 'export':
        export(args); return 0
    return do_import(args)


if __name__ == '__main__':
    sys.exit(main())
