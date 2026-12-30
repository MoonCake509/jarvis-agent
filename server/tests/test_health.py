import json

from conftest import API

D = "2026-12-30"


def imp_json(client, auth, records, fmt="json"):
    body = json.dumps(records, ensure_ascii=False).encode("utf-8")
    return client.post(API + f"/health/import?format={fmt}", content=body, headers={**auth, "Content-Type": "application/json"})


def test_import_json_list(client, auth):
    records = [
        {"kind": "steps", "date": D, "value": 8500},
        {"kind": "sleep", "date": D, "value": 7.5, "unit": "h"},
        {"kind": "weight", "date": D, "value": 72.4},
        {"kind": "pulse", "date": D, "value": 68},
    ]
    r = imp_json(client, auth, records)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["imported"] == 4
    assert body["kinds"] == {"steps": 1, "sleep_hours": 1, "weight_kg": 1, "pulse_avg": 1}
    assert body["from"] == D
    assert body["to"] == D


def test_import_json_records_object(client, auth):
    body = imp_json(client, auth, {"records": [{"kind": "steps", "date": D, "value": 1000}]}).json()
    assert body["imported"] == 1


def test_import_json_single_object(client, auth):
    body = imp_json(client, auth, {"kind": "steps", "date": D, "value": 1000}).json()
    assert body["imported"] == 1


def test_import_json_aliases_and_conversions(client, auth):
    records = [
        {"kind": "sleep", "date": D, "value": 450, "unit": "minutes"},
        {"kind": "water", "date": D, "value": 1.5, "unit": "l"},
        {"kind": "workout", "date": D, "value": 40, "note": "бег"},
        {"kind": "calories", "date": D, "value": 500},
    ]
    body = imp_json(client, auth, records).json()
    assert body["imported"] == 4
    summary = client.get(API + f"/health/summary?date={D}", headers=auth).json()
    assert summary["sleep_hours"] == 7.5
    assert summary["water_ml"] == 1500
    assert summary["calories"] == 500.0
    assert summary["workouts"][0]["note"] == "бег"
    assert summary["workouts"][0]["value"] == 40


def test_import_json_skips_bad_records(client, auth):
    records = [
        {"kind": "steps", "date": D, "value": 100},
        {"kind": "unknown_kind", "date": D, "value": 1},
        {"kind": "steps", "date": "плохо", "value": 1},
        {"kind": "steps", "date": D, "value": "abc"},
    ]
    body = imp_json(client, auth, records).json()
    assert body["imported"] == 1
    assert body["skipped"] == 3


def test_import_json_dedup(client, auth):
    records = [{"kind": "steps", "date": D, "value": 1000}]
    assert imp_json(client, auth, records).json()["imported"] == 1
    body = imp_json(client, auth, records).json()
    assert body["imported"] == 0
    assert body["kinds"] == {}
    assert body["from"] is None
    assert body["to"] is None


def test_import_json_empty_list(client, auth):
    body = imp_json(client, auth, []).json()
    assert body["imported"] == 0
    assert body["from"] is None


def test_import_json_errors(client, auth):
    r = client.post(API + "/health/import?format=json", content=b"{not json", headers=auth)
    assert r.status_code == 422
    r = client.post(API + "/health/import?format=json", content=json.dumps({"foo": 1}).encode(), headers=auth)
    assert r.status_code == 422
    r = imp_json(client, auth, [{"kind": "unknown", "date": D, "value": 1}])
    assert r.status_code == 422
    r = client.post(API + "/health/import?format=xml", content=b"<x/>", headers=auth)
    assert r.status_code == 422


def test_import_csv(client, auth):
    text = (
        "kind;date;value;unit;note\n"
        "steps;30.12.2026;8000;;\n"
        "sleep;30.12.2026;420;minutes;\n"
        "weight;30.12.2026;72,5;kg;\n"
        "pulse;30.12.2026;70;bpm;утро\n"
        "bad;30.12.2026;1;;\n"
    )
    r = client.post(API + "/health/import?format=csv", content=text.encode("utf-8"), headers=auth)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["imported"] == 4
    assert body["skipped"] == 1
    assert body["kinds"] == {"steps": 1, "sleep_hours": 1, "weight_kg": 1, "pulse_avg": 1}
    summary = client.get(API + f"/health/summary?date={D}", headers=auth).json()
    assert summary["steps"] == 8000
    assert summary["sleep_hours"] == 7.0
    assert summary["weight_kg"] == 72.5
    assert summary["pulse_avg"] == 70.0


