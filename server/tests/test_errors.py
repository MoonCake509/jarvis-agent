import json

from fastapi.testclient import TestClient

from conftest import API


def envelope(r):
    body = r.json()
    assert set(body.keys()) == {"error"}
    assert set(body["error"].keys()) == {"code", "message"}
    assert isinstance(body["error"]["message"], str) and body["error"]["message"]
    return body["error"]


def test_unknown_path_with_token_404(client, auth):
    r = client.get(API + "/no-such-endpoint", headers=auth)
    assert r.status_code == 404
    assert envelope(r)["code"] == "not_found"


def test_unknown_root_path_with_token_404(client, auth):
    r = client.get("/", headers=auth)
    assert r.status_code == 404
    assert envelope(r)["code"] == "not_found"


def test_unknown_path_without_token_401(client):
    r = client.get(API + "/no-such-endpoint")
    assert r.status_code == 401
    assert envelope(r)["code"] == "unauthorized"


def test_method_not_allowed(client, auth):
    r = client.put(API + "/finance/profile", json={}, headers=auth)
    assert r.status_code == 405
    assert envelope(r)["code"] == "validation_error"


def test_malformed_json_body(client, auth):
    r = client.post(API + "/finance/transactions", content=b"{bad json", headers={**auth, "Content-Type": "application/json"})
    assert r.status_code == 422
    err = envelope(r)
    assert err["code"] == "validation_error"
    assert "JSON" in err["message"]


def test_missing_field_message_is_russian(client, auth):
    r = client.post(API + "/finance/transactions", json={"description": "без суммы"}, headers=auth)
    assert r.status_code == 422
    err = envelope(r)
    assert err["code"] == "validation_error"
    assert "обязательное поле" in err["message"]


def test_wrong_type_message(client, auth):
    r = client.post(API + "/finance/transactions", json={"amount": "abc"}, headers=auth)
    assert r.status_code == 422
    err = envelope(r)
    assert "amount" in err["message"]


def test_not_found_ids_have_russian_messages(client, auth):
    cases = [
        ("GET", "/documents/12345", None),
        ("GET", "/travel/flights/12345", None),
        ("DELETE", "/finance/rules/12345", None),
        ("DELETE", "/finance/subscriptions/12345", None),
        ("POST", "/finance/bills/12345/pay", None),
        ("POST", "/tasks/12345/run", None),
        ("GET", "/backup/verify/12345", None),
    ]
    for method, path, body in cases:
        r = client.request(method, API + path, headers=auth, json=body)
        assert r.status_code == 404, (path, r.status_code, r.text)
        err = envelope(r)
        assert err["code"] == "not_found"
        assert any("не найд" in err["message"].lower() for _ in [0])


def test_internal_error_returns_500_envelope(client, auth, monkeypatch):
    from jarvis_server.finance import service

    def boom(*args, **kwargs):
        raise RuntimeError("сбой")

    monkeypatch.setattr(service, "list_transactions", boom)
    strict = TestClient(client.app, raise_server_exceptions=False)
    r = strict.get(API + "/finance/transactions", headers=auth)
    assert r.status_code == 500
    err = envelope(r)
    assert err["code"] == "internal_error"
    assert err["message"] == "Внутренняя ошибка сервера"


def test_query_validation_error(client, auth):
    r = client.get(API + "/finance/transactions?limit=abc", headers=auth)
    assert r.status_code == 422
    err = envelope(r)
    assert err["code"] == "validation_error"


def test_health_import_bad_json_message(client, auth):
    r = client.post(API + "/health/import", content=b"oops", headers=auth)
    assert r.status_code == 422
    assert envelope(r)["code"] == "validation_error"
