// TripPulse load test (k6).
//
//   docker compose --profile loadtest run --rm k6
//
// Two kinds of traffic at once, for DURATION (default 2 minutes):
//
//   feeds   FEED_RATE flight-status webhooks per second (default 25) for flights nobody booked.
//           About 10 % are exact re-sends, as real feeds do. Load on the ingestion edge, Kafka and
//           the impact engine, without starting sagas.
//   waves   every WAVE_GAP seconds (default 20), one real delay on a flight that ~1/8 of the seeded
//           bookings use. Each wave makes the impact engine flag over a hundred bookings at once
//           and the orchestrator run a saga for each: the storm the system is built for.
//
// setup() signs in, seeds BOOKINGS bookings (default 1000) and gives every supplier SUPPLIER_LATENCY_MS
// of latency (default 40 ms: a real supplier API is not instant). teardown() waits for the sagas
// to finish, reads the end-to-end numbers from Prometheus and checks them against the targets:
//
//   p95 decision latency < 2 s      disruption ingested -> rebooking decided, measured by the
//                                   orchestrator for every saga, read from its histogram
//   >= 95 % of decisions within 2 s the SLO itself
//   feed p95 < 200 ms, < 1 % errors the ingestion edge
//
// Run it against a fresh stack (docker compose down -v; docker compose up -d): the waves delay the
// demo flights, and a flight that is already delayed is not news, so a second run on the same
// data starts no sagas (the test then fails with a message saying so).
//
// The defaults fit a laptop running the whole stack (Docker with 3.5 GB). Start the stack with
// TRACING_SAMPLING_PROBABILITY=0.1 so tracing does not cost more than the storm, and scale up with
// -e BOOKINGS=... -e FEED_RATE=... on a bigger machine.
import http from 'k6/http';
import exec from 'k6/execution';
import { check, sleep, fail } from 'k6';
import { Counter, Gauge } from 'k6/metrics';

const env = (name, fallback) => __ENV[name] || fallback;
const INGESTION = env('INGESTION_URL', 'http://localhost:18101');
const DASHBOARD = env('DASHBOARD_URL', 'http://localhost:18106');
const SUPPLIERS = env('SUPPLIERS_URL', 'http://localhost:18104');
const PROMETHEUS = env('PROMETHEUS_URL', 'http://localhost:19090');
const ADMIN_PASSWORD = env('ADMIN_PASSWORD', 'admin-demo-pass');
const DURATION = env('DURATION', '2m');
const FEED_RATE = parseInt(env('FEED_RATE', '25'), 10);
const DUPLICATE_SHARE = parseFloat(env('DUPLICATE_SHARE', '0.1'));
const WAVE_GAP = parseInt(env('WAVE_GAP', '20'), 10);
const WAVE_DELAY_MINUTES = parseInt(env('WAVE_DELAY_MINUTES', '180'), 10);
const BOOKINGS = parseInt(env('BOOKINGS', '1000'), 10);
const SUPPLIER_LATENCY_MS = parseInt(env('SUPPLIER_LATENCY_MS', '40'), 10);
const DRAIN_TIMEOUT_S = parseInt(env('DRAIN_TIMEOUT_S', '180'), 10);

// The simulator's flight schedule (DemoCatalog): minutes after the anchor the seeding returns.
const DEMO_FLIGHTS = [
  { flight: 'BA0548', from: 'LHR', to: 'FCO', departs: 120 },
  { flight: 'AZ0203', from: 'LHR', to: 'FCO', departs: 240 },
  { flight: 'AF1404', from: 'CDG', to: 'FCO', departs: 180 },
  { flight: 'LH0232', from: 'FRA', to: 'FCO', departs: 300 },
  { flight: 'IB3230', from: 'MAD', to: 'FCO', departs: 360 },
  { flight: 'BA0478', from: 'LHR', to: 'BCN', departs: 150 },
  { flight: 'AF1148', from: 'CDG', to: 'BCN', departs: 300 },
  { flight: 'LH1754', from: 'FRA', to: 'ATH', departs: 180 },
];
const AIRPORTS = ['MAN', 'DUB', 'AMS', 'LIS', 'VIE', 'PRG', 'CPH', 'OSL', 'WAW', 'BUD', 'ZRH', 'BRU'];

export const options = {
  setupTimeout: '3m',
  teardownTimeout: `${DRAIN_TIMEOUT_S + 60}s`,
  scenarios: {
    feeds: {
      executor: 'constant-arrival-rate', exec: 'feeds',
      rate: FEED_RATE, timeUnit: '1s', duration: DURATION,
      preAllocatedVUs: Math.max(10, Math.ceil(FEED_RATE / 5)), maxVUs: Math.max(50, FEED_RATE * 2),
    },
    waves: {
      executor: 'constant-arrival-rate', exec: 'waves',
      rate: 1, timeUnit: `${WAVE_GAP}s`, duration: DURATION, preAllocatedVUs: 1, maxVUs: 2,
    },
  },
  thresholds: {
    'http_req_failed{scenario:feeds}': ['rate<0.01'],
    'http_req_duration{scenario:feeds}': ['p(95)<200'],
    'checks{scenario:feeds}': ['rate>0.99'],
    'checks{scenario:waves}': ['rate==1'],
    e2e_decisions: ['value>0'],
    e2e_decision_p95_ms: ['value<2000'],
    e2e_within_2s: ['value>=0.95'],
  },
};

