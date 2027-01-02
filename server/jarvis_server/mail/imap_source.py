"""Реализация MailSource на imaplib и smtplib (stdlib, без внешних зависимостей)."""

import email
import imaplib
import logging
import smtplib
import ssl
from email.header import decode_header, make_header
from email.message import EmailMessage
from email.utils import parsedate_to_datetime, parseaddr

from ..config import Settings
from ..utils import iso_dt
from .source import AttachmentInfo, MailNotConfigured, MailSource, MailUnavailable, Message

log = logging.getLogger("jarvis.mail")


def _decode_header(value) -> str:
    if not value:
        return ""
    try:
        return str(make_header(decode_header(value)))
    except Exception:
        return str(value)


def _decode_payload(part) -> bytes:
    try:
        payload = part.get_payload(decode=True)
    except Exception:
        payload = None
    if payload is None:
        raw = part.get_payload()
        return raw.encode("utf-8", "replace") if isinstance(raw, str) else b""
    return payload


def _decode_text(part, payload: bytes) -> str:
    charset = part.get_content_charset() or "utf-8"
    try:
        return payload.decode(charset, errors="replace")
    except LookupError:
        return payload.decode("utf-8", errors="replace")


def _extract_body(msg) -> str:
    if msg.is_multipart():
        for part in msg.walk():
            if part.is_multipart():
                continue
            if part.get_content_type() == "text/plain" and not part.get_filename():
                return _decode_text(part, _decode_payload(part))
        for part in msg.walk():
            if part.is_multipart():
                continue
            if part.get_content_type() == "text/html" and not part.get_filename():
                return _decode_text(part, _decode_payload(part))
        return ""
    return _decode_text(msg, _decode_payload(msg))


def _extract_attachments(msg) -> list[tuple[str, str, bytes]]:
    result: list[tuple[str, str, bytes]] = []
    if not msg.is_multipart():
        return result
    for part in msg.walk():
        if part.is_multipart():
            continue
        fname = part.get_filename()
        if not fname:
            continue
        name = _decode_header(fname)
        result.append((name, part.get_content_type(), _decode_payload(part)))
    return result


def _message_date(msg) -> str:
    raw = msg.get("Date")
    if not raw:
        return ""
    try:
        dt = parsedate_to_datetime(str(raw))
    except (TypeError, ValueError):
        return ""
    if dt is None:
        return ""
    if dt.tzinfo is not None:
        dt = dt.astimezone().replace(tzinfo=None)
    return iso_dt(dt.replace(microsecond=0))


def parse_raw_message(uid: str, raw: bytes, flags: str = "") -> Message:
    """Разбирает сырое письмо RFC822 в Message (используется IMAP-источником и тестами)."""
    msg = email.message_from_bytes(raw)
    body = _extract_body(msg)
    attachments = [AttachmentInfo(name, len(data), ctype) for name, ctype, data in _extract_attachments(msg)]
    unread = "\\Seen" not in (flags or "")
    snippet = " ".join(body.split())[:160]
    return Message(
        id=str(uid),
        from_=_decode_header(msg.get("From")),
        to=_decode_header(msg.get("To")),
        subject=_decode_header(msg.get("Subject")),
        date=_message_date(msg),
        unread=unread,
        body_text=body,
        attachments=attachments,
        snippet=snippet,
    )


def connection_is_encrypted(server) -> bool:
    """Соединение с SMTP-сервером действительно зашифровано (блок 21, H3).

    smtplib сам поднимает исключение, если сервер не ответил 220 на STARTTLS,
    но проверка сокета остаётся страховкой: письмо не должно уйти открытым
    текстом ни при каком ответе сервера.
    """
    return isinstance(getattr(server, "sock", None), ssl.SSLSocket)


