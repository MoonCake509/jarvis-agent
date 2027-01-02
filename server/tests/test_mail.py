import smtplib
import ssl
from datetime import date, timedelta
from email.message import EmailMessage
from email.header import Header
from types import SimpleNamespace

import pytest

from conftest import API, make_client
from jarvis_server.config import Settings
from jarvis_server.mail.imap_source import ImapMailSource, connection_is_encrypted, parse_raw_message
from jarvis_server.mail.mock_source import MockMailSource
from jarvis_server.mail.source import MailNotConfigured, MailUnavailable, create_mail_source
from jarvis_server.mail.source import AttachmentInfo, Message


def _today_iso(hour=10):
    return f"{date.today().isoformat()}T{hour:02d}:00:00"


def build_mock(smtp=True):
    today = date.today()
    yesterday = today - timedelta(days=1)
    messages = [
        Message(
            id="1", from_="Анна <anna@example.ru>", to="me@example.ru", subject="Отпуск",
            date=f"{today.isoformat()}T09:00:00", unread=True, body_text="Привет! Во сколько летим?",
            attachments=[AttachmentInfo("план.txt", 5, "text/plain")],
        ),
        Message(
            id="2", from_="Банк <bank@example.ru>", to="me@example.ru", subject="Выписка",
            date=f"{today.isoformat()}T11:00:00", unread=False, body_text="Выписка за месяц во вложении",
            attachments=[AttachmentInfo("vypiska.pdf", 10, "application/pdf"), AttachmentInfo("info.txt", 3, "text/plain")],
        ),
        Message(
            id="3", from_="Рассылка <news@example.ru>", to="me@example.ru", subject="Новости",
            date=f"{yesterday.isoformat()}T12:00:00", unread=True, body_text="Свежие новости недели",
        ),
    ]
    attachments = {
        ("1", "план.txt"): (b"hello", "text/plain"),
        ("2", "vypiska.pdf"): (b"%PDF-1.4xx", "application/pdf"),
        ("2", "info.txt"): (b"abc", "text/plain"),
    }
    return MockMailSource(messages=messages, attachments=attachments, smtp=smtp)


@pytest.fixture
def mail_env(tmp_path):
    src = build_mock()
    client, headers, settings = make_client(tmp_path, mail_source=src)
    return client, headers, src


@pytest.mark.parametrize(
    "method,path,kwargs",
    [
        ("GET", "/mail/messages", {}),
        ("GET", "/mail/messages/1", {}),
        ("GET", "/mail/unread-count", {}),
        ("GET", "/mail/summary", {}),
        ("GET", "/mail/messages/1/attachments/a.txt", {}),
        ("POST", "/mail/send", {"json": {"to": "a@b.ru", "subject": "x", "text": "y"}}),
        ("POST", "/mail/messages/1/reply", {"json": {"text": "ответ"}}),
    ],
)
def test_mail_not_configured_503(client, auth, method, path, kwargs):
    r = client.request(method, API + path, headers=auth, **kwargs)
    assert r.status_code == 503
    body = r.json()
    assert body["error"]["code"] == "not_configured"
    assert "IMAP" in body["error"]["message"]


def test_list_messages(mail_env):
    client, headers, _ = mail_env
    r = client.get(API + "/mail/messages", headers=headers)
    assert r.status_code == 200
    body = r.json()
    assert body["total"] == 3
    assert [m["id"] for m in body["items"]] == ["2", "1", "3"]
    first = body["items"][0]
    assert set(first.keys()) == {"id", "from", "to", "subject", "date", "unread", "has_attachments", "snippet"}
    assert first["from"] == "Банк <bank@example.ru>"
    assert first["has_attachments"] is True
    assert first["unread"] is False
    assert first["snippet"]


def test_list_messages_limit_keeps_total(mail_env):
    client, headers, _ = mail_env
    body = client.get(API + "/mail/messages?limit=1", headers=headers).json()
    assert body["total"] == 3
    assert len(body["items"]) == 1


def test_list_messages_unread_only(mail_env):
    client, headers, _ = mail_env
    body = client.get(API + "/mail/messages?unread_only=true", headers=headers).json()
    assert body["total"] == 2
    assert {m["id"] for m in body["items"]} == {"1", "3"}


