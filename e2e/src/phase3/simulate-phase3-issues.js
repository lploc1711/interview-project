const axios = require('axios');
const crypto = require('crypto');
const { getAccessToken, getAdminAccessToken } = require('../utils/auth');

const ORDER_API_URL = process.env.ORDER_API_URL || 'http://localhost:8081';
const FULFILLMENT_API_URL = process.env.FULFILLMENT_API_URL || 'http://localhost:8082';
const STEP = (process.argv[2] || 'all').toLowerCase();

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

const CHECKOUT_PAYLOAD = {
  productType: 'HEALTH',
  coverageAmount: 50000,
  applicantAge: 32,
  promoCode: 'DISCOVER20'
};

async function runIssue1(orderClient) {
  console.log('=== ISSUE 1: Duplicate Checkout Clicks (Idempotency-Key Verification) ===');
  const sharedIdempotencyKey = `idem-phase3-${crypto.randomUUID()}`;

  const responses = [];
  for (let i = 1; i <= 3; i++) {
    const res = await orderClient.post('/api/v1/checkout', CHECKOUT_PAYLOAD, {
      headers: {
        'Idempotency-Key': sharedIdempotencyKey,
        'X-Correlation-Id': crypto.randomUUID()
      }
    });
    responses.push({
      attempt: i,
      status: res.status,
      policyId: res.data?.policyId,
      totalPremium: res.data?.totalPremium
    });
  }

  // 4th attempt: reuse SAME Idempotency-Key with a DIFFERENT payload -> expect HTTP 422
  const tamperedRes = await orderClient.post(
    '/api/v1/checkout',
    { ...CHECKOUT_PAYLOAD, coverageAmount: 90000 },
    {
      headers: {
        'Idempotency-Key': sharedIdempotencyKey,
        'X-Correlation-Id': crypto.randomUUID()
      }
    }
  );

  const dbPayments = await orderClient.get(`/api/v1/lab/phase3/payments?idempotencyKey=${sharedIdempotencyKey}`);
  const uniquePolicyIds = new Set(responses.map((r) => r.policyId).filter(Boolean));

  console.log('3 retries with SAME Idempotency-Key & SAME payload:', responses);
  console.log('4th retry with SAME Idempotency-Key & DIFFERENT payload:', {
    status: tamperedRes.status,
    code: tamperedRes.data?.code,
    message: tamperedRes.data?.message
  });
  console.log('PostgreSQL orders.payments result:', dbPayments.data);

  if (dbPayments.data.paymentCountInDb === 1 && uniquePolicyIds.size === 1 && tamperedRes.status === 422) {
    console.log(
      `\n[FIXED!] Idempotency-Key returned the exact same policyId (${[...uniquePolicyIds][0]}) on all 3 retries, charged 1x ($${dbPayments.data.totalChargedAmount}), and rejected payload tampering with HTTP 422!`
    );
    console.log(
      `Inspect in Postgres:\n  SELECT user_id, idempotency_key, status, http_status, request_hash FROM orders.idempotency_keys WHERE idempotency_key = '${sharedIdempotencyKey}';\n`
    );
  } else if (dbPayments.data.paymentCountInDb > 1) {
    console.log(
      `\n[ISSUE REPRODUCED] TRIPLE CHARGE! Customer was charged ${dbPayments.data.paymentCountInDb}x ($${dbPayments.data.totalChargedAmount}) for ONE Idempotency-Key!`
    );
  }
}

