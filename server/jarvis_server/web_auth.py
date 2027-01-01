"""Сессии веб-клиента: серверное хранилище случайных идентификаторов в памяти процесса.

Блок 19: попытки входа ограничены — 10 неудачных попыток за 5 минут с одного
адреса, дальше 429 с Retry-After. Успешный вход сбрасывает счётчик.
"""

import hashlib
import secrets
import time

SESSION_COOKIE = "jarvis_session"
SESSION_TTL_SECONDS = 7 * 24 * 3600

LOGIN_ATTEMPTS = 10
LOGIN_WINDOW_SECONDS = 300


def ensure_sessions(app) -> dict:
    sessions = getattr(app.state, "sessions", None)
    if sessions is None:
        sessions = {}
        app.state.sessions = sessions
    return sessions


def _key(sid: str) -> str:
    return hashlib.sha256(sid.encode("utf-8")).hexdigest()


def create_session(request) -> str:
    sessions = ensure_sessions(request.app)
    now = time.time()
    expired = [k for k, exp in sessions.items() if exp <= now]
    for k in expired:
        sessions.pop(k, None)
    sid = secrets.token_urlsafe(32)
    sessions[_key(sid)] = now + SESSION_TTL_SECONDS
    return sid


def drop_session(request, sid: str) -> None:
    sessions = ensure_sessions(request.app)
    sessions.pop(_key(sid), None)


def has_valid_session(request) -> bool:
    sid = request.cookies.get(SESSION_COOKIE)
    if not sid:
        return False
    sessions = ensure_sessions(request.app)
    key = _key(sid)
    exp = sessions.get(key)
    if exp is None:
        return False
    if exp <= time.time():
        sessions.pop(key, None)
        return False
    return True


# ---------- ограничение попыток входа (блок 19) ----------


def ensure_attempts(app) -> dict:
    attempts = getattr(app.state, "login_attempts", None)
    if attempts is None:
        attempts = {}
        app.state.login_attempts = attempts
    return attempts


def _attempt_key(request) -> str:
    """Веб-клиент входит только по токену, логина нет: ключ — адрес клиента."""
    client = getattr(request, "client", None)
    return getattr(client, "host", None) or "unknown"


def _window(request) -> list:
    attempts = ensure_attempts(request.app)
    now = time.time()
    key = _attempt_key(request)
    window = [t for t in attempts.get(key, []) if now - t < LOGIN_WINDOW_SECONDS]
    attempts[key] = window
    return window


def login_retry_after(request) -> int:
    """Сколько секунд ждать до следующей попытки; 0 — пробовать можно."""
    window = _window(request)
    if len(window) < LOGIN_ATTEMPTS:
        return 0
    oldest = min(window)
    return max(1, int(LOGIN_WINDOW_SECONDS - (time.time() - oldest)) + 1)


def register_failed_login(request) -> None:
    attempts = ensure_attempts(request.app)
    key = _attempt_key(request)
    window = _window(request)
    window.append(time.time())
    attempts[key] = window


def reset_login_attempts(request) -> None:
    ensure_attempts(request.app).pop(_attempt_key(request), None)
