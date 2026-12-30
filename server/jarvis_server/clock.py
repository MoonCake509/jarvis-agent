"""Источник текущего времени. Вынесен отдельно, чтобы тесты могли его подменять."""

from datetime import date, datetime


def today() -> date:
    return date.today()


def now() -> datetime:
    return datetime.now().replace(microsecond=0)