async function runIssue2(orderClient, fulfillmentClient) {
  console.log('=== ISSUE 2: RabbitMQ Outage Recovery (Transactional Outbox + SKIP LOCKED Verification) ===');
  await orderClient.post('/api/v1/lab/phase3/chaos/broker-failure?enabled=true');
  const outboxKey = `idem-outbox-${crypto.randomUUID()}`;
  const checkoutRes = await orderClient.post('/api/v1/checkout', CHECKOUT_PAYLOAD, {
    headers: {
      'Idempotency-Key': outboxKey,
      'X-Correlation-Id': crypto.randomUUID()
    }
  });

  const policyId = checkoutRes.data?.policyId;
  // Wait while RabbitMQ is STILL simulated down -> outbox row must remain NEW and retry
  await sleep(900);
  const outboxDuringOutage = policyId
    ? await orderClient.get(`/api/v1/lab/phase3/outbox?policyId=${policyId}`)
    : { data: { outboxCount: 0, events: [] } };
  const fulfillmentDuringOutage = policyId
    ? await fulfillmentClient.get(`/api/v1/fulfillment/records?policyId=${policyId}`)
    : { data: { recordCount: 0 } };

  console.log('1) While RabbitMQ is DOWN:', {
    checkoutHttpStatus: checkoutRes.status,
    policyId,
    outboxEvent: outboxDuringOutage.data.events?.[0],
    fulfilledWhileDown: fulfillmentDuringOutage.data.recordCount
  });

  // Now RabbitMQ recovers -> OutboxPoller should automatically publish within ~500ms!
  await orderClient.post('/api/v1/lab/phase3/chaos/broker-failure?enabled=false');
  await sleep(1400);

  const outboxAfterRecovery = policyId
    ? await orderClient.get(`/api/v1/lab/phase3/outbox?policyId=${policyId}`)
    : { data: { outboxCount: 0, events: [] } };
  const fulfillmentAfterRecovery = policyId
    ? await fulfillmentClient.get(`/api/v1/fulfillment/records?policyId=${policyId}`)
    : { data: { recordCount: 0 } };

  console.log('2) After RabbitMQ RECOVERS:', {
    outboxEvent: outboxAfterRecovery.data.events?.[0],
    fulfilledAfterRecovery: fulfillmentAfterRecovery.data.recordCount
  });

  const finalStatus = outboxAfterRecovery.data.events?.[0]?.status;
  if (checkoutRes.status === 202 && finalStatus === 'PUBLISHED' && fulfillmentAfterRecovery.data.recordCount === 1) {
    console.log('\n[FIXED!] Zero lost events! Checkout committed atomically to orders.outbox_events (NEW), retried during the outage, and delivered to Fulfillment automatically after recovery!');
    console.log(`Inspect in Postgres:\n  SELECT event_id, aggregate_id, status, retry_count, published_at FROM orders.outbox_events WHERE aggregate_id = '${policyId}';\n`);
  }
}

async function runIssue3a(orderClient, fulfillmentClient) {
  console.log('=== ISSUE 3A: Duplicate Event Delivery (Idempotent Inbox Verification) ===');
  await fulfillmentClient.post('/api/v1/fulfillment/stats/reset');
  const dupPub = await orderClient.post('/api/v1/lab/phase3/publish-duplicate');
  await sleep(800);
  const dupRecords = await fulfillmentClient.get(`/api/v1/fulfillment/records?eventId=${dupPub.data.eventId}`);
  const stats = await fulfillmentClient.get('/api/v1/fulfillment/stats');
  console.log({
    publishedEventId: dupPub.data.eventId,
    publishedCopies: dupPub.data.publishedCount,
    fulfillmentRowsInserted: dupRecords.data.recordCount,
    inboxRecorded: dupRecords.data.inboxRecorded,
    duplicateSkippedCount: stats.data.duplicateSkippedCount
  });
  if (dupRecords.data.recordCount === 1 && dupRecords.data.inboxRecorded === true) {
    console.log('\n[FIXED!] Idempotent Inbox (ON CONFLICT DO NOTHING) deduplicated the duplicate delivery -> exactly 1 fulfillment record created!');
    console.log(`Inspect in Postgres:\n  SELECT * FROM fulfillment.inbox_events WHERE event_id = '${dupPub.data.eventId}';\n`);
  } else if (dupRecords.data.recordCount > 1) {
    console.log(`\n[ISSUE REPRODUCED] NO INBOX DEDUPLICATION! 1 eventId caused ${dupRecords.data.recordCount} rows in fulfillment.fulfillment_records!\n`);
  }
}

async function runIssue3b(orderClient, fulfillmentClient, adminFulfillmentClient) {
  console.log('=== ISSUE 3B: Flaky Gateway -> 3x Exponential Retry -> DLX/DLQ -> Admin Replay ===');
  await fulfillmentClient.post('/api/v1/fulfillment/stats/reset');
  await fulfillmentClient.post('/api/v1/internal/chaos/flaky-gateway?enabled=true&failureRate=1.0');

  const flakyKey = `idem-dlq-${crypto.randomUUID()}`;
  const flakyCheckout = await orderClient.post('/api/v1/checkout', CHECKOUT_PAYLOAD, {
    headers: { 'Idempotency-Key': flakyKey, 'X-Correlation-Id': crypto.randomUUID() }
  });
  const policyId = flakyCheckout.data?.policyId;

  // Wait for Outbox poller (500ms) + 3 AMQP retry attempts (0ms + 400ms + 800ms) -> DLQ
  await sleep(3000);

  const dlqBeforeReplay = await adminFulfillmentClient.get('/api/v1/admin/dlq/stats');
  const fulfillmentBeforeReplay = await fulfillmentClient.get(`/api/v1/fulfillment/records?policyId=${policyId}`);
  const statsAfterRetries = await fulfillmentClient.get('/api/v1/fulfillment/stats');

  console.log('1) After 3 failed retry attempts (gateway DOWN):', {
    policyId,
    failedAttemptsLogged: statsAfterRetries.data.failedAndLostCount,
    fulfillmentRowsBeforeReplay: fulfillmentBeforeReplay.data.recordCount,
    dlqStats: dlqBeforeReplay.data
  });

  // Disable chaos & replay DLQ via ADMIN endpoint
  await fulfillmentClient.post('/api/v1/internal/chaos/flaky-gateway?enabled=false&failureRate=0.0');
  const replayRes = await adminFulfillmentClient.post('/api/v1/admin/dlq/replay?maxMessages=20');
  await sleep(1000);

  const dlqAfterReplay = await adminFulfillmentClient.get('/api/v1/admin/dlq/stats');
  const fulfillmentAfterReplay = await fulfillmentClient.get(`/api/v1/fulfillment/records?policyId=${policyId}`);

  console.log('2) After gateway RECOVERS & Admin DLQ Replay:', {
    replayResponse: replayRes.data,
    dlqAfterReplay: dlqAfterReplay.data,
    fulfillmentRowsAfterReplay: fulfillmentAfterReplay.data.recordCount
  });

  if (
    statsAfterRetries.data.failedAndLostCount >= 3 &&
    dlqBeforeReplay.data.messageCount >= 1 &&
    fulfillmentAfterReplay.data.recordCount === 1
  ) {
    console.log('\n[FIXED!] Spring AMQP retried 3x, routed safely to fulfillment.payment.dlq (inbox rolled back!), and Admin Replay recovered the policy!\n');
  }
}

