"""Мок-источник почты для тестов и локальной отладки (без сети)."""

from .source import AttachmentInfo, MailNotConfigured, MailSource, Message


def _snippet(text: str) -> str:
    return " ".join((text or "").split())[:160]


class MockMailSource(MailSource):
    def __init__(self, messages: list[Message] | None = None, attachments: dict | None = None, smtp: bool = True):
        self._messages: dict[str, Message] = {}
        for m in messages or []:
            if not m.snippet:
                m.snippet = _snippet(m.body_text)
            self._messages[m.id] = m
        # attachments: {(message_id, name): (bytes, content_type)}
        self._attachments: dict[tuple[str, str], tuple[bytes, str]] = dict(attachments or {})
        self.smtp = smtp
        self.sent: list[dict] = []

    def list_messages(self, limit=None, unread_only=False, query=None, sender=None, since=None) -> tuple[list[Message], int]:
        result = []
        q = (query or "").strip().lower()
        snd = (sender or "").strip().lower()
        since_s = (since or "").strip()
        for m in self._messages.values():
            if unread_only and not m.unread:
                continue
            if snd and snd not in m.from_.lower():
                continue
            if since_s and (not m.date or m.date[:10] < since_s[:10]):
                continue
            if q:
                hay = f"{m.subject} {m.from_} {m.to} {m.body_text}".lower()
                if q not in hay:
                    continue
            result.append(m)
        result.sort(key=lambda m: (m.date, m.id), reverse=True)
        total = len(result)
        if limit is not None:
            result = result[:limit]
        return result, total

    def unread_count(self) -> int:
        return sum(1 for m in self._messages.values() if m.unread)

    def get_message(self, message_id: str) -> Message | None:
        return self._messages.get(str(message_id))

    def get_attachment(self, message_id: str, name: str):
        return self._attachments.get((str(message_id), name))

    def send(self, to: str, subject: str, text: str) -> None:
        if not self.smtp:
            raise MailNotConfigured("SMTP не настроен: задайте JARVIS_SMTP_HOST")
        self.sent.append({"to": to, "subject": subject, "text": text})
