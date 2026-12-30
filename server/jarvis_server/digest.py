"""Сводки (утренняя, вечерняя, недельная) и отчёты — общий билдер реального содержимого.

Источники: погода (присланные отчёты), синхронизированные сущности (event/task/reminder/alarm),
серверные фоновые задачи, финансовый сервис, сервис здоровья и трекер.
Никаких заглушек: если данных нет — честный текст и пустые/нулевые секции.
"""

import json
import sqlite3
from datetime import date, datetime, timedelta

from fastapi import APIRouter, Depends

from . import clock
from .deps import get_conn
from .errors import validation_error
from .finance import service as finance_service

from .health import build_summary as health_summary
from .tracker import tracker_day_value, weather_to_dict
from .utils import clean_number, day_label, iso_dt, money, parse_date, parse_dt

DIGEST_KINDS = ("morning", "evening", "week")
PERIODS_REPORT = ("today", "yesterday", "week", "month")

EVENT_DATE_KEYS = ("date", "day", "start", "start_at", "start_date", "at", "when")
TASK_DATE_KEYS = ("date", "due", "due_date", "at", "when", "remind_at", "time", "start")


def _decode_payload(text):
    if text is None:
        return None
    try:
        return json.loads(text)
    except (ValueError, TypeError):
        return None


def entity_record(row: sqlite3.Row) -> dict:
    return {
        "type": row["type"],
        "id": row["id"],
        "updated_at": row["updated_at"],
        "deleted": bool(row["deleted"]),
        "version": int(row["version"]),
        "payload": _decode_payload(row["payload"]),
    }


def load_entities(conn: sqlite3.Connection, types: tuple[str, ...]) -> list[dict]:
    placeholders = ",".join("?" for _ in types)
    rows = conn.execute(
        f"SELECT * FROM sync_entities WHERE deleted = 0 AND type IN ({placeholders}) ORDER BY updated_at ASC, id ASC",
        list(types),
    ).fetchall()
    return [entity_record(r) for r in rows]


def entity_date(payload, keys) -> str | None:
    if not isinstance(payload, dict):
        return None
    for key in keys:
        value = payload.get(key)
        if isinstance(value, str):
            s = value.strip()
            if len(s) >= 10 and s[4:5] == "-" and s[7:8] == "-":
                try:
                    return parse_dt(s[:10]).date().isoformat()
                except ValueError:
                    continue
    return None


def entity_title(payload, fallback: str = "") -> str:
    if isinstance(payload, dict):
        for key in ("title", "name", "text", "summary", "label"):
            value = payload.get(key)
            if isinstance(value, str) and value.strip():
                return value.strip()
    return fallback


def latest_weather(conn: sqlite3.Connection) -> dict | None:
    row = conn.execute("SELECT * FROM weather_reports ORDER BY at DESC, id DESC LIMIT 1").fetchone()
    return weather_to_dict(row) if row else None


def upcoming_subscriptions(conn: sqlite3.Connection, d: date, limit: int = 10) -> list[dict]:
    items: list[dict] = []
    rows = conn.execute(
        "SELECT * FROM subscriptions WHERE active = 1 AND next_charge IS NOT NULL ORDER BY next_charge ASC, id ASC"
    ).fetchall()
    for r in rows:
        try:
            nc = parse_dt(r["next_charge"]).date()
        except ValueError:
            continue
        items.append(
            {
                "id": r["id"],
                "name": r["name"],
                "amount": money(r["amount"]),
                "period": r["period"],
                "next_charge": nc.isoformat(),
                "days_left": (nc - d).days,
            }
        )
    items.sort(key=lambda x: (x["next_charge"], x["id"]))
    return items[:limit]


