"""Аутентификация по Bearer-токену (constant-time сравнение)."""

import hashlib
import hmac
import secrets

from fastapi import APIRouter

from . import API_VERSION
from .config import Settings

router = APIRouter(prefix="/auth", tags=["auth"])


@router.get("/check")
def auth_check() -> dict:
    return {"ok": True, "version": API_VERSION}


def constant_time_equal(a: str, b: str) -> bool:
    """Сравнение токенов за постоянное время (сравниваются SHA-256 дайджесты)."""
    da = hashlib.sha256(a.encode("utf-8")).digest()
    db = hashlib.sha256(b.encode("utf-8")).digest()
    return hmac.compare_digest(da, db)


def load_or_create_token(settings: Settings) -> tuple[str, bool]:
    """Возвращает (токен, создан_ли_файл). Токен из JARVIS_TOKEN приоритетнее файла."""
    if settings.token:
        return settings.token, False
    path = settings.token_file
    if path.exists():
        existing = path.read_text(encoding="utf-8").strip()
        if existing:
            return existing, False
    path.parent.mkdir(parents=True, exist_ok=True)
    token = secrets.token_urlsafe(32)
    path.write_text(token + "\n", encoding="utf-8")
    return token, True


def ensure_token(settings: Settings) -> str:
    """Гарантирует наличие токена; при автосоздании печатает подсказку."""
    token, created = load_or_create_token(settings)
    if not settings.token:
        settings.token = token
    if created:
        print(f"[jarvis] Токен не задан (JARVIS_TOKEN). Создан новый токен и сохранён в {settings.token_file}", flush=True)
        print(f"[jarvis] Токен: {token}", flush=True)
    return settings.token


def authorize(header: str | None, expected: str) -> tuple[int, str, str] | None:
    """Проверяет заголовок Authorization. None — доступ разрешён, иначе (статус, код, сообщение)."""
    if not expected:
        return 401, "unauthorized", "Токен сервера не настроен"
    if not header:
        return 401, "unauthorized", "Требуется авторизация: заголовок Authorization: Bearer <токен>"
    parts = header.strip().split(None, 1)
    if len(parts) != 2 or parts[0].lower() != "bearer":
        return 401, "unauthorized", "Неверный формат заголовка Authorization: ожидается Bearer <токен>"
    token = parts[1].strip()
    if not token:
        return 401, "unauthorized", "Пустой токен в заголовке Authorization"
    if not constant_time_equal(token, expected):
        return 403, "forbidden", "Неверный токен"
    return None