def test_import_csv_comma_delimiter_and_iso_date(client, auth):
    text = "kind,date,value,unit,note\nsteps,2026-12-30,3000,,,extra\n"
    text = "kind,date,value,unit,note\nsteps,2026-12-30,3000,,шаги\n"
    r = client.post(API + "/health/import?format=csv", content=text.encode("utf-8"), headers=auth)
    assert r.status_code == 200
    assert r.json()["imported"] == 1


def test_import_csv_wrong_header(client, auth):
    r = client.post(API + "/health/import?format=csv", content=b"a;b;c\n1;2;3\n", headers=auth)
    assert r.status_code == 422


def test_summary_combines_samples_and_entries(client, auth):
    records = [
        {"kind": "steps", "date": D, "value": 8000},
        {"kind": "sleep", "date": D, "value": 7.5},
        {"kind": "weight", "date": D, "value": 72.4},
        {"kind": "pulse", "date": D, "value": 68},
        {"kind": "pulse", "date": D, "value": 72},
        {"kind": "calories", "date": D, "value": 500},
        {"kind": "water", "date": D, "value": 1500},
    ]
    imp_json(client, auth, records)
    client.post(API + "/health/entries", json={"kind": "water", "value": 500, "date": D}, headers=auth)
    client.post(API + "/health/entries", json={"kind": "workout", "value": 45, "note": "бег", "date": D}, headers=auth)
    client.post(API + "/health/entries", json={"kind": "weight", "value": 71.8, "date": D}, headers=auth)
    client.post(API + "/health/entries", json={"kind": "calories", "value": 300, "date": D}, headers=auth)
    body = client.get(API + f"/health/summary?date={D}", headers=auth).json()
    assert body["date"] == D
    assert body["steps"] == 8000
    assert body["sleep_hours"] == 7.5
    assert body["weight_kg"] == 71.8
    assert body["pulse_avg"] == 70.0
    assert body["calories"] == 800.0
    assert body["water_ml"] == 2000
    assert len(body["workouts"]) == 1
    assert body["workouts"][0] == {"kind": "workout", "value": 45, "unit": "мин", "note": "бег"}


def test_summary_empty(client, auth):
    body = client.get(API + "/health/summary?date=2026-01-01", headers=auth).json()
    assert body == {
        "date": "2026-01-01", "steps": 0, "sleep_hours": 0.0, "weight_kg": 0.0,
        "pulse_avg": 0.0, "calories": 0.0, "water_ml": 0, "workouts": [],
    }
    assert client.get(API + "/health/summary?date=bad", headers=auth).status_code == 422


def test_steps_today_week_month(client, auth):
    imp_json(client, auth, [
        {"kind": "steps", "date": "2026-12-28", "value": 1000},
        {"kind": "steps", "date": "2026-12-30", "value": 2000},
    ])
    today = client.get(API + "/health/steps?period=today&date=2026-12-30", headers=auth).json()
    assert today["total"] == 2000
    assert today["average"] == 2000.0
    assert today["days"] == [{"date": "2026-12-30", "steps": 2000}]
    week = client.get(API + "/health/steps?period=week&date=2026-12-30", headers=auth).json()
    assert week["period"]["from"] == "2026-12-28"
    assert week["period"]["to"] == "2027-01-03"
    assert len(week["days"]) == 7
    assert week["total"] == 3000
    assert week["average"] == round(3000 / 7, 1)
    month = client.get(API + "/health/steps?period=month&date=2026-12-30", headers=auth).json()
    assert len(month["days"]) == 31
    assert month["total"] == 3000
    assert client.get(API + "/health/steps?period=year", headers=auth).status_code == 422


def test_sleep_period(client, auth):
    imp_json(client, auth, [
        {"kind": "sleep", "date": "2026-12-29", "value": 7.0},
        {"kind": "sleep", "date": "2026-12-30", "value": 8.0},
    ])
    body = client.get(API + "/health/sleep?period=today&date=2026-12-30", headers=auth).json()
    assert body["total_hours"] == 8.0
    assert body["average_hours"] == 8.0
    week = client.get(API + "/health/sleep?period=week&date=2026-12-30", headers=auth).json()
    assert week["total_hours"] == 15.0
    assert week["average_hours"] == round(15.0 / 7, 2)
    d = {x["date"]: x["hours"] for x in week["days"]}
    assert d["2026-12-29"] == 7.0
    assert d["2026-12-30"] == 8.0


