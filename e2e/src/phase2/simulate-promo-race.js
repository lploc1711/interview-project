const axios = require('axios');
const crypto = require('crypto');
const { getAccessToken } = require('../utils/auth');

const API_BASE_URL = process.env.API_BASE_URL || 'http://localhost:8081';
const PROMO_CODE = process.env.PROMO_CODE || 'DISCOVER20';
const INITIAL_QUOTA = Number(process.env.INITIAL_QUOTA || 5);
const CONCURRENT_USERS = Number(process.env.CONCURRENT_USERS || 20);

async function run() {
  console.log('=== InsurPay E2E: Simulating Promo Quota Lost Update (Race Condition) ===');
  console.log(`Target: ${API_BASE_URL}/api/v1/promos/${PROMO_CODE}/claim`);
  console.log(`Config: initialQuota=${INITIAL_QUOTA}, concurrentRequests=${CONCURRENT_USERS}\n`);

  const token = await getAccessToken();
  const client = axios.create({
    baseURL: API_BASE_URL,
    headers: {
      Authorization: `Bearer ${token}`
    },
    validateStatus: () => true // inspect every HTTP status without throwing
  });

  // 1. Reset promo quota to INITIAL_QUOTA (5)
  const resetRes = await client.post(`/api/v1/promos/${PROMO_CODE}/reset?quota=${INITIAL_QUOTA}`);
  if (resetRes.status !== 200) {
    console.error('Failed to reset promo quota:', resetRes.status, resetRes.data);
    process.exit(1);
  }
  console.log(`[1] Reset ${PROMO_CODE} remaining_quota -> ${resetRes.data.remainingQuota}`);

  // 2. Fire 20 real concurrent HTTP POST requests at the exact same time
  console.log(`[2] Firing ${CONCURRENT_USERS} concurrent HTTP POST requests via Promise.all...\n`);
  const start = Date.now();

  const requests = Array.from({ length: CONCURRENT_USERS }, (_, idx) => {
    const reqNo = idx + 1;
    const correlationId = crypto.randomUUID();
    return client
      .post(
        `/api/v1/promos/${PROMO_CODE}/claim`,
        {},
        { headers: { 'X-Correlation-Id': correlationId } }
      )
      .then((res) => ({
        reqNo,
        status: res.status,
        remainingAfterSave: res.data?.remainingQuotaAfterSave,
        code: res.data?.code,
        thread: res.data?.handledByThread,
        error: res.status !== 200 ? res.data?.message || res.data : null
      }));
  });

  const results = await Promise.all(requests);
  const elapsedMs = Date.now() - start;

  // 3. Check final remaining_quota persisted in PostgreSQL
  const finalRes = await client.get(`/api/v1/promos/${PROMO_CODE}`);
  const finalRemainingInDb = finalRes.data?.remainingQuota;

  const succeeded = results.filter((r) => r.status === 200);
  const exhausted = results.filter((r) => r.status === 409);
  const otherErrors = results.filter((r) => r.status !== 200 && r.status !== 409);

  for (const r of results) {
    if (r.status === 200) {
      console.log(
        `  Req #${String(r.reqNo).padStart(2, '0')} -> HTTP 200 OK   | remainingAfterSave=${r.remainingAfterSave} | thread=${r.thread}`
      );
    } else {
      console.log(
        `  Req #${String(r.reqNo).padStart(2, '0')} -> HTTP ${r.status}      | ${r.error}`
      );
    }
  }

  const oversoldBy = Math.max(0, succeeded.length - INITIAL_QUOTA);

  console.log('\n=== SUMMARY ===');
  console.log(`Initial Quota:            ${INITIAL_QUOTA}`);
  console.log(`Concurrent HTTP Requests: ${CONCURRENT_USERS}`);
  console.log(`Succeeded (HTTP 200):     ${succeeded.length}   (expected <= ${INITIAL_QUOTA})`);
  console.log(`Rejected (HTTP 409):      ${exhausted.length}   (expected ${CONCURRENT_USERS - INITIAL_QUOTA})`);
  console.log(`Other Errors:             ${otherErrors.length}`);
  console.log(`Final DB remaining_quota: ${finalRemainingInDb}   (expected 0)`);
  console.log(`Oversold By:              ${oversoldBy}`);
  console.log(`Elapsed:                  ${elapsedMs} ms`);

  if (oversoldBy > 0) {
    console.log(
      `\n[ISSUE REPRODUCED] LOST UPDATE! ${succeeded.length} requests succeeded for only ${INITIAL_QUOTA} quotas (oversold by ${oversoldBy}).`
    );
    console.log('Notice multiple requests saved the exact same remainingAfterSave value because @Version optimistic locking is missing!');
  } else {
    console.log('\n[OK] Zero overselling! Optimistic locking prevented Lost Updates.');
  }
}

run().catch((err) => {
  console.error('E2E script failed:', err.response?.status || err.code, err.response?.data || err.message);
  process.exit(1);
});
