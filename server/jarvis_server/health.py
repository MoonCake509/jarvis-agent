"""Раздел «Здоровье»: импорт Health Connect (JSON/CSV), сводки, записи, приёмы, питание."""

import csv
import hashlib
import io
import json
import math
import re
import sqlite3
from dataclasses import dataclass
from datetime import date

from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, field_validator

from . import clock
from .deps import get_conn
from .errors import validation_error
from .utils import (
    PERIODS_HEALTH,
    clean_number,
    days_between,
    make_period,
    month_bounds,
    month_label,
    parse_date,
    parse_dt,
    iso_dt,
)

router = APIRouter(prefix="/health", tags=["health"])

KIND_ALIASES = {
    "steps": "steps",
    "step_count": "steps",
    "шаги": "steps",
    "sleep": "sleep_hours",
    "sleep_hours": "sleep_hours",
    "сон": "sleep_hours",
    "weight": "weight_kg",
    "weight_kg": "weight_kg",
    "вес": "weight_kg",
    "pulse": "pulse_avg",
    "pulse_avg": "pulse_avg",
    "heart_rate": "pulse_avg",
    "пульс": "pulse_avg",
    "calories": "calories",
    "energy": "calories",
    "калории": "calories",
    "water": "water_ml",
    "water_ml": "water_ml",
    "вода": "water_ml",
    "workout": "workout",
    "тренировка": "workout",
}

UNIT_DEFAULTS = {
    "steps": "count",
    "sleep_hours": "h",
    "weight_kg": "kg",
    "pulse_avg": "bpm",
    "calories": "kcal",
    "water_ml": "ml",
    "workout": "min",
}

ENTRY_KINDS = {"water": "мл", "workout": "мин", "weight": "кг", "calories": "ккал"}

CSV_HEADER_ALIASES = {
    "kind": "kind",
    "вид": "kind",
    "тип": "kind",
    "date": "date",
    "дата": "date",
    "value": "value",
    "значение": "value",
    "unit": "unit",
    "единица": "unit",
    "note": "note",
    "заметка": "note",
    "комментарий": "note",
}

_RE_DMY = re.compile(r"^(\d{1,2})\.(\d{1,2})\.(\d{4})$")

# Небольшой справочник калорийности типовой порции, ккал.
FOOD_KCAL = {
    "борщ": 250,
    "суп": 200,
    "пельмени": 350,
    "блины": 300,
    "каша": 250,
    "овсянка": 220,
    "яичница": 200,
    "омлет": 220,
    "бутерброд": 220,
    "сэндвич": 280,
    "салат": 150,
    "котлета": 250,
    "курица": 280,
    "рыба": 250,
    "макароны": 300,
    "рис": 260,
    "картофель": 230,
    "картошка": 230,
    "гречка": 250,
    "хлеб": 80,
    "сыр": 120,
    "йогурт": 120,
    "творог": 150,
    "яблоко": 80,
    "банан": 100,
    "апельсин": 70,
    "кофе": 50,
    "чай": 10,
    "сок": 120,
    "молоко": 100,
    "вода": 0,
    "пицца": 600,
    "бургер": 500,
    "шаурма": 550,
    "суши": 300,
    "роллы": 300,
    "печенье": 150,
    "шоколад": 250,
    "квас": 100,
}


@dataclass
class HealthRecord:
    kind: str
    date: date
    value: float
    unit: str
    note: str


# ---------- разбор импорта ----------

def _parse_health_date(text) -> date:
    s = str(text or "").strip()
    m = _RE_DMY.match(s)
    if m:
        try:
            return date(int(m.group(3)), int(m.group(2)), int(m.group(1)))
        except ValueError:
            pass
    return parse_date(s)


