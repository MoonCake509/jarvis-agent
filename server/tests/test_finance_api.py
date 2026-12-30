from datetime import date, timedelta

from conftest import API
from jarvis_server import clock


def test_create_transaction_fields(client, auth):
    r = client.post(
        API + "/finance/transactions",
        json={"amount": -500, "currency": "RUB", "category": "такси", "description": "Поездка", "date": "2026-12-30", "merchant": "Яндекс"},
        headers=auth,
    )
    assert r.status_code == 200
    tx = r.json()
    assert tx["id"] == 1
    assert tx["date"] == "2026-12-30"
    assert tx["amount"] == -500.0
    assert tx["currency"] == "RUB"
    assert tx["category"] == "такси"
    assert tx["description"] == "Поездка"
    assert tx["merchant"] == "Яндекс"
    assert tx["source"] == "manual"


def test_create_transaction_defaults(client, auth):
    r = client.post(API + "/finance/transactions", json={"amount": 1000, "description": "Непонятно что"}, headers=auth)
    tx = r.json()
    assert tx["date"] == clock.today().isoformat()
    assert tx["currency"] == "RUB"
    assert tx["category"] == "доход"
    assert tx["source"] == "manual"


def test_create_transaction_validation(client, auth):
    assert client.post(API + "/finance/transactions", json={"description": "нет суммы"}, headers=auth).status_code == 422
    assert client.post(API + "/finance/transactions", json={"amount": 100, "date": "30.12.2026"}, headers=auth).status_code == 422
    assert client.post(API + "/finance/transactions", json={"amount": "abc"}, headers=auth).status_code == 422


def test_list_transactions_filters(client, auth):
    rows = [
        {"amount": -100, "date": "2026-11-01", "category": "еда", "description": "Кафе"},
        {"amount": -200, "date": "2026-11-15", "category": "такси", "description": "Такси"},
        {"amount": -300, "date": "2026-12-01", "category": "еда", "description": "Кафе 2"},
    ]
    for row in rows:
        client.post(API + "/finance/transactions", json=row, headers=auth)
    r = client.get(API + "/finance/transactions", headers=auth)
    body = r.json()
    assert body["total"] == 3
    assert [i["date"] for i in body["items"]] == ["2026-12-01", "2026-11-15", "2026-11-01"]
    assert client.get(API + "/finance/transactions?from=2026-11-01&to=2026-11-30", headers=auth).json()["total"] == 2
    assert client.get(API + "/finance/transactions?category=еда", headers=auth).json()["total"] == 2
    body = client.get(API + "/finance/transactions?limit=1&offset=1", headers=auth).json()
    assert body["total"] == 3
    assert len(body["items"]) == 1
    assert body["items"][0]["date"] == "2026-11-15"


def test_list_transactions_validation(client, auth):
    assert client.get(API + "/finance/transactions?from=bad", headers=auth).status_code == 422
    assert client.get(API + "/finance/transactions?limit=0", headers=auth).status_code == 422
    assert client.get(API + "/finance/transactions?limit=5000", headers=auth).status_code == 422
    assert client.get(API + "/finance/transactions?offset=-1", headers=auth).status_code == 422


def test_subscriptions_crud(client, auth):
    r = client.post(API + "/finance/subscriptions", json={"name": "Музыка", "amount": 299, "period": "month", "next_charge": "2027-01-15"}, headers=auth)
    assert r.status_code == 200
    sub = r.json()
    assert sub == {"id": 1, "name": "Музыка", "amount": 299.0, "period": "month", "next_charge": "2027-01-15", "active": True}
    items = client.get(API + "/finance/subscriptions", headers=auth).json()["items"]
    assert len(items) == 1
    r = client.delete(API + "/finance/subscriptions/1", headers=auth)
    assert r.json() == {"deleted": True}
    assert client.delete(API + "/finance/subscriptions/1", headers=auth).status_code == 404
    assert client.get(API + "/finance/subscriptions", headers=auth).json()["items"] == []


def test_subscription_validation(client, auth):
    assert client.post(API + "/finance/subscriptions", json={"name": "X", "amount": 1, "period": "century"}, headers=auth).status_code == 422
    assert client.post(API + "/finance/subscriptions", json={"name": "X", "amount": -5, "period": "month"}, headers=auth).status_code == 422
    assert client.post(API + "/finance/subscriptions", json={"name": "", "amount": 5, "period": "month"}, headers=auth).status_code == 422
    assert client.post(API + "/finance/subscriptions", json={"name": "X", "amount": 5, "next_charge": "завтра"}, headers=auth).status_code == 422


