from conftest import API


def by_kind(items, kind):
    return [i for i in items if i["kind"] == kind]


def test_no_data_no_signals(client, auth):
    r = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["generated_at"] == "2026-12-30T12:00:00"
    assert body["items"] == []


def test_spending_above_usual(client, auth):
    # История: 4 предыдущие недели по 200 ₽ (среда каждой недели).
    for day in ["2026-12-02", "2026-12-09", "2026-12-16", "2026-12-23"]:
        client.post(API + "/finance/transactions", json={"amount": -200, "category": "еда", "date": day}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -1500, "category": "еда", "date": "2026-12-29"}, headers=auth)
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    found = by_kind(items, "spending_above_usual")
    assert len(found) == 1
    item = found[0]
    assert item["severity"] == "warning"
    assert item["title"]
    assert "1500" in item["detail"]
    assert item["data"] == {"current": 1500.0, "median": 200.0, "mean": 200.0, "weeks": 4}


def test_spending_custom_weeks_parameter(client, auth):
    for day in ["2026-12-09", "2026-12-16", "2026-12-23"]:
        client.post(API + "/finance/transactions", json={"amount": -200, "category": "еда", "date": day}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -1500, "category": "еда", "date": "2026-12-29"}, headers=auth)
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00&weeks=3", headers=auth).json()["items"]
    item = by_kind(items, "spending_above_usual")[0]
    assert item["data"]["weeks"] == 3
    assert item["data"]["median"] == 200.0


def test_spending_small_sum_no_signal(client, auth):
    for day in ["2026-12-09", "2026-12-16", "2026-12-23"]:
        client.post(API + "/finance/transactions", json={"amount": -50, "category": "еда", "date": day}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -500, "category": "еда", "date": "2026-12-29"}, headers=auth)
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    assert by_kind(items, "spending_above_usual") == []


def test_spending_below_30_percent_no_signal(client, auth):
    for day in ["2026-12-09", "2026-12-16", "2026-12-23"]:
        client.post(API + "/finance/transactions", json={"amount": -1000, "category": "еда", "date": day}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -1200, "category": "еда", "date": "2026-12-29"}, headers=auth)
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    assert by_kind(items, "spending_above_usual") == []


def test_spending_no_history_no_signal(client, auth):
    client.post(API + "/finance/transactions", json={"amount": -5000, "category": "еда", "date": "2026-12-29"}, headers=auth)
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    assert items == []


def test_low_activity_from_tracker(client, auth):
    client.post(
        API + "/tracker/metrics",
        json={"device": "band-1", "kind": "steps", "value": 3000, "unit": "steps", "at": "2026-12-30T08:00:00"},
        headers=auth,
    )
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    found = by_kind(items, "low_activity")
    assert len(found) == 1
    assert found[0]["severity"] == "warning"
    assert found[0]["data"] == {"date": "2026-12-30", "steps": 3000, "threshold": 6000, "source": "tracker"}
    assert "3000" in found[0]["detail"]


def test_low_activity_above_threshold_no_signal(client, auth):
    client.post(
        API + "/tracker/metrics",
        json={"device": "band-1", "kind": "steps", "value": 8421, "unit": "steps", "at": "2026-12-30T08:00:00"},
        headers=auth,
    )
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    assert by_kind(items, "low_activity") == []


def test_low_activity_custom_threshold(client, auth):
    client.post(
        API + "/tracker/metrics",
        json={"kind": "steps", "value": 8421, "at": "2026-12-30T08:00:00"},
        headers=auth,
    )
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00&steps_threshold=9000", headers=auth).json()["items"]
    assert len(by_kind(items, "low_activity")) == 1


def test_low_activity_from_health(client, auth):
    body = [{"kind": "steps", "date": "2026-12-30", "value": 2000, "unit": "steps"}]
    r = client.post(API + "/health/import?format=json", json=body, headers=auth)
    assert r.status_code == 200, r.text
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    found = by_kind(items, "low_activity")
    assert len(found) == 1
    assert found[0]["data"]["steps"] == 2000
    assert found[0]["data"]["source"] == "health"


def test_low_activity_no_data_no_signal(client, auth):
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    assert by_kind(items, "low_activity") == []


def test_subscription_renewal(client, auth):
    client.post(
        API + "/finance/subscriptions",
        json={"name": "Кино", "amount": 399, "period": "month", "next_charge": "2027-01-03"},
        headers=auth,
    )
    client.post(
        API + "/finance/subscriptions",
        json={"name": "Далёкая", "amount": 999, "period": "year", "next_charge": "2027-02-01"},
        headers=auth,
    )
    items = client.get(API + "/anomalies?now=2026-12-30T12:00:00", headers=auth).json()["items"]
    found = by_kind(items, "subscription_renewal")
    assert len(found) == 1
    item = found[0]
    assert item["severity"] == "info"
    assert "Кино" in item["title"]
    assert item["data"]["name"] == "Кино"
    assert item["data"]["amount"] == 399.0
    assert item["data"]["next_charge"] == "2027-01-03"
    assert item["data"]["days_left"] == 4
    narrow = client.get(API + "/anomalies?now=2026-12-30T12:00:00&subscription_days=3", headers=auth).json()["items"]
    assert by_kind(narrow, "subscription_renewal") == []


def test_weekly_summary_only_sunday(client, auth):
    client.post(API + "/finance/transactions", json={"amount": -300, "category": "еда", "date": "2026-12-25"}, headers=auth)
    client.post(
        API + "/tracker/metrics",
        json={"kind": "steps", "value": 5000, "at": "2026-12-26T09:00:00"},
        headers=auth,
    )
    client.post(
        API + "/sync/push",
        json={
            "device": "phone-1",
            "changes": [
                {"type": "task", "id": "t-1", "updated_at": "2026-12-26T10:00:00", "deleted": False, "payload": {"title": "Дело", "date": "2026-12-26"}}
            ],
        },
        headers=auth,
    )
    # Суббота — сводки за неделю нет.
    sat = client.get(API + "/anomalies?now=2026-12-26T18:00:00", headers=auth).json()["items"]
    assert by_kind(sat, "weekly_summary") == []
    # Воскресенье — есть.
    sun = client.get(API + "/anomalies?now=2026-12-27T18:00:00", headers=auth).json()["items"]
    found = by_kind(sun, "weekly_summary")
    assert len(found) == 1
    item = found[0]
    assert item["severity"] == "info"
    assert item["data"]["from"] == "2026-12-21"
    assert item["data"]["to"] == "2026-12-27"
    assert item["data"]["spent"] == 300.0
    assert item["data"]["transactions"] == 1
    assert item["data"]["steps"] == 5000
    assert item["data"]["tasks"] == 1
    assert "300" in item["detail"]


def test_weekly_summary_sunday_without_data(client, auth):
    items = client.get(API + "/anomalies?now=2026-12-27T18:00:00", headers=auth).json()["items"]
    assert by_kind(items, "weekly_summary") == []


def test_anomalies_validation(client, auth):
    assert client.get(API + "/anomalies?now=bad", headers=auth).status_code == 422
    assert client.get(API + "/anomalies?weeks=0", headers=auth).status_code == 422
    assert client.get(API + "/anomalies?weeks=53", headers=auth).status_code == 422
    assert client.get(API + "/anomalies?steps_threshold=-1", headers=auth).status_code == 422
    assert client.get(API + "/anomalies?subscription_days=-1", headers=auth).status_code == 422
    assert client.get(API + "/anomalies?subscription_days=366", headers=auth).status_code == 422
