"""Фоновые задачи и планировщик."""

import json
import sqlite3

from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, field_validator

from . import clock
from .deps import get_conn
from .digest import build_digest, build_report
from .errors import not_found, validation_error
from .finance import service as finance_service
from .schedule import is_due, next_run, parse_schedule
from .utils import iso_dt, parse_dt

router = APIRouter(prefix="/tasks", tags=["tasks"])

TASK_KINDS = ("morning_digest", "evening_digest", "reminder", "report")
KIND_TITLES = {
    "morning_digest": "Утренняя сводка",
    "evening_digest": "Вечерняя сводка",
    "reminder": "Напоминание",
    "report": "Отчёт",
}


class TaskIn(BaseModel):
    kind: str
    title: str | None = None
    schedule: str
    payload: dict | None = None
    enabled: bool = True

    @field_validator("kind")
    @classmethod
    def _v_kind(cls, v):
        k = (v or "").strip().lower()
        if k not in TASK_KINDS:
            raise ValueError("kind: допустимо morning_digest, evening_digest, reminder, report")
        return k

    @field_validator("schedule")
    @classmethod
    def _v_schedule(cls, v):
        parse_schedule(v)  # ValueError с понятным текстом уйдёт в 422
        return v.strip()


def task_to_dict(row: sqlite3.Row) -> dict:
    try:
        payload = json.loads(row["payload"] or "{}")
    except (ValueError, TypeError):
        payload = {}
    return {
        "id": row["id"],
        "kind": row["kind"],
        "title": row["title"],
        "schedule": row["schedule"],
        "next_run": row["next_run"],
        "enabled": bool(row["enabled"]),
        "last_run": row["last_run"],
        "payload": payload,
    }


def _mail_unread(request: Request):
    src = getattr(request.app.state, "mail_source", None)
    if src is None:
        return None
    try:
        return int(src.unread_count())
    except Exception:
        return None


def _report_period(row: sqlite3.Row, payload) -> str:
    if isinstance(payload, dict) and payload.get("period") in ("week", "month", "today", "yesterday"):
        return str(payload["period"])
    try:
        sched = parse_schedule(row["schedule"])
    except ValueError:
        return "month"
    # Недельный отчёт — для cron с указанным днём недели (например «cron 0 9 * * 1»).
    if sched.kind == "cron" and sched.weekday is not None:
        return "week"
    return "month"


def execute_task(conn: sqlite3.Connection, request: Request, row: sqlite3.Row, now) -> dict:
    kind = row["kind"]
    today = now.date()
    try:
        payload = json.loads(row["payload"] or "{}")
    except (ValueError, TypeError):
        payload = {}
    if kind == "morning_digest":
        dg = build_digest(conn, "morning", today, now=now)
        s = finance_service.build_summary(conn, "today", today)
        h = dg["sections"]["health"]
        return {
            "kind": kind,
            "digest_kind": "morning",
            "date": today.isoformat(),
            "generated_at": dg["generated_at"],
            "sections": dg["sections"],
            "text": dg["text"],
            "finance": {"spent_today": s["total"], "transactions": s["count"]},
            "health": {"steps": h["steps"], "sleep_hours": h["sleep_hours"], "weight_kg": h["weight_kg"]},
            "mail_unread": _mail_unread(request),
            "unpaid_bills": finance_service.unpaid_bills_count(conn),
        }
    if kind == "evening_digest":
        dg = build_digest(conn, "evening", today, now=now)
        s = finance_service.build_summary(conn, "today", today)
        h = dg["sections"]["health"]
        return {
            "kind": kind,
            "digest_kind": "evening",
            "date": today.isoformat(),
            "generated_at": dg["generated_at"],
            "sections": dg["sections"],
            "text": dg["text"],
            "finance": {"spent_today": s["total"], "by_category": s["by_category"]},
            "health": {"steps": h["steps"], "calories": h["calories"], "water_ml": h["water_ml"]},
            "unpaid_bills": finance_service.unpaid_bills_count(conn),
        }
    if kind == "reminder":
        return {"kind": kind, "title": row["title"], "payload": payload}
    if kind == "report":
        period = _report_period(row, payload)
        rep = build_report(conn, period, today, now=now)
        result = {
            "kind": kind,
            "period": rep["period"],
            "date": rep["date"],
            "generated_at": rep["generated_at"],
            "finance": rep["finance"],
            "subscriptions": rep["subscriptions"],
            "text": rep["text"],
        }
        if rep["period"] == "month":
            result["month"] = today.strftime("%Y-%m")
        return result
    return {"kind": kind, "note": "неизвестный тип задачи"}


@router.get("")
def list_tasks(conn=Depends(get_conn)):
    rows = conn.execute("SELECT * FROM tasks ORDER BY id").fetchall()
    return {"items": [task_to_dict(r) for r in rows]}


@router.post("")
def create_task(body: TaskIn, conn=Depends(get_conn)):
    now = clock.now()
    sched = parse_schedule(body.schedule)
    nr = next_run(sched, now)
    title = (body.title or "").strip() or KIND_TITLES.get(body.kind, body.kind)
    cur = conn.execute(
        "INSERT INTO tasks (kind, title, schedule, payload, enabled, next_run, last_run, created_at) VALUES (?, ?, ?, ?, ?, ?, NULL, ?)",
        (
            body.kind,
            title,
            body.schedule.strip(),
            json.dumps(body.payload or {}, ensure_ascii=False),
            1 if body.enabled else 0,
            iso_dt(nr) if nr else None,
            iso_dt(now),
        ),
    )
    row = conn.execute("SELECT * FROM tasks WHERE id = ?", (cur.lastrowid,)).fetchone()
    return task_to_dict(row)


@router.get("/due")
def due_tasks(now: str | None = None, conn=Depends(get_conn)):
    if now is not None and now.strip():
        try:
            now_dt = parse_dt(now)
        except ValueError as exc:
            raise validation_error(f"now: {exc}")
    else:
        now_dt = clock.now()
    rows = conn.execute("SELECT * FROM tasks ORDER BY id").fetchall()
    items = [task_to_dict(r) for r in rows if r["enabled"] and is_due(r["next_run"], now_dt)]
    return {"items": items}


@router.delete("/{task_id}")
def delete_task(task_id: int, conn=Depends(get_conn)):
    cur = conn.execute("DELETE FROM tasks WHERE id = ?", (task_id,))
    if cur.rowcount == 0:
        raise not_found("Задача не найдена")
    return {"deleted": True}


@router.post("/{task_id}/run")
def run_task(task_id: int, request: Request, conn=Depends(get_conn)):
    row = conn.execute("SELECT * FROM tasks WHERE id = ?", (task_id,)).fetchone()
    if row is None:
        raise not_found("Задача не найдена")
    now = clock.now()
    result = execute_task(conn, request, row, now)
    try:
        sched = parse_schedule(row["schedule"])
        # Одноразовая задача after выполнения больше не планируется.
        nr = None if sched.kind == "at" else next_run(sched, now)
    except ValueError:
        nr = None
    conn.execute(
        "UPDATE tasks SET last_run = ?, next_run = ? WHERE id = ?",
        (iso_dt(now), iso_dt(nr) if nr else None, task_id),
    )
    return {"ran": True, "result": result}
