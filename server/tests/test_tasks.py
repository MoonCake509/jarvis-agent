from datetime import date, datetime

from conftest import API, make_client
from jarvis_server import clock


def test_create_daily_task(client, auth):
    r = client.post(API + "/tasks", json={"kind": "morning_digest", "schedule": "daily 09:00"}, headers=auth)
    assert r.status_code == 200, r.text
    t = r.json()
    assert t["id"] == 1
    assert t["kind"] == "morning_digest"
    assert t["title"] == "Утренняя сводка"
    assert t["schedule"] == "daily 09:00"
    assert t["enabled"] is True
    assert t["last_run"] is None
    assert t["next_run"] is not None
    assert t["next_run"].endswith("T09:00:00")
    assert t["payload"] == {}


def test_create_cron_and_reminder(client, auth):
    t = client.post(API + "/tasks", json={"kind": "reminder", "title": "Позвонить маме", "schedule": "cron 30 18 * * *", "payload": {"who": "мама"}}, headers=auth).json()
    assert t["title"] == "Позвонить маме"
    assert t["next_run"].endswith("T18:30:00")
    assert t["payload"] == {"who": "мама"}


def test_create_at_future_and_past(client, auth):
    t = client.post(API + "/tasks", json={"kind": "report", "schedule": "at 2099-01-01T10:00:00"}, headers=auth).json()
    assert t["next_run"] == "2099-01-01T10:00:00"
    assert t["title"] == "Отчёт"
    t2 = client.post(API + "/tasks", json={"kind": "reminder", "schedule": "at 2000-01-01T10:00:00"}, headers=auth).json()
    assert t2["next_run"] is None


def test_create_task_validation(client, auth):
    assert client.post(API + "/tasks", json={"kind": "teleport", "schedule": "daily 09:00"}, headers=auth).status_code == 422
    assert client.post(API + "/tasks", json={"kind": "reminder", "schedule": "daily 99:00"}, headers=auth).status_code == 422
    assert client.post(API + "/tasks", json={"kind": "reminder", "schedule": "каждый день"}, headers=auth).status_code == 422
    assert client.post(API + "/tasks", json={"kind": "reminder"}, headers=auth).status_code == 422
    r = client.post(API + "/tasks", json={"kind": "reminder", "schedule": "cron * * * * *"}, headers=auth)
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "validation_error"


def test_create_disabled_task(client, auth):
    t = client.post(API + "/tasks", json={"kind": "evening_digest", "schedule": "daily 21:00", "enabled": False}, headers=auth).json()
    assert t["enabled"] is False
    assert t["title"] == "Вечерняя сводка"


def test_list_and_delete(client, auth):
    client.post(API + "/tasks", json={"kind": "morning_digest", "schedule": "daily 09:00"}, headers=auth)
    client.post(API + "/tasks", json={"kind": "report", "schedule": "daily 20:00"}, headers=auth)
    items = client.get(API + "/tasks", headers=auth).json()["items"]
    assert [i["kind"] for i in items] == ["morning_digest", "report"]
    assert client.delete(API + "/tasks/1", headers=auth).json() == {"deleted": True}
    assert client.delete(API + "/tasks/1", headers=auth).status_code == 404
    assert len(client.get(API + "/tasks", headers=auth).json()["items"]) == 1


def test_run_task_not_found(client, auth):
    assert client.post(API + "/tasks/99/run", headers=auth).status_code == 404


def test_run_reminder(client, auth):
    client.post(API + "/tasks", json={"kind": "reminder", "title": "Выпить воды", "schedule": "daily 10:00", "payload": {"n": 1}}, headers=auth)
    r = client.post(API + "/tasks/1/run", headers=auth)
    assert r.status_code == 200
    body = r.json()
    assert body["ran"] is True
    assert body["result"] == {"kind": "reminder", "title": "Выпить воды", "payload": {"n": 1}}
    t = client.get(API + "/tasks", headers=auth).json()["items"][0]
    assert t["last_run"] is not None
    assert t["next_run"] is not None and t["next_run"].endswith("T10:00:00")


