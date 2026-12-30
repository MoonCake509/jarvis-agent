"""Сборка FastAPI-приложения: middleware авторизации, обработчики ошибок, роутеры."""

from fastapi import FastAPI
from fastapi.responses import JSONResponse
from starlette.middleware.base import BaseHTTPMiddleware

from . import __version__
from .auth import authorize, ensure_token, router as auth_router
from .backup import router as backup_router
from .config import Settings
from .db import init_db
from .documents import router as documents_router
from .errors import error_body, install_error_handlers
from .finance.router import router as finance_router
from .health import router as health_router
from .mail.router import router as mail_router
from .mail.source import create_mail_source
from .sync import router as sync_router
from .tasks import router as tasks_router
from .travel import router as travel_router

API_PREFIX = "/api/v1"


class AuthMiddleware(BaseHTTPMiddleware):
    """Проверяет Bearer-токен для каждого запроса: открытых эндпоинтов нет."""

    def __init__(self, app, token: str):
        super().__init__(app)
        self.token = token

    async def dispatch(self, request, call_next):
        denied = authorize(request.headers.get("authorization"), self.token)
        if denied is not None:
            status, code, message = denied
            return JSONResponse(status_code=status, content=error_body(code, message))
        return await call_next(request)


def create_app(settings: Settings | None = None, mail_source=None) -> FastAPI:
    if settings is None:
        settings = Settings.from_env()
    ensure_token(settings)
    settings.data_dir.mkdir(parents=True, exist_ok=True)
    init_db(settings.db_path)

    app = FastAPI(
        title="Jarvis Server",
        version=__version__,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
    )
    app.state.settings = settings
    app.state.mail_source = mail_source if mail_source is not None else create_mail_source(settings)

    app.add_middleware(AuthMiddleware, token=settings.token)
    install_error_handlers(app)

    for router in (
        auth_router,
        finance_router,
        mail_router,
        documents_router,
        health_router,
        travel_router,
        tasks_router,
        backup_router,
        sync_router,
    ):
        app.include_router(router, prefix=API_PREFIX)

    return app
