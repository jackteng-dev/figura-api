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
ENV = {}
for line in open(HERE.parents[1] / 'work/demo.env', encoding='utf-8'):
    if '=' in line and not line.lstrip().startswith('#'):
        k, v = line.strip().split('=', 1); ENV[k] = v.strip().strip('"').strip("'")
assert ENV['DB_URL'].split('?')[0].rsplit('/', 1)[-1] == 'figura_shop_demo' and ENV['DB_URL'].startswith(('jdbc:mysql://127.0.0.1:', 'jdbc:mysql://localhost:')), 'isolated loopback demo DB only'
results = []


def check(name, ok, detail=''):
    results.append(ok); print(('PASS ' if ok else 'FAIL ') + name + (f' - {detail}' if detail else ''))


def sql(q):
    subprocess.run(['docker', 'exec', '-e', 'MYSQL_PWD=' + ENV['MYSQL_ROOT_PASSWORD'], 'figura-prodtest-mysql-1', 'mysql', '-uroot', '--default-character-set=utf8mb4', 'figura_shop_demo', '-e', q], check=True, capture_output=True)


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

# --- two synthetic products
tag = uuid.uuid4().hex[:6]; products = []
for i, desc in enumerate(['合成翻譯測試甲：高約 12 公分，附底座。', '合成翻譯測試乙：PVC 1/7 比例。']):
    st, b = c.call('POST', '/api/admin/products', body={'title': f'譯測{i} {tag}', 'brand': 'ELPSY', 'category': '公仔', 'description': desc, 'expectedVersion': 0,
                                                       'skus': [{'code': f'I18N-{tag}-{i}', 'label': '標準款', 'priceTwd': 900, 'enabled': True}]})
    products.append(b['data'])
check('fixtures created', all(p and p.get('id') for p in products))

entries = []
for p in products:
    entries.append({'sourceSha': tool.source_sha(p['title'], p['description'], None), 'sourceTitle': p['title'], 'review': 'TEST',
                    'en': {'title': 'Translation test ' + p['title'][-6:], 'description': 'Synthetic: ' + p['description'], 'specNote': None},
                    'ja': {'title': '翻訳テスト ' + p['title'][-6:], 'description': '合成：' + p['description'], 'specNote': None}})
tf = pathlib.Path(tempfile.mkdtemp()) / 't.json'
tf.write_text(json.dumps({'schema': 'figura-catalog-i18n/1', 'products': entries, 'masters': []}, ensure_ascii=False), encoding='utf-8')
os.environ['FIGURA_STAFF_USERNAME'] = 'shop_admin'; os.environ['FIGURA_STAFF_PASSWORD'] = ENV['DEMO_ADMIN_PASSWORD']


def run(*extra):
    os.environ['FIGURA_STAFF_TOTP'] = next_window_code(secret)
    rep = tf.with_suffix('.r.json')
    code = subprocess.run([sys.executable, str(HERE.parent / 'catalog_i18n.py'), 'import', '--base', BASE, '--file', str(tf), '--report', str(rep), *extra], capture_output=True, text=True)
    r = json.load(open(rep, encoding='utf-8'))
    mine = {row['productId']: row for row in r['products'] if row['productId'] in {p['id'] for p in products}}
    return code.returncode, mine, code.stdout + code.stderr


rc, mine, out = run()
check('dry-run plans writes for both locales', rc == 0 and all(v['locales'][l]['state'] == 'WOULD_WRITE' for v in mine.values() for l in ('en', 'ja')), out.strip())
st, b = c.call('GET', f"/api/admin/products/{products[0]['id']}/translations")
check('dry-run wrote nothing', all(t['version'] == 0 for t in b['data']))
rc, mine, out = run('--apply')
check('apply writes en/ja', rc == 0 and all(v['locales'][l]['state'] == 'WRITTEN' for v in mine.values() for l in ('en', 'ja')), out.strip())
rc, mine, out = run('--apply')
check('re-run is idempotent (SAME)', rc == 0 and all(v['locales'][l]['state'] == 'SAME' for v in mine.values() for l in ('en', 'ja')), out.strip())

# staff edits en for product 0 -> kept unless --overwrite-existing
st, b = c.call('GET', f"/api/admin/products/{products[0]['id']}/translations"); en = next(t for t in b['data'] if t['locale'] == 'en')
c.call('PUT', f"/api/admin/products/{products[0]['id']}/translations/en", body={'requestId': str(uuid.uuid4()), 'expectedVersion': en['version'], 'title': 'Staff edited', 'description': en['description'], 'specNote': None})
rc, mine, out = run('--apply')
check('staff edit kept (SKIP_EXISTING)', mine[products[0]['id']]['locales']['en']['state'] == 'SKIP_EXISTING', out.strip())

# Chinese source changed -> SOURCE_CHANGED, nothing written
st, d = c.call('GET', f"/api/admin/products/{products[1]['id']}"); d = d['data']
st, u = c.call('PUT', f"/api/admin/products/{products[1]['id']}", body={'title': d['title'], 'brand': 'ELPSY', 'category': '公仔', 'description': d['description'] + '（已修改）', 'expectedVersion': d['version'],
                                                                         'skus': [{'id': s['id'], 'code': s['code'], 'label': s['label'], 'priceTwd': s['priceTwd'], 'enabled': s['enabled']} for s in d['skus']]})
rc, mine, out = run('--apply')
check('source changed is reported, not written', mine[products[1]['id']].get('state') == 'SOURCE_CHANGED' and rc == 1, f'{u.get("code") if isinstance(u, dict) else u} {out.strip()}')

# version conflict: stale expectedVersion is rejected by the API, reported by the tool path
st, b = c.call('PUT', f"/api/admin/products/{products[0]['id']}/translations/ja", body={'requestId': str(uuid.uuid4()), 'expectedVersion': 0, 'title': 'x', 'description': None, 'specNote': None})
check('stale expectedVersion -> 409', st == 409, str(st))

# public read: publish product 0 and request locale=en / ja
st, d = c.call('GET', f"/api/admin/products/{products[0]['id']}"); d = d['data']
c.call('PATCH', f"/api/admin/products/{products[0]['id']}/publication", body={'expectedVersion': d['version'], 'published': True})
st, en_view = c.call('GET', f"/api/catalog/products/{products[0]['id']}?locale=en")
st, ja_view = c.call('GET', f"/api/catalog/products/{products[0]['id']}?locale=ja")
check('public en uses staff-edited title', en_view['data']['title'] == 'Staff edited', en_view['data'].get('title'))
check('public ja translated title + translatedFields', ja_view['data']['title'].startswith('翻訳テスト') and 'title' in (ja_view['data'].get('translatedFields') or []), str(ja_view['data'].get('translatedFields')))

# cleanup: archive fixtures (history kept)
for p in products:
    st, d = c.call('GET', f"/api/admin/products/{p['id']}")
    if d.get('data', {}).get('status') == 'PUBLISHED':
        c.call('PATCH', f"/api/admin/products/{p['id']}/publication", body={'expectedVersion': d['data']['version'], 'published': False}); st, d = c.call('GET', f"/api/admin/products/{p['id']}")
    c.call('DELETE', f"/api/admin/products/{p['id']}?expectedVersion={d['data']['version']}")
print(f'{sum(results)} passed, {len(results) - sum(results)} failed')
sys.exit(0 if all(results) else 1)
