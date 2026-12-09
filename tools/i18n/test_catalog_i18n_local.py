#!/usr/bin/env python3
"""Local-only end-to-end check of tools/catalog_i18n.py against the isolated figura_shop_demo API.

Refuses anything but a loopback API. Resets shop_admin MFA in the isolated demo DB (same as the
browser e2e runners), enrolls a fresh TOTP, creates two synthetic products, then exercises:
dry-run, apply, idempotent re-run, existing staff translation kept, version conflict, source
changed, public locale fallback, and archives the fixtures afterwards.

Usage: python tools/i18n/test_catalog_i18n_local.py   (env from work/demo.env, API on 127.0.0.1:19092)
"""
import base64, hashlib, hmac, json, os, pathlib, struct, subprocess, sys, tempfile, time, uuid
HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))
import catalog_i18n as tool  # noqa: E402

BASE = os.environ.get('FIGURA_TEST_BASE', 'http://127.0.0.1:19092/figura')
assert BASE.startswith(('http://127.0.0.1', 'http://localhost')), 'loopback only'
# Same environment the local API launch config uses (work/test-env.sh sources demo.env, then overrides DB_URL).
_dump = subprocess.run(['bash', '-c', '. work/test-env.sh >/dev/null 2>&1; env -0'], cwd=HERE.parents[1], capture_output=True, check=True).stdout
ENV = dict(item.split('=', 1) for item in _dump.decode('utf-8', 'replace').split(chr(0)) if '=' in item)
assert ENV['DB_URL'].split('?')[0].rsplit('/', 1)[-1] == 'figura_shop_demo' and ENV['DB_URL'].startswith(('jdbc:mysql://127.0.0.1:', 'jdbc:mysql://localhost:')), 'isolated loopback demo DB only'
results = []


def check(name, ok, detail=''):
    results.append(ok); print(('PASS ' if ok else 'FAIL ') + name + (f' - {detail}' if detail else ''))


CONTAINER = os.environ.get('FIGURA_TEST_MYSQL_CONTAINER', 'figura-prodtest-mysql-1')
# The container we will modify must be the one DB_URL points at (same published loopback port).
_port = ENV['DB_URL'].split('//', 1)[1].split('/', 1)[0].rsplit(':', 1)[1]
_mapped = subprocess.run(['docker', 'port', CONTAINER, '3306/tcp'], capture_output=True, text=True, check=True).stdout
assert any(l.strip() in (f'127.0.0.1:{_port}', f'[::1]:{_port}') for l in _mapped.splitlines()), f'{CONTAINER} is not the DB_URL target'
tool.Client(BASE)  # validates the API base before any SQL runs


def sql(q):
    subprocess.run(['docker', 'exec', '-e', 'MYSQL_PWD=' + ENV['MYSQL_ROOT_PASSWORD'], CONTAINER, 'mysql', '-uroot', '--default-character-set=utf8mb4', 'figura_shop_demo', '-e', q], check=True, capture_output=True)