const sagasStarted = new Gauge('e2e_sagas_started');
const decisions = new Gauge('e2e_decisions');
const p50 = new Gauge('e2e_decision_p50_ms');
const p95 = new Gauge('e2e_decision_p95_ms');
const p99 = new Gauge('e2e_decision_p99_ms');
const within2s = new Gauge('e2e_within_2s');
const peakDecisionRate = new Gauge('e2e_peak_decisions_per_s');
const impactsOut = new Gauge('e2e_bookings_impacted');
const messagesOut = new Gauge('e2e_customer_messages');
const wavesSent = new Counter('waves_sent');

const JSON_HEADERS = { 'Content-Type': 'application/json' };
const auth = (token) => ({ headers: { ...JSON_HEADERS, Authorization: `Bearer ${token}` } });
const iso = (ms) => new Date(ms).toISOString();

// ---- Prometheus ------------------------------------------------------------------------------

function promQuery(query) {
  const res = http.get(`${PROMETHEUS}/api/v1/query?query=${encodeURIComponent(query)}`, { tags: { name: 'prometheus' } });
  if (res.status !== 200) {
    fail(`Prometheus answered ${res.status} for ${query}: is it running at ${PROMETHEUS}?`);
  }
  return res.json().data.result;
}

function promScalar(query) {
  const result = promQuery(query);
  return result.length ? parseFloat(result[0].value[1]) : 0;
}

/** Cumulative decision-latency bucket counts summed over every orchestrator, keyed by le. */
function decisionBuckets() {
  const buckets = {};
  for (const r of promQuery('sum by (le) (trippulse_rebooking_decision_latency_seconds_bucket)')) {
    buckets[r.metric.le] = parseFloat(r.value[1]);
  }
  return buckets;
}

/** histogram_quantile over the difference of two bucket snapshots: exactly this test's decisions. */
function quantile(q, before, after) {
  const les = Object.keys(after).sort((a, b) => (a === '+Inf' ? 1 : b === '+Inf' ? -1 : parseFloat(a) - parseFloat(b)));
  const counts = les.map((le) => after[le] - (before[le] || 0));
  const total = counts[counts.length - 1];
  if (!total) return NaN;
  const rank = q * total;
  for (let i = 0; i < les.length; i++) {
    if (counts[i] >= rank) {
      if (les[i] === '+Inf') return parseFloat(les[i - 1]);
      const lower = i === 0 ? 0 : parseFloat(les[i - 1]);
      const below = i === 0 ? 0 : counts[i - 1];
      const inBucket = counts[i] - below;
      return lower + (parseFloat(les[i]) - lower) * (inBucket ? (rank - below) / inBucket : 1);
    }
  }
  return NaN;
}

function totals() {
  return {
    started: promScalar('sum(trippulse_saga_started_total)'),
    decided: promScalar('sum(trippulse_rebooking_decision_latency_seconds_count)'),
    impacts: promScalar('sum(trippulse_impact_impacts_total)'),
    messages: promScalar('sum(trippulse_comms_generated_total)'),
    buckets: decisionBuckets(),
  };
}

// ---- lifecycle -------------------------------------------------------------------------------

export function setup() {
  const login = http.post(`${DASHBOARD}/api/v1/auth/login`,
    JSON.stringify({ username: 'admin', password: ADMIN_PASSWORD }), { headers: JSON_HEADERS });
  if (login.status !== 200) fail(`admin sign-in failed (${login.status}); set ADMIN_PASSWORD`);
  const token = login.json('accessToken');

  const seeded = http.post(`${INGESTION}/api/v1/simulator/bookings?count=${BOOKINGS}&seed=42`, null, auth(token));
  if (seeded.status !== 201) fail(`seeding bookings failed (${seeded.status}): ${seeded.body}`);

  for (const type of ['hotel', 'tour', 'guide', 'coach']) {
    const res = http.put(`${SUPPLIERS}/api/v1/chaos/${type}`, JSON.stringify({ latencyMs: SUPPLIER_LATENCY_MS }), auth(token));
    if (res.status !== 200) fail(`setting supplier latency failed (${res.status})`);
  }

  // Let the impact engine index the bookings before the first wave.
  for (let i = 0; i < 60 && promScalar('sum(trippulse_impact_bookings_total)') < BOOKINGS; i++) sleep(1);
  sleep(5);

  console.log(`seeded ${BOOKINGS} bookings (anchor ${seeded.json('anchor')}), supplier latency ${SUPPLIER_LATENCY_MS} ms`);
  return { token, anchor: Date.parse(seeded.json('anchor')), run: Date.now().toString(36), before: totals(), startedAt: Date.now() };
}

