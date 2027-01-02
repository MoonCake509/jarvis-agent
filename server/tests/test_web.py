from conftest import API, TOKEN

PAGES = {
    "/web/": "Сводка",
    "/web/finance": "Финансы",
    "/web/health": "Здоровье",
    "/web/tasks": "Задачи",
}


def login(client):
    r = client.post("/web/login", data={"token": TOKEN}, follow_redirects=False)
    assert r.status_code == 303, r.text
    return r


def test_pages_redirect_to_login_without_session(client):
    for path in PAGES:
        r = client.get(path, follow_redirects=False)
        assert r.status_code == 302, (path, r.status_code)
        assert r.headers["location"] == "/web/login"


def test_root_web_redirects_to_login_without_session(client):
    r = client.get("/web", follow_redirects=False)
    assert r.status_code == 302
    assert r.headers["location"] == "/web/login"


def test_login_page_available_without_session(client):
    r = client.get("/web/login")
    assert r.status_code == 200
    assert "Вход" in r.text
    assert "token" in r.text


def test_login_wrong_token_rejected(client):
    r = client.post("/web/login", data={"token": "nope"}, follow_redirects=False)
    assert r.status_code == 401
    assert "Неверный токен" in r.text
    assert "jarvis_session" not in r.cookies
    assert client.get("/web/", follow_redirects=False).status_code == 302


def test_login_missing_token_rejected(client):
    r = client.post("/web/login", data={}, follow_redirects=False)
    assert r.status_code == 401
    assert client.get(API + "/web/summary").status_code == 401


def test_login_json_wrong_token(client):
    r = client.post("/web/login", json={"token": "nope"})
    assert r.status_code == 401
    assert r.json()["error"]["code"] == "unauthorized"


def test_login_sets_httponly_cookie_and_redirects(client):
    r = login(client)
    assert r.headers["location"] == "/web/"
    cookie = r.headers.get("set-cookie", "")
    assert "jarvis_session=" in cookie
    assert "HttpOnly" in cookie
    assert client.get("/web/").status_code == 200
    # Уже авторизован — страница входа перебрасывает на сводку.
    r2 = client.get("/web/login", follow_redirects=False)
    assert r2.status_code == 302
    assert r2.headers["location"] == "/web/"


def test_login_json_sets_cookie(client):
    r = client.post("/web/login", json={"token": TOKEN})
    assert r.status_code == 200
    assert r.json() == {"ok": True}
    assert "jarvis_session" in r.cookies
    assert client.get("/web/").status_code == 200


def test_pages_after_login_have_markers(client):
    login(client)
    for path, marker in PAGES.items():
        r = client.get(path)
        assert r.status_code == 200, path
        assert marker in r.text, (path, marker)
        assert "app.js" in r.text
        assert "app.css" in r.text
        assert "http://" not in r.text and "https://" not in r.text


def test_assets_served(client):
    css = client.get("/web/assets/app.css")
    assert css.status_code == 200
    assert "text/css" in css.headers["content-type"]
    js = client.get("/web/assets/app.js")
    assert js.status_code == 200
    assert "javascript" in js.headers["content-type"]
    assert "api/v1/web" in js.text
    assert client.get("/web/assets/nope.js").status_code == 404


def test_garbage_cookie_redirects(client):
    client.cookies.set("jarvis_session", "garbage")
    r = client.get("/web/", follow_redirects=False)
    assert r.status_code == 302
    assert r.headers["location"] == "/web/login"
    r = client.get(API + "/web/summary")
    assert r.status_code == 401


def test_logout_clears_session(client):
    login(client)
    assert client.get("/web/").status_code == 200
    r = client.post("/web/logout", follow_redirects=False)
    assert r.status_code == 303
    assert r.headers["location"] == "/web/login"
    assert client.get("/web/", follow_redirects=False).status_code == 302
    r = client.get(API + "/web/summary")
    assert r.status_code == 401


def test_web_api_requires_auth(client):
    for path in [
        "/api/v1/web/summary",
        "/api/v1/web/summary?period=week",
        "/api/v1/web/finance",
        "/api/v1/web/health",
        "/api/v1/web/tasks",
    ]:
        r = client.get(path)
        assert r.status_code == 401, path
        assert r.json()["error"]["code"] == "unauthorized"