def _parse_health_value(value) -> float:
    if isinstance(value, bool):
        raise ValueError("значение должно быть числом")
    if isinstance(value, (int, float)):
        v = float(value)
    elif isinstance(value, str):
        v = float(value.strip().replace("\u00a0", "").replace(" ", "").replace(",", "."))
    else:
        raise ValueError("значение должно быть числом")
    if not math.isfinite(v):
        raise ValueError("значение должно быть конечным числом")
    return v


def _normalize_record(kind_raw, date_raw, value_raw, unit_raw, note_raw) -> HealthRecord:
    kind = KIND_ALIASES.get(str(kind_raw or "").strip().lower())
    if not kind:
        raise ValueError("неизвестный вид показателя")
    d = _parse_health_date(date_raw)
    value = _parse_health_value(value_raw)
    unit = str(unit_raw or "").strip()
    note = str(note_raw or "").strip()
    unit_low = unit.lower()
    if kind == "sleep_hours" and unit_low in ("min", "minutes", "мин", "минуты", "минут"):
        value = value / 60.0
        unit = "h"
    if kind == "water_ml" and unit_low in ("l", "л", "литр", "литры"):
        value = value * 1000.0
        unit = "ml"
    if not unit:
        unit = UNIT_DEFAULTS.get(kind, "")
    return HealthRecord(kind=kind, date=d, value=round(value, 4), unit=unit, note=note)


def _record_from_dict(rec) -> HealthRecord:
    if not isinstance(rec, dict):
        raise ValueError("запись должна быть объектом")
    kind_raw = rec.get("kind", rec.get("type"))
    date_raw = rec.get("date", rec.get("start_time", rec.get("time", rec.get("timestamp"))))
    if "value" in rec:
        value_raw = rec.get("value")
    else:
        value_raw = rec.get("count", rec.get("amount"))
    return _normalize_record(kind_raw, date_raw, value_raw, rec.get("unit"), rec.get("note"))


def _parse_json_import(body: bytes) -> tuple[list[HealthRecord], int]:
    try:
        text = body.decode("utf-8-sig")
    except UnicodeDecodeError:
        raise ValueError("тело запроса должно быть в кодировке UTF-8")
    try:
        data = json.loads(text)
    except json.JSONDecodeError:
        raise ValueError("некорректный JSON в теле запроса")
    if isinstance(data, dict):
        if isinstance(data.get("records"), list):
            records = data["records"]
        elif "kind" in data or "type" in data:
            records = [data]
        else:
            raise ValueError("ожидается список записей или объект {\"records\": [...]}")
    elif isinstance(data, list):
        records = data
    else:
        raise ValueError("ожидается список записей или объект {\"records\": [...]}")
    out: list[HealthRecord] = []
    skipped = 0
    for rec in records:
        try:
            out.append(_record_from_dict(rec))
        except (ValueError, TypeError):
            skipped += 1
    if not out and skipped:
        raise ValueError("ни одна запись не распознана: проверьте поля kind, date, value")
    return out, skipped


def _parse_csv_import(body: bytes) -> tuple[list[HealthRecord], int]:
    try:
        text = body.decode("utf-8-sig")
    except UnicodeDecodeError:
        try:
            text = body.decode("cp1251")
        except UnicodeDecodeError:
            raise ValueError("не удалось определить кодировку CSV: ожидается UTF-8")
    if not text.strip():
        raise ValueError("пустой CSV-файл")
    first_line = next((ln for ln in text.splitlines() if ln.strip()), "")
    delimiter = ";" if ";" in first_line else ","
    rows = list(csv.reader(io.StringIO(text), delimiter=delimiter, quotechar='"'))
    idx = 0
    while idx < len(rows) and not any(c.strip() for c in rows[idx]):
        idx += 1
    if idx >= len(rows):
        raise ValueError("пустой CSV-файл")
    header = [c.strip().lower() for c in rows[idx]]
    columns: dict[str, int] = {}
    for i, name in enumerate(header):
        key = CSV_HEADER_ALIASES.get(name)
        if key and key not in columns:
            columns[key] = i
    if "kind" not in columns or "date" not in columns or "value" not in columns:
        raise ValueError("неверный заголовок CSV: ожидается kind;date;value;unit;note")
    out: list[HealthRecord] = []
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
            out.append(_normalize_record(cell("kind"), cell("date"), cell("value"), cell("unit"), cell("note")))
        except (ValueError, TypeError):
            skipped += 1
    if not out and skipped:
        raise ValueError("ни одна строка CSV не распознана: проверьте столбцы kind, date, value")
    return out, skipped