def test_until_salary_basic(client, auth, monkeypatch):
    monkeypatch.setattr(clock, "today", lambda: date(2026, 12, 30))
    client.post(API + "/finance/profile", json={"salary_day": 10, "balance": 1000}, headers=auth)
    client.post(API + "/finance/subscriptions", json={"name": "Подписка", "amount": 200, "period": "month", "next_charge": "2027-01-05"}, headers=auth)
    client.post(API + "/finance/bills", json={"name": "Интернет", "amount": 100, "due_date": "2027-01-09"}, headers=auth)
    # Платёж после зарплаты не вычитается
    client.post(API + "/finance/bills", json={"name": "Позже", "amount": 999, "due_date": "2027-02-01"}, headers=auth)
    r = client.get(API + "/finance/until-salary", headers=auth)
    assert r.status_code == 200
    assert r.json() == {
        "next_salary_date": "2027-01-10",
        "days_left": 11,
        "balance": 1000.0,
        "left": 700.0,
        "daily_budget": 63.64,
        "currency": "RUB",
    }


def test_until_salary_today_is_salary_day(client, auth, monkeypatch):
    monkeypatch.setattr(clock, "today", lambda: date(2026, 12, 10))
    client.post(API + "/finance/profile", json={"salary_day": 10, "balance": 500}, headers=auth)
    body = client.get(API + "/finance/until-salary", headers=auth).json()
    assert body["next_salary_date"] == "2026-12-10"
    assert body["days_left"] == 0
    assert body["daily_budget"] == 500.0


def test_until_salary_month_end_clamp(client, auth, monkeypatch):
    monkeypatch.setattr(clock, "today", lambda: date(2027, 2, 1))
    client.post(API + "/finance/profile", json={"salary_day": 31}, headers=auth)
    body = client.get(API + "/finance/until-salary", headers=auth).json()
    assert body["next_salary_date"] == "2027-02-28"
    assert body["days_left"] == 27


def test_until_salary_after_salary_day(client, auth, monkeypatch):
    monkeypatch.setattr(clock, "today", lambda: date(2026, 12, 15))
    client.post(API + "/finance/profile", json={"salary_day": 10}, headers=auth)
    body = client.get(API + "/finance/until-salary", headers=auth).json()
    assert body["next_salary_date"] == "2027-01-10"
    assert body["days_left"] == 26


def test_budget_set_and_spent(client, auth, monkeypatch):
    monkeypatch.setattr(clock, "today", lambda: date(2026, 12, 15))
    client.post(API + "/finance/transactions", json={"amount": -1000, "category": "еда", "date": "2026-12-05"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -600, "category": "еда", "date": "2026-12-10"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -500, "category": "такси", "date": "2026-12-11"}, headers=auth)
    # Трата в другом месяце не учитывается
    client.post(API + "/finance/transactions", json={"amount": -9999, "category": "еда", "date": "2026-11-30"}, headers=auth)
    r = client.post(API + "/finance/budget", json={"category": "еда", "limit": 15000}, headers=auth)
    assert r.status_code == 200
    assert r.json() == {"category": "еда", "limit": 15000.0, "spent": 1600.0, "remaining": 13400.0, "exceeded": False}
    body = client.get(API + "/finance/budget", headers=auth).json()
    assert body["month"] == "2026-12"
    assert len(body["items"]) == 1
    # Превышение
    client.post(API + "/finance/budget", json={"category": "такси", "limit": 400}, headers=auth)
    items = client.get(API + "/finance/budget?month=2026-12", headers=auth).json()["items"]
    taxi = next(i for i in items if i["category"] == "такси")
    assert taxi["exceeded"] is True
    assert taxi["remaining"] == -100.0
    # Обновление лимита (upsert)
    client.post(API + "/finance/budget", json={"category": "еда", "limit": 1000}, headers=auth)
    items = client.get(API + "/finance/budget?month=2026-12", headers=auth).json()["items"]
    food = next(i for i in items if i["category"] == "еда")
    assert food["limit"] == 1000.0
    assert food["exceeded"] is True
    # Пустой месяц
    assert client.get(API + "/finance/budget?month=2026-01", headers=auth).json()["items"][0]["spent"] == 0.0


def test_budget_validation(client, auth):
    assert client.get(API + "/finance/budget?month=2026-13", headers=auth).status_code == 422
    assert client.get(API + "/finance/budget?month=abc", headers=auth).status_code == 422
    assert client.post(API + "/finance/budget", json={"category": "еда", "limit": -1}, headers=auth).status_code == 422
    assert client.post(API + "/finance/budget", json={"category": "", "limit": 1}, headers=auth).status_code == 422