def test_web_api_rejects_wrong_bearer(client):
    r = client.get(API + "/web/summary", headers={"Authorization": "Bearer nope"})
    assert r.status_code == 403


def test_web_api_with_bearer(client, auth):
    day = client.get(API + "/web/summary?period=day&date=2026-12-30", headers=auth)
    assert day.status_code == 200, day.text
    body = day.json()
    assert body["period"] == "day"
    assert body["kind"] == "evening"
    assert body["date"] == "2026-12-30"
    assert set(body["sections"].keys()) == {"weather", "calendar", "tasks", "finance", "health"}
    assert body["text"]
    week = client.get(API + "/web/summary?period=week", headers=auth).json()
    assert week["period"] == "week"
    assert week["kind"] == "week"
    finance = client.get(API + "/web/finance", headers=auth)
    assert finance.status_code == 200
    fb = finance.json()
    assert fb["period"] == "week"
    assert "summary" in fb and "total" in fb and "subscriptions" in fb
    health = client.get(API + "/web/health", headers=auth).json()
    assert "steps" in health and "tracker" in health
    tasks = client.get(API + "/web/tasks", headers=auth).json()
    assert tasks["items"] == []
    assert tasks["sync_items"] == []
    assert tasks["total"] == 0
    assert client.get(API + "/web/summary?period=month", headers=auth).status_code == 422
    assert client.get(API + "/web/summary?date=bad", headers=auth).status_code == 422
    assert client.get(API + "/web/finance?period=bad", headers=auth).status_code == 422


def test_web_api_with_session_cookie(client):
    r = client.post("/web/login", json={"token": TOKEN})
    assert r.status_code == 200
    assert client.get(API + "/web/summary?period=day").status_code == 200
    assert client.get(API + "/web/finance?period=month").status_code == 200
    assert client.get(API + "/web/health").status_code == 200
    assert client.get(API + "/web/tasks").status_code == 200


def test_web_api_returns_real_data(client, auth):
    client.post(API + "/finance/transactions", json={"amount": -500, "category": "еда", "date": "2026-12-30"}, headers=auth)
    client.post(
        API + "/weather/report",
        json={"temp_c": -3, "condition": "снег", "at": "2026-12-30T08:00:00"},
        headers=auth,
    )
    client.post(
        API + "/sync/push",
        json={
            "device": "phone-1",
            "changes": [
                {"type": "event", "id": "e-1", "updated_at": "2026-12-30T08:00:00", "deleted": False, "payload": {"title": "Врач", "date": "2026-12-30"}},
                {"type": "task", "id": "t-1", "updated_at": "2026-12-30T08:00:00", "deleted": False, "payload": {"title": "Сделать отчёт", "date": "2026-12-30"}},
            ],
        },
        headers=auth,
    )
    client.post(API + "/tasks", json={"kind": "reminder", "title": "Позвонить", "schedule": "daily 09:00"}, headers=auth)
    summary = client.get(API + "/web/summary?period=day&date=2026-12-30", headers=auth).json()
    assert summary["sections"]["weather"]["temp_c"] == -3
    assert summary["sections"]["calendar"][0]["title"] == "Врач"
    assert summary["sections"]["finance"]["summary"]["total"] == 500.0
    assert "Врач" in summary["text"]
    finance = client.get(API + "/web/finance?period=today&date=2026-12-30", headers=auth).json()
    assert finance["total"] == 500.0
    assert finance["by_category"][0]["category"] == "еда"
    tasks = client.get(API + "/web/tasks", headers=auth).json()
    assert len(tasks["items"]) == 1
    assert tasks["sync_items"][0]["id"] == "t-1"
    assert tasks["total"] == 2

def test_login_rate_limited_after_ten_failures(client):
    for _ in range(10):
        r = client.post("/web/login", data={"token": "nope"}, follow_redirects=False)
        assert r.status_code == 401
    r = client.post("/web/login", data={"token": "nope"}, follow_redirects=False)
    assert r.status_code == 429
    assert int(r.headers["retry-after"]) > 0
    # Верный токен тоже не пускает, пока окно не истекло.
    r = client.post("/web/login", data={"token": TOKEN}, follow_redirects=False)
    assert r.status_code == 429
    assert "jarvis_session" not in r.cookies


