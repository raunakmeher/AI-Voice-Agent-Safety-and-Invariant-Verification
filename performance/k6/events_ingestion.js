import http from 'k6/http';
import { check } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';

// Deliberately fixed to the isolated local benchmark instance.
const TARGET = 'http://127.0.0.1:8081/api/v1/events';
const CUSTOMER_REFERENCE = 'benchmark-run01';

const ingestionRequests = new Counter('event_ingestion_requests');
const ingestionErrors = new Rate('event_ingestion_errors');
const ingestionDuration = new Trend('event_ingestion_duration', true);

export const options = {
  scenarios: {
    local_ingestion_smoke: {
      executor: 'constant-arrival-rate',
      rate: 2,
      timeUnit: '1s',
      duration: '30s',
      preAllocatedVUs: 2,
      maxVUs: 2,
    },
  },
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(50)', 'p(95)', 'p(99)', 'count'],
};

export default function () {
  const eventId = crypto.randomUUID();
  const callId = crypto.randomUUID();
  const payload = {
    eventId,
    callId,
    customerReference: CUSTOMER_REFERENCE,
    eventType: 'CALL_STARTED',
    sequenceNumber: 0,
    occurredAt: new Date().toISOString(),
    payload: {
      schemaVersion: 'vigilant.transcript.v1',
      source: 'SIMULATED',
      channel: 'VOICE',
    },
  };

  const response = http.post(TARGET, JSON.stringify(payload), {
    headers: { 'Content-Type': 'application/json' },
    timeout: '5s',
    tags: { name: 'POST /api/v1/events' },
  });

  const accepted = response.status === 202;
  ingestionRequests.add(1);
  ingestionErrors.add(!accepted);
  ingestionDuration.add(response.timings.duration);
  check(response, { 'event accepted with HTTP 202': () => accepted });
}