def test_run_morning_digest_uses_data(client, auth, monkeypatch):
    fixed = datetime(2026, 12, 30, 9, 0, 0)
    monkeypatch.setattr(clock, "now", lambda: fixed)
    monkeypatch.setattr(clock, "today", lambda: date(2026, 12, 30))
    client.post(API + "/finance/transactions", json={"amount": -500, "category": "еда", "date": "2026-12-30"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -200, "category": "такси", "date": "2026-12-30"}, headers=auth)
    client.post(API + "/health/entries", json={"kind": "water", "value": 500, "date": "2026-12-30"}, headers=auth)
    client.post(API + "/finance/bills", json={"name": "Интернет", "amount": 700, "due_date": "2027-01-05"}, headers=auth)
    client.post(API + "/tasks", json={"kind": "morning_digest", "schedule": "daily 09:00"}, headers=auth)
    result = client.post(API + "/tasks/1/run", headers=auth).json()["result"]
    assert result["kind"] == "morning_digest"
    assert result["date"] == "2026-12-30"
    assert result["finance"] == {"spent_today": 700.0, "transactions": 2}
    assert result["health"]["steps"] == 0
    assert result["mail_unread"] is None
    assert result["unpaid_bills"] == 1
    t = client.get(API + "/tasks", headers=auth).json()["items"][0]
    assert t["last_run"] == "2026-12-30T09:00:00"
    assert t["next_run"] == "2026-12-31T09:00:00"


def test_run_evening_and_report(client, auth, monkeypatch):
    # Дата берётся из now (run_task), поэтому замораживаем оба источника:
    # тест не должен зависеть от даты запуска.
    monkeypatch.setattr(clock, "now", lambda: datetime(2026, 12, 30, 21, 0, 0))
    monkeypatch.setattr(clock, "today", lambda: date(2026, 12, 30))
    client.post(API + "/finance/transactions", json={"amount": -300, "category": "еда", "date": "2026-12-30"}, headers=auth)
    client.post(API + "/tasks", json={"kind": "evening_digest", "schedule": "daily 21:00"}, headers=auth)
    client.post(API + "/tasks", json={"kind": "report", "schedule": "daily 20:00"}, headers=auth)
    res = client.post(API + "/tasks/1/run", headers=auth).json()["result"]
    assert res["kind"] == "evening_digest"
    assert res["finance"]["spent_today"] == 300.0
    res = client.post(API + "/tasks/2/run", headers=auth).json()["result"]
    assert res["kind"] == "report"
    assert res["month"] == "2026-12"
    assert res["finance"]["total"] == 300.0


def test_run_at_task_clears_next_run(client, auth):
    client.post(API + "/tasks", json={"kind": "reminder", "schedule": "at 2099-01-01T10:00:00"}, headers=auth)
    client.post(API + "/tasks/1/run", headers=auth)
    t = client.get(API + "/tasks", headers=auth).json()["items"][0]
    assert t["next_run"] is None
    assert t["last_run"] is not None


def test_due_tasks_filtering(client, auth, monkeypatch):
    monkeypatch.setattr(clock, "now", lambda: datetime(2026, 12, 30, 8, 0, 0))
    client.post(API + "/tasks", json={"kind": "morning_digest", "schedule": "daily 09:00"}, headers=auth)
    assert client.get(API + "/tasks/due", headers=auth).json()["items"] == []
    # Явное время now
    r = client.get(API + "/tasks/due?now=2026-12-30T08:59:59", headers=auth)
    assert r.json()["items"] == []
    r = client.get(API + "/tasks/due?now=2026-12-30T09:00:00", headers=auth)
    items = r.json()["items"]
    assert len(items) == 1
    assert items[0]["kind"] == "morning_digest"
    r = client.get(API + "/tasks/due?now=2026-12-30T10:00:00", headers=auth)
    assert len(r.json()["items"]) == 1
    assert client.get(API + "/tasks/due?now=bad", headers=auth).status_code == 422


def test_due_excludes_disabled_and_expired(client, auth):
    client.post(API + "/tasks", json={"kind": "morning_digest", "schedule": "daily 09:00", "enabled": False}, headers=auth)
    client.post(API + "/tasks", json={"kind": "reminder", "schedule": "at 2000-01-01T10:00:00"}, headers=auth)
    client.post(API + "/tasks", json={"kind": "reminder", "schedule": "at 2099-01-01T10:00:00"}, headers=auth)
    items = client.get(API + "/tasks/due?now=2099-01-01T10:00:00", headers=auth).json()["items"]
    assert [i["kind"] for i in items] == ["reminder"]
    assert items[0]["schedule"] == "at 2099-01-01T10:00:00"
    items = client.get(API + "/tasks/due?now=2099-01-01T09:59:59", headers=auth).json()["items"]
    assert items == []
