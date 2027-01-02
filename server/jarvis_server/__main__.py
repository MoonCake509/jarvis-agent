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
    print(f"[jarvis] Доверенные прокси: {settings.trusted_proxies}", flush=True)
    # Блок 21 (M1): за TLS-терминацией схема и адрес клиента приходят в
    # X-Forwarded-Proto / X-Forwarded-For. Доверяем им только от прокси из
    # JARVIS_TRUSTED_PROXIES (по умолчанию — только петля).
    uvicorn.run(
        app,
        host=settings.host,
        port=settings.port,
        log_level="info",
        proxy_headers=True,
        forwarded_allow_ips=settings.trusted_proxies,
    )


if __name__ == "__main__":
    main()
