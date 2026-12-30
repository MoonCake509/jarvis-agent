"""Раздел «Путешествия»: рейсы (только добавленные владельцем) и список вещей."""

import sqlite3
import re

from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel, ConfigDict, Field, field_validator

from . import clock
from .deps import get_conn
from .errors import not_found
from .utils import iso_dt, parse_date, parse_dt

router = APIRouter(prefix="/travel", tags=["travel"])

_DATE_LIKE = re.compile(r"^\d{4}-\d{2}-\d{2}$")


def flight_to_dict(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "flight": row["flight"],
        "from": row["origin"],
        "to": row["destination"],
        "departure": row["departure"],
        "arrival": row["arrival"],
        "terminal": row["terminal"],
        "status": row["status"],
    }


class FlightIn(BaseModel):
    model_config = ConfigDict(populate_by_name=True)

    flight: str
    from_: str = Field(alias="from")
    to: str = ""
    departure: str
    arrival: str | None = ""
    terminal: str | None = ""
    status: str | None = ""

    @field_validator("flight")
    @classmethod
    def _v_flight(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("номер рейса не может быть пустым")
        return v

    @field_validator("from_")
    @classmethod
    def _v_from(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("пункт вылета не может быть пустым")
        return v

    @field_validator("to")
    @classmethod
    def _v_to(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("пункт прилёта не может быть пустым")
        return v

    @field_validator("departure")
    @classmethod
    def _v_departure(cls, v):
        if v is None or not str(v).strip():
            raise ValueError("ожидается дата и время ISO-8601")
        return iso_dt(parse_dt(v))

    @field_validator("arrival")
    @classmethod
    def _v_arrival(cls, v):
        if v is None or not str(v).strip():
            return ""
        return iso_dt(parse_dt(v))


def _looks_like_date(value: str) -> bool:
    if not _DATE_LIKE.match(value.strip()):
        return False
    try:
        parse_date(value.strip())
        return True
    except ValueError:
        return False


@router.get("/flights")
def list_flights(
    conn=Depends(get_conn),
    from_: str | None = Query(None, alias="from"),
    to: str | None = None,
):
    """from/to — диапазон дат вылета (ГГГГ-ММ-ДД) либо город (если значение не похоже на дату)."""
    rows = conn.execute("SELECT * FROM flights ORDER BY departure ASC, id ASC").fetchall()
    items = []
    for r in rows:
        f = flight_to_dict(r)
        if from_ and from_.strip():
            v = from_.strip()
            if _looks_like_date(v):
                if not f["departure"] or f["departure"][:10] < v:
                    continue
            elif v.lower() not in f["from"].lower():
                continue
        if to and to.strip():
            v = to.strip()
            if _looks_like_date(v):
                if not f["departure"] or f["departure"][:10] > v:
                    continue
            elif v.lower() not in f["to"].lower():
                continue
        items.append(f)
    return {"items": items}


@router.post("/flights")
def create_flight(body: FlightIn, conn=Depends(get_conn)):
    cur = conn.execute(
        "INSERT INTO flights (flight, origin, destination, departure, arrival, terminal, status, created_at) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        (
            body.flight,
            body.from_,
            body.to,
            body.departure,
            body.arrival or "",
            (body.terminal or "").strip(),
            (body.status or "").strip(),
            iso_dt(clock.now()),
        ),
    )
    row = conn.execute("SELECT * FROM flights WHERE id = ?", (cur.lastrowid,)).fetchone()
    return flight_to_dict(row)


@router.get("/flights/{flight_id}")
def get_flight(flight_id: int, conn=Depends(get_conn)):
    row = conn.execute("SELECT * FROM flights WHERE id = ?", (flight_id,)).fetchone()
    if row is None:
        raise not_found("Рейс не найден")
    return flight_to_dict(row)


SEASON_ALIASES = {
    "зима": "winter",
    "winter": "winter",
    "весна": "spring",
    "spring": "spring",
    "лето": "summer",
    "summer": "summer",
    "осень": "autumn",
    "autumn": "autumn",
    "fall": "autumn",
}


class PackingIn(BaseModel):
    destination: str
    days: int = 1
    season: str | None = ""
    activities: list[str] | None = None

    @field_validator("destination")
    @classmethod
    def _v_destination(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("пункт назначения не может быть пустым")
        return v

    @field_validator("days")
    @classmethod
    def _v_days(cls, v):
        d = int(v)
        if d < 1 or d > 365:
            raise ValueError("длительность поездки: от 1 до 365 дней")
        return d

    @field_validator("season")
    @classmethod
    def _v_season(cls, v):
        s = (v or "").strip().lower()
        if not s:
            return ""
        if s not in SEASON_ALIASES:
            raise ValueError("сезон: зима, весна, лето или осень")
        return SEASON_ALIASES[s]


def build_packing(destination: str, days: int, season: str, activities: list[str]) -> dict:
    items: list[dict] = []

    def add(name: str, qty: int = 1, note: str = ""):
        for it in items:
            if it["name"].lower() == name.lower():
                if qty > it["qty"]:
                    it["qty"] = int(qty)
                if note and note not in it["note"]:
                    it["note"] = (it["note"] + "; " + note).strip("; ") if it["note"] else note
                return
        items.append({"name": name, "qty": int(qty), "note": note})

    add("Паспорт и документы", 1, "в ручную кладь")
    add("Телефон и зарядка", 1)
    add("Пауэрбанк", 1, "в ручную кладь")
    add("Зубная щётка и паста", 1)
    add("Нижнее бельё", min(days + 1, 14), "с запасом" if days > 13 else "")
    add("Носки", min(days, 14))
    add("Футболка", min(days + 1, 7))
    add("Брюки или джинсы", max(1, min((days + 2) // 3, 3)))
    add("Обувь повседневная", 1)
    if season == "winter":
        add("Тёплая куртка", 1, "зависит от погоды")
        add("Шапка", 1)
        add("Перчатки", 1)
        add("Термобельё", 1, "зависит от погоды")
        add("Тёплая обувь", 1)
    elif season == "summer":
        add("Шорты", 1)
        add("Солнцезащитный крем", 1)
        add("Солнечные очки", 1)
        add("Купальник или плавки", 1)
    elif season in ("spring", "autumn"):
        add("Куртка-ветровка", 1, "зависит от погоды")
        add("Зонт", 1)
    if days >= 7:
        add("Средства для стирки", 1, "если поездка дольше недели")
    for act in activities:
        a = (act or "").strip().lower()
        if a in ("пляж", "beach", "море"):
            add("Купальник или плавки", 1)
            add("Пляжное полотенце", 1)
            add("Сланцы", 1)
        elif a in ("работа", "business", "командировка"):
            add("Ноутбук и зарядка", 1, "в ручную кладь")
            add("Деловая одежда", 1)
            add("Документы для встреч", 1)
        elif a in ("поход", "hiking", "треккинг"):
            add("Рюкзак", 1)
            add("Треккинговая обувь", 1)
            add("Аптечка", 1)
            add("Фонарик", 1)
        elif a in ("спорт", "sport", "фитнес"):
            add("Спортивная форма", 1)
            add("Кроссовки", 1)
        elif a in ("лыжи", "ski", "сноуборд", "snowboard"):
            add("Лыжная маска", 1)
            add("Горнолыжные перчатки", 1)
            add("Термобельё", 1)
        elif a in ("фото", "photo", "фотосъёмка"):
            add("Фотоаппарат", 1)
        elif a in ("дети", "kids", "ребёнок", "ребенок", "с детьми"):
            add("Детские вещи", 1, "взять по возрасту")
    return {"destination": destination, "days": days, "items": items}


@router.post("/packing")
def travel_packing(body: PackingIn):
    return build_packing(body.destination, body.days, body.season or "", body.activities or [])