def test_rules_crud(client, auth):
    r = client.post(API + "/finance/rules", json={"pattern": "такси", "category": "транспорт", "priority": 10}, headers=auth)
    assert r.status_code == 200
    assert r.json() == {"id": 1, "pattern": "такси", "category": "транспорт", "priority": 10}
    client.post(API + "/finance/rules", json={"pattern": "еда", "category": "питание", "priority": 50}, headers=auth)
    items = client.get(API + "/finance/rules", headers=auth).json()["items"]
    assert [i["priority"] for i in items] == [50, 10]
    assert client.delete(API + "/finance/rules/1", headers=auth).json() == {"deleted": True}
    assert client.delete(API + "/finance/rules/1", headers=auth).status_code == 404
    assert client.post(API + "/finance/rules", json={"pattern": "", "category": "x"}, headers=auth).status_code == 422
    assert client.post(API + "/finance/rules", json={"pattern": "x", "category": ""}, headers=auth).status_code == 422


def test_bills_crud(client, auth, monkeypatch):
    monkeypatch.setattr(clock, "today", lambda: date(2026, 12, 30))
    r = client.post(API + "/finance/bills", json={"name": "интернет", "amount": 700, "due_date": "2027-01-05"}, headers=auth)
    assert r.status_code == 200
    bill = r.json()
    assert bill == {"id": 1, "name": "интернет", "amount": 700.0, "due_date": "2027-01-05", "days_left": 6, "paid": False}
    client.post(API + "/finance/bills", json={"name": "раньше", "amount": 10, "due_date": "2026-12-25"}, headers=auth)
    items = client.get(API + "/finance/bills", headers=auth).json()["items"]
    assert [i["name"] for i in items] == ["раньше", "интернет"]
    assert items[0]["days_left"] == -5
    r = client.post(API + "/finance/bills/1/pay", headers=auth)
    assert r.json()["paid"] is True
    assert client.post(API + "/finance/bills/99/pay", headers=auth).status_code == 404
    assert client.post(API + "/finance/bills", json={"name": "x", "amount": 1, "due_date": "01.01.2027"}, headers=auth).status_code == 422
    assert client.post(API + "/finance/bills", json={"name": "", "amount": 1, "due_date": "2027-01-01"}, headers=auth).status_code == 422


def test_savings(client, auth):
    client.post(API + "/finance/transactions", json={"amount": -10000, "category": "сбережения", "date": "2026-03-10"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -5000, "category": "сбережения", "date": "2026-03-20"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -5000, "category": "сбережения", "date": "2026-07-01"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -9999, "category": "еда", "date": "2026-03-15"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -1000, "category": "сбережения", "date": "2025-12-31"}, headers=auth)
    body = client.get(API + "/finance/savings?year=2026", headers=auth).json()
    assert body["year"] == 2026
    assert body["total"] == 20000.0
    assert len(body["by_month"]) == 12
    by_month = {m["month"]: m["amount"] for m in body["by_month"]}
    assert by_month["2026-03"] == 15000.0
    assert by_month["2026-07"] == 5000.0
    assert by_month["2026-01"] == 0.0
    assert client.get(API + "/finance/savings?year=1900", headers=auth).status_code == 422


def test_savings_custom_category(client, auth):
    client.post(API + "/finance/profile", json={"savings_category": "копилка"}, headers=auth)
    client.post(API + "/finance/transactions", json={"amount": -1000, "category": "копилка", "date": "2026-05-05"}, headers=auth)
    body = client.get(API + "/finance/savings?year=2026", headers=auth).json()
    assert body["total"] == 1000.0


def test_profile_defaults_and_partial_update(client, auth):
    r = client.get(API + "/finance/profile", headers=auth)
    assert r.json() == {"salary_day": 10, "monthly_income": 0.0, "balance": 0.0, "currency": "RUB", "savings_category": "сбережения"}
    r = client.post(API + "/finance/profile", json={"salary_day": 5, "monthly_income": 100000}, headers=auth)
    assert r.json()["salary_day"] == 5
    assert r.json()["monthly_income"] == 100000.0
    r = client.post(API + "/finance/profile", json={"balance": 1234.56}, headers=auth)
    body = r.json()
    assert body["balance"] == 1234.56
    assert body["salary_day"] == 5
    assert body["monthly_income"] == 100000.0
    # Пустое обновление ничего не меняет
    assert client.post(API + "/finance/profile", json={}, headers=auth).json() == body


def test_profile_validation(client, auth):
    assert client.post(API + "/finance/profile", json={"salary_day": 0}, headers=auth).status_code == 422
    assert client.post(API + "/finance/profile", json={"salary_day": 32}, headers=auth).status_code == 422
    assert client.post(API + "/finance/profile", json={"monthly_income": -1}, headers=auth).status_code == 422
    assert client.post(API + "/finance/profile", json={"currency": ""}, headers=auth).status_code == 422