def test_list_messages_query(mail_env):
    client, headers, _ = mail_env
    body = client.get(API + "/mail/messages?query=выписка", headers=headers).json()
    assert body["total"] == 1
    assert body["items"][0]["id"] == "2"


def test_list_messages_from(mail_env):
    client, headers, _ = mail_env
    body = client.get(API + "/mail/messages?from=anna", headers=headers).json()
    assert body["total"] == 1
    assert body["items"][0]["id"] == "1"


def test_list_messages_since(mail_env):
    client, headers, _ = mail_env
    body = client.get(API + f"/mail/messages?since={date.today().isoformat()}", headers=headers).json()
    assert body["total"] == 2
    assert {m["id"] for m in body["items"]} == {"1", "2"}
    assert client.get(API + "/mail/messages?since=bad", headers=headers).status_code == 422
    assert client.get(API + "/mail/messages?limit=0", headers=headers).status_code == 422


def test_get_message_full(mail_env):
    client, headers, _ = mail_env
    r = client.get(API + "/mail/messages/1", headers=headers)
    assert r.status_code == 200
    body = r.json()
    assert body["id"] == "1"
    assert body["from"] == "Анна <anna@example.ru>"
    assert body["to"] == "me@example.ru"
    assert body["subject"] == "Отпуск"
    assert body["unread"] is True
    assert body["body_text"] == "Привет! Во сколько летим?"
    assert body["attachments"] == [{"name": "план.txt", "size": 5, "content_type": "text/plain"}]


def test_get_message_not_found(mail_env):
    client, headers, _ = mail_env
    r = client.get(API + "/mail/messages/999", headers=headers)
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "not_found"


def test_unread_count(mail_env):
    client, headers, _ = mail_env
    assert client.get(API + "/mail/unread-count", headers=headers).json() == {"count": 2}


def test_summary_week(mail_env):
    client, headers, _ = mail_env
    r = client.get(API + "/mail/summary?period=week", headers=headers)
    assert r.status_code == 200
    body = r.json()
    assert set(body.keys()) == {"period", "total", "unread", "senders", "subjects", "attachments", "text"}
    assert body["total"] == 3
    assert body["unread"] == 2
    assert body["senders"][0]["count"] == 1
    assert len(body["senders"]) == 3
    assert body["attachments"] == 3
    assert len(body["subjects"]) == 3
    assert "писем — 3" in body["text"]
    assert "непрочитанных — 2" in body["text"]
    assert body["period"]["from"] <= body["period"]["to"]


def test_summary_month_and_validation(mail_env):
    client, headers, _ = mail_env
    assert client.get(API + "/mail/summary?period=month", headers=headers).status_code == 200
    r = client.get(API + "/mail/summary?period=day", headers=headers)
    assert r.status_code == 422


def test_attachment_download(mail_env):
    client, headers, _ = mail_env
    r = client.get(API + "/mail/messages/2/attachments/vypiska.pdf", headers=headers)
    assert r.status_code == 200
    assert r.content == b"%PDF-1.4xx"
    assert r.headers["content-type"].startswith("application/pdf")
    assert "attachment" in r.headers["content-disposition"]
    r = client.get(API + "/mail/messages/1/attachments/%D0%BF%D0%BB%D0%B0%D0%BD.txt", headers=headers)
    assert r.status_code == 200
    assert r.content == b"hello"
    assert client.get(API + "/mail/messages/2/attachments/nope.txt", headers=headers).status_code == 404


def test_send(mail_env):
    client, headers, src = mail_env
    r = client.post(API + "/mail/send", json={"to": "friend@example.ru", "subject": "Привет", "text": "Текст письма"}, headers=headers)
    assert r.status_code == 200
    assert r.json() == {"sent": True}
    assert src.sent == [{"to": "friend@example.ru", "subject": "Привет", "text": "Текст письма"}]


def test_send_validation(mail_env):
    client, headers, _ = mail_env
    assert client.post(API + "/mail/send", json={"to": "", "subject": "x", "text": "y"}, headers=headers).status_code == 422
    assert client.post(API + "/mail/send", json={"to": "a@b.ru", "subject": "x"}, headers=headers).status_code == 422
    # Тема необязательна
    assert client.post(API + "/mail/send", json={"to": "a@b.ru", "text": "y"}, headers=headers).status_code == 200