def _calendar_items(conn: sqlite3.Connection, start: date, end: date) -> list[dict]:
    out: list[dict] = []
    lo, hi = start.isoformat(), end.isoformat()
    for e in load_entities(conn, ("event",)):
        ed = entity_date(e["payload"], EVENT_DATE_KEYS)
        if ed is None or not (lo <= ed <= hi):
            continue
        out.append(
            {
                "id": e["id"],
                "title": entity_title(e["payload"], "событие"),
                "date": ed,
                "updated_at": e["updated_at"],
                "payload": e["payload"],
            }
        )
    out.sort(key=lambda x: (x["date"], x["id"]))
    return out


def _task_items(conn: sqlite3.Connection, start: date, end: date) -> list[dict]:
    out: list[dict] = []
    lo, hi = start.isoformat(), end.isoformat()
    for e in load_entities(conn, ("task", "reminder", "alarm")):
        ed = entity_date(e["payload"], TASK_DATE_KEYS)
        if ed is None or not (lo <= ed <= hi):
            continue
        out.append(
            {
                "source": "sync",
                "type": e["type"],
                "id": e["id"],
                "title": entity_title(e["payload"], e["type"]),
                "date": ed,
                "payload": e["payload"],
            }
        )
    for r in conn.execute("SELECT * FROM tasks WHERE enabled = 1 ORDER BY id"):
        nr = r["next_run"]
        if not nr:
            continue
        try:
            nr_d = parse_dt(nr).date()
        except ValueError:
            continue
        if start <= nr_d <= end:
            out.append(
                {
                    "source": "server",
                    "id": r["id"],
                    "kind": r["kind"],
                    "title": r["title"],
                    "schedule": r["schedule"],
                    "next_run": nr,
                    "date": nr_d.isoformat(),
                }
            )
    out.sort(key=lambda x: (x.get("date") or "", x.get("source") or "", str(x.get("id"))))
    return out


def health_for_date(conn: sqlite3.Connection, d: date) -> dict:
    """Здоровье за день: сервис здоровья + при наличии показателей трекера (шаги — максимум за день, остальное — последнее)."""
    h = dict(health_summary(conn, d))
    ds = d.isoformat()
    tsteps = tracker_day_value(conn, "steps", ds, max_mode=True)
    if tsteps is not None and tsteps > (h.get("steps") or 0):
        h["steps"] = int(round(tsteps))
    if not h.get("sleep_hours"):
        tsleep = tracker_day_value(conn, "sleep", ds)
        if tsleep is not None:
            h["sleep_hours"] = round(tsleep, 2)
    if not h.get("weight_kg"):
        tw = tracker_day_value(conn, "weight", ds)
        if tw is not None:
            h["weight_kg"] = round(tw, 2)
    if not h.get("pulse_avg"):
        tp = tracker_day_value(conn, "pulse", ds)
        if tp is not None:
            h["pulse_avg"] = round(tp, 1)
    if not h.get("calories"):
        tc = tracker_day_value(conn, "calories", ds)
        if tc is not None:
            h["calories"] = round(tc, 1)
    return h


def _mean_nonzero(values: list[float]) -> float:
    nz = [v for v in values if v]
    if not nz:
        return 0.0
    return sum(nz) / len(nz)


def _health_section(conn: sqlite3.Connection, kind: str, start: date, end: date, d: date) -> dict:
    if kind != "week":
        return health_for_date(conn, d)
    days = []
    cur = start
    while cur <= end:
        h = health_for_date(conn, cur)
        days.append(
            {
                "date": cur.isoformat(),
                "steps": int(h.get("steps") or 0),
                "sleep_hours": round(h.get("sleep_hours") or 0.0, 2),
                "weight_kg": round(h.get("weight_kg") or 0.0, 2),
                "pulse_avg": round(h.get("pulse_avg") or 0.0, 1),
                "calories": round(h.get("calories") or 0.0, 1),
            }
        )
        cur += timedelta(days=1)
    steps_total = sum(x["steps"] for x in days)
    sleep_vals = [x["sleep_hours"] for x in days if x["sleep_hours"]]
    pulse_vals = [x["pulse_avg"] for x in days if x["pulse_avg"]]
    weight = 0.0
    for x in days:
        if x["weight_kg"]:
            weight = x["weight_kg"]
    return {
        "from": start.isoformat(),
        "to": end.isoformat(),
        "steps_total": int(steps_total),
        "steps_avg": round(steps_total / len(days), 1) if days else 0.0,
        "sleep_hours_avg": round(sum(sleep_vals) / len(sleep_vals), 2) if sleep_vals else 0.0,
        "weight_kg": round(weight, 2),
        "pulse_avg": round(sum(pulse_vals) / len(pulse_vals), 1) if pulse_vals else 0.0,
        "calories_total": round(sum(x["calories"] for x in days), 1),
        "days": days,
    }


