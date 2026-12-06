from types import SimpleNamespace

from app.main import Settings, create_app


class InteropEngine:
    def transcribe(self, _path):
        return iter([SimpleNamespace(start=0.0, end=0.08, text="Java multipart reached FastAPI", avg_logprob=-0.2)]), SimpleNamespace(
            language="en", language_probability=0.95
        )


app = create_app(engine=InteropEngine(), settings=Settings(max_duration_seconds=5))
