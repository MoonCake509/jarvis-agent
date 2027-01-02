"""Настройки сервера из переменных окружения."""

import os
from dataclasses import dataclass, field
from pathlib import Path

DEFAULT_PORT = 8150

# Блок 20: кому веб-клиент верит в X-Forwarded-For.
# Блок 21: по умолчанию только петля. Вся сеть Docker (172.16.0.0/12) была
# слишком широкой: любой контейнер на том же мосту мог подставить заголовок.
# Сеть прокси задаётся явно через JARVIS_TRUSTED_PROXIES (см. deploy/docker-compose.yml).
DEFAULT_TRUSTED_PROXIES = "127.0.0.1,::1"


def _env_bool(name: str, default: bool) -> bool:
    v = os.environ.get(name)
    if v is None or v.strip() == "":
        return default
    return v.strip().lower() in ("1", "true", "yes", "on")


def _env_cookie_secure(name: str) -> str:
    """Режим флага Secure для сессионной cookie: auto | true | false."""
    v = (os.environ.get(name) or "").strip().lower()
    if v in ("true", "1", "yes", "on"):
        return "true"
    if v in ("false", "0", "no", "off"):
        return "false"
    return "auto"


def _env_int(name: str, default: int) -> int:
    v = os.environ.get(name)
    if v is None or v.strip() == "":
        return default
    try:
        return int(v.strip())
    except ValueError:
        return default


@dataclass
class Settings:
    host: str = "127.0.0.1"
    port: int = DEFAULT_PORT
    token: str = ""
    db_path: Path = field(default_factory=lambda: Path("data/jarvis.db"))
    backup_key: str | None = None
    imap_host: str = ""
    imap_port: int = 993
    imap_ssl: bool = True
    imap_user: str = ""
    imap_password: str = ""
    imap_folder: str = "INBOX"
    smtp_host: str = ""
    smtp_port: int = 465
    smtp_ssl: bool = True
    smtp_user: str = ""
    smtp_password: str = ""
    # Блок 21 (H3): отправлять письмо открытым текстом, если STARTTLS не удался,
    # можно только при явном разрешении владельца.
    smtp_allow_cleartext: bool = False
    # Блок 21 (M1): auto — Secure по схеме запроса или по X-Forwarded-Proto от
    # доверенного прокси; true/false — безусловно.
    cookie_secure: str = "auto"
    trusted_proxies: str = DEFAULT_TRUSTED_PROXIES

    @property
    def data_dir(self) -> Path:
        return Path(self.db_path).parent

    @property
    def backups_dir(self) -> Path:
        return self.data_dir / "backups"

    @property
    def token_file(self) -> Path:
        return self.data_dir / "token.txt"

    @property
    def imap_configured(self) -> bool:
        return bool(self.imap_host and self.imap_user and self.imap_password)

    @property
    def smtp_configured(self) -> bool:
        return bool(self.smtp_host)

    @classmethod
    def from_env(cls) -> "Settings":
        db = os.environ.get("JARVIS_DB", "").strip()
        key = os.environ.get("JARVIS_BACKUP_KEY", "").strip()
        imap_user = os.environ.get("JARVIS_IMAP_USER", "").strip()
        imap_password = os.environ.get("JARVIS_IMAP_PASSWORD", "")
        smtp_password = os.environ.get("JARVIS_SMTP_PASSWORD", "")
        return cls(
            host=os.environ.get("JARVIS_HOST", "127.0.0.1").strip() or "127.0.0.1",
            port=_env_int("JARVIS_PORT", DEFAULT_PORT),
            token=os.environ.get("JARVIS_TOKEN", "").strip(),
            db_path=Path(db) if db else Path("data/jarvis.db"),
            backup_key=key or None,
            imap_host=os.environ.get("JARVIS_IMAP_HOST", "").strip(),
            imap_port=_env_int("JARVIS_IMAP_PORT", 993),
            imap_ssl=_env_bool("JARVIS_IMAP_SSL", True),
            imap_user=imap_user,
            imap_password=imap_password,
            imap_folder=os.environ.get("JARVIS_IMAP_FOLDER", "INBOX").strip() or "INBOX",
            smtp_host=os.environ.get("JARVIS_SMTP_HOST", "").strip(),
            smtp_port=_env_int("JARVIS_SMTP_PORT", 465),
            smtp_ssl=_env_bool("JARVIS_SMTP_SSL", True),
            smtp_user=os.environ.get("JARVIS_SMTP_USER", "").strip() or imap_user,
            smtp_password=smtp_password or imap_password,
            smtp_allow_cleartext=_env_bool("JARVIS_SMTP_ALLOW_CLEARTEXT", False),
            cookie_secure=_env_cookie_secure("JARVIS_COOKIE_SECURE"),
            trusted_proxies=os.environ.get("JARVIS_TRUSTED_PROXIES", "").strip()
            or DEFAULT_TRUSTED_PROXIES,
        )
