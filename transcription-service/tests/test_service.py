import io
import math
import wave
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient

from app.main import Settings, create_app


def wav_bytes(duration: float = 0.25) -> bytes:
    sample_rate = 16000
    frames = int(sample_rate * duration)
    output = io.BytesIO()
    with wave.open(output, "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(sample_rate)
        wav.writeframes(b"\x00\x00" * frames)
    return output.getvalue()


class FakeEngine:
    def __init__(self, should_fail=False):
        self.should_fail = should_fail
        self.calls = 0

    def transcribe(self, path):
        self.calls += 1
        if self.should_fail:
            raise RuntimeError("synthetic engine failure")
        return iter([
            SimpleNamespace(start=0.0, end=0.12, text=" Test", avg_logprob=math.log(0.82)),
            SimpleNamespace(start=0.12, end=0.24, text=" exactly.", avg_logprob=None),
        ]), SimpleNamespace(language="en", language_probability=0.98)


@pytest.fixture
def client(monkeypatch):
    engine = FakeEngine()
    created = []
    import tempfile

    original = tempfile.NamedTemporaryFile

    def track_temp(*args, **kwargs):
        file = original(*args, **kwargs)
        created.append(file.name)
        return file

    monkeypatch.setattr(tempfile, "NamedTemporaryFile", track_temp)
    app = create_app(engine, Settings(max_duration_seconds=2))
    with TestClient(app) as test_client:
        yield test_client, engine, created


def test_ready_and_valid_wav_returns_segments_and_cleans_temp(client, caplog):
    import logging

    caplog.set_level(logging.INFO, logger="transcription_service")
    test_client, engine, paths = client
    assert test_client.get("/health").json() == {"status": "ready"}
    response = test_client.post("/internal/transcribe", files={"audio": ("voice.wav", wav_bytes(), "text/plain")})
    assert response.status_code == 200
    data = response.json()
    assert data["provider"] == "faster-whisper"
    assert data["model"] == "small"
    assert data["language"] == "en"
    assert data["languageProbability"] == 0.98
    assert [segment["text"] for segment in data["segments"]] == [" Test", " exactly."]
    assert data["segments"][0]["confidence"] == pytest.approx(0.82)
    assert data["segments"][1]["confidence"] is None
    bounds = [(s["startMs"], s["endMs"]) for s in data["segments"]]
    assert all(start >= 0 and end >= start for start, end in bounds)
    assert bounds == sorted(bounds)
    assert all(0 <= s["confidence"] <= 1 for s in data["segments"] if s["confidence"] is not None)
    assert "speaker" not in str(data).lower()
    assert engine.calls == 1
    assert paths and all(not __import__("pathlib").Path(path).exists() for path in paths)
    assert "content_type=multipart/form-data" in caplog.text
    assert "boundary_present=True" in caplog.text
    assert "form_fields=['audio']" in caplog.text
    assert "audio_parsed_as_file=True" in caplog.text
    assert "content_length=" in caplog.text


def test_faster_whisper_decoder_is_compatible_with_pinned_pyav():
    from faster_whisper.audio import decode_audio

    decoded = decode_audio(io.BytesIO(wav_bytes()))
    assert decoded.size > 0


def test_missing_required_audio_multipart_field_is_fastapi_validation_error(client, caplog):
    import logging

    caplog.set_level(logging.INFO, logger="transcription_service")
    test_client, engine, paths = client
    response = test_client.post("/internal/transcribe", files={"file": ("voice.wav", wav_bytes(), "audio/wav")})
    assert response.status_code == 422
    assert response.json()["detail"][0]["loc"] == ["body", "audio"]
    assert engine.calls == 0
    assert paths == []
    assert "boundary_present=True" in caplog.text
    assert "form_fields=['file']" in caplog.text
    assert "audio_parsed_as_file=False" in caplog.text
    assert "['body', 'audio']" in caplog.text
    assert "Field required" in caplog.text


def test_fastapi_accepts_spring_multipart_boundary_and_part_headers(client):
    test_client, engine, _paths = client
    boundary = "SpringJdkBoundary_123"
    audio = wav_bytes()
    body = (
        f"--{boundary}\r\n"
        'Content-Disposition: form-data; name="audio"; filename="audio.bin"\r\n'
        "Content-Type: audio/wav\r\n"
        f"Content-Length: {len(audio)}\r\n\r\n"
    ).encode("ascii") + audio + f"\r\n--{boundary}--\r\n".encode("ascii")
    response = test_client.post(
        "/internal/transcribe",
        content=body,
        headers={"Content-Type": f"multipart/form-data;boundary={boundary}"},
    )
    assert response.status_code == 200
    assert response.json()["segments"][0]["text"] == " Test"
    assert engine.calls == 1


@pytest.mark.parametrize("payload", [b"", b"this is not audio", b"\x00\x01\x02\x03"])
def test_invalid_or_undecodable_media_rejected_and_cleaned(client, payload):
    test_client, engine, paths = client
    response = test_client.post("/internal/transcribe", files={"audio": ("anything.mp3", payload, "audio/mpeg")})
    assert response.status_code == 400
    assert "private" not in response.text
    assert engine.calls == 0
    assert all(not __import__("pathlib").Path(path).exists() for path in paths)


def test_decoded_duration_limit_enforced(client):
    test_client, engine, paths = client
    response = test_client.post("/internal/transcribe", files={"audio": ("long.wav", wav_bytes(2.2), "audio/wav")})
    assert response.status_code == 413
    assert engine.calls == 0
    assert all(not __import__("pathlib").Path(path).exists() for path in paths)


def test_engine_failure_logs_traceback_safely_and_cleans_temp(monkeypatch, caplog):
    import logging
    import tempfile

    paths = []
    original = tempfile.NamedTemporaryFile

    def track_temp(*args, **kwargs):
        file = original(*args, **kwargs)
        paths.append(file.name)
        return file

    monkeypatch.setattr(tempfile, "NamedTemporaryFile", track_temp)
    with TestClient(create_app(FakeEngine(should_fail=True), Settings())) as test_client:
        caplog.set_level(logging.ERROR, logger="transcription_service")
        response = test_client.post("/internal/transcribe", files={"audio": ("voice.wav", wav_bytes(), "audio/wav")})
    assert response.status_code == 500
    assert response.json() == {"detail": "Transcription failed"}
    assert "synthetic engine failure" not in response.text
    assert any(record.exc_info and getattr(record, "stage", None) == "model_inference" for record in caplog.records)
    assert "Traceback (most recent call last)" in caplog.text
    assert paths and all(not __import__("pathlib").Path(path).exists() for path in paths)


def test_engine_loaded_once_on_startup():
    calls = []

    def loader(settings):
        calls.append((settings.model_name, settings.device, settings.compute_type))
        return FakeEngine()

    with TestClient(create_app(settings=Settings(), engine_loader=loader)) as test_client:
        assert test_client.get("/health").status_code == 200
        assert test_client.get("/health").status_code == 200
    assert calls == [("small", "cpu", "int8")]


@pytest.mark.skipif(__import__("os").getenv("RUN_REAL_MODEL_SMOKE") != "1", reason="set RUN_REAL_MODEL_SMOKE=1 to load/download the real model")
def test_real_model_cpu_smoke():
    """Opt-in smoke; may download the pinned initial model on first run."""
    with TestClient(create_app(settings=Settings())) as test_client:
        response = test_client.post("/internal/transcribe", files={"audio": ("speech.wav", wav_bytes(1.0), "audio/wav")})
    assert response.status_code == 200
    assert isinstance(response.json()["segments"], list)
