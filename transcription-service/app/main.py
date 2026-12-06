from __future__ import annotations

import logging
import math
import os
import re
import tempfile
from contextlib import asynccontextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable

import av
from fastapi import FastAPI, File, HTTPException, Request, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.datastructures import UploadFile as StarletteUploadFile

logger = logging.getLogger("transcription_service")


@dataclass(frozen=True)
class Settings:
    model_name: str = "small"
    device: str = "cpu"
    compute_type: str = "int8"
    max_duration_seconds: float = 600.0

    @classmethod
    def from_env(cls) -> "Settings":
        try:
            max_duration = float(os.getenv("MAX_AUDIO_DURATION_SECONDS", "600"))
        except ValueError as exc:
            raise ValueError("MAX_AUDIO_DURATION_SECONDS must be numeric") from exc
        if not math.isfinite(max_duration) or max_duration <= 0:
            raise ValueError("MAX_AUDIO_DURATION_SECONDS must be positive")
        return cls(
            model_name=os.getenv("WHISPER_MODEL", "small"),
            device=os.getenv("WHISPER_DEVICE", "cpu"),
            compute_type=os.getenv("WHISPER_COMPUTE_TYPE", "int8"),
            max_duration_seconds=max_duration,
        )


class InvalidAudio(Exception):
    pass


class AudioTooLong(Exception):
    pass


def _validate_audio(path: Path, maximum_seconds: float) -> None:
    """Fully decode the first audio stream and enforce the decoded duration limit."""
    try:
        with av.open(str(path), mode="r") as container:
            audio_streams = [stream for stream in container.streams if stream.type == "audio"]
            if not audio_streams:
                raise InvalidAudio
            total_seconds = 0.0
            for frame in container.decode(audio=audio_streams[0].index):
                if frame.sample_rate:
                    total_seconds += frame.samples / frame.sample_rate
                if total_seconds > maximum_seconds:
                    raise AudioTooLong
            if total_seconds <= 0:
                raise InvalidAudio
    except (InvalidAudio, AudioTooLong):
        raise
    except Exception as exc:
        # Do not expose decoder details; they can contain paths or media metadata.
        raise InvalidAudio from exc


def _load_engine(settings: Settings) -> Any:
    from faster_whisper import WhisperModel

    return WhisperModel(
        settings.model_name,
        device=settings.device,
        compute_type=settings.compute_type,
    )