def test_login_json_rate_limited(client):
    for _ in range(10):
        client.post("/web/login", json={"token": "nope"})
    r = client.post("/web/login", json={"token": "nope"})
    assert r.status_code == 429
    assert r.json()["error"]["code"] == "too_many_requests"
    assert int(r.headers["retry-after"]) > 0


def test_successful_login_resets_attempts(client):
    for _ in range(9):
        client.post("/web/login", data={"token": "nope"}, follow_redirects=False)
    assert login(client).status_code == 303
    for _ in range(9):
        r = client.post("/web/login", data={"token": "nope"}, follow_redirects=False)
        assert r.status_code == 401


# ---------- Блок 20: лимит входа по реальному клиенту за прокси ----------


class _PeerOverride:
    """ASGI-обёртка: подменяет адрес соединения (scope["client"]).

    Установленный Starlette TestClient не принимает параметр client=, поэтому
    адрес, с которого пришёл запрос, задаётся на уровне ASGI.
    """

    def __init__(self, app, client):
        self.app = app
        self.client = client

    async def __call__(self, scope, receive, send):
        if scope.get("type") == "http":
            scope = dict(scope)
            scope["client"] = self.client
        await self.app(scope, receive, send)


def _app_with(tmp_path, **kwargs):
    """Приложение с явными настройками (блок 21: доверенные прокси по умолчанию сужены)."""
    from jarvis_server.app import create_app
    from jarvis_server.config import Settings

    return create_app(Settings(token=TOKEN, db_path=tmp_path / "data" / "test.db", **kwargs))


def test_rate_limit_counts_real_client_behind_trusted_proxy(tmp_path):
    """Разные X-Forwarded-For от доверенного прокси — разные счётчики."""
    from fastapi.testclient import TestClient

    app = _app_with(tmp_path, trusted_proxies="172.16.0.0/12")
    with TestClient(_PeerOverride(app, ("172.18.0.2", 50000))) as proxy:
        for _ in range(10):
            r = proxy.post(
                "/web/login",
                data={"token": "nope"},
                headers={"X-Forwarded-For": "203.0.113.10"},
                follow_redirects=False,
            )
            assert r.status_code == 401
        r = proxy.post(
            "/web/login",
            data={"token": "nope"},
            headers={"X-Forwarded-For": "203.0.113.10"},
            follow_redirects=False,
        )
        assert r.status_code == 429
        # Второй посетитель за тем же прокси чужими попытками не заблокирован.
        r = proxy.post(
            "/web/login",
            data={"token": TOKEN},
            headers={"X-Forwarded-For": "203.0.113.11"},
            follow_redirects=False,
        )
        assert r.status_code == 303


def test_rate_limit_ignores_forged_forwarded_header(app):
    """Подделка X-Forwarded-For от недоверенного адреса новый счётчик не создаёт."""
    from fastapi.testclient import TestClient

    with TestClient(_PeerOverride(app, ("203.0.113.99", 50000))) as direct:
        for i in range(10):
            r = direct.post(
                "/web/login",
                data={"token": "nope"},
                headers={"X-Forwarded-For": f"198.51.100.{i}"},
                follow_redirects=False,
            )
            assert r.status_code == 401
        r = direct.post(
            "/web/login",
            data={"token": "nope"},
            headers={"X-Forwarded-For": "198.51.100.200"},
            follow_redirects=False,
        )
        assert r.status_code == 429
        r = direct.post(
            "/web/login",
            data={"token": TOKEN},
            headers={"X-Forwarded-For": "198.51.100.201"},
            follow_redirects=False,
        )
        assert r.status_code == 429


def test_rate_limit_is_per_username(app):
    """Ключ — (адрес, username): попытки одного имени не блокируют другое."""
    from fastapi.testclient import TestClient

    with TestClient(app) as c:
        for _ in range(10):
            c.post(
                "/web/login",
                data={"token": "nope", "username": "petya"},
                follow_redirects=False,
            )
        r = c.post(
            "/web/login", data={"token": "nope", "username": "petya"}, follow_redirects=False
        )
        assert r.status_code == 429
        # Другой username с того же адреса — свой счётчик.
        r = c.post(
            "/web/login", data={"token": TOKEN, "username": "vasya"}, follow_redirects=False
        )
        assert r.status_code == 303


