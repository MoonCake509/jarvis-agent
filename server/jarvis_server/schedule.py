"""Расчёт расписания фоновых задач — отдельный модуль без зависимостей от БД и FastAPI.

Поддерживаются форматы:
  * «daily HH:MM» — каждый день в указанное время;
  * «cron M H * * *» — каждый день (минуты и часы, остальные поля — «*»);
  * «cron M H * * DOW» — раз в неделю в указанный день (DOW 0–7, 0 и 7 — воскресенье, 1 — понедельник);
  * «at <ISO>» — один запуск в указанный момент; после него следующего нет.
Время — локальное, наивное.
"""

import re
from dataclasses import dataclass
from datetime import datetime, timedelta

from .utils import parse_dt

_HM = re.compile(r"^(\d{1,2}):(\d{2})$")
_NUM = re.compile(r"^\d{1,2}$")


@dataclass(frozen=True)
class Schedule:
    kind: str  # daily | cron | at
    hour: int = 0
    minute: int = 0
    at: datetime | None = None
    weekday: int | None = None  # день недели для cron: 0 — понедельник … 6 — воскресенье


def _check_time(hour: int, minute: int) -> None:
    if not (0 <= hour <= 23 and 0 <= minute <= 59):
        raise ValueError("время вне диапазона: часы 00–23, минуты 00–59")


def _parse_cron_dow(token: str) -> int | None:
    """День недели cron: «*» — каждый день, 0–7 (0 и 7 — воскресенье). Результат — python weekday."""
    if token == "*":
        return None
    if not _NUM.match(token):
        raise ValueError("некорректное расписание cron: день недели — «*» или число 0–7")
    n = int(token)
    if not (0 <= n <= 7):
        raise ValueError("некорректное расписание cron: день недели вне диапазона 0–7 (0 и 7 — воскресенье)")
    return 6 if n in (0, 7) else n - 1


def parse_schedule(spec: str) -> Schedule:
    if not isinstance(spec, str) or not spec.strip():
        raise ValueError("расписание не задано: ожидается «daily HH:MM», «cron M H * * *», «cron M H * * DOW» или «at <ISO>»")
    s = spec.strip()
    low = s.lower()
    if low == "daily" or low.startswith("daily "):
        rest = s[5:].strip()
        m = _HM.match(rest)
        if not m:
            raise ValueError("некорректное расписание daily: ожидается «daily HH:MM»")
        h, mi = int(m.group(1)), int(m.group(2))
        _check_time(h, mi)
        return Schedule("daily", hour=h, minute=mi)
    if low == "cron" or low.startswith("cron "):
        rest = s[4:].strip()
        parts = rest.split()
        if len(parts) != 5 or parts[2] != "*" or parts[3] != "*" or not _NUM.match(parts[0]) or not _NUM.match(parts[1]):
            raise ValueError(
                "некорректное расписание cron: поддерживается «cron M H * * *» или «cron M H * * DOW» (минуты, часы и день недели 0–7)"
            )
        mi, h = int(parts[0]), int(parts[1])
        _check_time(h, mi)
        dow = _parse_cron_dow(parts[4])
        return Schedule("cron", hour=h, minute=mi, weekday=dow)
    if low == "at" or low.startswith("at "):
        rest = s[2:].strip()
        if not rest:
            raise ValueError("некорректное расписание at: ожидается «at 2026-12-30T10:00:00»")
        try:
            dt = parse_dt(rest)
        except ValueError as exc:
            raise ValueError(f"некорректное расписание at: {exc}")
        return Schedule("at", at=dt)
    raise ValueError("неизвестный формат расписания: ожидается «daily HH:MM», «cron M H * * *», «cron M H * * DOW» или «at <ISO>»")


def next_run(spec, after: datetime) -> datetime | None:
    """Следующий запуск строго после момента after. None — запусков больше нет."""
    sch = spec if isinstance(spec, Schedule) else parse_schedule(spec)
    if sch.kind == "at":
        if sch.at is not None and sch.at > after:
            return sch.at
        return None
    cand = after.replace(hour=sch.hour, minute=sch.minute, second=0, microsecond=0)
    if sch.weekday is None:
        if cand <= after:
            cand = cand + timedelta(days=1)
        return cand
    days_ahead = (sch.weekday - cand.weekday()) % 7
    cand = cand + timedelta(days=days_ahead)
    if cand <= after:
        cand = cand + timedelta(days=7)
    return cand


def is_due(next_run_iso: str | None, now: datetime) -> bool:
    """Пора ли выполнять задачу: next_run не пуст и не позже now."""
    if not next_run_iso:
        return False
    try:
        nr = parse_dt(next_run_iso)
    except ValueError:
        return False
    return nr <= now.replace(microsecond=0)
