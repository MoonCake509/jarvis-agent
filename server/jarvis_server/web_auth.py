"""Сессии веб-клиента: серверное хранилище случайных идентификаторов в памяти процесса.

Блок 19: попытки входа ограничены — 10 неудачных попыток за 5 минут, дальше
429 с Retry-After. Успешный вход сбрасывает счётчик.

Блок 20: лимит считается по реальному клиенту, а не по адресу прокси. За
прокси (Caddy в Docker) все посетители приходят с одного адреса, и десять
чужих попыток закрывали бы вход владельцу. Адрес берётся из X-Forwarded-For
только если запрос пришёл от доверенного прокси, и только справа налево —
подделанные значения игнорируются. Ключ счётчика — (адрес клиента, username);
кроме того, на один адрес есть общий потолок, чтобы смена username не обходила
лимит.
"""

import hashlib
import ipaddress
import secrets
import threading
import time

from .config import DEFAULT_TRUSTED_PROXIES

SESSION_COOKIE = "jarvis_session"
SESSION_TTL_SECONDS = 7 * 24 * 3600

LOGIN_ATTEMPTS = 10
LOGIN_WINDOW_SECONDS = 300
# Потолок на один адрес: username приходит от клиента, и без потолка его
# смена обходила бы лимит. При входе только по токену username пустой, и
# счётчики совпадают — поведение прежнее (10 попыток на адрес).
IP_ATTEMPTS = 30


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


# ---------- ограничение попыток входа (блок 19, блок 20) ----------


def ensure_attempts(app) -> dict:
    attempts = getattr(app.state, "login_attempts", None)
    if attempts is None:
        attempts = {}
        app.state.login_attempts = attempts
    return attempts


def parse_trusted_proxies(raw: str) -> list:
    """Сети, от которых можно верить X-Forwarded-For: адреса и CIDR через запятую."""
    nets = []
    for part in str(raw or "").replace(";", ",").replace(" ", ",").split(","):
        item = part.strip()
        if not item:
            continue
        try:
            nets.append(ipaddress.ip_network(item, strict=False))
        except ValueError:
            continue
    return nets


def _trusted_networks(request) -> list:
    app = getattr(request, "app", None)
    settings = getattr(getattr(app, "state", None), "settings", None)
    raw = getattr(settings, "trusted_proxies", None)
    return parse_trusted_proxies(raw if raw else DEFAULT_TRUSTED_PROXIES)


def _is_trusted(host: str, nets: list) -> bool:
    if not host:
        return False
    try:
        address = ipaddress.ip_address(host)
    except ValueError:
        return False
    return any(address in net for net in nets)


def _valid_ip(value) -> str | None:
    """Нормализованный IP-адрес или None, если значение не является адресом."""
    try:
        return str(ipaddress.ip_address(str(value).strip()))
    except ValueError:
        return None


def client_ip(request) -> str:
    """Адрес реального клиента (блок 20, блок 21).

    X-Forwarded-For читается только от доверенного прокси и только справа
    налево: правый элемент добавил наш прокси, всё, что левее, мог прислать
    кто угодно. Без доверенного прокси — адрес соединения.

    Блок 21: элементы, которые не являются IP-адресами (мусор в заголовке),
    пропускаются — иначе они попадали в ключ счётчика попыток входа.
    """
    client = getattr(request, "client", None)
    peer = getattr(client, "host", None) or "unknown"
    nets = _trusted_networks(request)
    if not _is_trusted(peer, nets):
        return peer
    forwarded = request.headers.get("x-forwarded-for") or ""
    chain = [item.strip() for item in forwarded.split(",") if item.strip()]
    for candidate in reversed(chain):
        address = _valid_ip(candidate)
        if address is None:
            continue
        if not _is_trusted(address, nets):
            return address
    return peer


def forwarded_proto(request) -> str | None:
    """Схема исходного запроса по X-Forwarded-Proto (блок 21, M1).

    Заголовок читается только от доверенного прокси. Возвращает "https"/"http",
    либо None, если прокси не доверенный, заголовка нет или в нём мусор.
    """
    client = getattr(request, "client", None)
    peer = getattr(client, "host", None) or ""
    nets = _trusted_networks(request)
    if not _is_trusted(peer, nets):
        return None
    raw = request.headers.get("x-forwarded-proto") or ""
    values = [item.strip().lower() for item in raw.split(",") if item.strip()]
    if not values or any(v not in ("http", "https") for v in values):
        return None
    return "https" if all(v == "https" for v in values) else "http"


def _norm_username(username: str) -> str:
    return str(username or "").strip().lower()


# Блок 21: счётчики попыток входа читаются и меняются из разных потоков
# (синхронные обработчики FastAPI выполняются в пуле потоков).
_ATTEMPTS_LOCK = threading.RLock()


def _window(attempts: dict, key) -> list:
    with _ATTEMPTS_LOCK:
        now = time.time()
        window = [t for t in attempts.get(key, []) if now - t < LOGIN_WINDOW_SECONDS]
        attempts[key] = window
        return window


def _retry_after(window: list, limit: int) -> int:
    if len(window) < limit:
        return 0
    oldest = min(window)
    return max(1, int(LOGIN_WINDOW_SECONDS - (time.time() - oldest)) + 1)


def _prune(attempts: dict, now: float) -> None:
    stale = [
        key
        for key, window in attempts.items()
        if not window or now - max(window) >= LOGIN_WINDOW_SECONDS
    ]
    for key in stale:
        attempts.pop(key, None)


def login_retry_after(request, username: str = "") -> int:
    """Сколько секунд ждать до следующей попытки; 0 — пробовать можно."""
    with _ATTEMPTS_LOCK:
        attempts = ensure_attempts(request.app)
        ip = client_ip(request)
        return max(
            _retry_after(_window(attempts, (ip, _norm_username(username))), LOGIN_ATTEMPTS),
            _retry_after(_window(attempts, (ip, None)), IP_ATTEMPTS),
        )


def register_failed_login(request, username: str = "") -> None:
    with _ATTEMPTS_LOCK:
        attempts = ensure_attempts(request.app)
        ip = client_ip(request)
        now = time.time()
        for key in ((ip, _norm_username(username)), (ip, None)):
            window = _window(attempts, key)
            window.append(now)
            attempts[key] = window
        _prune(attempts, now)


def reset_login_attempts(request, username: str = "") -> None:
    with _ATTEMPTS_LOCK:
        attempts = ensure_attempts(request.app)
        ip = client_ip(request)
        attempts.pop((ip, _norm_username(username)), None)
        attempts.pop((ip, None), None)