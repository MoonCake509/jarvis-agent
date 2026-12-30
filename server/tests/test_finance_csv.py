from datetime import date

import pytest

from conftest import API
from jarvis_server.finance.csv_import import (
    StatementError,
    parse_amount,
    parse_csv_date,
    parse_statement,
)

HEADER_RU = "Дата операции;Сумма;Валюта;Описание;Категория\n"
HEADER_EN = "date;amount;currency;description;category\n"


def test_parse_russian_header_utf8():
    text = HEADER_RU + "01.11.2026;-500,50;RUB;Пятёрочка;продукты\n02.11.2026;1500.00;RUB;Зарплата;\n"
    rows, skipped = parse_statement(text.encode("utf-8"))
    assert skipped == 0
    assert len(rows) == 2
    r0, r1 = rows
    assert r0.date == date(2026, 11, 1)
    assert r0.amount == -500.5
    assert r0.currency == "RUB"
    assert r0.description == "Пятёрочка"
    assert r0.category == "продукты"
    assert r1.amount == 1500.0
    assert r1.category == ""


def test_parse_latin_header():
    text = HEADER_EN + "2026-11-03;-100;RUB;Такси;\n"
    rows, skipped = parse_statement(text.encode("utf-8"))
    assert skipped == 0
    assert rows[0].date == date(2026, 11, 3)
    assert rows[0].amount == -100.0


def test_parse_comma_decimal_and_spaces():
    assert parse_amount("-1 234,50") == -1234.5
    assert parse_amount("1\u00a0234,50") == 1234.5
    assert parse_amount("500.25") == 500.25
    assert parse_amount("+300") == 300.0


def test_parse_amount_invalid():
    with pytest.raises(ValueError):
        parse_amount("abc")
    with pytest.raises(ValueError):
        parse_amount("")
    with pytest.raises(ValueError):
        parse_amount("nan")


def test_parse_csv_date_formats():
    assert parse_csv_date("05.12.2026") == date(2026, 12, 5)
    assert parse_csv_date("2026-12-05") == date(2026, 12, 5)
    with pytest.raises(ValueError):
        parse_csv_date("32.13.2026")
    with pytest.raises(ValueError):
        parse_csv_date("5 декабря")


def test_skipped_rows_counted():
    text = (
        HEADER_RU
        + "01.11.2026;-100,00;RUB;Кофейня;\n"
        + "не дата;-200;RUB;Плохая дата;\n"
        + "02.11.2026;abc;RUB;Плохая сумма;\n"
        + ";\n"
        + "\n"
        + "03.11.2026;-300;RUB;Аптека;\n"
    )
    rows, skipped = parse_statement(text.encode("utf-8"))
    assert len(rows) == 2
    assert skipped == 2


def test_empty_lines_ignored():
    text = HEADER_RU + "\n\n01.11.2026;-10;RUB;Хлеб;\n\n"
    rows, skipped = parse_statement(text.encode("utf-8"))
    assert len(rows) == 1
    assert skipped == 0


def test_wrong_header_raises():
    with pytest.raises(StatementError):
        parse_statement("foo;bar;baz\n1;2;3\n".encode("utf-8"))
    with pytest.raises(StatementError):
        parse_statement(b"")


def test_bom_handled():
    body = ("\ufeff" + HEADER_RU + "01.11.2026;-10;RUB;Хлеб;\n").encode("utf-8")
    rows, _ = parse_statement(body)
    assert len(rows) == 1


def test_cp1251_fallback():
    text = HEADER_RU + "01.11.2026;-10;RUB;Пятёрочка;\n"
    rows, _ = parse_statement(text.encode("cp1251"))
    assert rows[0].description == "Пятёрочка"


def test_shuffled_header_and_extra_columns():
    text = "Описание;Лишнее;Сумма;Категория;Дата операции;Валюта\nКофейня;x;-250;еда;01.11.2026;RUB\n"
    rows, skipped = parse_statement(text.encode("utf-8"))
    assert skipped == 0
    assert rows[0].description == "Кофейня"
    assert rows[0].amount == -250.0
    assert rows[0].category == "еда"