def test_rate_limit_ceiling_stops_username_rotation(app):
    """Потолок на адрес: смена username не обходит лимит."""
    from fastapi.testclient import TestClient

    with TestClient(app) as c:
        for i in range(30):
            r = c.post(
                "/web/login",
                data={"token": "nope", "username": f"user{i}"},
                follow_redirects=False,
            )
            assert r.status_code == 401
        r = c.post(
            "/web/login", data={"token": TOKEN, "username": "novy"}, follow_redirects=False
        )
        assert r.status_code == 429


def test_client_ip_takes_rightmost_untrusted_hop():
    from types import SimpleNamespace

    from jarvis_server import web_auth

    request = SimpleNamespace(
        client=SimpleNamespace(host="172.18.0.2"),
        headers={"x-forwarded-for": "1.2.3.4, 203.0.113.10"},
        app=SimpleNamespace(
            state=SimpleNamespace(settings=SimpleNamespace(trusted_proxies="172.16.0.0/12"))
        ),
    )

    assert web_auth.client_ip(request) == "203.0.113.10"


def test_client_ip_ignores_header_from_untrusted_peer():
    from types import SimpleNamespace

    from jarvis_server import web_auth

    request = SimpleNamespace(
        client=SimpleNamespace(host="203.0.113.99"),
        headers={"x-forwarded-for": "1.2.3.4"},
        app=SimpleNamespace(
            state=SimpleNamespace(settings=SimpleNamespace(trusted_proxies="172.16.0.0/12"))
        ),
    )

    assert web_auth.client_ip(request) == "203.0.113.99"


def test_client_ip_without_header_falls_back_to_peer():
    from types import SimpleNamespace

    from jarvis_server import web_auth

    request = SimpleNamespace(
        client=SimpleNamespace(host="172.18.0.2"),
        headers={},
        app=SimpleNamespace(
            state=SimpleNamespace(settings=SimpleNamespace(trusted_proxies="172.16.0.0/12"))
        ),
    )

    assert web_auth.client_ip(request) == "172.18.0.2"


# ---------- Блок 21 (M1): Secure за прокси; (M2): доверенные прокси ----------


def test_cookie_secure_from_trusted_proxy_forwarded_proto(tmp_path):
    """За TLS-терминацией cookie получает Secure по X-Forwarded-Proto от доверенного прокси."""
    from fastapi.testclient import TestClient

    with TestClient(_PeerOverride(_app_with(tmp_path), ("127.0.0.1", 50000))) as proxy:
        r = proxy.post(
            "/web/login",
            data={"token": TOKEN},
            headers={"X-Forwarded-Proto": "https"},
            follow_redirects=False,
        )
        assert r.status_code == 303
        cookie = r.headers.get("set-cookie", "")
        assert "Secure" in cookie
        assert "HttpOnly" in cookie
        # Без заголовка прокси — как раньше, без Secure.
        r = proxy.post("/web/login", data={"token": TOKEN}, follow_redirects=False)
        assert "Secure" not in r.headers.get("set-cookie", "")


def test_cookie_not_secure_from_untrusted_peer_forwarded_proto(tmp_path):
    """Чужой адрес не может навязать Secure: заголовок от недоверенного пира не читается."""
    from fastapi.testclient import TestClient

    with TestClient(_PeerOverride(_app_with(tmp_path), ("203.0.113.99", 50000))) as direct:
        r = direct.post(
            "/web/login",
            data={"token": TOKEN},
            headers={"X-Forwarded-Proto": "https"},
            follow_redirects=False,
        )
        assert "Secure" not in r.headers.get("set-cookie", "")


def test_cookie_secure_flag_forced(tmp_path):
    from fastapi.testclient import TestClient

    with TestClient(_app_with(tmp_path, cookie_secure="true")) as http_client:
        r = http_client.post("/web/login", data={"token": TOKEN}, follow_redirects=False)
        assert "Secure" in r.headers.get("set-cookie", "")
    with TestClient(_app_with(tmp_path, cookie_secure="false"), base_url="https://testserver") as https_client:
        r = https_client.post("/web/login", data={"token": TOKEN}, follow_redirects=False)
        assert "Secure" not in r.headers.get("set-cookie", "")