def test_reply(mail_env):
    client, headers, src = mail_env
    r = client.post(API + "/mail/messages/1/reply", json={"text": "В 10 утра"}, headers=headers)
    assert r.status_code == 200
    assert r.json() == {"sent": True}
    assert src.sent[0]["to"] == "Анна <anna@example.ru>"
    assert src.sent[0]["subject"] == "Re: Отпуск"
    assert src.sent[0]["text"] == "В 10 утра"


def test_reply_not_found(mail_env):
    client, headers, _ = mail_env
    r = client.post(API + "/mail/messages/999/reply", json={"text": "x"}, headers=headers)
    assert r.status_code == 404


def test_send_without_smtp_503(tmp_path):
    src = build_mock(smtp=False)
    client, headers, _ = make_client(tmp_path, mail_source=src)
    r = client.post(API + "/mail/send", json={"to": "a@b.ru", "subject": "x", "text": "y"}, headers=headers)
    assert r.status_code == 503
    assert r.json()["error"]["code"] == "not_configured"
    r = client.post(API + "/mail/messages/1/reply", json={"text": "x"}, headers=headers)
    assert r.status_code == 503
    # Чтение при этом работает
    assert client.get(API + "/mail/unread-count", headers=headers).status_code == 200


def _raw_email(with_attachment=True):
    msg = EmailMessage()
    msg["From"] = "Иван <ivan@example.ru>"
    msg["To"] = "me@example.ru"
    msg["Subject"] = str(Header("Отчёт за декабрь", "utf-8"))
    msg["Date"] = "Wed, 30 Dec 2026 10:00:00 +0300"
    msg.set_content("Текст письма\nвторая строка")
    if with_attachment:
        msg.add_attachment(b"0123456789", maintype="application", subtype="pdf", filename="report.pdf")
    return msg.as_bytes()


def test_parse_raw_message_full():
    m = parse_raw_message("42", _raw_email(), "")
    assert m.id == "42"
    assert m.subject == "Отчёт за декабрь"
    assert "ivan@example.ru" in m.from_
    assert m.unread is True
    assert "Текст письма" in m.body_text
    assert len(m.attachments) == 1
    assert m.attachments[0].name == "report.pdf"
    assert m.attachments[0].size == 10
    assert m.attachments[0].content_type == "application/pdf"
    assert m.to_list_item()["has_attachments"] is True


def test_parse_raw_message_seen_flag():
    m = parse_raw_message("7", _raw_email(False), "\\Seen")
    assert m.unread is False
    assert m.attachments == []
    assert m.to_full()["body_text"]


def test_parse_raw_message_plain_without_headers():
    m = parse_raw_message("8", b"Subject: Test\r\n\r\nHello", "")
    assert m.subject == "Test"
    assert m.date == ""
    assert m.unread is True
    m2 = parse_raw_message("9", b"Subject: Test\r\nDate: garbage\r\n\r\nHi", "")
    assert m2.date == ""


def test_create_mail_source_factory(tmp_path):
    assert create_mail_source(Settings(token="t", db_path=tmp_path / "x.db")) is None
    s = Settings(token="t", db_path=tmp_path / "x.db", imap_host="imap.example.ru", imap_user="u", imap_password="p")
    src = create_mail_source(s)
    assert isinstance(src, ImapMailSource)


def test_imap_send_without_smtp_raises(tmp_path):
    s = Settings(token="t", db_path=tmp_path / "x.db", imap_host="imap.example.ru", imap_user="u", imap_password="p")
    src = ImapMailSource(s)
    with pytest.raises(MailNotConfigured):
        src.send("a@b.ru", "subj", "text")


def test_imap_connect_error_is_unavailable(tmp_path):
    from jarvis_server.mail.source import MailUnavailable
    s = Settings(token="t", db_path=tmp_path / "x.db", imap_host="127.0.0.1", imap_port=1, imap_user="u", imap_password="p", imap_ssl=False)
    src = ImapMailSource(s)
    with pytest.raises(MailUnavailable):
        src.unread_count()


# ---------- Блок 21 (H3): STARTTLS fail-closed ----------