async function runIssue4(orderClient, fulfillmentClient) {
  console.log('=== ISSUE 4: Backward-Compatible Event Versioning (v2 Event Consumed Safely) ===');
  await fulfillmentClient.post('/api/v1/fulfillment/stats/reset');
  const v2Pub = await orderClient.post('/api/v1/lab/phase3/publish-v2');
  await sleep(800);
  const v2Records = await fulfillmentClient.get(`/api/v1/fulfillment/records?eventId=${v2Pub.data.eventId}`);
  const v2Stats = await fulfillmentClient.get('/api/v1/fulfillment/stats');
  const saved = v2Records.data.records?.[0];

  console.log({
    publishedV2EventId: v2Pub.data.eventId,
    fulfillmentRowsInserted: v2Records.data.recordCount,
    deserializationErrorCount: v2Stats.data.deserializationErrorCount,
    savedSchemaVersion: saved?.schemaVersion,
    savedCurrencyRate: saved?.currencyRate,
    savedSettlementCurrency: saved?.settlementCurrency
  });
  if (v2Records.data.recordCount === 1 && v2Stats.data.deserializationErrorCount === 0 && saved?.settlementCurrency === 'EUR') {
    console.log('\n[FIXED!] PaymentEventUpcaster parsed v2 (currencyRate=0.92, settlementCurrency=EUR) cleanly while keeping v1 backward compatibility!\n');
  }
}

async function run() {
  const token = await getAccessToken();
  const adminToken = await getAdminAccessToken();
  const orderClient = axios.create({
    baseURL: ORDER_API_URL,
    headers: { Authorization: `Bearer ${token}` },
    validateStatus: () => true
  });
  const fulfillmentClient = axios.create({
    baseURL: FULFILLMENT_API_URL,
    headers: { Authorization: `Bearer ${token}` },
    validateStatus: () => true
  });
  const adminFulfillmentClient = axios.create({
    baseURL: FULFILLMENT_API_URL,
    headers: { Authorization: `Bearer ${adminToken}` },
    validateStatus: () => true
  });

  await orderClient.post('/api/v1/lab/phase3/chaos/broker-failure?enabled=false');
  await fulfillmentClient.post('/api/v1/internal/chaos/flaky-gateway?enabled=false&failureRate=0.0');

  if (STEP === '1') {
    await runIssue1(orderClient);
  } else if (STEP === '2') {
    await runIssue2(orderClient, fulfillmentClient);
  } else if (STEP === '3a') {
    await runIssue3a(orderClient, fulfillmentClient);
  } else if (STEP === '3b') {
    await runIssue3b(orderClient, fulfillmentClient, adminFulfillmentClient);
  } else if (STEP === '4') {
    await runIssue4(orderClient, fulfillmentClient);
  } else if (STEP === 'all') {
    await runIssue1(orderClient);
    await runIssue2(orderClient, fulfillmentClient);
    await runIssue3a(orderClient, fulfillmentClient);
    await runIssue3b(orderClient, fulfillmentClient, adminFulfillmentClient);
    await runIssue4(orderClient, fulfillmentClient);
  } else {
    console.error(`Unknown step '${STEP}'. Use one of: 1, 2, 3a, 3b, 4, all`);
    process.exit(1);
  }
}

run().catch((err) => {
  console.error('Phase 3 E2E script failed:', err.response?.status || err.code, err.response?.data || err.message);
  process.exit(1);
});