def _finance_section(conn: sqlite3.Connection, kind: str, d: date) -> dict:
    subs = upcoming_subscriptions(conn, d)
    if kind == "morning":
        return {
            "period": "yesterday",
            "summary": finance_service.build_summary(conn, "yesterday", d),
            "today": finance_service.build_summary(conn, "today", d),
            "subscriptions": subs,
        }
    if kind == "evening":
        return {
            "period": "today",
            "summary": finance_service.build_summary(conn, "today", d),
            "subscriptions": subs,
        }
    return {
        "period": "week",
        "summary": finance_service.build_summary(conn, "week", d),
        "subscriptions": subs,
    }


def _fmt_money(value) -> str:
    n = clean_number(money(value))
    return f"{n} ₽"


def _fmt_num(value) -> str:
    return str(clean_number(value))


def _digest_text(kind: str, d: date, start: date, end: date, sections: dict) -> str:
    if kind == "morning":
        lines = [f"Утренняя сводка на {day_label(d)}"]
    elif kind == "evening":
        lines = [f"Вечерняя сводка на {day_label(d)}"]
    else:
        lines = [f"Сводка за неделю: {day_label(start)} – {day_label(end)}"]

    w = sections["weather"]
    if w is None:
        lines.append("Погода: погода не обновлялась.")
    else:
        parts = [f"{_fmt_num(w['temp_c'])} °C"]
        if w.get("feels_like_c") is not None:
            parts.append(f"ощущается как {_fmt_num(w['feels_like_c'])} °C")
        if w.get("condition"):
            parts.append(str(w["condition"]))
        if w.get("wind_ms") is not None:
            parts.append(f"ветер {_fmt_num(w['wind_ms'])} м/с")
        lines.append("Погода: " + ", ".join(parts) + ".")

    cal = sections["calendar"]
    if not cal:
        lines.append("Календарь: в календаре пусто.")
    else:
        titles = "; ".join(c["title"] + (f" ({c['date']})" if kind == "week" else "") for c in cal[:5])
        lines.append(f"Календарь: {len(cal)} — {titles}.")

    ts = sections["tasks"]
    if not ts:
        lines.append("Задачи: на этот день задач нет." if kind != "week" else "Задачи: на неделю задач нет.")
    else:
        titles = "; ".join(str(t.get("title") or t.get("kind") or "задача") for t in ts[:5])
        lines.append(f"Задачи: {len(ts)} — {titles}.")

    fin = sections["finance"]
    s = fin["summary"]
    if kind == "morning":
        t = fin["today"]
        lines.append(
            f"Финансы: вчера потрачено {_fmt_money(s['total'])} ({s['count']} операций), сегодня — {_fmt_money(t['total'])}."
        )
    elif kind == "evening":
        lines.append(f"Финансы: сегодня потрачено {_fmt_money(s['total'])} ({s['count']} операций).")
    else:
        lines.append(f"Финансы за неделю: потрачено {_fmt_money(s['total'])} ({s['count']} операций).")
    subs = fin.get("subscriptions") or []
    if subs:
        first = subs[0]
        lines.append(f"Ближайшее списание: «{first['name']}» — {_fmt_money(first['amount'])} {first['next_charge']}.")

    h = sections["health"]
    if kind == "week":
        lines.append(
            "Здоровье за неделю: шаги всего {} (в среднем {} в день), сон в среднем {} ч, вес {} кг, пульс {}.".format(
                _fmt_num(h["steps_total"]), _fmt_num(h["steps_avg"]), _fmt_num(h["sleep_hours_avg"]),
                _fmt_num(h["weight_kg"]), _fmt_num(h["pulse_avg"]),
            )
        )
    else:
        lines.append(
            "Здоровье: шаги {}, сон {} ч, вес {} кг, пульс {}, калории {}.".format(
                _fmt_num(h["steps"]), _fmt_num(h["sleep_hours"]), _fmt_num(h["weight_kg"]),
                _fmt_num(h["pulse_avg"]), _fmt_num(h["calories"]),
            )
        )
    return "\n".join(lines)