def test_weight_month_and_year(client, auth):
    imp_json(client, auth, [
        {"kind": "weight", "date": "2026-12-01", "value": 74.0},
        {"kind": "weight", "date": "2026-12-15", "value": 73.0},
        {"kind": "weight", "date": "2026-12-30", "value": 72.0},
        {"kind": "weight", "date": "2026-06-01", "value": 80.0},
    ])
    client.post(API + "/health/entries", json={"kind": "weight", "value": 71.5, "date": "2026-12-30"}, headers=auth)
    body = client.get(API + "/health/weight?period=month&date=2026-12-15", headers=auth).json()
    assert body["current"] == 71.5
    assert body["start"] == 74.0
    assert body["delta"] == -2.5
    assert [p["date"] for p in body["points"]] == ["2026-12-01", "2026-12-15", "2026-12-30"]
    year = client.get(API + "/health/weight?period=year&date=2026-12-15", headers=auth).json()
    assert year["start"] == 80.0
    assert year["current"] == 71.5
    assert len(year["points"]) == 4
    assert client.get(API + "/health/weight?period=week&date=2026-12-15", headers=auth).status_code == 422
    empty = client.get(API + "/health/weight?period=month&date=2020-01-01", headers=auth).json()
    assert empty["points"] == []
    assert empty["current"] == 0.0


def test_pulse_period(client, auth):
    imp_json(client, auth, [
        {"kind": "pulse", "date": "2026-12-29", "value": 60},
        {"kind": "pulse", "date": "2026-12-30", "value": 70},
        {"kind": "pulse", "date": "2026-12-30", "value": 80},
    ])
    body = client.get(API + "/health/pulse?period=week&date=2026-12-30", headers=auth).json()
    assert body["average"] == 70.0
    assert body["min"] == 60
    assert body["max"] == 80
    assert body["points"] == [
        {"date": "2026-12-29", "bpm": 60.0},
        {"date": "2026-12-30", "bpm": 75.0},
    ]
    empty = client.get(API + "/health/pulse?period=today&date=2020-01-01", headers=auth).json()
    assert empty["average"] == 0.0
    assert empty["min"] == 0
    assert empty["max"] == 0
    assert empty["points"] == []


def test_calories_period(client, auth):
    imp_json(client, auth, [
        {"kind": "calories", "date": "2026-12-29", "value": 400},
        {"kind": "calories", "date": "2026-12-30", "value": 500},
    ])
    client.post(API + "/health/entries", json={"kind": "calories", "value": 100, "date": "2026-12-30"}, headers=auth)
    body = client.get(API + "/health/calories?period=today&date=2026-12-30", headers=auth).json()
    assert body["total"] == 600.0
    assert body["days"] == [{"date": "2026-12-30", "kcal": 600.0}]
    week = client.get(API + "/health/calories?period=week&date=2026-12-30", headers=auth).json()
    assert week["total"] == 1000.0
    assert len(week["days"]) == 7
    assert week["average"] == round(1000.0 / 7, 1)


def test_entries_create_and_list(client, auth):
    from jarvis_server import clock

    r = client.post(API + "/health/entries", json={"kind": "water", "value": 250}, headers=auth)
    assert r.status_code == 200
    e = r.json()
    assert e["kind"] == "water"
    assert e["unit"] == "мл"
    assert e["value"] == 250
    assert e["date"] == clock.today().isoformat()
    client.post(API + "/health/entries", json={"kind": "workout", "value": 30, "note": "йога", "date": D}, headers=auth)
    client.post(API + "/health/entries", json={"kind": "water", "value": 300, "unit": "мл", "date": D}, headers=auth)
    items = client.get(API + f"/health/entries?date={D}", headers=auth).json()["items"]
    # D может совпасть с сегодняшней датой — проверяем вхождение записей
    pairs = {(i["kind"], i["value"]) for i in items}
    assert ("workout", 30) in pairs
    assert ("water", 300) in pairs
    water_items = client.get(API + f"/health/entries?kind=water&date={D}", headers=auth).json()["items"]
    assert all(i["kind"] == "water" for i in water_items)
    assert any(i["value"] == 300 for i in water_items)
    items = client.get(API + "/health/entries?kind=workout", headers=auth).json()["items"]
    assert len(items) == 1
    assert items[0]["note"] == "йога"


