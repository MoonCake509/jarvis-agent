"""Разбор CSV-выписки банка.

Формат: разделитель «;», кодировка UTF-8 (допускается cp1251), первая строка —
заголовок «Дата операции;Сумма;Валюта;Описание;Категория» или латинский
«date;amount;currency;description;category». Дата — ДД.ММ.ГГГГ (или ГГГГ-ММ-ДД),
сумма с запятой или точкой, минус — расход.
"""

import csv
import io
import re
from dataclasses import dataclass
from datetime import date


class StatementError(ValueError):
    """Ошибка формата выписки (заголовок, кодировка, пустой файл)."""


@dataclass
class StatementRow:
    date: date
    amount: float
    currency: str
    description: str
    category: str


HEADER_ALIASES = {
    "дата операции": "date",
    "дата": "date",
    "date": "date",
    "сумма": "amount",
    "amount": "amount",
    "валюта": "currency",
    "currency": "currency",
    "описание": "description",
    "description": "description",
    "категория": "category",
    "category": "category",
}

_RE_DMY = re.compile(r"^(\d{1,2})\.(\d{1,2})\.(\d{4})$")
_RE_ISO = re.compile(r"^(\d{4})-(\d{2})-(\d{2})$")


def _decode(data) -> str:
    if isinstance(data, str):
        return data
    try:
        return data.decode("utf-8-sig")
    except UnicodeDecodeError:
        pass
    try:
        return data.decode("cp1251")
    except UnicodeDecodeError:
        raise StatementError("Не удалось определить кодировку CSV: ожидается UTF-8")


def parse_csv_date(text: str) -> date:
    s = (text or "").strip()
    m = _RE_DMY.match(s)
    if m:
        try:
            return date(int(m.group(3)), int(m.group(2)), int(m.group(1)))
        except ValueError:
            raise ValueError("некорректная дата")
    m = _RE_ISO.match(s)
    if m:
        try:
            return date(int(m.group(1)), int(m.group(2)), int(m.group(3)))
        except ValueError:
            raise ValueError("некорректная дата")
    raise ValueError("ожидается дата ДД.ММ.ГГГГ")


def parse_amount(text: str) -> float:
    s = (text or "").strip().replace("\u00a0", "").replace(" ", "").replace(",", ".")
    if not s:
        raise ValueError("пустая сумма")
    try:
        v = float(s)
    except ValueError:
        raise ValueError("некорректная сумма")
    if v != v or v in (float("inf"), float("-inf")):
        raise ValueError("некорректная сумма")
    return round(v, 2)


def parse_statement(data) -> tuple[list[StatementRow], int]:
    """Возвращает (строки, число пропущенных строк)."""
    text = _decode(data)
    if not text.strip():
        raise StatementError("Пустой CSV-файл")
    try:
        rows = list(csv.reader(io.StringIO(text), delimiter=";", quotechar='"'))
    except csv.Error as exc:
        raise StatementError(f"Не удалось разобрать CSV: {exc}")
    idx = 0
    while idx < len(rows) and not any(c.strip() for c in rows[idx]):
        idx += 1
    if idx >= len(rows):
        raise StatementError("Пустой CSV-файл")
    header_cells = [c.strip().lower() for c in rows[idx]]
    columns: dict[str, int] = {}
    for i, name in enumerate(header_cells):
        key = HEADER_ALIASES.get(name)
        if key and key not in columns:
            columns[key] = i
    if "date" not in columns or "amount" not in columns:
        raise StatementError(
            "Неверный заголовок CSV: ожидается «Дата операции;Сумма;Валюта;Описание;Категория» "
            "или «date;amount;currency;description;category»"
        )
    parsed: list[StatementRow] = []
    skipped = 0
    for raw in rows[idx + 1:]:
        if not raw or not any(c.strip() for c in raw):
            continue

        def cell(key: str) -> str:
            i = columns.get(key)
            if i is None or i >= len(raw):
                return ""
            return raw[i].strip()

        try:
            d = parse_csv_date(cell("date"))
            amount = parse_amount(cell("amount"))
        except ValueError:
            skipped += 1
            continue
        currency = (cell("currency") or "RUB").upper()
        parsed.append(StatementRow(d, amount, currency, cell("description"), cell("category")))
    return parsed, skipped
