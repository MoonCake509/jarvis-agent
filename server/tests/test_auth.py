from datetime import date

import pytest
from fastapi.testclient import TestClient

from conftest import API, TOKEN, make_client
from jarvis_server.app import create_app
from jarvis_server.auth import authorize, constant_time_equal, ensure_token, load_or_create_token
from jarvis_server.config import Settings


ENDPOINTS = [
    ("GET", "/auth/check"),
    ("POST", "/finance/import"),
    ("GET", "/finance/transactions"),
    ("POST", "/finance/transactions"),
    ("GET", "/finance/summary"),
    ("GET", "/finance/compare"),
    ("GET", "/finance/subscriptions"),
    ("POST", "/finance/subscriptions"),
    ("DELETE", "/finance/subscriptions/1"),
    ("GET", "/finance/until-salary"),
    ("GET", "/finance/budget"),
    ("POST", "/finance/budget"),
    ("GET", "/finance/rules"),
    ("POST", "/finance/rules"),
    ("DELETE", "/finance/rules/1"),
    ("GET", "/finance/bills"),
    ("POST", "/finance/bills"),
    ("POST", "/finance/bills/1/pay"),
    ("GET", "/finance/savings"),
    ("GET", "/finance/profile"),
    ("POST", "/finance/profile"),
    ("GET", "/mail/messages"),
    ("GET", "/mail/messages/1"),
    ("GET", "/mail/unread-count"),
    ("GET", "/mail/summary"),
    ("GET", "/mail/messages/1/attachments/a.txt"),
    ("POST", "/mail/send"),
    ("POST", "/mail/messages/1/reply"),
    ("GET", "/documents"),
    ("GET", "/documents/1"),
    ("POST", "/documents"),
    ("GET", "/documents/1/download"),
    ("POST", "/documents/1/send-telegram"),
    ("POST", "/health/import"),
    ("GET", "/health/summary"),
    ("GET", "/health/steps"),
    ("GET", "/health/sleep"),
    ("GET", "/health/weight"),
    ("GET", "/health/pulse"),
    ("GET", "/health/calories"),
    ("POST", "/health/entries"),
    ("GET", "/health/entries"),
    ("GET", "/health/appointments"),
    ("POST", "/health/appointments"),
    ("GET", "/health/meals"),
    ("POST", "/health/meals"),
    ("GET", "/health/food-estimate"),
    ("GET", "/travel/flights"),
    ("POST", "/travel/flights"),
    ("GET", "/travel/flights/1"),
    ("POST", "/travel/packing"),
    ("GET", "/tasks"),
    ("POST", "/tasks"),
    ("DELETE", "/tasks/1"),
    ("POST", "/tasks/1/run"),
    ("GET", "/tasks/due"),
    ("POST", "/backup/export"),
    ("GET", "/backup/export/1"),
    ("POST", "/backup/import"),
    ("GET", "/backup/verify/1"),
    ("POST", "/sync/notes"),
    ("GET", "/sync/notes"),
    ("GET", "/sync/status"),
]


def test_missing_token_returns_401(client):
    r = client.get(API + "/auth/check")
    assert r.status_code == 401
    body = r.json()
    assert body["error"]["code"] == "unauthorized"
    assert body["error"]["message"]


def test_wrong_token_returns_403(client):
    r = client.get(API + "/auth/check", headers={"Authorization": "Bearer wrong-token"})
    assert r.status_code == 403
    assert r.json()["error"]["code"] == "forbidden"


def test_malformed_header_returns_401(client):
    r = client.get(API + "/auth/check", headers={"Authorization": "Token abc"})
    assert r.status_code == 401
    assert r.json()["error"]["code"] == "unauthorized"


def test_empty_bearer_returns_401(client):
    r = client.get(API + "/auth/check", headers={"Authorization": "Bearer    "})
    assert r.status_code == 401
    assert r.json()["error"]["code"] == "unauthorized"


def test_case_insensitive_bearer_scheme(client):
    r = client.get(API + "/auth/check", headers={"Authorization": f"bearer {TOKEN}"})
    assert r.status_code == 200


def test_auth_check_ok(client, auth):
    r = client.get(API + "/auth/check", headers=auth)
    assert r.status_code == 200
    assert r.json() == {"ok": True, "version": "1"}


@pytest.mark.parametrize("method,path", ENDPOINTS)
def test_endpoint_without_token_is_401(client, method, path):
    r = client.request(method, API + path)
    assert r.status_code == 401, (method, path, r.status_code, r.text)
    assert r.json()["error"]["code"] == "unauthorized"


@pytest.mark.parametrize("method,path", ENDPOINTS[:12])
def test_endpoint_with_wrong_token_is_403(client, method, path):
    r = client.request(method, API + path, headers={"Authorization": "Bearer nope"})
    assert r.status_code == 403
    assert r.json()["error"]["code"] == "forbidden"


