#!/usr/bin/env node
// Commerce V3 P12: dependency-free load runner (Node 18+ fetch) mirroring scripts/perf/k6-catalog.js,
// for machines without k6. LOCAL / isolated environments only.
//   node scripts/perf/load-catalog.mjs [base=http://127.0.0.1:18080/figura] [concurrency=20] [seconds=40]
const base = process.argv[2] || 'http://127.0.0.1:18080/figura'
const concurrency = Number(process.argv[3] || 20), seconds = Number(process.argv[4] || 40)
if (!/^https?:\/\/(127\.0\.0\.1|localhost)(:\d+)?(\/|$)/.test(base)) { console.error('Refusing to load-test a non-local host:', base); process.exit(2) }

const routes = {
  list: '/api/catalog/products?page=1&pageSize=24',
  listSorted: '/api/catalog/products?page=2&pageSize=24&sort=PRICE_ASC',
  search: '/api/catalog/products?q=figure&page=1&pageSize=24',
  facets: '/api/catalog/facets',
  calendar: '/api/catalog/calendar',
  home: '/api/catalog/home-sections'
}
const stats = new Map()
function record(name, ms, ok) {
  const s = stats.get(name) ?? { times: [], errors: 0 }
  s.times.push(ms); if (!ok) s.errors++; stats.set(name, s)
}
async function hit(name, path) {
  const t = performance.now()
  // Never follow redirects: a 3xx could send load to a non-local host.
  try { const r = await fetch(base + path, { redirect: 'error' }); const body = await r.text(); record(name, performance.now() - t, r.ok); return r.ok ? body : null }
  catch { record(name, performance.now() - t, false); return null }
}
let ids = []
const warm = await hit('warmup', routes.list)
if (warm) ids = JSON.parse(warm).data.items.map(i => i.id)
stats.clear()

const deadline = Date.now() + seconds * 1000
async function worker() {
  const names = Object.keys(routes)
  while (Date.now() < deadline) {
    const name = names[Math.floor(Math.random() * names.length)]
    await hit(name, routes[name])
    if (ids.length) await hit('detail', '/api/catalog/products/' + ids[Math.floor(Math.random() * ids.length)])
  }
}
const started = performance.now()
await Promise.all(Array.from({ length: concurrency }, worker))
const elapsed = (performance.now() - started) / 1000

const pct = (arr, p) => { const s = [...arr].sort((a, b) => a - b); return s[Math.min(s.length - 1, Math.floor(p / 100 * s.length))] }
let total = 0, errors = 0
const rows = [...stats].map(([name, s]) => { total += s.times.length; errors += s.errors
  return { route: name, requests: s.times.length, errors: s.errors, p50_ms: +pct(s.times, 50).toFixed(1), p95_ms: +pct(s.times, 95).toFixed(1), p99_ms: +pct(s.times, 99).toFixed(1), max_ms: +Math.max(...s.times).toFixed(1) } })
console.table(rows)
console.log(JSON.stringify({ base, concurrency, seconds: +elapsed.toFixed(1), total, errors, rps: +(total / elapsed).toFixed(1) }))
