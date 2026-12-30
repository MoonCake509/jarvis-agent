"""Трекер показателей (интерфейс приёма от будущего носимого устройства) и отчёты о погоде.

Само железо и опрос погоды сервер не делает: он только принимает показатели/отчёты,
которые прислал клиент или интеграция, и отдаёт последние значения.
"""

import math
import sqlite3

from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel, field_validator

from . import clock
from .deps import get_conn
from .errors import validation_error
from .utils import clean_number, iso_dt, parse_dt

tracker_router = APIRouter(prefix="/tracker", tags=["tracker"])
weather_router = APIRouter(prefix="/weather", tags=["weather"])

METRIC_KINDS = ("steps", "sleep", "weight", "pulse", "calories")
DEFAULT_UNITS = {"steps": "steps", "sleep": "h", "weight": "kg", "pulse": "bpm", "calories": "kcal"}


def _finite(value, name: str = "value") -> float:
    f = float(value)
    if not math.isfinite(f):
        raise ValueError(f"{name}: ожидается конечное число")
    return f


def _at_or_none(value):
    if value is None or not str(value).strip():
        return None
    return iso_dt(parse_dt(value))


class MetricIn(BaseModel):
    device: str = ""
    kind: str
    value: float
    unit: str | None = None
    at: str | None = None
    source: str = "tracker"

    @field_validator("kind")
    @classmethod
    def _v_kind(cls, v):
        k = (v or "").strip().lower()
        if k not in METRIC_KINDS:
            raise ValueError("kind: допустимо " + ", ".join(METRIC_KINDS))
        return k

    @field_validator("value")
    @classmethod
    def _v_value(cls, v):
        return _finite(v, "value")

    @field_validator("device", "source")
    @classmethod
    def _v_text(cls, v):
        return (v or "").strip()

    @field_validator("at")
    @classmethod
    def _v_at(cls, v):
        return _at_or_none(v)


class WeatherIn(BaseModel):
    temp_c: float
    feels_like_c: float | None = None
    condition: str = ""
    wind_ms: float | None = None
    at: str | None = None

    @field_validator("temp_c")
    @classmethod
    def _v_temp(cls, v):
        return _finite(v, "temp_c")

    @field_validator("feels_like_c")
    @classmethod
    def _v_feels(cls, v):
        return None if v is None else _finite(v, "feels_like_c")

    @field_validator("wind_ms")
    @classmethod
    def _v_wind(cls, v):
        if v is None:
            return None
        f = _finite(v, "wind_ms")
        if f < 0:
            raise ValueError("wind_ms не может быть отрицательным")
        return f

    @field_validator("condition")
    @classmethod
    def _v_condition(cls, v):
        return (v or "").strip()

    @field_validator("at")
    @classmethod
    def _v_at(cls, v):
        return _at_or_none(v)


def metric_to_dict(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "device": row["device"],
        "kind": row["kind"],
        "value": clean_number(row["value"]),
        "unit": row["unit"],
        "at": row["at"],
        "source": row["source"],
        "created_at": row["created_at"],
    }


def weather_to_dict(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "temp_c": clean_number(row["temp_c"]),
        "feels_like_c": None if row["feels_like_c"] is None else clean_number(row["feels_like_c"]),
        "condition": row["condition"],
        "wind_ms": None if row["wind_ms"] is None else clean_number(row["wind_ms"]),
        "at": row["at"],
        "created_at": row["created_at"],
    }


def tracker_day_value(conn: sqlite3.Connection, kind: str, date_iso: str, max_mode: bool = False) -> float | None:
    """Значение показателя трекера за день: для шагов — максимум (накопительный счётчик), для остальных — последнее."""
    if max_mode:
        r = conn.execute(
            "SELECT MAX(value) AS v, COUNT(*) AS n FROM tracker_metrics WHERE kind = ? AND substr(at, 1, 10) = ?",
            (kind, date_iso),
        ).fetchone()
        if r is None or int(r["n"]) == 0 or r["v"] is None:
            return None
        return float(r["v"])
    r = conn.execute(
        "SELECT value FROM tracker_metrics WHERE kind = ? AND substr(at, 1, 10) = ? ORDER BY at DESC, id DESC LIMIT 1",
        (kind, date_iso),
    ).fetchone()
    return float(r["value"]) if r else None