def test_default_trusted_proxies_exclude_docker_network():
    from jarvis_server import web_auth
    from jarvis_server.config import DEFAULT_TRUSTED_PROXIES

    assert DEFAULT_TRUSTED_PROXIES == "127.0.0.1,::1"
    nets = web_auth.parse_trusted_proxies(DEFAULT_TRUSTED_PROXIES)
    assert web_auth._is_trusted("127.0.0.1", nets) is True
    assert web_auth._is_trusted("::1", nets) is True
    assert web_auth._is_trusted("172.18.0.2", nets) is False


def test_client_ip_ignores_garbage_in_forwarded_header():
    from types import SimpleNamespace

    from jarvis_server import web_auth

    def request(header):
        return SimpleNamespace(
            client=SimpleNamespace(host="172.18.0.2"),
            headers={"x-forwarded-for": header},
            app=SimpleNamespace(
                state=SimpleNamespace(settings=SimpleNamespace(trusted_proxies="172.16.0.0/12"))
            ),
        )

    assert web_auth.client_ip(request("мусор, 203.0.113.10")) == "203.0.113.10"
    assert web_auth.client_ip(request("не-адрес, 1.2.3")) == "172.18.0.2"
    assert web_auth.client_ip(request("")) == "172.18.0.2"


def test_forwarded_proto_only_from_trusted_proxy():
    from types import SimpleNamespace

    from jarvis_server import web_auth

    def request(peer, headers):
        return SimpleNamespace(
            client=SimpleNamespace(host=peer),
            headers=headers,
            app=SimpleNamespace(
                state=SimpleNamespace(settings=SimpleNamespace(trusted_proxies="127.0.0.1,::1"))
            ),
        )

    assert web_auth.forwarded_proto(request("127.0.0.1", {"x-forwarded-proto": "https"})) == "https"
    assert web_auth.forwarded_proto(request("127.0.0.1", {"x-forwarded-proto": "http"})) == "http"
    assert web_auth.forwarded_proto(request("127.0.0.1", {"x-forwarded-proto": "https, https"})) == "https"
    assert web_auth.forwarded_proto(request("127.0.0.1", {"x-forwarded-proto": "https, http"})) == "http"
    assert web_auth.forwarded_proto(request("127.0.0.1", {})) is None
    assert web_auth.forwarded_proto(request("127.0.0.1", {"x-forwarded-proto": "мусор"})) is None
    assert web_auth.forwarded_proto(request("203.0.113.99", {"x-forwarded-proto": "https"})) is None


def test_login_attempt_counters_are_thread_safe():
    """Счётчики попыток входа не теряют записи при параллельных запросах."""
    import threading
    from types import SimpleNamespace

    from jarvis_server import web_auth

    app = SimpleNamespace(state=SimpleNamespace())
    request = SimpleNamespace(
        client=SimpleNamespace(host="203.0.113.7"),
        headers={},
        app=app,
    )

    def worker():
        for _ in range(50):
            web_auth.register_failed_login(request, "petya")

    threads = [threading.Thread(target=worker) for _ in range(8)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()

    attempts = web_auth.ensure_attempts(app)
    assert len(attempts[("203.0.113.7", "petya")]) == 400
    assert len(attempts[("203.0.113.7", None)]) == 400


def test_cookie_flags_over_http_and_https(app):
    from fastapi.testclient import TestClient

    with TestClient(app) as http_client:
        r = http_client.post("/web/login", data={"token": TOKEN}, follow_redirects=False)
        cookie = r.headers.get("set-cookie", "")
        assert "HttpOnly" in cookie
        assert "samesite=lax" in cookie.lower()
        assert "Secure" not in cookie
    with TestClient(app, base_url="https://testserver") as https_client:
        r = https_client.post("/web/login", data={"token": TOKEN}, follow_redirects=False)
        cookie = r.headers.get("set-cookie", "")
        assert "Secure" in cookie
        assert "HttpOnly" in cookie
        assert "samesite=lax" in cookie.lower()
