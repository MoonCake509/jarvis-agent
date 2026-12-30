"""Сигналы об аномалиях: расходы выше обычного, низкая активность, скорые списания, итоги недели.

Никаких заглушек: если данных нет — соответствующий сигнал не выдаётся.
"""

import statistics
from datetime import date, timedelta

from fastapi import APIRouter, Depends, Query

from . import clock
from .deps import get_conn
from .digest import TASK_DATE_KEYS, entity_date, entity_title, load_entities, upcoming_subscriptions
from .errors import validation_error
from .utils import clean_number, iso_dt, money, parse_dt

router = APIRouter(prefix="/anomalies", tags=["anomalies"])


def _expenses(conn, start: date, end: date) -> tuple[float, int]:
    row = conn.execute(
        "SELECT COALESCE(SUM(-amount), 0) AS total, COUNT(*) AS n FROM transactions WHERE date >= ? AND date <= ? AND amount < 0",
        (start.isoformat(), end.isoformat()),
    ).fetchone()
    return money(row["total"]), int(row["n"])


def _steps_for_day(conn, d: date) -> tuple[int, bool, str | None]:
    """(шаги, есть_ли_данные, источник) — из сервиса здоровья и/или трекера."""
    ds = d.isoformat()
    health_row = conn.execute(
        "SELECT COUNT(*) AS n, COALESCE(SUM(value), 0) AS s FROM health_samples WHERE kind = 'steps' AND date = ?", (ds,)
    ).fetchone()
    health_has = int(health_row["n"]) > 0
    health_steps = float(health_row["s"] or 0.0)
    tr = conn.execute(
        "SELECT COUNT(*) AS n, MAX(value) AS v FROM tracker_metrics WHERE kind = 'steps' AND substr(at, 1, 10) = ?", (ds,)
    ).fetchone()
    tracker_has = int(tr["n"]) > 0 and tr["v"] is not None
    tracker_steps = float(tr["v"]) if tracker_has else 0.0
    if health_has and tracker_has:
        source = "health+tracker"
    elif health_has:
        source = "health"
    elif tracker_has:
        source = "tracker"
    else:
        source = None
    steps = int(round(max(health_steps, tracker_steps)))
    return steps, (health_has or tracker_has), source


def _week_expenses(conn, day: date) -> tuple[date, date, float, int]:
    start = day - timedelta(days=day.weekday())
    total, count = _expenses(conn, start, day)
    return start, day, total, count


def _tasks_in_range(conn, start: date, end: date) -> int:
    lo, hi = start.isoformat(), end.isoformat()
    count = 0
    for e in load_entities(conn, ("task", "reminder", "alarm")):
        ed = entity_date(e["payload"], TASK_DATE_KEYS)
        if ed is not None and lo <= ed <= hi:
            count += 1
    for r in conn.execute("SELECT next_run FROM tasks WHERE enabled = 1"):
        nr = r["next_run"]
        if not nr:
            continue
        try:
            nr_d = parse_dt(nr).date()
        except ValueError:
            continue
        if start <= nr_d <= end:
            count += 1
    return count


@router.get("")
def list_anomalies(
    now: str | None = None,
    weeks: int = Query(4, ge=1, le=52),
    steps_threshold: int = Query(6000, ge=0, le=1000000),
    subscription_days: int = Query(7, ge=0, le=365),
    conn=Depends(get_conn),
):
    if now is not None and now.strip():
        try:
            now_dt = parse_dt(now)
        except ValueError as exc:
            raise validation_error(f"now: {exc}")
    else:
        now_dt = clock.now()
    d = now_dt.date()
    items: list[dict] = []

    # 1. Расходы выше обычного: текущая неделя против медианы/среднего за weeks предыдущих недель.
    week_start, _today, current, tx_count = _week_expenses(conn, d)
    history: list[float] = []
    for i in range(1, weeks + 1):
        hs = week_start - timedelta(days=7 * i)
        he = hs + timedelta(days=6)
        spent, _ = _expenses(conn, hs, he)
        history.append(spent)
    if any(h > 0 for h in history):
        median = money(statistics.median(history))
        mean = money(statistics.fmean(history))
        if current >= 1000 and current > median * 1.3:
            if median > 0:
                pct = round((current - median) / median * 100.0, 1)
                detail = (
                    f"За текущую неделю потрачено {clean_number(current)} ₽ — на {clean_number(pct)}% выше "
                    f"обычной медианы ({clean_number(median)} ₽ за {weeks} нед.)."
                )
            else:
                detail = (
                    f"За текущую неделю потрачено {clean_number(current)} ₽ — это выше обычного "
                    f"(медиана {clean_number(median)} ₽ за {weeks} нед.)."
                )
            items.append(
                {
                    "kind": "spending_above_usual",
                    "severity": "warning",
                    "title": "Расходы выше обычного",
                    "detail": detail,
                    "data": {"current": current, "median": median, "mean": mean, "weeks": weeks},
                }
            )

    # 2. Низкая активность: шаги за сегодня ниже порога.
    steps, has_steps, source = _steps_for_day(conn, d)
    if has_steps and steps < steps_threshold:
        items.append(
            {
                "kind": "low_activity",
                "severity": "warning",
                "title": "Низкая активность",
                "detail": f"Сегодня {steps} шагов — ниже порога {steps_threshold}.",
                "data": {"date": d.isoformat(), "steps": steps, "threshold": steps_threshold, "source": source},
            }
        )

    # 3. Скорые списания по подпискам.
    for sub in upcoming_subscriptions(conn, d, limit=1000):
        days_left = int(sub["days_left"])
        if 0 <= days_left <= subscription_days:
            when = "сегодня" if days_left == 0 else f"через {days_left} дн."
            items.append(
                {
                    "kind": "subscription_renewal",
                    "severity": "info",
                    "title": f"Скоро списание: {sub['name']}",
                    "detail": f"Подписка «{sub['name']}» на {clean_number(sub['amount'])} ₽ спишется {sub['next_charge']} ({when}).",
                    "data": sub,
                }
            )

    # 4. Итоги недели — только по воскресеньям и только при наличии данных.
    if d.weekday() == 6:
        ws = d - timedelta(days=6)
        spent, tx = _expenses(conn, ws, d)
        steps_total = 0
        steps_days = 0
        for i in range(7):
            day = ws + timedelta(days=i)
            st, has, _src = _steps_for_day(conn, day)
            steps_total += st
            if has:
                steps_days += 1
        tasks_count = _tasks_in_range(conn, ws, d)
        if spent > 0 or tx > 0 or steps_total > 0 or tasks_count > 0:
            items.append(
                {
                    "kind": "weekly_summary",
                    "severity": "info",
                    "title": "Итоги недели",
                    "detail": (
                        f"За неделю: расходы {clean_number(spent)} ₽ ({tx} операций), "
                        f"шаги {steps_total}, задач {tasks_count}."
                    ),
                    "data": {
                        "from": ws.isoformat(),
                        "to": d.isoformat(),
                        "spent": spent,
                        "transactions": tx,
                        "steps": steps_total,
                        "steps_days": steps_days,
                        "tasks": tasks_count,
                    },
                }
            )

    return {"generated_at": iso_dt(now_dt), "items": items}
