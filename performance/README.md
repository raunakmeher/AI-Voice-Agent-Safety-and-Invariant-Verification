# Controlled local ingestion benchmark

This k6 script sends only synthetic `CALL_STARTED` events to the fixed URL `http://127.0.0.1:8081/api/v1/events`. Each iteration creates a fresh call UUID and event UUID. It runs at 2 iterations per second for 30 seconds, with at most two VUs. It does not create complete call timelines or enable event processing; this is a **low-load ingestion smoke test**.

The request follows the backend's `EventIngestionRequest` schema. A new event should return HTTP 202. The JSON summary records request count/rate, non-202 error rate, and ingestion latency statistics including p50, p95, and p99. The script itself does not print or save event payloads.

## Prerequisites

- Windows PowerShell
- Java 21
- PostgreSQL with a separate database named `vigilant_benchmark` and a benchmark-only role
- Kafka reachable at `localhost:9092`; use the benchmark topic and consumer-group names below
- k6 installed at `C:\Program Files\k6\k6.exe` (or available as `k6` in `PATH`)

## Recorded run: `events_ingestion_run01`

This was a **low-load ingestion smoke test**, not an end-to-end pipeline or capacity test.

| Configuration / result | Recorded value |
|---|---:|
| Target rate | 2 iterations/second |
| Duration | 30 seconds |
| Maximum VUs | 2 |
| Completed requests | 61 |
| HTTP 202 acceptance | 100% (61 accepted) |
| Error rate | 0% |
| Throughput | 2.03 requests/second |
| Average request duration | 10.05 ms |
| p50 request duration | 6.50 ms |
| p95 request duration | 11.42 ms |
| p99 request duration | 70.51 ms |
| Maximum request duration | 158.60 ms |

Environment: Windows, Java 21, PostgreSQL 18, Kafka 4.1.1, and k6 2.4.0.

Outbox publishing and verification workers were disabled for this run. It therefore measures HTTP event ingestion into PostgreSQL only; it does not demonstrate outbox publishing, Kafka consumption, verification completion, end-to-end processing, or production capacity. In particular, this run does **not** validate the 100,000-calls/day target. CPU and memory utilization were not recorded in the supplied k6 result.

The original k6 JSON result is preserved at [events_ingestion_run01.json](./results/events_ingestion_run01.json).

Install k6 using the official Windows installer or Windows Package Manager, then verify it:

```powershell
$k6 = 'C:\Program Files\k6\k6.exe'
if (-not (Test-Path -LiteralPath $k6)) { throw "k6 not found at $k6" }
& $k6 version
```

If k6 was installed to another location but added to `PATH`, use `k6 version` and `k6 run` instead of the explicit executable path below.

See [Grafana's k6 Windows installation instructions](https://grafana.com/docs/k6/latest/set-up/install-k6/).

## Start the isolated application

Use a fresh PowerShell window. These variables apply to the Spring Boot process started from that window. Replace the password placeholder with the benchmark database role's password; do not use development or production credentials.

```powershell
Set-Location 'D:\projects\vigilant'

$listener = Get-NetTCPConnection -State Listen -LocalPort 8081 -ErrorAction SilentlyContinue
if ($listener) { throw 'Port 8081 is already in use. Do not run the benchmark against that process.' }

$env:DB_URL = 'jdbc:postgresql://localhost:5432/vigilant_benchmark'
$env:DB_USERNAME = 'vigilant_benchmark'
$env:DB_PASSWORD = '<benchmark-only-password>'

$env:SERVER_PORT = '8081'
$env:KAFKA_BOOTSTRAP_SERVERS = 'localhost:9092'
$env:KAFKA_EVENTS_TOPIC = 'vigilant.events.benchmark.run01'
$env:KAFKA_DLQ_TOPIC = 'vigilant.events.benchmark.run01.dlq'
$env:KAFKA_CONSUMER_GROUP = 'vigilant.benchmark.run01'
$env:KAFKA_TOPIC_PARTITIONS = '4'

$env:OUTBOX_PUBLISHER_ENABLED = 'false'
$env:SPRING_KAFKA_LISTENER_AUTO_STARTUP = 'false'
$env:PROCESSING_RETRY_ENABLED = 'false'
$env:VERIFICATION_WORKER_ENABLED = 'false'
$env:TRANSCRIPTION_WORKER_ENABLED = 'false'
$env:MANAGEMENT_HEALTH_KAFKA_ENABLED = 'false'

Push-Location '.\backend\vigilant'
try {
    .\mvnw.cmd spring-boot:run
}
finally {
    Pop-Location
}
```

The application applies Flyway migrations to the configured database at startup. Before proceeding, verify the benchmark DB independently (for example, with `psql` and `SELECT current_database(), current_user;`). Confirm the app's health endpoint reports both the application and database as UP:

```powershell
$health = Invoke-RestMethod 'http://127.0.0.1:8081/actuator/health'
if ($health.status -ne 'UP' -or $health.components.db.status -ne 'UP') {
    throw 'Benchmark application or benchmark database is not healthy.'
}
```

Kafka topic administration may still connect at application startup, even though publishing and consumption are disabled. The supplied topics isolate topic data; the broker itself remains shared if it is the development broker.

## Run the benchmark

In a second PowerShell window, from the repository root:

```powershell
Set-Location 'D:\projects\vigilant'
New-Item -ItemType Directory -Force '.\performance\results' | Out-Null

$result = '.\performance\results\events_ingestion_run01.json'
if (Test-Path $result) { throw "Result already exists: $result. Choose a new run name to avoid overwriting it." }

& 'C:\Program Files\k6\k6.exe' run --summary-export $result '.\performance\k6\events_ingestion.js'
```

The result is a k6 summary JSON file, not a benchmark result produced in advance. It includes the custom ingestion request rate/count, error rate, and p50/p95/p99 latency. A non-202 response is counted as an ingestion error.

Each accepted request inserts a `CALL_STARTED` event and an outbox row in the isolated benchmark database. Since background processing is disabled, benchmark rows remain in that database after the run. Use a new benchmark database for a clean repeat; do not point this script at development data.