class ImapMailSource(MailSource):
    """Почта через IMAP (чтение) и SMTP (отправка). Настройки — из переменных окружения."""

    def __init__(self, settings: Settings):
        self.settings = settings

    # ----- IMAP -----

    def _connect(self):
        s = self.settings
        try:
            if s.imap_ssl:
                client = imaplib.IMAP4_SSL(s.imap_host, s.imap_port, timeout=20)
            else:
                client = imaplib.IMAP4(s.imap_host, s.imap_port, timeout=20)
            client.login(s.imap_user, s.imap_password)
            client.select(s.imap_folder, readonly=True)
            return client
        except Exception as exc:
            raise MailUnavailable(f"Не удалось подключиться к IMAP: {exc}")

    def _fetch_raw(self, client, uid: str):
        """Возвращает (flags, raw bytes) или (None, None)."""
        try:
            typ, data = client.uid("fetch", uid, "(FLAGS BODY.PEEK[])")
        except Exception as exc:
            raise MailUnavailable(f"IMAP: ошибка получения письма: {exc}")
        if typ != "OK" or not data:
            return None, None
        flags = ""
        raw = None
        for item in data:
            if isinstance(item, tuple) and len(item) >= 2:
                meta = item[0].decode("utf-8", "replace") if isinstance(item[0], bytes) else str(item[0])
                start = meta.find("FLAGS (")
                if start >= 0:
                    end = meta.find(")", start)
                    if end > start:
                        flags = meta[start + 7:end]
                raw = item[1]
                break
        if raw is None:
            return None, None
        return flags, raw

    def _all_uids(self, client) -> list[str]:
        try:
            typ, data = client.uid("search", None, "ALL")
        except Exception as exc:
            raise MailUnavailable(f"IMAP: ошибка поиска писем: {exc}")
        if typ != "OK":
            raise MailUnavailable("IMAP: поиск писем не удался")
        if not data or not data[0]:
            return []
        return [u.decode("ascii", "replace") for u in data[0].split()]

    def list_messages(self, limit=None, unread_only=False, query=None, sender=None, since=None) -> tuple[list[Message], int]:
        client = self._connect()
        try:
            uids = self._all_uids(client)
            messages: list[Message] = []
            for uid in uids:
                flags, raw = self._fetch_raw(client, uid)
                if raw is None:
                    continue
                messages.append(parse_raw_message(uid, raw, flags or ""))
        finally:
            try:
                client.logout()
            except Exception:
                pass
        q = (query or "").strip().lower()
        snd = (sender or "").strip().lower()
        since_s = (since or "").strip()[:10]
        filtered = []
        for m in messages:
            if unread_only and not m.unread:
                continue
            if snd and snd not in m.from_.lower():
                continue
            if since_s and (not m.date or m.date[:10] < since_s):
                continue
            if q and q not in f"{m.subject} {m.from_} {m.to} {m.body_text}".lower():
                continue
            filtered.append(m)
        filtered.sort(key=lambda m: (m.date, m.id), reverse=True)
        total = len(filtered)
        if limit is not None:
            filtered = filtered[:limit]
        return filtered, total

    def unread_count(self) -> int:
        client = self._connect()
        try:
            try:
                typ, data = client.uid("search", None, "UNSEEN")
            except Exception as exc:
                raise MailUnavailable(f"IMAP: ошибка поиска непрочитанных: {exc}")
            if typ != "OK" or not data or not data[0]:
                return 0
            return len(data[0].split())
        finally:
            try:
                client.logout()
            except Exception:
                pass

    def _load(self, message_id: str):
        client = self._connect()
        try:
            flags, raw = self._fetch_raw(client, str(message_id))
            if raw is None:
                return None
            return flags or "", raw
        finally:
            try:
                client.logout()
            except Exception:
                pass

    def get_message(self, message_id: str) -> Message | None:
        loaded = self._load(message_id)
        if loaded is None:
            return None
        flags, raw = loaded
        return parse_raw_message(str(message_id), raw, flags)

    def get_attachment(self, message_id: str, name: str):
        loaded = self._load(message_id)
        if loaded is None:
            return None
        _, raw = loaded
        msg = email.message_from_bytes(raw)
        for att_name, ctype, data in _extract_attachments(msg):
            if att_name == name:
                return data, ctype
        return None

    # ----- SMTP -----

    def _require_tls(self, server) -> None:
        """Блок 21 (H3): STARTTLS обязателен, отказ — это отказ от отправки.

        Раньше неудача STARTTLS гасилась (`except smtplib.SMTPException: pass`),
        и письмо вместе с паролем уходило открытым текстом. Теперь отправка
        прекращается; открытый текст допускается только при явном разрешении
        владельца `JARVIS_SMTP_ALLOW_CLEARTEXT=true`.

        В лог уходит только причина (класс исключения) — без пароля и без
        текста письма.
        """
        allow_cleartext = bool(getattr(self.settings, "smtp_allow_cleartext", False))
        failure = "соединение не зашифровано после STARTTLS"
        encrypted = False
        try:
            server.starttls()
            encrypted = connection_is_encrypted(server)
        except Exception as exc:
            failure = type(exc).__name__
        if encrypted:
            return
        if allow_cleartext:
            log.warning(
                "SMTP %s:%s: STARTTLS не удался (%s); письмо отправляется открытым "
                "текстом по разрешению JARVIS_SMTP_ALLOW_CLEARTEXT",
                self.settings.smtp_host,
                self.settings.smtp_port,
                failure,
            )
            return
        log.error(
            "SMTP %s:%s: STARTTLS не удался (%s); письмо не отправлено",
            self.settings.smtp_host,
            self.settings.smtp_port,
            failure,
        )
        try:
            server.quit()
        except Exception:
            pass
        raise MailUnavailable(
            "SMTP: не удалось включить шифрование (STARTTLS), письмо не отправлено. "
            "Проверьте настройки SMTP или явно разрешите открытый текст: "
            "JARVIS_SMTP_ALLOW_CLEARTEXT=true"
        )

    def send(self, to: str, subject: str, text: str) -> None:
        s = self.settings
        if not s.smtp_configured:
            raise MailNotConfigured("Отправка почты не настроена: задайте JARVIS_SMTP_HOST, JARVIS_SMTP_USER, JARVIS_SMTP_PASSWORD")
        sender_addr = s.smtp_user or s.imap_user
        _, addr = parseaddr(sender_addr)
        if not addr:
            addr = sender_addr
        msg = EmailMessage()
        msg["From"] = sender_addr
        msg["To"] = to
        msg["Subject"] = subject
        msg.set_content(text or "")
        try:
            if s.smtp_ssl:
                server = smtplib.SMTP_SSL(s.smtp_host, s.smtp_port, timeout=20)
            else:
                server = smtplib.SMTP(s.smtp_host, s.smtp_port, timeout=20)
                self._require_tls(server)
            try:
                if s.smtp_user and s.smtp_password:
                    server.login(s.smtp_user, s.smtp_password)
                server.send_message(msg)
            finally:
                try:
                    server.quit()
                except Exception:
                    pass
        except MailNotConfigured:
            raise
        except MailUnavailable:
            raise
        except Exception as exc:
            raise MailUnavailable(f"Не удалось отправить письмо: {exc}")
