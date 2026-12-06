# Vigilant standalone transcription service

Local CPU transcription over HTTP using `faster-whisper`. This service is independent of Spring Boot and binds only to loopback.

## Setup (Windows PowerShell)

```powershell
cd transcription-service
py -3.12 -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r requirements.txt
```

The first real transcription downloads the configured model into the normal faster-whisper model cache. No paid or cloud transcription service is used.

## Run

```powershell
$env:WHISPER_MODEL = "small"
$env:WHISPER_DEVICE = "cpu"
$env:WHISPER_COMPUTE_TYPE = "int8"
$env:MAX_AUDIO_DURATION_SECONDS = "600"
.\.venv\Scripts\python.exe -m uvicorn app.main:app --host 127.0.0.1 --port 8001
```

`GET http://127.0.0.1:8001/health` reports readiness after the model loads. Submit multipart field `audio` to `POST http://127.0.0.1:8001/internal/transcribe`. Supported media are whatever the installed PyAV/FFmpeg build can decode, including WAV, MP3, FLAC, Ogg, MP4/M4A, and WebM with audio. The Spring upload API checks container signatures; complete decoder validation occurs asynchronously when a worker submits the audio here.

Settings are `WHISPER_MODEL` (`small`), `WHISPER_DEVICE` (`cpu`), `WHISPER_COMPUTE_TYPE` (`int8`), and `MAX_AUDIO_DURATION_SECONDS` (`600`). Decoded audio is validated and bounded before transcription. Uploaded files are stored in a temporary file and removed after each request.

## Tests

```powershell
.\.venv\Scripts\python.exe -m pytest
```

The normal suite injects a fake engine. The real-model CPU smoke test is separate and opt-in; it may download the model on first use:

```powershell
$env:RUN_REAL_MODEL_SMOKE = "1"
.\.venv\Scripts\python.exe -m pytest -m real_model
```

The smoke input is generated silence, intended only to confirm that the real CPU model loads and accepts decoded audio. Deterministic expected transcription text is covered by the mocked-engine API test.