export function feeds(data) {
  const i = exec.scenario.iterationInTest;
  // A re-send repeats an earlier message exactly (same id, same content): the edge must drop it.
  const n = i > 10 && Math.random() < DUPLICATE_SHARE ? Math.floor(Math.random() * i) : i;
  const scheduled = data.anchor + (60 + (n % 1200)) * 60000;
  const update = {
    updateId: `load-${data.run}-${n}`,
    flightNumber: `ZZ${(n % 9000) + 1}`,
    origin: AIRPORTS[n % AIRPORTS.length],
    destination: AIRPORTS[(n + 5) % AIRPORTS.length],
    scheduledDeparture: iso(scheduled),
    estimatedDeparture: iso(scheduled + (30 + (n % 150)) * 60000),
    status: 'DELAYED',
    reportedAt: iso(data.startedAt),
  };
  const res = http.post(`${INGESTION}/api/v1/feeds/flight-status`, JSON.stringify(update),
    { headers: JSON_HEADERS, tags: { name: 'feed flight-status' } });
  check(res, { 'feed accepted (202 new, 200 duplicate)': (r) => r.status === 202 || r.status === 200 });
}

export function waves(data) {
  const i = exec.scenario.iterationInTest;
  const f = DEMO_FLIGHTS[i % DEMO_FLIGHTS.length];
  const scheduled = data.anchor + f.departs * 60000;
  const update = {
    updateId: `wave-${data.run}-${i}`,
    flightNumber: f.flight,
    origin: f.from,
    destination: f.to,
    scheduledDeparture: iso(scheduled),
    estimatedDeparture: iso(scheduled + WAVE_DELAY_MINUTES * 60000),
    status: 'DELAYED',
    reportedAt: iso(Date.now()),
  };
  const res = http.post(`${INGESTION}/api/v1/feeds/flight-status`, JSON.stringify(update),
    { headers: JSON_HEADERS, tags: { name: 'wave flight-status' } });
  check(res, { 'wave published (202)': (r) => r.status === 202 });
  wavesSent.add(1);
}

export function teardown(data) {
  // Wait until no saga has finished for 15 s: everything the waves started is decided, or waiting
  // for a person (AWAITING_APPROVAL), which is a decision too.
  let last = -1;
  let quiet = 0;
  const deadline = Date.now() + DRAIN_TIMEOUT_S * 1000;
  while (quiet < 3 && Date.now() < deadline) {
    sleep(5);
    const decided = promScalar('sum(trippulse_rebooking_decision_latency_seconds_count)');
    quiet = decided === last ? quiet + 1 : 0;
    last = decided;
  }

  const after = totals();
  const seconds = Math.ceil((Date.now() - data.startedAt) / 1000);
  const started = after.started - data.before.started;
  const decided = after.decided - data.before.decided;
  sagasStarted.add(started);
  decisions.add(decided);
  impactsOut.add(after.impacts - data.before.impacts);
  messagesOut.add(after.messages - data.before.messages);
  const q50 = quantile(0.5, data.before.buckets, after.buckets);
  const q95 = quantile(0.95, data.before.buckets, after.buckets);
  const q99 = quantile(0.99, data.before.buckets, after.buckets);
  const good = (after.buckets['2.0'] - (data.before.buckets['2.0'] || 0)) / decided;
  p50.add(q50 * 1000);
  p95.add(q95 * 1000);
  p99.add(q99 * 1000);
  within2s.add(good);
  peakDecisionRate.add(promScalar(
    `max_over_time(sum(rate(trippulse_rebooking_decision_latency_seconds_count[15s]))[${seconds}s:5s])`));

  const http2 = auth(data.token);
  http.del(`${SUPPLIERS}/api/v1/chaos`, null, http2);

  const impacted = after.impacts - data.before.impacts;
  if (started === 0 && impacted === 0) {
    console.error('No booking was impacted. The demo flights were probably delayed by an earlier run: '
      + 'start from a clean stack (docker compose down -v && docker compose up -d) and run again.');
  } else if (started === 0) {
    console.error(`${impacted} bookings were impacted but no saga started: check the orchestrator `
      + '(consumer lag on bookings.impacted, its logs).');
  }
  console.log(`decisions ${decided} of ${started} sagas; p50 ${(q50 * 1000).toFixed(0)} ms, `
    + `p95 ${(q95 * 1000).toFixed(0)} ms, p99 ${(q99 * 1000).toFixed(0)} ms; within 2 s ${(good * 100).toFixed(1)} %`);
}