def parse_health_records(body: bytes, fmt: str) -> tuple[list[HealthRecord], int]:
    f = (fmt or "json").strip().lower()
    if f == "json":
        return _parse_json_import(body)
    if f == "csv":
        return _parse_csv_import(body)
    raise ValueError("format: допустимо json или csv")


def _health_dedup_key(rec: HealthRecord) -> str:
    raw = f"{rec.kind}|{rec.date.isoformat()}|{rec.value:.4f}|{rec.unit}|{rec.note}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


# ---------- чтение ----------

def _samples_sum(conn: sqlite3.Connection, kind: str, start_iso: str, end_iso: str) -> float:
    row = conn.execute(
        "SELECT COALESCE(SUM(value), 0) AS s FROM health_samples WHERE kind = ? AND date >= ? AND date <= ?",
        (kind, start_iso, end_iso),
    ).fetchone()
    return float(row["s"] or 0.0)


def _entries_sum(conn: sqlite3.Connection, kind: str, start_iso: str, end_iso: str) -> float:
    row = conn.execute(
        "SELECT COALESCE(SUM(value), 0) AS s FROM health_entries WHERE kind = ? AND date >= ? AND date <= ?",
        (kind, start_iso, end_iso),
    ).fetchone()
    return float(row["s"] or 0.0)


def _weight_points(conn: sqlite3.Connection, start_iso: str, end_iso: str) -> list[tuple[str, float]]:
    """Точки веса (дата, кг) из импортированных образцов и записей; за день — последнее значение."""
    rows = []
    for r in conn.execute(
        "SELECT id, date, value FROM health_samples WHERE kind = 'weight_kg' AND date >= ? AND date <= ? ORDER BY date, id",
        (start_iso, end_iso),
    ):
        rows.append((r["date"], 0, int(r["id"]), float(r["value"])))
    for r in conn.execute(
        "SELECT id, date, value FROM health_entries WHERE kind = 'weight' AND date >= ? AND date <= ? ORDER BY date, id",
        (start_iso, end_iso),
    ):
        rows.append((r["date"], 1, int(r["id"]), float(r["value"])))
    rows.sort(key=lambda t: (t[0], t[1], t[2]))
    by_date: dict[str, float] = {}
    for d, _, _, v in rows:
        by_date[d] = v
    return sorted(by_date.items())


def _period(period: str, date_str: str | None, allowed=PERIODS_HEALTH):
    p = (period or "today").strip().lower()
    if p not in allowed:
        raise ValueError(f"period: допустимо {', '.join(allowed)}")
    anchor = parse_date(date_str) if date_str and date_str.strip() else clock.today()
    return make_period(p, anchor)


def _period_dict(pr) -> dict:
    return pr.to_dict()


def _safe_period(period: str, date_str: str | None, allowed=PERIODS_HEALTH):
    try:
        return _period(period, date_str, allowed)
    except ValueError as exc:
        raise validation_error(str(exc))