def totp(secret, at=None):
    key = base64.b32decode(secret + '=' * (-len(secret) % 8)); counter = int((at or time.time()) // 30)
    h = hmac.new(key, struct.pack('>Q', counter), hashlib.sha1).digest(); o = h[-1] & 15
    return f"{(struct.unpack('>I', h[o:o + 4])[0] & 0x7fffffff) % 1000000:06d}"


def next_window_code(secret):
    time.sleep(30 - time.time() % 30 + 1)  # the same TOTP window cannot be used twice
    return totp(secret)


# --- fresh MFA for shop_admin in the isolated DB
sql("DELETE b FROM staff_mfa_backup_code b JOIN user u ON u.id=b.user_id WHERE u.username='shop_admin'; DELETE m FROM staff_mfa m JOIN user u ON u.id=m.user_id WHERE u.username='shop_admin';")
c = tool.Client(BASE)
st, body = c.call('POST', '/api/admin/login', form={'username': 'shop_admin', 'password': ENV['DEMO_ADMIN_PASSWORD'], 'deviceId': str(uuid.uuid4())})
token = body['data']['mfaSetupToken']
st, body = c.call('POST', '/api/admin/login/mfa/setup', body={'setupToken': token}); secret = body['data']['secret']
st, body = c.call('POST', '/api/admin/login/mfa/enroll', body={'setupToken': token, 'code': totp(secret)})
c.csrf = None
st, body2 = c.call('POST', '/api/admin/mfa/backup-codes/ack', body={'batchId': body['data']['backupBatchId'], 'downloaded': True, 'confirmed': True})
check('staff MFA enrolled and backup acknowledged', st == 200, str(st))

# --- two synthetic products (archived in finally, history kept)
tag = uuid.uuid4().hex[:6]; products = []
try:
    for i, desc in enumerate(['合成翻譯測試甲：高約 12 公分，附底座。', '合成翻譯測試乙：PVC 1/7 比例。']):
        st, b = c.call('POST', '/api/admin/products', body={'title': f'譯測{i} {tag}', 'brand': 'ELPSY', 'category': '公仔', 'description': desc, 'expectedVersion': 0,
                                                           'skus': [{'code': f'I18N-{tag}-{i}', 'label': '標準款', 'priceTwd': 900, 'enabled': True}]})
        if b.get('data'): products.append(b['data'])
    check('fixtures created', len(products) == 2 and all(p.get('id') for p in products))

    def write_file(review='TEST'):
        entries = [{'sourceSha': tool.source_sha(p['title'], p['description'], None), 'sourceTitle': p['title'], 'review': review,
                    'en': {'title': 'Translation test ' + p['title'][-6:], 'description': 'Synthetic: ' + p['description'], 'specNote': None},
                    'ja': {'title': '翻訳テスト ' + p['title'][-6:], 'description': '合成：' + p['description'], 'specNote': None}} for p in products]
        tf.write_text(json.dumps({'schema': 'figura-catalog-i18n/1', 'products': entries, 'masters': []}, ensure_ascii=False), encoding='utf-8')
    tf = pathlib.Path(tempfile.mkdtemp()) / 't.json'; write_file()
    os.environ['FIGURA_STAFF_USERNAME'] = 'shop_admin'; os.environ['FIGURA_STAFF_PASSWORD'] = ENV['DEMO_ADMIN_PASSWORD']

    def run(*extra):
        os.environ['FIGURA_STAFF_TOTP'] = next_window_code(secret)
        rep = tf.with_suffix('.r.json')
        code = subprocess.run([sys.executable, str(HERE.parent / 'catalog_i18n.py'), 'import', '--base', BASE, '--file', str(tf), '--report', str(rep), '--allow-unmatched', *extra], capture_output=True, text=True)
        r = json.load(open(rep, encoding='utf-8'))
        mine = {row['productId']: row for row in r['products'] if row['productId'] in {p['id'] for p in products}}
        assert len(mine) == 2, 'both fixtures must be in the report'
        return code.returncode, mine, code.stdout + code.stderr, r

    def states(mine, want):
        return all(v.get('locales', {}).get(l, {}).get('state') == want for v in mine.values() for l in ('en', 'ja'))

    rc, mine, out, _ = run()
    check('dry-run plans writes for both locales', rc == 0 and states(mine, 'WOULD_WRITE'), out.strip())
    st, b = c.call('GET', f"/api/admin/products/{products[0]['id']}/translations")
    check('dry-run wrote nothing', len(b['data']) == 2 and all(t['version'] == 0 for t in b['data']))
    rc, mine, out, _ = run('--require-reviewed')
    check('--require-reviewed refuses unreviewed entries', rc == 1 and all(v.get('state') == 'NOT_REVIEWED' for v in mine.values()), out.strip())
    rc, mine, out, _ = run('--apply')
    check('apply writes en/ja and reports the new version', rc == 0 and states(mine, 'WRITTEN') and all(v['locales'][l]['to'] == 1 for v in mine.values() for l in ('en', 'ja')), out.strip())
    rc, mine, out, _ = run('--apply')
    check('re-run is idempotent (SAME)', rc == 0 and states(mine, 'SAME'), out.strip())

    # staff edits en of product 0 and clears ja of product 1 -> both are staff decisions, kept
    st, b = c.call('GET', f"/api/admin/products/{products[0]['id']}/translations"); en = next(t for t in b['data'] if t['locale'] == 'en')
    c.call('PUT', f"/api/admin/products/{products[0]['id']}/translations/en", body={'requestId': str(uuid.uuid4()), 'expectedVersion': en['version'], 'title': 'Staff edited', 'description': en['description'], 'specNote': None})
    st, b = c.call('GET', f"/api/admin/products/{products[1]['id']}/translations"); ja = next(t for t in b['data'] if t['locale'] == 'ja')
    c.call('PUT', f"/api/admin/products/{products[1]['id']}/translations/ja", body={'requestId': str(uuid.uuid4()), 'expectedVersion': ja['version'], 'title': None, 'description': None, 'specNote': None})
    rc, mine, out, _ = run('--apply')
    check('staff edit kept (SKIP_EXISTING)', mine[products[0]['id']]['locales']['en']['state'] == 'SKIP_EXISTING', out.strip())
    check('staff-cleared translation not refilled', mine[products[1]['id']]['locales']['ja']['state'] == 'SKIP_EXISTING', out.strip())

    # API re-checks the Chinese source under the row lock (race between the tool's read and its write)
    st, b = c.call('GET', f"/api/admin/products/{products[0]['id']}/translations"); ja0 = next(t for t in b['data'] if t['locale'] == 'ja')
    st, b = c.call('PUT', f"/api/admin/products/{products[0]['id']}/translations/ja", body={'requestId': str(uuid.uuid4()), 'expectedVersion': ja0['version'], 'title': 'x', 'description': None, 'specNote': None, 'expectedSourceSha256': '0' * 64})
    check('stale expectedSourceSha256 -> 409 SOURCE_CHANGED', st == 409 and b.get('message') == 'SOURCE_CHANGED', f'{st} {b.get("message")}')
    st, b = c.call('PUT', f"/api/admin/products/{products[0]['id']}/translations/ja", body={'requestId': str(uuid.uuid4()), 'expectedVersion': 0, 'title': 'x', 'description': None, 'specNote': None})
    check('stale expectedVersion -> 409', st == 409, str(st))

    # Chinese source changed -> product unmatched, input entry reported, exit 1 without --allow-unmatched
    st, d = c.call('GET', f"/api/admin/products/{products[1]['id']}"); d = d['data']
    c.call('PUT', f"/api/admin/products/{products[1]['id']}", body={'title': d['title'], 'brand': 'ELPSY', 'category': '公仔', 'description': d['description'] + '（已修改）', 'expectedVersion': d['version'],
                                                                   'skus': [{'id': s['id'], 'code': s['code'], 'label': s['label'], 'priceTwd': s['priceTwd'], 'enabled': s['enabled']} for s in d['skus']]})
    os.environ['FIGURA_STAFF_TOTP'] = next_window_code(secret)
    rep = tf.with_suffix('.u.json')
    code = subprocess.run([sys.executable, str(HERE.parent / 'catalog_i18n.py'), 'import', '--base', BASE, '--file', str(tf), '--report', str(rep), '--apply'], capture_output=True, text=True)
    r = json.load(open(rep, encoding='utf-8'))
    unmatched = [u for u in r['unmatched'] if u.get('sourceTitle') == products[1]['title']]
    check('edited source: input reported UNMATCHED_INPUT and exit 1', code.returncode == 1 and len(unmatched) == 1 and unmatched[0]['state'] == 'UNMATCHED_INPUT', code.stdout.strip())
    check('report is complete and marked finished', r.get('finished') is True and 'summary' in r)
    check('bad --locales is refused', subprocess.run([sys.executable, str(HERE.parent / 'catalog_i18n.py'), 'import', '--base', BASE, '--file', str(tf), '--locales', 'EN,jp'], capture_output=True).returncode != 0)

    # public read: publish product 0 and request locale=en / ja
    st, d = c.call('GET', f"/api/admin/products/{products[0]['id']}"); d = d['data']
    c.call('PATCH', f"/api/admin/products/{products[0]['id']}/publication", body={'expectedVersion': d['version'], 'published': True})
    st, en_view = c.call('GET', f"/api/catalog/products/{products[0]['id']}?locale=en")
    st, ja_view = c.call('GET', f"/api/catalog/products/{products[0]['id']}?locale=ja")
    check('public en uses staff-edited title', en_view['data']['title'] == 'Staff edited', en_view['data'].get('title'))
    check('public ja translated title + translatedFields', ja_view['data']['title'].startswith('翻訳テスト') and 'title' in (ja_view['data'].get('translatedFields') or []), str(ja_view['data'].get('translatedFields')))
finally:
    for p in products:
        try:
            st, d = c.call('GET', f"/api/admin/products/{p['id']}")
            if d.get('data', {}).get('status') == 'PUBLISHED':
                c.call('PATCH', f"/api/admin/products/{p['id']}/publication", body={'expectedVersion': d['data']['version'], 'published': False}); st, d = c.call('GET', f"/api/admin/products/{p['id']}")
            c.call('DELETE', f"/api/admin/products/{p['id']}?expectedVersion={d['data']['version']}")
        except Exception as e:
            print('cleanup failed for', p.get('id'), type(e).__name__)
print(f'{sum(results)} passed, {len(results) - sum(results)} failed')
sys.exit(0 if results and all(results) else 1)