def test_missing_optional_columns():
    text = "Дата операции;Сумма\n01.11.2026;-100\n"
    rows, skipped = parse_statement(text.encode("utf-8"))
    assert skipped == 0
    assert rows[0].currency == "RUB"
    assert rows[0].description == ""
    assert rows[0].category == ""


SAMPLE = (
    HEADER_RU
    + "01.11.2026;-1000,00;RUB;Пятёрочка №1;\n"
    + "02.11.2026;-500,00;RUB;Яндекс Такси;\n"
    + "03.11.2026;-500,00;RUB;Яндекс Такси;\n"
    + "04.11.2026;50000,00;RUB;Зарплата;\n"
    + "05.11.2026;-250;RUB;Аптека 36.6;здоровье\n"
)


def test_import_endpoint_basic(client, auth):
    r = client.post(API + "/finance/import?format=csv", content=SAMPLE.encode("utf-8"), headers={**auth, "Content-Type": "text/csv"})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["imported"] == 5
    assert body["duplicates"] == 0
    assert body["skipped"] == 0
    assert body["from"] == "2026-11-01"
    assert body["to"] == "2026-11-05"
    assert body["categories"]["продукты"] == 1000.0
    assert body["categories"]["такси"] == 1000.0
    # Явно указанная категория сохранена
    assert body["categories"]["здоровье"] == 250.0
    assert body["categories"]["зарплата"] == 50000.0


def test_import_endpoint_duplicates_in_batch(client, auth):
    text = HEADER_RU + "01.11.2026;-500,00;RUB;Яндекс Такси;\n01.11.2026;-500,00;RUB;Яндекс Такси;\n02.11.2026;-100,00;RUB;Аптека;\n"
    r = client.post(API + "/finance/import", content=text.encode("utf-8"), headers=auth)
    body = r.json()
    assert body["imported"] == 2
    assert body["duplicates"] == 1


def test_import_endpoint_reimport_is_idempotent(client, auth):
    r1 = client.post(API + "/finance/import", content=SAMPLE.encode("utf-8"), headers=auth)
    assert r1.json()["imported"] == 5
    r2 = client.post(API + "/finance/import", content=SAMPLE.encode("utf-8"), headers=auth)
    body = r2.json()
    assert body["imported"] == 0
    assert body["duplicates"] == 5
    assert body["from"] is None
    assert body["categories"] == {}
    total = client.get(API + "/finance/transactions", headers=auth).json()["total"]
    assert total == 5


def test_import_skipped_and_source_marker(client, auth):
    text = HEADER_RU + "01.11.2026;-100,00;RUB;Кофейня;\nплохо;1;RUB;x;\n"
    body = client.post(API + "/finance/import", content=text.encode("utf-8"), headers=auth).json()
    assert body["imported"] == 1
    assert body["skipped"] == 1
    items = client.get(API + "/finance/transactions", headers=auth).json()["items"]
    assert items[0]["source"] == "csv"
    assert items[0]["category"] == "еда"


def test_import_endpoint_wrong_format(client, auth):
    r = client.post(API + "/finance/import?format=xlsx", content=b"x", headers=auth)
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "validation_error"


def test_import_endpoint_bad_csv(client, auth):
    r = client.post(API + "/finance/import", content=b"hello;world\n1;2\n", headers=auth)
    assert r.status_code == 422
    r = client.post(API + "/finance/import", content=b"", headers=auth)
    assert r.status_code == 422


def test_import_endpoint_uses_rules(client, auth):
    client.post(API + "/finance/rules", json={"pattern": "пятерочк", "category": "магазины", "priority": 100}, headers=auth)
    text = HEADER_RU + "01.11.2026;-100,00;RUB;Пятерочка;\n"
    body = client.post(API + "/finance/import", content=text.encode("utf-8"), headers=auth).json()
    assert "магазины" in body["categories"]