def build_summary(conn: sqlite3.Connection, d: date) -> dict:
    ds = d.isoformat()
    steps = _samples_sum(conn, "steps", ds, ds)
    sleep = _samples_sum(conn, "sleep_hours", ds, ds)
    weights = _weight_points(conn, ds, ds)
    weight = weights[-1][1] if weights else 0.0
    pulse_vals = [
        float(r["value"])
        for r in conn.execute("SELECT value FROM health_samples WHERE kind = 'pulse_avg' AND date = ?", (ds,))
    ]
    pulse_avg = round(sum(pulse_vals) / len(pulse_vals), 1) if pulse_vals else 0.0
    calories = _samples_sum(conn, "calories", ds, ds) + _entries_sum(conn, "calories", ds, ds)
    water = _samples_sum(conn, "water_ml", ds, ds) + _entries_sum(conn, "water", ds, ds)
    workouts = []
    for r in conn.execute("SELECT value, unit, note FROM health_samples WHERE kind = 'workout' AND date = ? ORDER BY id", (ds,)):
        workouts.append({"kind": "workout", "value": clean_number(r["value"]), "unit": r["unit"] or "мин", "note": r["note"]})
    for r in conn.execute("SELECT value, unit, note FROM health_entries WHERE kind = 'workout' AND date = ? ORDER BY id", (ds,)):
        workouts.append({"kind": "workout", "value": clean_number(r["value"]), "unit": r["unit"] or "мин", "note": r["note"]})
    return {
        "date": ds,
        "steps": int(round(steps)),
        "sleep_hours": round(sleep, 2),
        "weight_kg": round(weight, 2),
        "pulse_avg": pulse_avg,
        "calories": round(calories, 1),
        "water_ml": int(round(water)),
        "workouts": workouts,
    }


# ---------- модели запросов ----------

class EntryIn(BaseModel):
    kind: str
    value: float
    unit: str | None = None
    note: str | None = None
    date: str | None = None

    @field_validator("kind")
    @classmethod
    def _v_kind(cls, v):
        k = (v or "").strip().lower()
        if k not in ENTRY_KINDS:
            raise ValueError("kind: допустимо water, workout, weight, calories")
        return k

    @field_validator("value")
    @classmethod
    def _v_value(cls, v):
        f = float(v)
        if not math.isfinite(f):
            raise ValueError("ожидается конечное число")
        return f

    @field_validator("date")
    @classmethod
    def _v_date(cls, v):
        if v is None or not str(v).strip():
            return None
        return parse_date(v).isoformat()


