from datetime import datetime

import pytest

from jarvis_server.schedule import Schedule, is_due, next_run, parse_schedule


def dt(*args):
    return datetime(*args)


def test_parse_daily():
    s = parse_schedule("daily 09:30")
    assert s == Schedule("daily", hour=9, minute=30)
    s = parse_schedule("daily 9:05")
    assert (s.hour, s.minute) == (9, 5)
    s = parse_schedule("  Daily 23:59  ")
    assert (s.kind, s.hour, s.minute) == ("daily", 23, 59)


@pytest.mark.parametrize("spec", ["daily 24:00", "daily 12:60", "daily 9:5", "daily", "daily abc", "daily -1:00", "daily 10:00:00"])
def test_parse_daily_invalid(spec):
    with pytest.raises(ValueError):
        parse_schedule(spec)


def test_parse_cron():
    s = parse_schedule("cron 15 8 * * *")
    assert s == Schedule("cron", hour=8, minute=15)
    s = parse_schedule("cron 0 0 * * *")
    assert (s.hour, s.minute) == (0, 0)


@pytest.mark.parametrize(
    "spec",
    [
        "cron 15 8 * *",
        "cron 15 8 * * * *",
        "cron * 8 * * *",
        "cron 15 * * * *",
        "cron 60 8 * * *",
        "cron 15 24 * * *",
        "cron a b * * *",
        "cron",
    ],
)
def test_parse_cron_invalid(spec):
    with pytest.raises(ValueError):
        parse_schedule(spec)


def test_parse_at():
    s = parse_schedule("at 2026-12-30T10:00:00")
    assert s.kind == "at"
    assert s.at == dt(2026, 12, 30, 10, 0, 0)
    s = parse_schedule("at 2026-12-30 10:00")
    assert s.at == dt(2026, 12, 30, 10, 0, 0)


@pytest.mark.parametrize("spec", ["at", "at nonsense", "at 2026-13-01T10:00:00", "weekly 10:00", "", "   ", "5"])
def test_parse_invalid(spec):
    with pytest.raises(ValueError):
        parse_schedule(spec)


def test_next_run_daily_before_time():
    assert next_run("daily 09:30", dt(2026, 12, 30, 8, 0)) == dt(2026, 12, 30, 9, 30)


def test_next_run_daily_exact_time_rolls_to_next_day():
    assert next_run("daily 09:30", dt(2026, 12, 30, 9, 30)) == dt(2026, 12, 31, 9, 30)


def test_next_run_daily_after_time():
    assert next_run("daily 09:30", dt(2026, 12, 30, 10, 0)) == dt(2026, 12, 31, 9, 30)


def test_next_run_daily_one_second_before():
    assert next_run("daily 09:30", dt(2026, 12, 30, 9, 29, 59)) == dt(2026, 12, 30, 9, 30, 0)


def test_next_run_daily_year_rollover():
    assert next_run("daily 09:00", dt(2026, 12, 31, 10, 0)) == dt(2027, 1, 1, 9, 0)


def test_next_run_cron_same_as_daily():
    assert next_run("cron 5 7 * * *", dt(2026, 3, 1, 6, 0)) == dt(2026, 3, 1, 7, 5)
    assert next_run("cron 5 7 * * *", dt(2026, 3, 1, 7, 5)) == dt(2026, 3, 2, 7, 5)


def test_next_run_at_future():
    assert next_run("at 2027-01-01T00:00:00", dt(2026, 12, 30, 10, 0)) == dt(2027, 1, 1, 0, 0, 0)


def test_next_run_at_past_returns_none():
    assert next_run("at 2020-01-01T00:00:00", dt(2026, 12, 30, 10, 0)) is None


def test_next_run_at_equal_returns_none():
    assert next_run("at 2026-12-30T10:00:00", dt(2026, 12, 30, 10, 0, 0)) is None


def test_next_run_accepts_schedule_object():
    sch = parse_schedule("daily 12:00")
    assert next_run(sch, dt(2026, 1, 1, 11, 0)) == dt(2026, 1, 1, 12, 0)


def test_next_run_daily_leap_day():
    assert next_run("daily 08:00", dt(2028, 2, 28, 9, 0)) == dt(2028, 2, 29, 8, 0)
    assert next_run("daily 08:00", dt(2028, 2, 29, 9, 0)) == dt(2028, 3, 1, 8, 0)


def test_is_due_cases():
    now = dt(2026, 12, 30, 10, 0, 0)
    assert is_due(None, now) is False
    assert is_due("", now) is False
    assert is_due("2026-12-30T09:59:59", now) is True
    assert is_due("2026-12-30T10:00:00", now) is True
    assert is_due("2026-12-30T10:00:01", now) is False
    assert is_due("not-a-date", now) is False
