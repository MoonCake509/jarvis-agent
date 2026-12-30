from datetime import date, datetime

import pytest

from conftest import API
from jarvis_server import clock
from jarvis_server.schedule import Schedule, next_run, parse_schedule


def fixed(monkeypatch, dt=datetime(2026, 12, 30, 9, 0, 0)):
    monkeypatch.setattr(clock, "now", lambda: dt)
    monkeypatch.setattr(clock, "today", lambda: dt.date())
    return dt


def push_entities(client, auth, changes):
    r = client.post(API + "/sync/push", json={"device": "phone-1", "changes": changes}, headers=auth)
    assert r.status_code == 200, r.text
    return r.json()


def entity(type_, id_, payload, updated_at="2026-12-30T08:00:00", deleted=False):
    return {"type": type_, "id": id_, "updated_at": updated_at, "deleted": deleted, "payload": payload}


def test_morning_digest_empty_is_honest(client, auth, monkeypatch):
    fixed(monkeypatch)
    r = client.get(API + "/digest/morning?date=2026-12-30", headers=auth)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["kind"] == "morning"
    assert body["date"] == "2026-12-30"
    assert body["generated_at"] == "2026-12-30T09:00:00"
    assert body["sections"]["weather"] is None
    assert body["sections"]["calendar"] == []
    assert body["sections"]["tasks"] == []
    assert isinstance(body["sections"]["finance"], dict)
    assert isinstance(body["sections"]["health"], dict)
    assert "погода не обновлялась" in body["text"]
    assert "в календаре пусто" in body["text"]
    assert "Утренняя сводка" in body["text"]


def test_evening_and_week_digest_defaults(client, auth, monkeypatch):
    fixed(monkeypatch)
    ev = client.get(API + "/digest/evening", headers=auth).json()
    assert ev["kind"] == "evening"
    assert ev["date"] == "2026-12-30"
    assert "Вечерняя сводка" in ev["text"]
    wk = client.get(API + "/digest/week", headers=auth).json()
    assert wk["kind"] == "week"
    assert wk["date"] == "2026-12-30"
    assert "Сводка за неделю" in wk["text"]
    assert wk["sections"]["health"]["from"] == "2026-12-28"
    assert wk["sections"]["health"]["to"] == "2027-01-03"
    assert len(wk["sections"]["health"]["days"]) == 7
    assert client.get(API + "/digest/morning?date=30.12.2026", headers=auth).status_code == 422
    assert client.get(API + "/digest/week?date=bad", headers=auth).status_code == 422


def test_digest_includes_weather(client, auth, monkeypatch):
    fixed(monkeypatch)
    r = client.post(
        API + "/weather/report",
        json={"temp_c": -3, "feels_like_c": -7, "condition": "снег", "wind_ms": 4, "at": "2026-12-30T08:00:00"},
        headers=auth,
    )
    assert r.status_code == 200, r.text
    body = client.get(API + "/digest/morning?date=2026-12-30", headers=auth).json()
    w = body["sections"]["weather"]
    assert w["temp_c"] == -3
    assert w["feels_like_c"] == -7
    assert w["condition"] == "снег"
    assert w["wind_ms"] == 4
    assert w["at"] == "2026-12-30T08:00:00"
    assert "снег" in body["text"]
    assert "-3" in body["text"]
    assert "погода не обновлялась" not in body["text"]


def test_digest_calendar_and_tasks_from_sync_and_server(client, auth, monkeypatch):
    fixed(monkeypatch)
    push_entities(
        client,
        auth,
        [
            entity("event", "e-1", {"title": "Врач", "date": "2026-12-30"}),
            entity("event", "e-2", {"title": "Не сегодня", "date": "2026-12-31"}),
            entity("task", "t-1", {"title": "Позвонить маме", "due_date": "2026-12-30"}),
            entity("reminder", "r-1", {"title": "Выпить воды", "at": "2026-12-30T12:00:00"}),
            entity("alarm", "a-1", {"title": "Подъём", "time": "2026-12-30T07:00:00"}),
        ],
    )
    client.post(
        API + "/tasks",
        json={"kind": "reminder", "title": "Серверное напоминание", "schedule": "at 2026-12-30T11:00:00"},
        headers=auth,
    )
    body = client.get(API + "/digest/morning?date=2026-12-30", headers=auth).json()
    cal = body["sections"]["calendar"]
    assert len(cal) == 1
    assert cal[0]["id"] == "e-1"
    assert cal[0]["title"] == "Врач"
    tasks = body["sections"]["tasks"]
    sync_tasks = [t for t in tasks if t["source"] == "sync"]
    server_tasks = [t for t in tasks if t["source"] == "server"]
    assert {t["id"] for t in sync_tasks} == {"t-1", "r-1", "a-1"}
    assert len(server_tasks) == 1
    assert server_tasks[0]["title"] == "Серверное напоминание"
    assert "Врач" in body["text"]
    assert "Позвонить маме" in body["text"]