class AppointmentIn(BaseModel):
    doctor: str
    specialty: str | None = ""
    at: str
    place: str | None = ""
    note: str | None = ""

    @field_validator("doctor")
    @classmethod
    def _v_doctor(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("имя врача не может быть пустым")
        return v

    @field_validator("at")
    @classmethod
    def _v_at(cls, v):
        if v is None or not str(v).strip():
            raise ValueError("ожидается дата и время ISO-8601")
        return iso_dt(parse_dt(v))


class MealIn(BaseModel):
    name: str
    kcal: float
    meal_type: str | None = "snack"
    date: str | None = None

    @field_validator("name")
    @classmethod
    def _v_name(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("название не может быть пустым")
        return v

    @field_validator("kcal")
    @classmethod
    def _v_kcal(cls, v):
        f = float(v)
        if not math.isfinite(f) or f < 0:
            raise ValueError("ожидается неотрицательное число")
        return f

    @field_validator("date")
    @classmethod
    def _v_date(cls, v):
        if v is None or not str(v).strip():
            return None
        return parse_date(v).isoformat()


# ---------- эндпоинты ----------

@router.post("/import")
async def health_import(request: Request, format: str = Query("json"), conn=Depends(get_conn)):
    body = await request.body()
    try:
        records, skipped = parse_health_records(body, format)
    except ValueError as exc:
        raise validation_error(str(exc))
    now_iso = iso_dt(clock.now())
    imported = 0
    kinds: dict[str, int] = {}
    dates: list[date] = []
    for rec in records:
        key = _health_dedup_key(rec)
        exists = conn.execute("SELECT 1 FROM health_samples WHERE dedup_key = ?", (key,)).fetchone()
        if exists:
            continue
        conn.execute(
            "INSERT INTO health_samples (kind, date, value, unit, note, source, dedup_key, created_at) "
            "VALUES (?, ?, ?, ?, ?, 'import', ?, ?)",
            (rec.kind, rec.date.isoformat(), rec.value, rec.unit, rec.note, key, now_iso),
        )
        imported += 1
        kinds[rec.kind] = kinds.get(rec.kind, 0) + 1
        dates.append(rec.date)
    return {
        "imported": imported,
        "skipped": skipped,
        "kinds": kinds,
        "from": min(dates).isoformat() if dates else None,
        "to": max(dates).isoformat() if dates else None,
    }


@router.get("/summary")
def health_summary(date_: str | None = Query(None, alias="date"), conn=Depends(get_conn)):
    try:
        d = parse_date(date_) if date_ and date_.strip() else clock.today()
    except ValueError as exc:
        raise validation_error(str(exc))
    return build_summary(conn, d)


@router.get("/steps")
def health_steps(
    period: str = "today",
    date_: str | None = Query(None, alias="date"),
    conn=Depends(get_conn),
):
    pr = _safe_period(period, date_)
    rows = conn.execute(
        "SELECT date, COALESCE(SUM(value), 0) AS v FROM health_samples WHERE kind = 'steps' AND date >= ? AND date <= ? GROUP BY date",
        (pr.start.isoformat(), pr.end.isoformat()),
    ).fetchall()
    m = {r["date"]: float(r["v"]) for r in rows}
    days = [{"date": d.isoformat(), "steps": int(round(m.get(d.isoformat(), 0.0)))} for d in days_between(pr.start, pr.end)]
    total = sum(x["steps"] for x in days)
    average = round(total / len(days), 1) if days else 0.0
    return {"period": _period_dict(pr), "total": total, "average": average, "days": days}


@router.get("/sleep")
def health_sleep(
    period: str = "today",
    date_: str | None = Query(None, alias="date"),
    conn=Depends(get_conn),
):
    pr = _safe_period(period, date_)
    rows = conn.execute(
        "SELECT date, COALESCE(SUM(value), 0) AS v FROM health_samples WHERE kind = 'sleep_hours' AND date >= ? AND date <= ? GROUP BY date",
        (pr.start.isoformat(), pr.end.isoformat()),
    ).fetchall()
    m = {r["date"]: float(r["v"]) for r in rows}
    days = [{"date": d.isoformat(), "hours": round(m.get(d.isoformat(), 0.0), 2)} for d in days_between(pr.start, pr.end)]
    total = round(sum(x["hours"] for x in days), 2)
    average = round(total / len(days), 2) if days else 0.0
    return {"period": _period_dict(pr), "total_hours": total, "average_hours": average, "days": days}


@router.get("/weight")
def health_weight(
    period: str = "month",
    date_: str | None = Query(None, alias="date"),
    conn=Depends(get_conn),
):
    p = (period or "month").strip().lower()
    if p not in ("month", "year"):
        raise validation_error("period: допустимо month или year")
    try:
        anchor = parse_date(date_) if date_ and date_.strip() else clock.today()
    except ValueError as exc:
        raise validation_error(str(exc))
    if p == "year":
        start, end = date(anchor.year, 1, 1), date(anchor.year, 12, 31)
        label = f"{anchor.year} год"
    else:
        start, end = month_bounds(anchor.year, anchor.month)
        label = month_label(anchor)
    points = _weight_points(conn, start.isoformat(), end.isoformat())
    pts = [{"date": d, "kg": round(v, 2)} for d, v in points]
    current = pts[-1]["kg"] if pts else 0.0
    start_v = pts[0]["kg"] if pts else 0.0
    return {
        "period": {"from": start.isoformat(), "to": end.isoformat(), "label": label},
        "current": current,
        "start": start_v,
        "delta": round(current - start_v, 2),
        "points": pts,
    }


@router.get("/pulse")
def health_pulse(
    period: str = "today",
    date_: str | None = Query(None, alias="date"),
    conn=Depends(get_conn),
):
    pr = _safe_period(period, date_)
    rows = conn.execute(
        "SELECT date, value FROM health_samples WHERE kind = 'pulse_avg' AND date >= ? AND date <= ? ORDER BY date, id",
        (pr.start.isoformat(), pr.end.isoformat()),
    ).fetchall()
    values = [float(r["value"]) for r in rows]
    by_date: dict[str, list[float]] = {}
    for r in rows:
        by_date.setdefault(r["date"], []).append(float(r["value"]))
    points = [
        {"date": d, "bpm": round(sum(v) / len(v), 1)} for d, v in sorted(by_date.items())
    ]
    return {
        "period": _period_dict(pr),
        "average": round(sum(values) / len(values), 1) if values else 0.0,
        "min": int(round(min(values))) if values else 0,
        "max": int(round(max(values))) if values else 0,
        "points": points,
    }


@router.get("/calories")
def health_calories(
    period: str = "today",
    date_: str | None = Query(None, alias="date"),
    conn=Depends(get_conn),
):
    pr = _safe_period(period, date_)
    start_iso, end_iso = pr.start.isoformat(), pr.end.isoformat()
    by_date: dict[str, float] = {}
    for r in conn.execute(
        "SELECT date, COALESCE(SUM(value), 0) AS v FROM health_samples WHERE kind = 'calories' AND date >= ? AND date <= ? GROUP BY date",
        (start_iso, end_iso),
    ):
        by_date[r["date"]] = by_date.get(r["date"], 0.0) + float(r["v"])
    for r in conn.execute(
        "SELECT date, COALESCE(SUM(value), 0) AS v FROM health_entries WHERE kind = 'calories' AND date >= ? AND date <= ? GROUP BY date",
        (start_iso, end_iso),
    ):
        by_date[r["date"]] = by_date.get(r["date"], 0.0) + float(r["v"])
    days = [{"date": d.isoformat(), "kcal": round(by_date.get(d.isoformat(), 0.0), 1)} for d in days_between(pr.start, pr.end)]
    total = round(sum(x["kcal"] for x in days), 1)
    average = round(total / len(days), 1) if days else 0.0
    return {"period": _period_dict(pr), "total": total, "average": average, "days": days}


@router.post("/entries")
def health_create_entry(body: EntryIn, conn=Depends(get_conn)):
    d = body.date or clock.today().isoformat()
    unit = (body.unit or "").strip() or ENTRY_KINDS[body.kind]
    note = (body.note or "").strip()
    now_iso = iso_dt(clock.now())
    cur = conn.execute(
        "INSERT INTO health_entries (kind, value, unit, note, date, created_at) VALUES (?, ?, ?, ?, ?, ?)",
        (body.kind, round(body.value, 4), unit, note, d, now_iso),
    )
    return {
        "id": cur.lastrowid,
        "kind": body.kind,
        "value": clean_number(body.value),
        "unit": unit,
        "note": note,
        "date": d,
        "created_at": now_iso,
    }


@router.get("/entries")
def health_entries(
    kind: str | None = None,
    date_: str | None = Query(None, alias="date"),
    conn=Depends(get_conn),
):
    where = []
    params: list = []
    if kind is not None and kind.strip():
        k = kind.strip().lower()
        if k not in ENTRY_KINDS:
            raise validation_error("kind: допустимо water, workout, weight, calories")
        where.append("kind = ?")
        params.append(k)
    if date_ is not None and date_.strip():
        try:
            d = parse_date(date_).isoformat()
        except ValueError as exc:
            raise validation_error(str(exc))
        where.append("date = ?")
        params.append(d)
    clause = (" WHERE " + " AND ".join(where)) if where else ""
    rows = conn.execute(f"SELECT * FROM health_entries{clause} ORDER BY date DESC, id DESC", params).fetchall()
    items = [
        {
            "id": r["id"],
            "kind": r["kind"],
            "value": clean_number(r["value"]),
            "unit": r["unit"],
            "note": r["note"],
            "date": r["date"],
            "created_at": r["created_at"],
        }
        for r in rows
    ]
    return {"items": items}


@router.get("/appointments")
def health_appointments(upcoming: bool = False, conn=Depends(get_conn)):
    rows = conn.execute("SELECT * FROM appointments ORDER BY at ASC, id ASC").fetchall()
    now_iso = iso_dt(clock.now())
    items = []
    for r in rows:
        if upcoming and r["at"] < now_iso:
            continue
        items.append(
            {
                "id": r["id"],
                "doctor": r["doctor"],
                "specialty": r["specialty"],
                "at": r["at"],
                "place": r["place"],
                "note": r["note"],
            }
        )
    return {"items": items}


@router.post("/appointments")
def health_create_appointment(body: AppointmentIn, conn=Depends(get_conn)):
    cur = conn.execute(
        "INSERT INTO appointments (doctor, specialty, at, place, note, created_at) VALUES (?, ?, ?, ?, ?, ?)",
        (body.doctor, (body.specialty or "").strip(), body.at, (body.place or "").strip(), (body.note or "").strip(), iso_dt(clock.now())),
    )
    return {
        "id": cur.lastrowid,
        "doctor": body.doctor,
        "specialty": (body.specialty or "").strip(),
        "at": body.at,
        "place": (body.place or "").strip(),
        "note": (body.note or "").strip(),
    }


@router.get("/meals")
def health_meals(
    date_: str | None = Query(None, alias="date"),
    meal_type: str | None = None,
    conn=Depends(get_conn),
):
    where = []
    params: list = []
    if date_ is not None and date_.strip():
        try:
            d = parse_date(date_).isoformat()
        except ValueError as exc:
            raise validation_error(str(exc))
    else:
        d = clock.today().isoformat()
    where.append("date = ?")
    params.append(d)
    if meal_type is not None and meal_type.strip():
        where.append("meal_type = ?")
        params.append(meal_type.strip().lower())
    clause = " WHERE " + " AND ".join(where)
    rows = conn.execute(f"SELECT * FROM meals{clause} ORDER BY id ASC", params).fetchall()
    items = [
        {
            "id": r["id"],
            "name": r["name"],
            "kcal": round(float(r["kcal"]), 1),
            "date": r["date"],
            "meal_type": r["meal_type"],
        }
        for r in rows
    ]
    total = round(sum(float(r["kcal"]) for r in rows), 1)
    return {"items": items, "total_kcal": total}


@router.post("/meals")
def health_create_meal(body: MealIn, conn=Depends(get_conn)):
    meal_type = (body.meal_type or "snack").strip().lower() or "snack"
    d = body.date or clock.today().isoformat()
    cur = conn.execute(
        "INSERT INTO meals (name, kcal, meal_type, date, created_at) VALUES (?, ?, ?, ?, ?)",
        (body.name, round(float(body.kcal), 2), meal_type, d, iso_dt(clock.now())),
    )
    return {
        "id": cur.lastrowid,
        "name": body.name,
        "kcal": round(float(body.kcal), 1),
        "meal_type": meal_type,
        "date": d,
    }


def _food_normalize(text: str) -> str:
    return " ".join(str(text or "").lower().replace("ё", "е").split())


def estimate_food(name: str) -> dict:
    q = _food_normalize(name)
    if q in FOOD_KCAL:
        return {"name": name, "known": True, "kcal": float(FOOD_KCAL[q]), "note": "оценка по справочнику"}
    if len(q) >= 3:
        for key, kcal in FOOD_KCAL.items():
            if key in q or (len(q) >= 4 and q in key):
                return {"name": name, "known": True, "kcal": float(kcal), "note": "оценка по справочнику"}
    return {"name": name, "known": False}


@router.get("/food-estimate")
def health_food_estimate(name: str = Query(...)):
    return estimate_food(name)