def test_constant_time_equal():
    assert constant_time_equal("abc", "abc") is True
    assert constant_time_equal("abc", "abd") is False
    assert constant_time_equal("", "") is True
    assert constant_time_equal("абв", "абв") is True
    assert constant_time_equal("abc", "abc ") is False


def test_authorize_function():
    assert authorize(f"Bearer {TOKEN}", TOKEN) is None
    assert authorize(None, TOKEN)[0] == 401
    assert authorize("", TOKEN)[0] == 401
    assert authorize("Basic abc", TOKEN)[0] == 401
    assert authorize("Bearer ", TOKEN)[0] == 401
    assert authorize("Bearer nope", TOKEN) == (403, "forbidden", "Неверный токен")
    assert authorize("Bearer x", "")[0] == 401


def test_token_file_created_when_token_missing(tmp_path, capsys):
    settings = Settings(token="", db_path=tmp_path / "data" / "jarvis.db")
    app = create_app(settings)
    assert settings.token
    assert settings.token_file.exists()
    assert settings.token_file.read_text(encoding="utf-8").strip() == settings.token
    assert "Токен" in capsys.readouterr().out
    c = TestClient(app)
    r = c.get(API + "/auth/check", headers={"Authorization": f"Bearer {settings.token}"})
    assert r.status_code == 200


def test_token_file_reused(tmp_path):
    settings = Settings(token="", db_path=tmp_path / "data" / "jarvis.db")
    settings.data_dir.mkdir(parents=True, exist_ok=True)
    settings.token_file.write_text("file-token-xyz\n", encoding="utf-8")
    token, created = load_or_create_token(settings)
    assert token == "file-token-xyz"
    assert created is False


def test_env_token_preferred_over_file(tmp_path):
    settings = Settings(token="env-token", db_path=tmp_path / "data" / "jarvis.db")
    settings.data_dir.mkdir(parents=True, exist_ok=True)
    settings.token_file.write_text("file-token", encoding="utf-8")
    assert ensure_token(settings) == "env-token"
    assert settings.token_file.read_text(encoding="utf-8").strip() == "file-token"


def test_settings_from_env_defaults(monkeypatch):
    for name in [
        "JARVIS_HOST", "JARVIS_PORT", "JARVIS_TOKEN", "JARVIS_DB", "JARVIS_BACKUP_KEY",
        "JARVIS_IMAP_HOST", "JARVIS_IMAP_USER", "JARVIS_IMAP_PASSWORD", "JARVIS_SMTP_HOST",
    ]:
        monkeypatch.delenv(name, raising=False)
    s = Settings.from_env()
    assert s.host == "127.0.0.1"
    assert s.port == 8150
    assert s.token == ""
    assert s.db_path.name == "jarvis.db"
    assert s.backup_key is None
    assert s.imap_configured is False
    assert s.smtp_configured is False


def test_settings_from_env_values(monkeypatch):
    monkeypatch.setenv("JARVIS_HOST", "0.0.0.0")
    monkeypatch.setenv("JARVIS_PORT", "9001")
    monkeypatch.setenv("JARVIS_TOKEN", "tok")
    monkeypatch.setenv("JARVIS_DB", "custom/x.db")
    monkeypatch.setenv("JARVIS_BACKUP_KEY", "secret")
    monkeypatch.setenv("JARVIS_IMAP_HOST", "imap.example.ru")
    monkeypatch.setenv("JARVIS_IMAP_USER", "u@example.ru")
    monkeypatch.setenv("JARVIS_IMAP_PASSWORD", "pw")
    monkeypatch.setenv("JARVIS_IMAP_PORT", "143")
    monkeypatch.setenv("JARVIS_IMAP_SSL", "false")
    monkeypatch.setenv("JARVIS_SMTP_HOST", "smtp.example.ru")
    monkeypatch.setenv("JARVIS_SMTP_PORT", "587")
    monkeypatch.setenv("JARVIS_SMTP_SSL", "0")
    s = Settings.from_env()
    assert s.host == "0.0.0.0"
    assert s.port == 9001
    assert s.token == "tok"
    assert s.db_path.name == "x.db"
    assert s.backup_key == "secret"
    assert s.imap_configured is True
    assert s.imap_port == 143
    assert s.imap_ssl is False
    assert s.smtp_host == "smtp.example.ru"
    assert s.smtp_port == 587
    assert s.smtp_ssl is False
    assert s.smtp_user == "u@example.ru"
    assert s.smtp_password == "pw"


def test_openapi_and_docs_disabled(client, auth):
    assert client.get("/openapi.json").status_code == 401
    assert client.get("/openapi.json", headers=auth).status_code == 404
    assert client.get("/docs", headers=auth).status_code == 404
    assert client.get("/redoc", headers=auth).status_code == 404
