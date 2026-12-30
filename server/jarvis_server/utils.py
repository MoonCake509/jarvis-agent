"""Даты, периоды, деньги."""

import calendar
import re
from dataclasses import dataclass
from datetime import date, datetime, timedelta

RU_MONTHS_NOM = [
    "январь", "февраль", "март", "апрель", "май", "июнь",
    "июль", "август", "сентябрь", "октябрь", "ноябрь", "декабрь",
]
RU_MONTHS_GEN = [
    "января", "февраля", "марта", "апреля", "мая", "июня",
    "июля", "августа", "сентября", "октября", "ноября", "декабря",
]

_DATE_ISO = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def money(value) -> float:
    """Округление до 2 знаков; -0.0 превращается в 0.0."""
    r = round(float(value) + 0.0, 2)
    if r == 0:
        return 0.0
    return r


def clean_number(value) -> float | int:
    """Число без лишних нулей: 3.0 -> 3, 3.5 -> 3.5."""
    f = float(value)
    if f.is_integer():
        return int(f)
    return f


def parse_date(text) -> date:
    if not isinstance(text, str) or not text.strip():
        raise ValueError("ожидается дата в формате ГГГГ-ММ-ДД")
    s = text.strip()
    if _DATE_ISO.match(s):
        try:
            return date.fromisoformat(s)
        except ValueError:
            pass
    raise ValueError(f"некорректная дата «{text}»: ожидается ГГГГ-ММ-ДД")


def parse_dt(text) -> datetime:
    """ISO-8601 дата или дата-время; результат — наивное локальное время."""
    if not isinstance(text, str) or not text.strip():
        raise ValueError("ожидается дата и время в формате ISO-8601")
    s = text.strip()
    if _DATE_ISO.match(s):
        d = parse_date(s)
        return datetime(d.year, d.month, d.day)
    try:
        dt = datetime.fromisoformat(s.replace("Z", "+00:00"))
    except ValueError:
        raise ValueError(f"некорректные дата и время «{text}»: ожидается ISO-8601")
    if dt.tzinfo is not None:
        dt = dt.astimezone().replace(tzinfo=None)
    return dt.replace(microsecond=0)


def iso_dt(dt: datetime) -> str:
    return dt.strftime("%Y-%m-%dT%H:%M:%S")


def day_label(d: date) -> str:
    return f"{d.day} {RU_MONTHS_GEN[d.month - 1]} {d.year}"


def month_label(d: date) -> str:
    return f"{RU_MONTHS_NOM[d.month - 1]} {d.year}"


@dataclass
class Period:
    period: str
    start: date
    end: date
    label: str
    prev_start: date | None
    prev_end: date | None

    def to_dict(self) -> dict:
        return {"from": self.start.isoformat(), "to": self.end.isoformat(), "label": self.label}


def month_bounds(year: int, month: int) -> tuple[date, date]:
    last = calendar.monthrange(year, month)[1]
    return date(year, month, 1), date(year, month, last)


def prev_month(year: int, month: int) -> tuple[int, int]:
    if month == 1:
        return year - 1, 12
    return year, month - 1


def days_between(start: date, end: date) -> list[date]:
    n = (end - start).days
    return [start + timedelta(days=i) for i in range(n + 1)]


PERIODS_FINANCE = ("today", "yesterday", "week", "month", "all")
PERIODS_HEALTH = ("today", "week", "month")


def make_period(period: str, anchor: date, all_from: date | None = None, all_to: date | None = None) -> Period:
    p = (period or "").strip().lower()
    if p == "today":
        prev = anchor - timedelta(days=1)
        return Period(p, anchor, anchor, day_label(anchor), prev, prev)
    if p == "yesterday":
        d = anchor - timedelta(days=1)
        prev = d - timedelta(days=1)
        return Period(p, d, d, day_label(d), prev, prev)
    if p == "week":
        start = anchor - timedelta(days=anchor.weekday())
        end = start + timedelta(days=6)
        if start.year == end.year:
            label = f"{start.day} {RU_MONTHS_GEN[start.month - 1]} – {end.day} {RU_MONTHS_GEN[end.month - 1]} {end.year}"
        else:
            label = (
                f"{start.day} {RU_MONTHS_GEN[start.month - 1]} {start.year} – "
                f"{end.day} {RU_MONTHS_GEN[end.month - 1]} {end.year}"
            )
        return Period(p, start, end, label, start - timedelta(days=7), start - timedelta(days=1))
    if p == "month":
        start, end = month_bounds(anchor.year, anchor.month)
        py, pm = prev_month(anchor.year, anchor.month)
        pstart, pend = month_bounds(py, pm)
        return Period(p, start, end, month_label(anchor), pstart, pend)
    if p == "all":
        start = all_from or all_to or anchor
        end = all_to or all_from or anchor
        if end < start:
            start, end = end, start
        return Period(p, start, end, "всё время", None, None)
    raise ValueError(f"неизвестный период «{period}»: допустимо {', '.join(PERIODS_FINANCE)}")