def build_digest(conn: sqlite3.Connection, kind: str, d: date, now: datetime | None = None) -> dict:
    kind = (kind or "").strip().lower()
    if kind not in DIGEST_KINDS:
        raise ValueError("сводка: допустимо morning, evening, week")
    now_dt = now or clock.now()
    if kind == "week":
        start = d - timedelta(days=d.weekday())
        end = start + timedelta(days=6)
    else:
        start = end = d
    weather = latest_weather(conn)
    calendar = _calendar_items(conn, start, end)
    tasks = _task_items(conn, start, end)
    finance = _finance_section(conn, kind, d)
    health = _health_section(conn, kind, start, end, d)
    sections = {
        "weather": weather,
        "calendar": calendar,
        "tasks": tasks,
        "finance": finance,
        "health": health,
    }
    text = _digest_text(kind, d, start, end, sections)
    return {
        "kind": kind,
        "date": d.isoformat(),
        "generated_at": iso_dt(now_dt),
        "sections": sections,
        "text": text,
    }


_REPORT_LABELS = {
    "today": "сегодня",
    "yesterday": "вчера",
    "week": "неделю",
    "month": "месяц",
}


def build_report(conn: sqlite3.Connection, period: str, d: date, now: datetime | None = None) -> dict:
    period = (period or "month").strip().lower()
    if period not in PERIODS_REPORT:
        raise ValueError("отчёт: допустимо " + ", ".join(PERIODS_REPORT))
    now_dt = now or clock.now()
    summary = finance_service.build_summary(conn, period, d)
    subs = upcoming_subscriptions(conn, d)
    p = summary["period"]
    text = (
        f"Отчёт за {_REPORT_LABELS[period]} ({p['from']} – {p['to']}): "
        f"потрачено {_fmt_money(summary['total'])}, операций {summary['count']}."
    )
    if summary["by_category"]:
        top = ", ".join(f"{c['category']} — {_fmt_money(c['amount'])}" for c in summary["by_category"][:3])
        text += f" Топ категорий: {top}."
    if subs:
        first = subs[0]
        text += f" Ближайшее списание: «{first['name']}» — {_fmt_money(first['amount'])} {first['next_charge']}."
    return {
        "kind": "report",
        "period": period,
        "date": d.isoformat(),
        "generated_at": iso_dt(now_dt),
        "finance": summary,
        "subscriptions": subs,
        "text": text,
    }

router = APIRouter(prefix="/digest", tags=["digest"])


def _parse_date_param(date_str: str | None) -> date:
    if date_str is None or not str(date_str).strip():
        return clock.today()
    try:
        return parse_date(date_str)
    except ValueError as exc:
        raise validation_error(f"date: {exc}")


@router.get("/morning")
def digest_morning(date: str | None = None, conn=Depends(get_conn)):
    return build_digest(conn, "morning", _parse_date_param(date))


@router.get("/evening")
def digest_evening(date: str | None = None, conn=Depends(get_conn)):
    return build_digest(conn, "evening", _parse_date_param(date))


@router.get("/week")
def digest_week(date: str | None = None, conn=Depends(get_conn)):
    return build_digest(conn, "week", _parse_date_param(date))