def create_app(
    engine: Any | None = None,
    settings: Settings | None = None,
    engine_loader: Callable[[Settings], Any] = _load_engine,
) -> FastAPI:
    config = settings or Settings.from_env()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        # The model is instantiated exactly once for this app process.
        app.state.engine = engine if engine is not None else engine_loader(config)
        app.state.model_name = config.model_name
        yield

    app = FastAPI(title="Vigilant Transcription Service", lifespan=lifespan)

    @app.middleware("http")
    async def log_transcription_request_headers(request: Request, call_next):
        if request.url.path == "/internal/transcribe" and request.method == "POST":
            raw_content_type = request.headers.get("content-type", "")
            boundary_present = re.search(
                r"(?:^|;)\s*boundary\s*=\s*[^;\s]+", raw_content_type, re.IGNORECASE
            ) is not None
            logger.warning(
                "Transcription request headers http_version=%s raw_content_type=%s content_length=%s "
                "transfer_encoding=%s connection=%s upgrade=%s boundary_present=%s",
                request.scope.get("http_version", "<unknown>"),
                raw_content_type or "<missing>", request.headers.get("content-length", "<missing>"),
                request.headers.get("transfer-encoding", "<missing>"),
                request.headers.get("connection", "<missing>"), request.headers.get("upgrade", "<missing>"),
                boundary_present,
            )
        return await call_next(request)

    async def log_upload_request(request: Request) -> list[str]:
        raw_content_type = request.headers.get("content-type", "")
        content_type = raw_content_type.split(";", 1)[0].strip().lower()
        boundary_present = re.search(r"(?:^|;)\s*boundary\s*=\s*[^;\s]+", raw_content_type, re.IGNORECASE) is not None
        form_fields: list[str] = []
        form_parse_ok = False
        audio_parsed_as_file = False
        try:
            form = await request.form()
            form_fields = sorted(str(name)[:64] for name in form.keys())[:10]
            audio_parsed_as_file = isinstance(form.get("audio"), StarletteUploadFile)
            form_parse_ok = True
        except Exception as exc:
            # Parser exceptions can contain multipart bytes, filenames, or paths.
            parse_error_type = type(exc).__name__
        else:
            parse_error_type = "none"
        logger.warning(
            "Transcription upload request content_type=%s raw_content_type=%s boundary_present=%s "
            "content_length=%s transfer_encoding=%s form_parse_ok=%s form_parse_error_type=%s "
            "form_fields=%s audio_parsed_as_file=%s",
            content_type or "<missing>", raw_content_type or "<missing>", boundary_present,
            request.headers.get("content-length", "<missing>"),
            request.headers.get("transfer-encoding", "<missing>"),
            form_parse_ok, parse_error_type, form_fields, audio_parsed_as_file,
        )
        return form_fields

    @app.exception_handler(RequestValidationError)
    async def request_validation_error(request: Request, exc: RequestValidationError) -> JSONResponse:
        if request.url.path != "/internal/transcribe":
            safe_errors = [{"loc": list(error.get("loc", ())), "msg": str(error.get("msg", "Invalid request"))}
                           for error in exc.errors()]
            return JSONResponse(status_code=422, content={"detail": safe_errors})

        await log_upload_request(request)
        safe_errors = []
        for error in exc.errors():
            location = [str(part)[:64] for part in error.get("loc", ())]
            message = str(error.get("msg", "Invalid request"))[:160]
            safe_errors.append({"loc": location, "msg": message})
        logger.warning("Transcription request validation failed errors=%s", safe_errors)
        return JSONResponse(status_code=422, content={"detail": safe_errors})

    @app.get("/health")
    async def health() -> dict[str, str]:
        ready = getattr(app.state, "engine", None) is not None
        if not ready:
            raise HTTPException(status_code=503, detail="Service not ready")
        return {"status": "ready"}

    @app.post("/internal/transcribe")
    async def transcribe(request: Request, audio: UploadFile = File(...)) -> dict[str, Any]:
        await log_upload_request(request)
        suffix = Path(audio.filename or "").suffix[:16]
        temp_path: Path | None = None
        stage = "temporary_file_creation"
        try:
            with tempfile.NamedTemporaryFile(prefix="vigilant-audio-", suffix=suffix, delete=False) as tmp:
                temp_path = Path(tmp.name)
                stage = "upload_write"
                while chunk := await audio.read(1024 * 1024):
                    tmp.write(chunk)
            if temp_path.stat().st_size == 0:
                raise InvalidAudio
            stage = "audio_decode"
            _validate_audio(temp_path, config.max_duration_seconds)
            stage = "model_inference"
            segments_iter, info = app.state.engine.transcribe(str(temp_path))
            segments = []
            for index, segment in enumerate(segments_iter):
                avg_logprob = getattr(segment, "avg_logprob", None)
                confidence = math.exp(avg_logprob) if avg_logprob is not None else None
                segments.append({
                    "index": index,
                    "startMs": round(float(segment.start) * 1000),
                    "endMs": round(float(segment.end) * 1000),
                    "text": segment.text,
                    "confidence": confidence,
                })
            return {
                "model": config.model_name,
                "provider": "faster-whisper",
                "language": getattr(info, "language", None),
                "languageProbability": getattr(info, "language_probability", None),
                "segments": segments,
            }
        except AudioTooLong:
            raise HTTPException(status_code=413, detail="Audio exceeds maximum duration")
        except InvalidAudio:
            raise HTTPException(status_code=400, detail="Invalid or unsupported audio")
        except HTTPException:
            raise
        except Exception:
            logger.exception(
                "Transcription request failed",
                extra={"event": "transcription_request_failed", "stage": stage},
            )
            raise HTTPException(status_code=500, detail="Transcription failed") from None
        finally:
            await audio.close()
            if temp_path is not None:
                try:
                    temp_path.unlink(missing_ok=True)
                except OSError:
                    logger.warning("Temporary audio cleanup failed")

    return app


app = create_app()
