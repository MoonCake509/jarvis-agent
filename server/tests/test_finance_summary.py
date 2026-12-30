from conftest import API


def seed(client, auth):
    rows = [
        {"amount": -1000, "category": "еда", "date": "2026-12-05", "description": "Продукты"},
        {"amount": -500, "category": "такси", "date": "2026-12-10", "description": "Такси"},
        {"amount": 50000, "category": "зарплата", "date": "2026-12-15", "description": "Зарплата"},
        {"amount": -2000, "category": "еда", "date": "2026-11-20", "description": "Продукты ноябрь"},
        {"amount": -300, "category": "такси", "date": "2026-11-25", "description": "Такси ноябрь"},
        {"amount": -100, "category": "развлечения", "date": "2026-11-26", "description": "Кино"},
        {"amount": -200, "category": "еда", "date": "2026-12-29", "description": "Кафе"},
        {"amount": -400, "category": "еда", "date": "2026-12-30", "description": "Кафе сегодня"},
    ]
    for row in rows:
        client.post(API + "/finance/transactions", json=row, headers=auth)


def test_summary_month(client, auth):
    seed(client, auth)
    body = client.get(API + "/finance/summary?period=month&date=2026-12-15", headers=auth).json()
    assert body["period"] == {"from": "2026-12-01", "to": "2026-12-31", "label": "декабрь 2026"}
    assert body["total"] == 2100.0
    assert body["count"] == 4
    cats = [c["category"] for c in body["by_category"]]
    assert cats == ["еда", "такси"]
    assert body["by_category"][0]["amount"] == 1600.0
    assert body["by_category"][0]["share"] == round(1600 / 2100, 4)
    assert body["by_category"][1]["amount"] == 500.0
    prev = body["previous"]
    assert prev["total"] == 2400.0
    assert prev["delta"] == -300.0
    assert prev["delta_pct"] == -12.5


def test_summary_week(client, auth):
    seed(client, auth)
    # 30.12.2026 — среда; неделя 28.12.2026 — 03.01.2027
    body = client.get(API + "/finance/summary?period=week&date=2026-12-30", headers=auth).json()
    assert body["period"]["from"] == "2026-12-28"
    assert body["period"]["to"] == "2027-01-03"
    assert "28 декабря" in body["period"]["label"]
    assert "3 января 2027" in body["period"]["label"]
    assert body["total"] == 600.0
    assert body["count"] == 2
    assert body["previous"]["total"] == 0.0
    assert body["previous"]["delta"] == 600.0
    assert body["previous"]["delta_pct"] == 0.0


def test_summary_today_and_yesterday(client, auth):
    seed(client, auth)
    today = client.get(API + "/finance/summary?period=today&date=2026-12-30", headers=auth).json()
    assert today["period"]["from"] == "2026-12-30"
    assert today["total"] == 400.0
    assert today["count"] == 1
    assert today["previous"]["total"] == 200.0
    assert today["previous"]["delta"] == 200.0
    assert today["previous"]["delta_pct"] == 100.0
    y = client.get(API + "/finance/summary?period=yesterday&date=2026-12-30", headers=auth).json()
    assert y["period"]["from"] == "2026-12-29"
    assert y["total"] == 200.0


def test_summary_all(client, auth):
    seed(client, auth)
    body = client.get(API + "/finance/summary?period=all&date=2026-12-30", headers=auth).json()
    assert body["period"]["from"] == "2026-11-20"
    assert body["period"]["to"] == "2026-12-30"
    assert body["period"]["label"] == "всё время"
    assert body["total"] == 4500.0
    assert body["previous"]["total"] == 0.0


def test_summary_empty(client, auth):
    body = client.get(API + "/finance/summary?period=month&date=2026-12-15", headers=auth).json()
    assert body["total"] == 0.0
    assert body["count"] == 0
    assert body["by_category"] == []
    assert body["previous"] == {"total": 0.0, "delta": 0.0, "delta_pct": 0.0}


def test_summary_income_only_is_zero(client, auth):
    client.post(API + "/finance/transactions", json={"amount": 1000, "category": "зарплата", "date": "2026-12-15"}, headers=auth)
    body = client.get(API + "/finance/summary?period=month&date=2026-12-15", headers=auth).json()
    assert body["total"] == 0.0
    assert body["count"] == 0
    assert body["by_category"] == []


def test_summary_validation(client, auth):
    assert client.get(API + "/finance/summary?period=year", headers=auth).status_code == 422
    assert client.get(API + "/finance/summary?date=bad", headers=auth).status_code == 422
    r = client.get(API + "/finance/summary?period=year", headers=auth)
    assert r.json()["error"]["code"] == "validation_error"


def test_compare_month(client, auth):
    seed(client, auth)
    body = client.get(API + "/finance/compare?period=month&date=2026-12-15", headers=auth).json()
    assert body["current"]["total"] == 2100.0
    assert body["previous"]["total"] == 2400.0
    assert body["delta"] == {"total": -300.0, "delta_pct": -12.5}
    cats = {c["category"]: c for c in body["by_category"]}
    assert cats["еда"] == {"category": "еда", "current": 1600.0, "previous": 2000.0, "delta": -400.0}
    assert cats["такси"] == {"category": "такси", "current": 500.0, "previous": 300.0, "delta": 200.0}
    assert cats["развлечения"] == {"category": "развлечения", "current": 0.0, "previous": 100.0, "delta": -100.0}
    assert [c["category"] for c in body["by_category"]] == ["еда", "такси", "развлечения"]


def test_compare_week(client, auth):
    client.post(API + "/finance/transactions", json={"amount": -100, "date": "2026-12-22", "category": "еда"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -300, "date": "2026-12-29", "category": "еда"}, headers=auth)
    body = client.get(API + "/finance/compare?period=week&date=2026-12-30", headers=auth).json()
    assert body["current"]["period"]["from"] == "2026-12-28"
    assert body["previous"]["period"]["from"] == "2026-12-21"
    assert body["delta"]["total"] == 200.0
    assert body["delta"]["delta_pct"] == 200.0


def test_compare_all_has_no_previous(client, auth):
    seed(client, auth)
    body = client.get(API + "/finance/compare?period=all&date=2026-12-30", headers=auth).json()
    assert body["current"]["total"] == 4500.0
    assert body["previous"]["total"] == 0.0
    assert body["delta"]["total"] == 4500.0
    assert body["delta"]["delta_pct"] == 0.0


def test_compare_validation(client, auth):
    assert client.get(API + "/finance/compare?period=decade", headers=auth).status_code == 422
    assert client.get(API + "/finance/compare?date=2026-99-01", headers=auth).status_code == 422


def test_shares_sum_to_one(client, auth):
    seed(client, auth)
    body = client.get(API + "/finance/summary?period=month&date=2026-12-15", headers=auth).json()
    assert abs(sum(c["share"] for c in body["by_category"]) - 1.0) < 0.001
