"""Интерфейс источника почты MailSource и модель письма."""

from abc import ABC, abstractmethod
from dataclasses import dataclass, field


class MailNotConfigured(Exception):
    """Почта или отправка не настроены (503 not_configured)."""


class MailUnavailable(Exception):
    """Почтовый сервер недоступен или вернул ошибку."""


@dataclass
class AttachmentInfo:
    name: str
    size: int
    content_type: str


@dataclass
class Message:
    id: str
    from_: str
    to: str
    subject: str
    date: str
    unread: bool
    body_text: str = ""
    attachments: list[AttachmentInfo] = field(default_factory=list)
    snippet: str = ""

    def snippet_text(self) -> str:
        if self.snippet:
            return self.snippet
        text = " ".join((self.body_text or "").split())
        return text[:160]

    def to_list_item(self) -> dict:
        return {
            "id": self.id,
            "from": self.from_,
            "to": self.to,
            "subject": self.subject,
            "date": self.date,
            "unread": self.unread,
            "has_attachments": bool(self.attachments),
            "snippet": self.snippet_text(),
        }

    def to_full(self) -> dict:
        return {
            "id": self.id,
            "from": self.from_,
            "to": self.to,
            "subject": self.subject,
            "date": self.date,
            "unread": self.unread,
            "body_text": self.body_text,
            "attachments": [
                {"name": a.name, "size": a.size, "content_type": a.content_type} for a in self.attachments
            ],
        }


class MailSource(ABC):
    """Источник писем. Все методы синхронные."""

    @abstractmethod
    def list_messages(
        self,
        limit: int | None = None,
        unread_only: bool = False,
        query: str | None = None,
        sender: str | None = None,
        since: str | None = None,
    ) -> tuple[list[Message], int]:
        """Возвращает (письма, общее число подходящих без учёта limit)."""

    @abstractmethod
    def unread_count(self) -> int:
        ...

    @abstractmethod
    def get_message(self, message_id: str) -> Message | None:
        ...

    @abstractmethod
    def get_attachment(self, message_id: str, name: str) -> tuple[bytes, str] | None:
        """Возвращает (байты, content_type) или None."""

    @abstractmethod
    def send(self, to: str, subject: str, text: str) -> None:
        ...

    def close(self) -> None:
        return None


def create_mail_source(settings):
    """По настройкам выбирает реализацию; None — IMAP не настроен."""
    if not settings.imap_configured:
        return None
    from .imap_source import ImapMailSource

    return ImapMailSource(settings)