def test_entries_validation(client, auth):
    assert client.post(API + "/health/entries", json={"kind": "steps", "value": 1}, headers=auth).status_code == 422
    assert client.post(API + "/health/entries", json={"kind": "water", "value": "abc"}, headers=auth).status_code == 422
    assert client.post(API + "/health/entries", json={"kind": "water", "value": 1, "date": "bad"}, headers=auth).status_code == 422
    assert client.get(API + "/health/entries?kind=bad", headers=auth).status_code == 422
    assert client.get(API + "/health/entries?date=bad", headers=auth).status_code == 422


def test_appointments(client, auth):
    r = client.post(API + "/health/appointments", json={"doctor": "Иванов", "specialty": "терапевт", "at": "2020-01-01T10:00:00", "place": "Поликлиника 1", "note": "профилактика"}, headers=auth)
    assert r.status_code == 200
    past = r.json()
    assert past["at"] == "2020-01-01T10:00:00"
    future = client.post(API + "/health/appointments", json={"doctor": "Петрова", "at": "2099-05-05 09:30"}, headers=auth).json()
    assert future["at"] == "2099-05-05T09:30:00"
    assert future["specialty"] == ""
    all_items = client.get(API + "/health/appointments", headers=auth).json()["items"]
    assert len(all_items) == 2
    assert [i["doctor"] for i in all_items] == ["Иванов", "Петрова"]
    upcoming = client.get(API + "/health/appointments?upcoming=true", headers=auth).json()["items"]
    assert [i["doctor"] for i in upcoming] == ["Петрова"]
    assert client.post(API + "/health/appointments", json={"doctor": "", "at": "2099-01-01T10:00:00"}, headers=auth).status_code == 422
    assert client.post(API + "/health/appointments", json={"doctor": "X", "at": "завтра"}, headers=auth).status_code == 422


def test_meals(client, auth):
    r = client.post(API + "/health/meals", json={"name": "Овсянка", "kcal": 250, "meal_type": "breakfast", "date": D}, headers=auth)
    assert r.status_code == 200
    meal = r.json()
    assert meal["name"] == "Овсянка"
    assert meal["kcal"] == 250.0
    assert meal["meal_type"] == "breakfast"
    assert meal["date"] == D
    client.post(API + "/health/meals", json={"name": "Борщ", "kcal": 320.5, "meal_type": "lunch", "date": D}, headers=auth)
    client.post(API + "/health/meals", json={"name": "Яблоко", "kcal": 80, "date": D}, headers=auth)
    body = client.get(API + f"/health/meals?date={D}", headers=auth).json()
    assert len(body["items"]) == 3
    assert body["total_kcal"] == 650.5
    lunch = client.get(API + f"/health/meals?date={D}&meal_type=lunch", headers=auth).json()
    assert len(lunch["items"]) == 1
    assert lunch["total_kcal"] == 320.5
    assert body["items"][2]["meal_type"] == "snack"
    empty = client.get(API + "/health/meals?date=2020-01-01", headers=auth).json()
    assert empty == {"items": [], "total_kcal": 0.0}
    assert client.post(API + "/health/meals", json={"name": "X", "kcal": -5}, headers=auth).status_code == 422
    assert client.post(API + "/health/meals", json={"name": "", "kcal": 5}, headers=auth).status_code == 422
    assert client.post(API + "/health/meals", json={"name": "X", "kcal": 5, "date": "bad"}, headers=auth).status_code == 422


def test_food_estimate(client, auth):
    body = client.get(API + "/health/food-estimate?name=борщ", headers=auth).json()
    assert body == {"name": "борщ", "known": True, "kcal": 250.0, "note": "оценка по справочнику"}
    body = client.get(API + "/health/food-estimate?name=Борщ со сметаной", headers=auth).json()
    assert body["known"] is True
    assert body["kcal"] == 250.0
    body = client.get(API + "/health/food-estimate?name=Неведомое блюдо", headers=auth).json()
    assert body == {"name": "Неведомое блюдо", "known": False}
    assert client.get(API + "/health/food-estimate", headers=auth).status_code == 422
