import pytest

from conftest import API
from jarvis_server.finance.categorize import DEFAULT_KEYWORDS, categorize, normalize


def rule(pattern, category, priority=0):
    return {"pattern": pattern, "category": category, "priority": priority}


@pytest.mark.parametrize(
    "description,expected",
    [
        ("Пятёрочка №123", "продукты"),
        ("Оплата в Пятерочка", "продукты"),
        ("Магнит у дома", "продукты"),
        ("Яндекс Такси", "такси"),
        ("Поездка Uber", "такси"),
        ("Кофейня на углу", "еда"),
        ("Кафе Вкусно и точка", "еда"),
        ("Доставка пиццы", "еда"),
        ("Аптека 36.6", "здоровье"),
        ("МТС Мобильная связь", "связь"),
        ("Квартплата за декабрь", "жильё"),
        ("Аренда квартиры", "жильё"),
        ("АЗС Лукойл", "транспорт"),
        ("Бензин Газпромнефть", "транспорт"),
        ("Метро Москва", "транспорт"),
        ("Билеты РЖД", "транспорт"),
        ("Кинотеатр Октябрь", "развлечения"),
        ("Подписка Яндекс Плюс", "развлечения"),
        ("Озон заказ", "покупки"),
        ("Wildberries возврат", "покупки"),
        ("Зарплата за ноябрь", "зарплата"),
        ("Аванс", "зарплата"),
        ("Фитнес Ворлд Класс", "спорт"),
        ("Одежда и обувь", "одежда"),
        ("Штраф ГИБДД", "штрафы"),
        ("Перевод на сбережения", "сбережения"),
    ],
)
def test_default_keywords(description, expected):
    assert categorize(description, "", -100) == expected


def test_keyword_boundary_not_mid_word():
    # «микроавтобус» не должен считаться транспортом по слову «автобус»
    assert categorize("Микроавтобус заказ", "", -100) == "прочее"
    assert categorize("Автобус №5", "", -100) == "транспорт"


def test_income_fallback():
    assert categorize("Непонятный перевод", "", 5000) == "доход"
    assert categorize("Непонятный перевод", "", -5000) == "прочее"
    assert categorize("Непонятный перевод", "", 0) == "прочее"


def test_empty_description_fallback():
    assert categorize("", "", -10) == "прочее"
    assert categorize("", "", 10) == "доход"


def test_merchant_is_used():
    assert categorize("", "Аптека", -100) == "здоровье"


def test_rule_wins_over_keywords():
    rules = [rule("такси", "транспорт", 10)]
    assert categorize("Яндекс Такси", "", -500, rules) == "транспорт"


def test_rule_priority_higher_first():
    rules = [rule("такси", "высокий", 20), rule("такси", "низкий", 10)]
    assert categorize("Яндекс Такси", "", -500, rules) == "высокий"


def test_rule_yo_normalization():
    rules = [rule("пятёрочка", "супермаркет", 5)]
    assert categorize("Пятерочка №5", "", -500, rules) == "супермаркет"
    assert normalize("Пятёрочка  ЁЖ") == "пятерочка еж"


def test_rules_as_tuples_are_ignored():
    assert categorize("Кофейня", "", -100, [("не словарь",)]) == "еда"


def test_rule_empty_pattern_ignored():
    rules = [rule("", "плохая", 100)]
    assert categorize("Кофейня", "", -100, rules) == "еда"


def test_keywords_dict_not_empty():
    assert len(DEFAULT_KEYWORDS) >= 10


def test_rules_via_api_affect_transactions(client, auth):
    r = client.post(API + "/finance/rules", json={"pattern": "кофейня", "category": "встречи", "priority": 50}, headers=auth)
    assert r.status_code == 200
    rule_id = r.json()["id"]
    r = client.post(API + "/finance/transactions", json={"amount": -300, "description": "Кофейня на углу", "date": "2026-12-30"}, headers=auth)
    assert r.status_code == 200
    assert r.json()["category"] == "встречи"
    # Второе правило с более высоким приоритетом перекрывает первое
    client.post(API + "/finance/rules", json={"pattern": "на углу", "category": "особое", "priority": 100}, headers=auth)
    r = client.post(API + "/finance/transactions", json={"amount": -300, "description": "Кофейня на углу", "date": "2026-12-30"}, headers=auth)
    assert r.json()["category"] == "особое"
    # Удаляем оба правила — снова работает словарь
    client.delete(API + f"/finance/rules/{rule_id}", headers=auth)
    rules = client.get(API + "/finance/rules", headers=auth).json()["items"]
    for rr in rules:
        client.delete(API + f"/finance/rules/{rr['id']}", headers=auth)
    r = client.post(API + "/finance/transactions", json={"amount": -300, "description": "Кофейня на углу", "date": "2026-12-30"}, headers=auth)
    assert r.json()["category"] == "еда"


def test_explicit_category_not_overridden(client, auth):
    r = client.post(API + "/finance/transactions", json={"amount": -300, "description": "Кофейня", "category": "моя категория", "date": "2026-12-30"}, headers=auth)
    assert r.json()["category"] == "моя категория"