def test_digest_finance_periods_and_subscriptions(client, auth, monkeypatch):
    fixed(monkeypatch)
    client.post(API + "/finance/transactions", json={"amount": -700, "category": "еда", "date": "2026-12-29"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -300, "category": "такси", "date": "2026-12-30"}, headers=auth)
    client.post(
        API + "/finance/subscriptions",
        json={"name": "Музыка", "amount": 199, "period": "month", "next_charge": "2027-01-05"},
        headers=auth,
    )
    morning = client.get(API + "/digest/morning?date=2026-12-30", headers=auth).json()["sections"]["finance"]
    assert morning["period"] == "yesterday"
    assert morning["summary"]["total"] == 700.0
    assert morning["today"]["total"] == 300.0
    assert morning["subscriptions"][0]["name"] == "Музыка"
    assert morning["subscriptions"][0]["days_left"] == 6
    evening = client.get(API + "/digest/evening?date=2026-12-30", headers=auth).json()["sections"]["finance"]
    assert evening["period"] == "today"
    assert evening["summary"]["total"] == 300.0
    week = client.get(API + "/digest/week?date=2026-12-30", headers=auth).json()["sections"]["finance"]
    assert week["period"] == "week"
    assert week["summary"]["total"] == 1000.0


def test_digest_health_service_and_tracker(client, auth, monkeypatch):
    fixed(monkeypatch)
    client.post(API + "/health/entries", json={"kind": "calories", "value": 500, "date": "2026-12-30"}, headers=auth)
    client.post(API + "/health/entries", json={"kind": "weight", "value": 72.5, "date": "2026-12-30"}, headers=auth)
    client.post(
        API + "/tracker/metrics",
        json={"device": "band-1", "kind": "steps", "value": 8421, "unit": "steps", "at": "2026-12-30T08:00:00"},
        headers=auth,
    )
    morning = client.get(API + "/digest/morning?date=2026-12-30", headers=auth).json()
    h = morning["sections"]["health"]
    assert h["steps"] == 8421
    assert h["weight_kg"] == 72.5
    assert h["calories"] == 500.0
    assert "8421" in morning["text"]
    week = client.get(API + "/digest/week?date=2026-12-30", headers=auth).json()["sections"]["health"]
    assert week["steps_total"] == 8421
    assert week["weight_kg"] == 72.5
    assert week["days"][2]["date"] == "2026-12-30"
    assert week["days"][2]["steps"] == 8421


def test_week_digest_collects_week_range(client, auth, monkeypatch):
    fixed(monkeypatch)
    push_entities(
        client,
        auth,
        [
            entity("event", "e-1", {"title": "Событие недели", "date": "2026-12-31"}),
            entity("event", "e-2", {"title": "Прошлая неделя", "date": "2026-12-27"}),
        ],
    )
    body = client.get(API + "/digest/week?date=2026-12-30", headers=auth).json()
    assert [c["id"] for c in body["sections"]["calendar"]] == ["e-1"]
    assert "Событие недели" in body["text"]


