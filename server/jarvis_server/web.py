"""Тонкий веб-клиент (десктоп и браузер): статические страницы /web/* и JSON для них /api/v1/web/*.

Страницы без фреймворков и без внешних CDN: файлы лежат в server/web/.
Доступ: сессионная HttpOnly-cookie после POST /web/login с токеном сервера;
JSON-эндпоинты /api/v1/web/* принимают и Bearer-токен, и сессионную cookie.
"""

import json
from pathlib import Path
from urllib.parse import parse_qs

from fastapi import APIRouter, Depends, Request
from fastapi.responses import HTMLResponse, JSONResponse, RedirectResponse, Response

from . import clock
from .auth import constant_time_equal
from .deps import get_conn, get_settings
from .digest import build_digest
from .errors import error_body, not_found, validation_error
from .finance import service as finance_service
from .health import build_summary as health_summary
from .tasks import task_to_dict
from .tracker import METRIC_KINDS, metric_to_dict
from .utils import parse_date
from .web_auth import (
    SESSION_COOKIE,
    create_session,
    drop_session,
    forwarded_proto,
    has_valid_session,
    login_retry_after,
    register_failed_login,
    reset_login_attempts,
)

WEB_DIR = Path(__file__).resolve().parent.parent / "web"

ASSETS = {
    "app.css": "text/css; charset=utf-8",
    "app.js": "application/javascript; charset=utf-8",
}

pages_router = APIRouter(tags=["web"])
api_router = APIRouter(prefix="/web", tags=["web"])


def _page(name: str) -> HTMLResponse:
    path = WEB_DIR / name
    if not path.exists():
        raise not_found("Страница веб-клиента не найдена")
    return HTMLResponse(path.read_text(encoding="utf-8"))


def _cookie_secure(request: Request, settings) -> bool:
    """Блок 21 (M1): флаг Secure для сессионной cookie.

    За TLS-терминацией (Caddy) схема запроса к серверу — http, хотя браузер
    общается по https, и cookie без Secure уезжала бы по открытому соединению.

    Режимы `JARVIS_COOKIE_SECURE`:
    * `auto` (по умолчанию) — Secure, если схема запроса https либо доверенный
      прокси сообщил `X-Forwarded-Proto: https`;
    * `true` / `false` — безусловно.
    """
    mode = str(getattr(settings, "cookie_secure", "auto") or "auto").strip().lower()
    if mode == "true":
        return True
    if mode == "false":
        return False
    if request.url.scheme == "https":
        return True
    return forwarded_proto(request) == "https"


def _login_page_with_error(message: str, status_code: int = 401) -> HTMLResponse:
    path = WEB_DIR / "login.html"
    if not path.exists():
        raise not_found("Страница веб-клиента не найдена")
    html = path.read_text(encoding="utf-8")
    marker = '<div id="login-error" class="error" hidden></div>'
    html = html.replace(marker, f'<div id="login-error" class="error">{message}</div>')
    return HTMLResponse(html, status_code=status_code)


@pages_router.get("/web")
def web_root():
    return RedirectResponse("/web/", status_code=302)


@pages_router.get("/web/")
def web_index():
    return _page("digest.html")


@pages_router.get("/web/login")
def web_login_page(request: Request):
    if has_valid_session(request):
        return RedirectResponse("/web/", status_code=302)
    return _page("login.html")


@pages_router.post("/web/login")
async def web_login(request: Request, settings=Depends(get_settings)):
    content_type = (request.headers.get("content-type") or "").lower()
    raw = await request.body()
    token = None
    username = ""
    is_json = "application/json" in content_type
    if is_json:
        try:
            data = json.loads(raw.decode("utf-8") or "{}")
            if isinstance(data, dict):
                token = data.get("token")
                raw_user = data.get("username")
                username = str(raw_user).strip() if raw_user is not None else ""
        except (ValueError, UnicodeDecodeError):
            token = None
    else:
        form = parse_qs(raw.decode("utf-8", errors="replace"))
        token = (form.get("token") or [None])[0]
        username = ((form.get("username") or [""])[0] or "").strip()
    value = str(token).strip() if token is not None else ""
    retry_after = login_retry_after(request, username)
    if retry_after > 0:
        message = "Слишком много попыток входа. Повторите позже."
        if is_json:
            resp429: Response = JSONResponse(
                status_code=429, content=error_body("too_many_requests", message)
            )
        else:
            resp429 = _login_page_with_error(message, status_code=429)
        resp429.headers["Retry-After"] = str(retry_after)
        return resp429
    if not value or not constant_time_equal(value, settings.token):
        register_failed_login(request, username)
        if is_json:
            return JSONResponse(status_code=401, content=error_body("unauthorized", "Неверный токен"))
        return _login_page_with_error("Неверный токен")
    reset_login_attempts(request, username)
    sid = create_session(request)
    if is_json:
        resp: Response = JSONResponse({"ok": True})
    else:
        resp = RedirectResponse("/web/", status_code=303)
    # Secure ставится при https либо по X-Forwarded-Proto от доверенного прокси
    # (блок 21, M1): по http браузер отбросил бы cookie.
    secure = _cookie_secure(request, settings)
    resp.set_cookie(
        SESSION_COOKIE, sid, httponly=True, samesite="lax", secure=secure, path="/"
    )
    return resp


