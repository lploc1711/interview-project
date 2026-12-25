const axios = require('axios');
const { getAccessToken } = require('../utils/auth');

const API_BASE_URL = process.env.API_BASE_URL || 'http://localhost:8081';

async function run() {
  const token = await getAccessToken();
  const client = axios.create({
    baseURL: API_BASE_URL,
    headers: { Authorization: `Bearer ${token}` },
    validateStatus: () => true
  });

  console.log('=== 1. PDF Thread Pool Burst (CallerRunsPolicy -> 0 dropped) ===');
  const pdfBurst = await client.post('/api/v1/lab/pdf-burst?tasks=10');
  console.log(JSON.stringify(pdfBurst.data, null, 2));

  console.log('\n=== 2. SQL EXPLAIN (ANALYZE, BUFFERS) on orders.policies ===');
  const explain = await client.get('/api/v1/lab/policies/explain?userId=user-042&status=ISSUED&days=30');
  console.log(JSON.stringify(explain.data, null, 2));

  console.log('\n=== 3. Product Catalog Cold-Cache Stampede Test (15 concurrent HTTP GET /api/v1/products) ===');
  await client.post('/api/v1/lab/catalog-cache/evict');
  const start = Date.now();
  const responses = await Promise.all(
    Array.from({ length: 15 }, () => client.get('/api/v1/products'))
  );
  const elapsedMs = Date.now() - start;
  const counter = await client.get('/api/v1/lab/catalog-counter');

  const cacheBreakdown = {};
  for (const res of responses) {
    const status = res.headers['x-cache'] || 'NONE';
    cacheBreakdown[status] = (cacheBreakdown[status] || 0) + 1;
  }

  // Follow-up warm request to confirm steady-state Redis HIT
  const warmStart = Date.now();
  const warmRes = await client.get('/api/v1/products');
  const warmElapsedMs = Date.now() - warmStart;

  console.log({
    concurrentHttpRequests: responses.length,
    allHttp200: responses.every((r) => r.status === 200),
    cacheHeaderBreakdown: cacheBreakdown,
    dbQueriesExecuted: counter.data?.dbQueriesExecuted,
    expectedWithRedisCacheMutex: 1,
    coldBurstElapsedMs: elapsedMs,
    warmFollowUpXCache: warmRes.headers['x-cache'],
    warmFollowUpElapsedMs: warmElapsedMs
  });
}

run().catch((err) => {
  console.error('E2E script failed:', err.response?.status || err.code, err.response?.data || err.message);
  process.exit(1);
});
