// Simulates visitors browsing auctions: list -> detail -> bid history. Read-only, no login needed.
// Run against a local or staging backend only, never production.
//
//   docker compose -f src/main/docker/monitoring.yml run --rm k6
//   docker compose -f src/main/docker/monitoring.yml run --rm -e VUS=100 k6
import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://localhost:8081';
const VUS = Number(__ENV.VUS || 20);

export const options = {
  stages: [
    { duration: '30s', target: VUS },
    { duration: '1m', target: VUS },
    { duration: '15s', target: 0 },
  ],
  thresholds: {
    http_req_duration: ['p(95)<500'],
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
  },
};

export default function () {
  const list = http.get(`${BASE_URL}/api/auctions?page=0&size=12`, { tags: { name: 'list' } });
  check(list, { 'list: 200': r => r.status === 200 });

  const auctions = list.status === 200 ? list.json('data.content') : [];
  if (auctions.length > 0) {
    const { auctionId } = auctions[Math.floor(Math.random() * auctions.length)];
    const detail = http.get(`${BASE_URL}/api/auctions/${auctionId}`, { tags: { name: 'detail' } });
    check(detail, { 'detail: 200': r => r.status === 200 });
    const bids = http.get(`${BASE_URL}/api/auctions/${auctionId}/public-bids`, { tags: { name: 'public-bids' } });
    check(bids, { 'public-bids: 200': r => r.status === 200 });
  }
  sleep(1);
}
