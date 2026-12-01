// Commerce V3 P12 load test (k6). LOCAL / isolated environments only — never point this at production.
//   k6 run -e BASE=http://127.0.0.1:18080/figura scripts/perf/k6-catalog.js
// Public, read-only endpoints; no login, no writes.
import http from 'k6/http'
import { check, sleep } from 'k6'

const BASE = __ENV.BASE || 'http://127.0.0.1:18080/figura'
if (!/^https?:\/\/(127\.0\.0\.1|localhost)(:\d+)?\//.test(BASE + '/')) throw new Error('Refusing to load-test a non-local host: ' + BASE)

export const options = {
  // Never follow redirects: a 3xx could send load to a non-local host (3xx counts as a failed check).
  maxRedirects: 0,
  scenarios: {
    browse: { executor: 'ramping-vus', startVUs: 1, stages: [{ duration: '20s', target: 20 }, { duration: '40s', target: 20 }, { duration: '10s', target: 0 }] }
  },
  thresholds: { http_req_failed: ['rate<0.01'], http_req_duration: ['p(95)<800'] }
}

const pages = ['/api/catalog/products?page=1&pageSize=24', '/api/catalog/products?page=2&pageSize=24&sort=PRICE_ASC',
  '/api/catalog/products?q=figure&page=1&pageSize=24', '/api/catalog/facets', '/api/catalog/calendar', '/api/catalog/home-sections']

export default function () {
  const list = http.get(BASE + pages[Math.floor(Math.random() * pages.length)], { tags: { name: 'catalog' } })
  check(list, { 'status 200': r => r.status === 200 })
  const first = http.get(BASE + '/api/catalog/products?page=1&pageSize=24', { tags: { name: 'list' } })
  const items = first.status === 200 ? first.json('data.items') : []
  if (items && items.length) {
    const id = items[Math.floor(Math.random() * items.length)].id
    check(http.get(BASE + '/api/catalog/products/' + id, { tags: { name: 'detail' } }), { 'detail 200': r => r.status === 200 })
  }
  sleep(0.5)
}
