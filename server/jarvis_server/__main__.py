"""Запуск сервера: python -m jarvis_server."""

from pathlib import Path

import uvicorn

from .app import create_app
from .config import Settings


def main() -> None:
    settings = Settings.from_env()
    app = create_app(settings)
    print(f"[jarvis] Сервер Jarvis запускается: http://{settings.host}:{settings.port}", flush=True)
    print(f"[jarvis] База данных: {Path(settings.db_path).resolve()}", flush=True)
    uvicorn.run(app, host=settings.host, port=settings.port, log_level="info")


if __name__ == "__main__":
    main()
