"""Сборка FastAPI-приложения: middleware авторизации, обработчики ошибок, роутеры."""

from fastapi import FastAPI
from fastapi.responses import JSONResponse, RedirectResponse
from starlette.middleware.base import BaseHTTPMiddleware

from . import __version__
from .anomalies import router as anomalies_router
from .auth import authorize, ensure_token, router as auth_router
from .backup import router as backup_router
from .config import Settings
from .db import init_db
from .digest import router as digest_router
from .documents import router as documents_router
from .errors import error_body, install_error_handlers
from .finance.router import router as finance_router
from .health import router as health_router
from .mail.router import router as mail_router
from .mail.source import create_mail_source
from .sync import router as sync_router
from .tasks import router as tasks_router
from .tracker import tracker_router, weather_router
from .travel import router as travel_router
from .web import api_router as web_api_router
from .web import pages_router as web_pages_router
from .web_auth import ensure_sessions, has_valid_session

API_PREFIX = "/api/v1"


class AuthMiddleware(BaseHTTPMiddleware):
    """Авторизация запросов.

    API — по Bearer-токену (закрытых эндпоинтов нет). Веб-клиент: страницы /web/*
    требуют сессионную cookie (кроме входа и статики, без неё — редирект на /web/login),
    а JSON-эндпоинты /api/v1/web/* принимают и Bearer-токен, и сессионную cookie.
    """

    def __init__(self, app, token: str):
        super().__init__(app)
        self.token = token

    async def dispatch(self, request, call_next):
        path = request.url.path
        if path == "/web" or path.startswith("/web/"):
            if path == "/web/login" or path.startswith("/web/assets/"):
                return await call_next(request)
            if not has_valid_session(request):
                if request.method in ("GET", "HEAD"):
                    return RedirectResponse("/web/login", status_code=302)
                return JSONResponse(status_code=401, content=error_body("unauthorized", "Требуется вход в веб-клиент"))
            return await call_next(request)
        if path.startswith(API_PREFIX + "/web/"):
            header = request.headers.get("authorization")
            if header:
                denied = authorize(header, self.token)
                if denied is not None:
                    status, code, message = denied
                    return JSONResponse(status_code=status, content=error_body(code, message))
                return await call_next(request)
            if has_valid_session(request):
                return await call_next(request)
            return JSONResponse(
                status_code=401,
                content=error_body("unauthorized", "Требуется авторизация: Bearer-токен или сессия веб-клиента"),
            )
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
    ensure_sessions(app)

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
        digest_router,
        anomalies_router,
        tracker_router,
        weather_router,
        web_api_router,
    ):
        app.include_router(router, prefix=API_PREFIX)

    app.include_router(web_pages_router)

    return app
