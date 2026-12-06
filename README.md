# Vigilant

Vigilant audits autonomous voice-agent calls using a Java/Spring Boot backend, PostgreSQL, Kafka, a React/Vite frontend, and a separate local speech-to-text service.

## Docker Compose quick start

Requirements: Docker Desktop with Compose v2 and network access to download images, packages, and the Whisper model on first use.

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.example .env }
notepad .env # Replace the placeholder password with a local-only password.
docker compose up --build
```

Compose starts five services:

| Service         | Purpose                                                                            | Published address                            |
| --------------- | ---------------------------------------------------------------------------------- | -------------------------------------------- |
| `postgres`      | PostgreSQL 18 database; Flyway migrations run from the backend                     | Not published to the host                    |
| `kafka`         | Single-node Kafka 4.1.1 in KRaft mode                                              | Not published to the host                    |
| `backend`       | Spring Boot API; uses Compose service DNS for PostgreSQL, Kafka, and transcription | `http://localhost:8080`                      |
| `frontend`      | Production Vite build served by Nginx                                              | `http://localhost:5173`                      |
| `transcription` | FastAPI/faster-whisper, CPU and int8                                               | Internal only at `http://transcription:8001` |

The backend waits for healthy PostgreSQL and Kafka, and for the transcription container to start. It does not wait for the Whisper model to finish loading. The frontend waits for backend health. Inter-container requests use `postgres`, `kafka`, and `transcription`; browser API requests use `http://localhost:8080`.

## Environment settings

`.env.example` contains placeholders and defaults; copy it to the ignored local `.env` and change `POSTGRES_PASSWORD` before starting. Compose reads:

| Variable                     | Default                               | Use                                |
| ---------------------------- | ------------------------------------- | ---------------------------------- |
| `POSTGRES_DB`                | `vigilant`                            | Database name                      |
| `POSTGRES_USER`              | `vigilant`                            | Database user                      |
| `POSTGRES_PASSWORD`          | Placeholder; must be replaced locally | Local database password            |
| `WHISPER_MODEL`              | `small`                               | faster-whisper model name          |
| `MAX_AUDIO_DURATION_SECONDS` | `600`                                 | Maximum decoded recording duration |

Transcription is configured in Compose as `WHISPER_DEVICE=cpu` and `WHISPER_COMPUTE_TYPE=int8`. Backend storage is `/var/lib/vigilant/audio`, persisted in the private `audio-storage` volume. PostgreSQL data and the model cache persist in `postgres-data` and `whisper-model-cache`. Do not use `docker compose down -v` unless deleting those volumes is intended.

Compose supplies the backend’s internal settings: `DB_URL` points to `postgres:5432`, `DB_USERNAME` and `DB_PASSWORD` come from the database variables above, `KAFKA_BOOTSTRAP_SERVERS=kafka:9092`, and `TRANSCRIPTION_SERVICE_BASE_URL=http://transcription:8001`. It sets the event and dead-letter topics to `vigilant.events` and `vigilant.events.dlq`, and `KAFKA_TOPIC_PARTITIONS=4`. The browser-facing CORS origin is `http://localhost:5173`; the Vite build uses `VITE_API_BASE_URL=http://localhost:8080`.

## Health checks

Use `docker compose ps` to see each container’s health state. The configured checks use `pg_isready` for PostgreSQL, Kafka’s topic-list command for Kafka, `/actuator/health` for the backend, and an HTTP request to `/` for the frontend.

- Frontend: <http://localhost:5173/>
- Backend: <http://localhost:8080/actuator/health>
- Transcription: health is checked inside its container at `http://127.0.0.1:8001/health`; this port is not published. To query it after model loading:

  ```powershell
  docker compose exec transcription python -c "import urllib.request; print(urllib.request.urlopen('http://127.0.0.1:8001/health').read().decode())"
  ```

Do not use a host process on port 8001 as evidence of the Compose transcription service’s health.

## Tests and local development

These are the repository test commands; no result is implied by listing them.

```powershell
Push-Location backend/vigilant
.\mvnw.cmd test
Pop-Location

Push-Location frontend
npm ci
npm test
npm run build
Pop-Location

Push-Location transcription-service
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
.\.venv\Scripts\python.exe -m pytest
Pop-Location
```

The standalone transcription service can also be run locally as documented in [transcription-service/README.md](transcription-service/README.md). Local Spring and frontend development workflows remain available independently of Compose.

## Known limitations and verification status

The Compose setup and all five images have been built. In the observed run, PostgreSQL, Kafka, the backend, and the frontend passed health checks; the transcription container was still downloading/loading the `small` model. Full five-service readiness and compliance with a three-minute cold-start window remain unverified. The first model download depends on network speed.

`npm ci` reported 3 advisories (1 moderate and 2 critical); they were not resolved as part of this setup. Kafka is a single broker with replication factor one, and the application has no authentication. This Compose stack is for local challenge/demo use, not a highly available or production-secure deployment. The reported ingestion benchmark is a low-load smoke test.
To stop the stack while retaining its data, press Ctrl+C or run `docker compose down`.
