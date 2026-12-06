# Submission Header: [Problem Number 4 & AI Voice Agent Safety & Invariant Verification]

- Candidate name: **Raunak Meher**
- Institution: **Vellore Institute of Technology**
- Roll number: **23BCE8165**
- Repository URL: **https://github.com/raunakmeher/yubi-challenge**
- Exact commit SHA: **b35eef71320fdef7591fb6d2f1a20ec8f58c6b0a**

## Problem Definition

Vigilant audits autonomous voice-agent calls for consent, tool policy, personal information, disclosures, and evidence consistency. It processes ordered events and presents findings to auditors. Transcription cannot establish speaker identity or consent.

## Solution Approach

1. Call events enter through `POST /api/v1/events`; the backend persists accepted events and outbox rows transactionally, then publishes them for asynchronous processing and verification.
2. An auditor uploads a recording. A database-backed job is transcribed by the separate local faster-whisper service.
3. The auditor reviews timestamped text, assigns every segment to CUSTOMER or AGENT, and explicitly commits the transcript through the existing ingestion service. No speaker, consent, disclosure, or tool event is inferred from audio.

This separates transcription from event ingestion and requires human review before text becomes events. Local CPU inference avoids paid services and GPU requirements, trading throughput and cold-start time for local processing.

## User Interface

The React/Vite interface lets auditors inspect calls/findings, upload recordings, review timestamped text and nullable confidence, assign speakers, and commit transcripts. It does not diarize speakers.

## System Architecture and Technical Approach

The Java 21/Spring Boot backend uses PostgreSQL, Flyway, JdbcClient, and Kafka. PostgreSQL stores events, outbox rows, verification state, jobs, and segments transactionally. Kafka separates acceptance from downstream processing. The transactional outbox commits events and publication records together. `FOR UPDATE SKIP LOCKED` lets workers claim distinct jobs; leases support interruption recovery. These are design choices, not measured performance claims.

The independent FastAPI service uses faster-whisper with CPU and `int8`, default model `small`. Local inference avoids sending recordings to a paid cloud provider, while CPU execution and first-time model downloads constrain throughput and startup. The Compose setup configures PostgreSQL, single-node Kafka in KRaft mode, backend, frontend, and transcription service. All five images built. PostgreSQL, Kafka, backend, and frontend passed health checks; transcription was still downloading/loading `small`. Full five-service readiness and the three-minute startup requirement remain unverified. `npm ci` reported 3 advisories (1 moderate, 2 critical); they remain unresolved. The application has no authentication.

## Invariants, Concurrency and Edge Conditions

Event IDs provide idempotency; unique per-call sequence numbers detect conflicts. Leased outbox/worker claims support recovery; consumers handle duplicates and defer sequence gaps. Human speaker assignment precedes transcript commitment. Commit uses deterministic IDs, preserves order, and sends `CALL_ENDED` last; confidence can remain null.

Existing tests cover malformed ingestion; duplicate/conflicting IDs and sequences, including concurrent submissions; outbox rollback/retry/stale claims and duplicate delivery; missing sequence handling; invalid signatures/oversized uploads; disjoint job claims, expired leases, invalid segment constraints; and ordered transcript commit/replay. These cases are not reliability or performance guarantees.

## Empirical Benchmarks

The supplied raw k6 result is a **low-load ingestion smoke test**: 2 iterations/second for 30 seconds, maximum 2 VUs, 61 completed requests. HTTP 202 acceptance: 100%; errors: 0%; throughput: 2.03 requests/second; average: 10.05 ms; p50: 6.50 ms; p95: 11.42 ms; p99: 70.51 ms; maximum: 158.60 ms. Environment: Windows, Java 21, PostgreSQL 18, Kafka 4.1.1, k6 2.4.0. Outbox publishing and verification workers were disabled. This measures ingestion only, not end-to-end processing. CPU and memory were not recorded. It does not validate 100,000 calls/day or production capacity. Raw result: [events_ingestion_run01.json](performance/results/events_ingestion_run01.json).

## Trade-Off Analysis and Scalability Limits

Kafka is one broker with replication factor one, not highly available. Database workers are bounded by concurrency, connections, and query/index costs. CPU transcription and model download limit throughput and cold startup. End-to-end capacity is unmeasured.

For a future 10x workload, proposed work is to tune PostgreSQL queries/indexes/pools, scale worker concurrency with database capacity, expand Kafka brokers/partitions/replication, and add transcription replicas based on CPU measurements. These changes are not implemented; no capacity is claimed.

## AI Assistance Audit Log

The following AI development tools were used during development:

ChatGPT: Technical guidance, architecture discussions, debugging assistance, test planning, and documentation support.

OpenAI Codex: Repository inspection, code implementation assistance, debugging, test development, and performance benchmark harness preparation.

Cursor: AI-assisted code navigation, implementation, and debugging.

One observed failure involved the faster-whisper speech-recognition model. In a test example, the intended email address alex@example.com was transcribed as alexetexample.com, which the PII verifier did not detect. This exposed a limitation in relying on transcription output for downstream PII detection. The issue remained unresolved and is disclosed as a system limitation.