class _FakeSmtp:
    """Подставной SMTP-сервер: STARTTLS бросает исключение, отправка считается."""

    instances: list = []

    def __init__(self, host, port, timeout=None):
        self.host = host
        self.port = port
        self.timeout = timeout
        self.sock = object()  # открытый, незашифрованный сокет
        self.starttls_calls = 0
        self.sent = []
        self.logged_in = False
        self.quit_called = False
        _FakeSmtp.instances.append(self)

    def starttls(self):
        self.starttls_calls += 1
        raise smtplib.SMTPException("STARTTLS недоступен")

    def login(self, user, password):
        self.logged_in = True

    def send_message(self, msg):
        self.sent.append(msg)

    def quit(self):
        self.quit_called = True


class _FakeSmtpSilentNoTls(_FakeSmtp):
    """STARTTLS отвечает без исключения, но сокет остаётся открытым."""

    def starttls(self):
        self.starttls_calls += 1
        return (220, b"Ready to start TLS")


class _FakeSmtpTls(_FakeSmtp):
    """STARTTLS отрабатывает и сокет действительно зашифрован."""

    def starttls(self):
        self.starttls_calls += 1
        self.sock = ssl.SSLSocket.__new__(ssl.SSLSocket)
        return (220, b"Ready to start TLS")


def _smtp_settings(tmp_path, allow_cleartext=False):
    return Settings(
        token="t",
        db_path=tmp_path / "x.db",
        smtp_host="smtp.example.ru",
        smtp_port=587,
        smtp_ssl=False,
        smtp_user="u@example.ru",
        smtp_password="p",
        smtp_allow_cleartext=allow_cleartext,
    )


def _patch_smtp(monkeypatch, factory):
    from jarvis_server.mail import imap_source

    _FakeSmtp.instances = []
    monkeypatch.setattr(imap_source.smtplib, "SMTP", factory)


def test_connection_is_encrypted_predicate():
    assert connection_is_encrypted(SimpleNamespace(sock=None)) is False
    assert connection_is_encrypted(SimpleNamespace(sock=object())) is False
    assert connection_is_encrypted(SimpleNamespace()) is False
    assert connection_is_encrypted(SimpleNamespace(sock=ssl.SSLSocket.__new__(ssl.SSLSocket))) is True


def test_starttls_failure_does_not_send(tmp_path, monkeypatch):
    _patch_smtp(monkeypatch, _FakeSmtp)
    src = ImapMailSource(_smtp_settings(tmp_path))

    with pytest.raises(MailUnavailable) as exc:
        src.send("a@b.ru", "тема", "текст")

    assert "STARTTLS" in str(exc.value)
    server = _FakeSmtp.instances[0]
    assert server.starttls_calls == 1
    assert server.sent == []
    assert server.logged_in is False
    assert server.quit_called is True


def test_starttls_without_encrypted_socket_does_not_send(tmp_path, monkeypatch):
    _patch_smtp(monkeypatch, _FakeSmtpSilentNoTls)
    src = ImapMailSource(_smtp_settings(tmp_path))

    with pytest.raises(MailUnavailable):
        src.send("a@b.ru", "тема", "текст")

    server = _FakeSmtp.instances[0]
    assert server.sent == []
    assert server.logged_in is False


def test_starttls_failure_sends_only_with_explicit_cleartext(tmp_path, monkeypatch):
    _patch_smtp(monkeypatch, _FakeSmtp)
    src = ImapMailSource(_smtp_settings(tmp_path, allow_cleartext=True))

    src.send("a@b.ru", "тема", "текст")

    server = _FakeSmtp.instances[0]
    assert server.logged_in is True
    assert len(server.sent) == 1
    assert server.sent[0]["To"] == "a@b.ru"


def test_starttls_success_sends(tmp_path, monkeypatch):
    _patch_smtp(monkeypatch, _FakeSmtpTls)
    src = ImapMailSource(_smtp_settings(tmp_path))

    src.send("a@b.ru", "тема", "текст")

    server = _FakeSmtp.instances[0]
    assert server.logged_in is True
    assert len(server.sent) == 1
    assert server.quit_called is True


def test_smtp_allow_cleartext_defaults_to_false(tmp_path, monkeypatch):
    monkeypatch.delenv("JARVIS_SMTP_ALLOW_CLEARTEXT", raising=False)
    assert Settings.from_env().smtp_allow_cleartext is False
    monkeypatch.setenv("JARVIS_SMTP_ALLOW_CLEARTEXT", "true")
    assert Settings.from_env().smtp_allow_cleartext is True