@pages_router.post("/web/logout")
def web_logout(request: Request):
    sid = request.cookies.get(SESSION_COOKIE)
    if sid:
        drop_session(request, sid)
    resp = RedirectResponse("/web/login", status_code=303)
    resp.delete_cookie(SESSION_COOKIE, path="/")
    return resp


@pages_router.get("/web/logout")
def web_logout_get(request: Request):
    sid = request.cookies.get(SESSION_COOKIE)
    if sid:
        drop_session(request, sid)
    resp = RedirectResponse("/web/login", status_code=303)
    resp.delete_cookie(SESSION_COOKIE, path="/")
    return resp


@pages_router.get("/web/finance")
def web_finance_page():
    return _page("finance.html")


@pages_router.get("/web/health")
def web_health_page():
    return _page("health.html")


@pages_router.get("/web/tasks")
def web_tasks_page():
    return _page("tasks.html")


@pages_router.get("/web/assets/{name}")
def web_asset(name: str):
    media = ASSETS.get(name)
    if media is None:
        raise not_found("Файл не найден")
    path = WEB_DIR / "assets" / name
    if not path.exists():
        raise not_found("Файл не найден")
    return Response(content=path.read_text(encoding="utf-8"), media_type=media)


# ---------- JSON для страниц ----------

def _date_param(date_str: str | None):
    if date_str is None or not str(date_str).strip():
        return clock.today()
    try:
        return parse_date(date_str)
    except ValueError as exc:
        raise validation_error(f"date: {exc}")


@api_router.get("/summary")
def web_summary(period: str = "day", date: str | None = None, conn=Depends(get_conn)):
    p = (period or "day").strip().lower()
    if p not in ("day", "week"):
        raise validation_error("period: допустимо day или week")
    d = _date_param(date)
    dg = build_digest(conn, "week" if p == "week" else "evening", d)
    return {
        "period": p,
        "kind": dg["kind"],
        "date": dg["date"],
        "generated_at": dg["generated_at"],
        "sections": dg["sections"],
        "text": dg["text"],
    }


@api_router.get("/finance")
def web_finance(period: str = "week", date: str | None = None, conn=Depends(get_conn)):
    d = _date_param(date)
    p = (period or "week").strip().lower()
    try:
        summary = finance_service.build_summary(conn, p, d)
    except ValueError as exc:
        raise validation_error(str(exc))
    subs = finance_service.list_subscriptions(conn)["items"]
    return {
        "period": p,
        "date": d.isoformat(),
        "summary": summary,
        "total": summary["total"],
        "count": summary["count"],
        "by_category": summary["by_category"],
        "subscriptions": subs,
    }


@api_router.get("/health")
def web_health(date: str | None = None, conn=Depends(get_conn)):
    d = _date_param(date)
    summary = health_summary(conn, d)
    tracker_items = []
    for kind in METRIC_KINDS:
        row = conn.execute(
            "SELECT * FROM tracker_metrics WHERE kind = ? ORDER BY at DESC, id DESC LIMIT 1", (kind,)
        ).fetchone()
        if row is not None:
            tracker_items.append(metric_to_dict(row))
    return {**summary, "tracker": tracker_items}


@api_router.get("/tasks")
def web_tasks(conn=Depends(get_conn)):
    rows = conn.execute("SELECT * FROM tasks ORDER BY id").fetchall()
    items = [task_to_dict(r) for r in rows]
    sync_rows = conn.execute(
        "SELECT * FROM sync_entities WHERE deleted = 0 AND type IN ('task', 'reminder', 'alarm') ORDER BY updated_at ASC, id ASC"
    ).fetchall()
    sync_items = []
    for r in sync_rows:
        payload = None
        if r["payload"]:
            try:
                payload = json.loads(r["payload"])
            except (ValueError, TypeError):
                payload = None
        sync_items.append(
            {
                "type": r["type"],
                "id": r["id"],
                "updated_at": r["updated_at"],
                "version": int(r["version"]),
                "payload": payload,
            }
        )
    return {
        "items": items,
        "sync_items": sync_items,
        "total": len(items) + len(sync_items),
    }