def _parse_bound(text: str | None, name: str, end: bool = False):
    if text is None or not text.strip():
        return None
    s = text.strip()
    try:
        dt = parse_dt(s)
    except ValueError as exc:
        raise validation_error(f"{name}: {exc}")
    if len(s) == 10:
        if end:
            dt = dt.replace(hour=23, minute=59, second=59)
        else:
            dt = dt.replace(hour=0, minute=0, second=0)
    return iso_dt(dt)


@tracker_router.post("/metrics")
def tracker_create_metric(body: MetricIn, conn=Depends(get_conn)):
    now_dt = clock.now()
    at = body.at or iso_dt(now_dt)
    unit = (body.unit or "").strip() or DEFAULT_UNITS.get(body.kind, "")
    source = body.source or "tracker"
    cur = conn.execute(
        "INSERT INTO tracker_metrics (device, kind, value, unit, at, source, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
        (body.device, body.kind, float(body.value), unit, at, source, iso_dt(now_dt)),
    )
    row = conn.execute("SELECT * FROM tracker_metrics WHERE id = ?", (cur.lastrowid,)).fetchone()
    return metric_to_dict(row)


@tracker_router.get("/metrics")
def tracker_list_metrics(
    kind: str | None = None,
    from_: str | None = Query(None, alias="from"),
    to: str | None = None,
    limit: int = Query(100, ge=1, le=1000),
    conn=Depends(get_conn),
):
    where: list[str] = []
    params: list = []
    if kind is not None and kind.strip():
        k = kind.strip().lower()
        if k not in METRIC_KINDS:
            raise validation_error("kind: допустимо " + ", ".join(METRIC_KINDS))
        where.append("kind = ?")
        params.append(k)
    lo = _parse_bound(from_, "from")
    hi = _parse_bound(to, "to", end=True)
    if lo:
        where.append("at >= ?")
        params.append(lo)
    if hi:
        where.append("at <= ?")
        params.append(hi)
    clause = (" WHERE " + " AND ".join(where)) if where else ""
    total = conn.execute(f"SELECT COUNT(*) AS n FROM tracker_metrics{clause}", params).fetchone()["n"]
    rows = conn.execute(
        f"SELECT * FROM tracker_metrics{clause} ORDER BY at DESC, id DESC LIMIT ?", params + [limit]
    ).fetchall()
    return {"items": [metric_to_dict(r) for r in rows], "total": int(total)}


@tracker_router.get("/latest")
def tracker_latest(conn=Depends(get_conn)):
    items: list[dict] = []
    values: dict = {}
    for kind in METRIC_KINDS:
        row = conn.execute(
            "SELECT * FROM tracker_metrics WHERE kind = ? ORDER BY at DESC, id DESC LIMIT 1", (kind,)
        ).fetchone()
        if row is None:
            continue
        d = metric_to_dict(row)
        items.append(d)
        values[kind] = d["value"]
    return {"items": items, "latest": values}


@weather_router.post("/report")
def weather_report(body: WeatherIn, conn=Depends(get_conn)):
    now_dt = clock.now()
    at = body.at or iso_dt(now_dt)
    cur = conn.execute(
        "INSERT INTO weather_reports (temp_c, feels_like_c, condition, wind_ms, at, created_at) VALUES (?, ?, ?, ?, ?, ?)",
        (
            float(body.temp_c),
            None if body.feels_like_c is None else float(body.feels_like_c),
            body.condition,
            None if body.wind_ms is None else float(body.wind_ms),
            at,
            iso_dt(now_dt),
        ),
    )
    row = conn.execute("SELECT * FROM weather_reports WHERE id = ?", (cur.lastrowid,)).fetchone()
    return weather_to_dict(row)


@weather_router.get("/latest")
def weather_latest(conn=Depends(get_conn)):
    row = conn.execute("SELECT * FROM weather_reports ORDER BY at DESC, id DESC LIMIT 1").fetchone()
    if row is None:
        return {"available": False}
    data = weather_to_dict(row)
    data["available"] = True
    return data
