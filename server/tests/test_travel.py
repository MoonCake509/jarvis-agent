from conftest import API


def test_create_flight_full(client, auth):
    r = client.post(
        API + "/travel/flights",
        json={"flight": "SU 100", "from": "Москва", "to": "Сочи", "departure": "2027-01-15T09:00:00", "arrival": "2027-01-15T12:30:00", "terminal": "B", "status": "по расписанию"},
        headers=auth,
    )
    assert r.status_code == 200, r.text
    f = r.json()
    assert f == {
        "id": 1,
        "flight": "SU 100",
        "from": "Москва",
        "to": "Сочи",
        "departure": "2027-01-15T09:00:00",
        "arrival": "2027-01-15T12:30:00",
        "terminal": "B",
        "status": "по расписанию",
    }


def test_create_flight_minimal(client, auth):
    r = client.post(API + "/travel/flights", json={"flight": "U6 200", "from": "Екатеринбург", "to": "Москва", "departure": "2027-02-01 07:15"}, headers=auth)
    assert r.status_code == 200
    f = r.json()
    assert f["departure"] == "2027-02-01T07:15:00"
    assert f["arrival"] == ""
    assert f["terminal"] == ""
    assert f["status"] == ""


def test_flight_validation(client, auth):
    assert client.post(API + "/travel/flights", json={"flight": "", "from": "A", "to": "B", "departure": "2027-01-01T10:00:00"}, headers=auth).status_code == 422
    assert client.post(API + "/travel/flights", json={"flight": "X", "from": "A", "to": "B", "departure": "bad"}, headers=auth).status_code == 422
    assert client.post(API + "/travel/flights", json={"flight": "X", "to": "B", "departure": "2027-01-01T10:00:00"}, headers=auth).status_code == 422
    assert client.post(API + "/travel/flights", json={"flight": "X", "from": "A", "to": "B"}, headers=auth).status_code == 422


def seed_flights(client, auth):
    client.post(API + "/travel/flights", json={"flight": "SU 100", "from": "Москва", "to": "Сочи", "departure": "2027-01-15T09:00:00"}, headers=auth)
    client.post(API + "/travel/flights", json={"flight": "SU 101", "from": "Сочи", "to": "Москва", "departure": "2027-01-25T18:00:00"}, headers=auth)
    client.post(API + "/travel/flights", json={"flight": "DP 300", "from": "Москва", "to": "Казань", "departure": "2027-02-10T08:00:00"}, headers=auth)


def test_list_flights_empty_is_honest(client, auth):
    assert client.get(API + "/travel/flights", headers=auth).json() == {"items": []}


def test_list_flights_filters(client, auth):
    seed_flights(client, auth)
    assert len(client.get(API + "/travel/flights", headers=auth).json()["items"]) == 3
    # Диапазон дат
    items = client.get(API + "/travel/flights?from=2027-01-01&to=2027-01-31", headers=auth).json()["items"]
    assert [i["flight"] for i in items] == ["SU 100", "SU 101"]
    items = client.get(API + "/travel/flights?from=2027-01-20", headers=auth).json()["items"]
    assert [i["flight"] for i in items] == ["SU 101", "DP 300"]
    # Город
    items = client.get(API + "/travel/flights?to=Казань", headers=auth).json()["items"]
    assert [i["flight"] for i in items] == ["DP 300"]
    items = client.get(API + "/travel/flights?from=москва", headers=auth).json()["items"]
    assert [i["flight"] for i in items] == ["SU 100", "DP 300"]


def test_get_flight_and_404(client, auth):
    seed_flights(client, auth)
    r = client.get(API + "/travel/flights/2", headers=auth)
    assert r.status_code == 200
    assert r.json()["flight"] == "SU 101"
    r = client.get(API + "/travel/flights/999", headers=auth)
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "not_found"


def test_packing_base(client, auth):
    r = client.post(API + "/travel/packing", json={"destination": "Сочи", "days": 3, "season": "", "activities": []}, headers=auth)
    assert r.status_code == 200
    body = r.json()
    assert body["destination"] == "Сочи"
    assert body["days"] == 3
    names = [i["name"] for i in body["items"]]
    assert "Паспорт и документы" in names
    assert "Телефон и зарядка" in names
    assert "Футболка" in names
    shirt = next(i for i in body["items"] if i["name"] == "Футболка")
    assert shirt["qty"] == 4
    underwear = next(i for i in body["items"] if i["name"] == "Нижнее бельё")
    assert underwear["qty"] == 4
    socks = next(i for i in body["items"] if i["name"] == "Носки")
    assert socks["qty"] == 3


def test_packing_winter_and_long_trip(client, auth):
    body = client.post(API + "/travel/packing", json={"destination": "Мурманск", "days": 10, "season": "зима"}, headers=auth).json()
    names = [i["name"] for i in body["items"]]
    assert "Тёплая куртка" in names
    assert "Шапка" in names
    assert "Средства для стирки" in names
    assert "Шорты" not in names
    shirt = next(i for i in body["items"] if i["name"] == "Футболка")
    assert shirt["qty"] == 7  # ограничение 7


def test_packing_summer_and_activities_dedup(client, auth):
    body = client.post(
        API + "/travel/packing",
        json={"destination": "Турция", "days": 5, "season": "summer", "activities": ["пляж", "фото", "неизвестное"]},
        headers=auth,
    ).json()
    items = body["items"]
    names = [i["name"] for i in items]
    assert "Шорты" in names
    assert "Солнцезащитный крем" in names
    assert "Купальник или плавки" in names
    assert "Пляжное полотенце" in names
    assert "Фотоаппарат" in names
    # Дублирование не появилось
    assert names.count("Купальник или плавки") == 1
    assert len(names) == len(set(names))


def test_packing_business_and_hiking(client, auth):
    body = client.post(
        API + "/travel/packing",
        json={"destination": "Алтай", "days": 2, "season": "autumn", "activities": ["поход", "работа"]},
        headers=auth,
    ).json()
    names = [i["name"] for i in body["items"]]
    for expected in ["Куртка-ветровка", "Зонт", "Рюкзак", "Треккинговая обувь", "Аптечка", "Ноутбук и зарядка", "Деловая одежда"]:
        assert expected in names, expected


def test_packing_validation(client, auth):
    assert client.post(API + "/travel/packing", json={"destination": "", "days": 1}, headers=auth).status_code == 422
    assert client.post(API + "/travel/packing", json={"destination": "X", "days": 0}, headers=auth).status_code == 422
    assert client.post(API + "/travel/packing", json={"destination": "X", "days": 1, "season": "абракадабра"}, headers=auth).status_code == 422