def test_task_morning_digest_run_returns_digest(client, auth, monkeypatch):
    fixed(monkeypatch)
    push_entities(client, auth, [entity("event", "e-1", {"title": "Врач", "date": "2026-12-30"})])
    client.post(API + "/tasks", json={"kind": "morning_digest", "schedule": "daily 09:00"}, headers=auth)
    r = client.post(API + "/tasks/1/run", headers=auth)
    assert r.status_code == 200
    body = r.json()
    assert body["ran"] is True
    res = body["result"]
    assert res["kind"] == "morning_digest"
    assert res["digest_kind"] == "morning"
    assert res["date"] == "2026-12-30"
    assert res["generated_at"] == "2026-12-30T09:00:00"
    assert set(res["sections"].keys()) == {"weather", "calendar", "tasks", "finance", "health"}
    assert res["sections"]["calendar"][0]["title"] == "Врач"
    assert "Утренняя сводка" in res["text"]
    assert "погода не обновлялась" in res["text"]


def test_task_evening_digest_run_returns_digest(client, auth, monkeypatch):
    fixed(monkeypatch)
    client.post(API + "/finance/transactions", json={"amount": -300, "category": "еда", "date": "2026-12-30"}, headers=auth)
    client.post(API + "/tasks", json={"kind": "evening_digest", "schedule": "daily 21:00"}, headers=auth)
    res = client.post(API + "/tasks/1/run", headers=auth).json()["result"]
    assert res["kind"] == "evening_digest"
    assert res["digest_kind"] == "evening"
    assert res["sections"]["finance"]["summary"]["total"] == 300.0
    assert "Вечерняя сводка" in res["text"]
    assert res["finance"]["spent_today"] == 300.0


def test_task_report_weekly_cron(client, auth, monkeypatch):
    fixed(monkeypatch)
    client.post(API + "/finance/transactions", json={"amount": -400, "category": "еда", "date": "2026-12-29"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -600, "category": "такси", "date": "2026-12-30"}, headers=auth)
    t = client.post(API + "/tasks", json={"kind": "report", "schedule": "cron 0 9 * * 1"}, headers=auth)
    assert t.status_code == 200, t.text
    task = t.json()
    assert task["next_run"] == "2027-01-04T09:00:00"
    res = client.post(API + "/tasks/1/run", headers=auth).json()["result"]
    assert res["kind"] == "report"
    assert res["period"] == "week"
    assert res["finance"]["total"] == 1000.0
    assert "Отчёт за неделю" in res["text"]
    assert "1000" in res["text"]


def test_task_report_month_default_and_payload_period(client, auth, monkeypatch):
    fixed(monkeypatch)
    client.post(API + "/finance/transactions", json={"amount": -300, "category": "еда", "date": "2026-12-10"}, headers=auth)
    client.post(API + "/tasks", json={"kind": "report", "schedule": "daily 20:00"}, headers=auth)
    client.post(
        API + "/tasks",
        json={"kind": "report", "schedule": "daily 20:00", "payload": {"period": "week"}},
        headers=auth,
    )
    month = client.post(API + "/tasks/1/run", headers=auth).json()["result"]
    assert month["period"] == "month"
    assert month["month"] == "2026-12"
    assert month["finance"]["total"] == 300.0
    week = client.post(API + "/tasks/2/run", headers=auth).json()["result"]
    assert week["period"] == "week"
    assert week["finance"]["total"] == 0.0


def test_schedule_cron_weekly():
    s = parse_schedule("cron 0 9 * * 1")
    assert s == Schedule("cron", hour=9, minute=0, weekday=0)
    assert next_run(s, datetime(2026, 12, 30, 10, 0)) == datetime(2027, 1, 4, 9, 0)
    assert next_run(s, datetime(2026, 12, 28, 8, 0)) == datetime(2026, 12, 28, 9, 0)
    assert next_run(s, datetime(2026, 12, 28, 9, 0)) == datetime(2027, 1, 4, 9, 0)
    sunday = parse_schedule("cron 0 22 * * 0")
    assert sunday.weekday == 6
    assert parse_schedule("cron 0 22 * * 7").weekday == 6
    assert next_run(sunday, datetime(2026, 12, 30, 10, 0)) == datetime(2027, 1, 3, 22, 0)
    daily = parse_schedule("cron 15 8 * * *")
    assert daily.weekday is None
    for bad in ["cron 0 9 * * 8", "cron 0 9 * * пн", "cron 0 9 1 * *"]:
        with pytest.raises(ValueError):
            parse_schedule(bad)
