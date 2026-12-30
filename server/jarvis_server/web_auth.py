"""Сессии веб-клиента: серверное хранилище случайных идентификаторов в памяти процесса."""

import hashlib
import secrets
import time

SESSION_COOKIE = "jarvis_session"
SESSION_TTL_SECONDS = 7 * 24 * 3600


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
