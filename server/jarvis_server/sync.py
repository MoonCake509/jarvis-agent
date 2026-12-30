"""Синхронизация: заметки и журнал (старый протокол) + синхронизация v2 (двусторонняя, курсор + версия)."""

import json
import sqlite3

from fastapi import APIRouter, Depends, Query
from pydantic import BaseModel, field_validator

from . import clock
from .deps import get_conn
from .errors import validation_error
from .utils import iso_dt, parse_dt

router = APIRouter(prefix="/sync", tags=["sync"])

NOTE_KINDS = ("note", "journal")

# Разрешённые типы сущностей синхронизации v2.
ENTITY_TYPES = ("note", "journal", "reminder", "alarm", "task", "list", "setting", "event")
PAYLOAD_MAX_BYTES = 64 * 1024
ID_MAX_LEN = 200


def _dt_or_none(value):
    if value is None:
        return None
    if isinstance(value, str) and not value.strip():
        return None
    return iso_dt(parse_dt(value))


class NoteIn(BaseModel):
    client_id: str
    kind: str = "note"
    text: str
    created_at: str | None = None
    updated_at: str | None = None

    @field_validator("client_id")
    @classmethod
    def _v_client_id(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("client_id не может быть пустым")
        return v

    @field_validator("kind")
    @classmethod
    def _v_kind(cls, v):
        k = (v or "note").strip().lower()
        if k not in NOTE_KINDS:
            raise ValueError("kind: допустимо note или journal")
        return k

    @field_validator("created_at", "updated_at")
    @classmethod
    def _v_dates(cls, v):
        return _dt_or_none(v)


class NotesIn(BaseModel):
    items: list[NoteIn]


def note_to_dict(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "client_id": row["client_id"],
        "kind": row["kind"],
        "text": row["text"],
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
    }


@router.post("/notes")
def sync_push(body: NotesIn, conn=Depends(get_conn)):
    now_iso = iso_dt(clock.now())
    accepted = 0
    updated = 0
    ids: list[int] = []
    for item in body.items:
        created = item.created_at or item.updated_at or now_iso
        updated_at = item.updated_at or created
        existing = conn.execute("SELECT * FROM notes WHERE client_id = ?", (item.client_id,)).fetchone()
        if existing is None:
            cur = conn.execute(
                "INSERT INTO notes (client_id, kind, text, created_at, updated_at) VALUES (?, ?, ?, ?, ?)",
                (item.client_id, item.kind, item.text, created, updated_at),
            )
            accepted += 1
            ids.append(int(cur.lastrowid))
            continue
        old_updated = parse_dt(existing["updated_at"])
        new_updated = parse_dt(updated_at)
        changed = (
            new_updated > old_updated
            or (new_updated == old_updated and (item.text != existing["text"] or item.kind != existing["kind"]))
        )
        if changed:
            conn.execute(
                "UPDATE notes SET kind = ?, text = ?, updated_at = ? WHERE id = ?",
                (item.kind, item.text, updated_at, existing["id"]),
            )
            updated += 1
        ids.append(int(existing["id"]))
    return {"accepted": accepted, "updated": updated, "ids": ids}


@router.get("/notes")
def sync_pull(since: str | None = None, conn=Depends(get_conn)):
    params: list = []
    clause = ""
    if since is not None and since.strip():
        try:
            since_iso = iso_dt(parse_dt(since))
        except ValueError as exc:
            raise validation_error(str(exc))
        clause = " WHERE updated_at > ?"
        params.append(since_iso)
    rows = conn.execute(f"SELECT * FROM notes{clause} ORDER BY updated_at ASC, id ASC", params).fetchall()
    items = [note_to_dict(r) for r in rows]
    return {"items": items, "total": len(items)}


# ---------- синхронизация v2 ----------

class ChangeIn(BaseModel):
    type: str
    id: str
    updated_at: str
    deleted: bool = False
    base_version: int | None = None
    payload: dict | None = None

    @field_validator("type")
    @classmethod
    def _v_type(cls, v):
        t = (v or "").strip().lower()
        if t not in ENTITY_TYPES:
            raise ValueError("type: допустимо " + ", ".join(ENTITY_TYPES))
        return t

    @field_validator("id")
    @classmethod
    def _v_id(cls, v):
        s = (v or "").strip()
        if not s:
            raise ValueError("id не может быть пустым")
        if len(s) > ID_MAX_LEN:
            raise ValueError(f"id: длина не более {ID_MAX_LEN} символов")
        return s

    @field_validator("updated_at")
    @classmethod
    def _v_updated_at(cls, v):
        if v is None or not str(v).strip():
            raise ValueError("ожидается дата и время ISO-8601")
        return iso_dt(parse_dt(v))

    @field_validator("base_version")
    @classmethod
    def _v_base_version(cls, v):
        if v is not None and v < 0:
            raise ValueError("base_version не может быть отрицательным")
        return v

    @field_validator("payload")
    @classmethod
    def _v_payload(cls, v):
        if v is None:
            return None
        size = len(json.dumps(v, ensure_ascii=False).encode("utf-8"))
        if size > PAYLOAD_MAX_BYTES:
            raise ValueError(f"payload слишком большой: {size} байт, допустимо не более {PAYLOAD_MAX_BYTES} (64 КБ)")
        return v


class PushIn(BaseModel):
    device: str = ""
    changes: list[ChangeIn]

    @field_validator("device")
    @classmethod
    def _v_device(cls, v):
        s = (v or "").strip()
        if len(s) > ID_MAX_LEN:
            raise ValueError(f"device: длина не более {ID_MAX_LEN} символов")
        return s


def _canonical_payload(payload) -> str | None:
    if payload is None:
        return None
    return json.dumps(payload, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def _stored_payload(text) -> str | None:
    if text is None:
        return None
    try:
        return _canonical_payload(json.loads(text))
    except (ValueError, TypeError):
        return text


def _entity_payload(text):
    if text is None:
        return None
    try:
        return json.loads(text)
    except (ValueError, TypeError):
        return None


def _meta_get(conn: sqlite3.Connection, key: str) -> str | None:
    row = conn.execute("SELECT value FROM sync_meta WHERE key = ?", (key,)).fetchone()
    return row["value"] if row else None


def _meta_set(conn: sqlite3.Connection, key: str, value: str) -> None:
    conn.execute("INSERT OR REPLACE INTO sync_meta (key, value) VALUES (?, ?)", (key, value))


def _current_seq(conn: sqlite3.Connection) -> int:
    value = _meta_get(conn, "seq")
    try:
        return int(value) if value is not None else 0
    except ValueError:
        return 0


def _next_seq(conn: sqlite3.Connection) -> int:
    seq = _current_seq(conn) + 1
    _meta_set(conn, "seq", str(seq))
    return seq


def _record_conflict(
    conn: sqlite3.Connection,
    *,
    type_: str,
    entity_id: str,
    incoming_updated_at: str,
    stored_updated_at: str,
    incoming_version: int | None,
    stored_version: int,
    resolution: str,
    at: str,
) -> None:
    conn.execute(
        "INSERT INTO sync_conflicts (type, entity_id, incoming_updated_at, stored_updated_at, incoming_version, stored_version, resolution, at) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        (type_, entity_id, incoming_updated_at, stored_updated_at, incoming_version, stored_version, resolution, at),
    )


@router.post("/push")
def sync_v2_push(body: PushIn, conn=Depends(get_conn)):
    now_iso = iso_dt(clock.now())
    device = body.device
    applied = 0
    unchanged = 0
    stale = 0
    results: list[dict] = []
    for change in body.changes:
        existing = conn.execute(
            "SELECT * FROM sync_entities WHERE type = ? AND id = ?", (change.type, change.id)
        ).fetchone()
        incoming_payload = _canonical_payload(change.payload)
        if existing is None:
            version = 1
            seq = _next_seq(conn)
            conn.execute(
                "INSERT INTO sync_entities (type, id, updated_at, deleted, version, payload, seq, device) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                (
                    change.type,
                    change.id,
                    change.updated_at,
                    1 if change.deleted else 0,
                    version,
                    incoming_payload,
                    seq,
                    device,
                ),
            )
            applied += 1
            results.append(
                {
                    "type": change.type,
                    "id": change.id,
                    "status": "applied",
                    "version": version,
                    "updated_at": change.updated_at,
                }
            )
            continue

        stored_version = int(existing["version"])
        stored_updated_at = existing["updated_at"]
        incoming_dt = parse_dt(change.updated_at)
        stored_dt = parse_dt(stored_updated_at)
        same_payload = existing["deleted"] == (1 if change.deleted else 0) and _stored_payload(existing["payload"]) == incoming_payload
        # Конфликт фиксируем только если версия клиента не совпала с текущей серверной.
        base_mismatch = change.base_version is not None and change.base_version != stored_version

        if incoming_dt < stored_dt:
            stale += 1
            _record_conflict(
                conn,
                type_=change.type,
                entity_id=change.id,
                incoming_updated_at=change.updated_at,
                stored_updated_at=stored_updated_at,
                incoming_version=change.base_version,
                stored_version=stored_version,
                resolution="kept_server",
                at=now_iso,
            )
            results.append(
                {
                    "type": change.type,
                    "id": change.id,
                    "status": "stale",
                    "version": stored_version,
                    "updated_at": stored_updated_at,
                }
            )
            continue

        if incoming_dt == stored_dt and same_payload:
            unchanged += 1
            results.append(
                {
                    "type": change.type,
                    "id": change.id,
                    "status": "unchanged",
                    "version": stored_version,
                    "updated_at": stored_updated_at,
                }
            )
            continue

        # Клиент выигрывает: либо время больше, либо время то же, но содержимое отличается.
        resolution = None
        if incoming_dt == stored_dt:
            resolution = "same_time_client_wins"
        elif base_mismatch:
            resolution = "lww_over_base_version"

        version = stored_version + 1
        seq = _next_seq(conn)
        conn.execute(
            "UPDATE sync_entities SET updated_at = ?, deleted = ?, version = ?, payload = ?, seq = ?, device = ? "
            "WHERE type = ? AND id = ?",
            (
                change.updated_at,
                1 if change.deleted else 0,
                version,
                incoming_payload,
                seq,
                device,
                change.type,
                change.id,
            ),
        )
        if resolution is not None:
            _record_conflict(
                conn,
                type_=change.type,
                entity_id=change.id,
                incoming_updated_at=change.updated_at,
                stored_updated_at=stored_updated_at,
                incoming_version=change.base_version,
                stored_version=stored_version,
                resolution=resolution,
                at=now_iso,
            )
        applied += 1
        results.append(
            {
                "type": change.type,
                "id": change.id,
                "status": "applied",
                "version": version,
                "updated_at": change.updated_at,
            }
        )

    _meta_set(conn, "last_push", now_iso)
    return {
        "cursor": _current_seq(conn),
        "applied": applied,
        "unchanged": unchanged,
        "stale": stale,
        "results": results,
    }


@router.get("/pull")
def sync_v2_pull(
    cursor: int = Query(0, ge=0),
    limit: int = Query(200, ge=1, le=1000),
    types: str | None = None,
    conn=Depends(get_conn),
):
    type_filter: list[str] = []
    if types is not None and types.strip():
        for raw in types.split(","):
            t = raw.strip().lower()
            if not t:
                continue
            if t not in ENTITY_TYPES:
                raise validation_error("types: допустимо " + ", ".join(ENTITY_TYPES))
            if t not in type_filter:
                type_filter.append(t)
    params: list = [cursor]
    clause = " WHERE seq > ?"
    if type_filter:
        clause += " AND type IN (" + ",".join("?" for _ in type_filter) + ")"
        params.extend(type_filter)
    rows = conn.execute(
        f"SELECT * FROM sync_entities{clause} ORDER BY seq ASC LIMIT ?", params + [limit + 1]
    ).fetchall()
    has_more = len(rows) > limit
    page = rows[:limit]
    changes = [
        {
            "type": r["type"],
            "id": r["id"],
            "updated_at": r["updated_at"],
            "deleted": bool(r["deleted"]),
            "version": int(r["version"]),
            "payload": _entity_payload(r["payload"]),
        }
        for r in page
    ]
    out_cursor = int(page[-1]["seq"]) if page else _current_seq(conn)
    now_iso = iso_dt(clock.now())
    _meta_set(conn, "last_pull", now_iso)
    return {
        "cursor": out_cursor,
        "has_more": has_more,
        "server_time": now_iso,
        "changes": changes,
    }


@router.get("/conflicts")
def sync_conflicts(limit: int = Query(50, ge=1, le=1000), conn=Depends(get_conn)):
    total = conn.execute("SELECT COUNT(*) AS n FROM sync_conflicts").fetchone()["n"]
    rows = conn.execute("SELECT * FROM sync_conflicts ORDER BY id DESC LIMIT ?", (limit,)).fetchall()
    items = [
        {
            "id": r["id"],
            "type": r["type"],
            "entity_id": r["entity_id"],
            "incoming_updated_at": r["incoming_updated_at"],
            "stored_updated_at": r["stored_updated_at"],
            "incoming_version": r["incoming_version"],
            "stored_version": r["stored_version"],
            "resolution": r["resolution"],
            "at": r["at"],
        }
        for r in rows
    ]
    return {"items": items, "total": total}


@router.get("/status")
def sync_status(conn=Depends(get_conn)):
    notes = conn.execute("SELECT COUNT(*) AS n FROM notes WHERE kind = 'note'").fetchone()["n"]
    journal = conn.execute("SELECT COUNT(*) AS n FROM notes WHERE kind = 'journal'").fetchone()["n"]
    last = conn.execute("SELECT MAX(updated_at) AS m FROM notes").fetchone()["m"]
    entities = {t: 0 for t in ENTITY_TYPES}
    for r in conn.execute("SELECT type, COUNT(*) AS n FROM sync_entities WHERE deleted = 0 GROUP BY type"):
        if r["type"] in entities:
            entities[r["type"]] = int(r["n"])
    conflicts = conn.execute("SELECT COUNT(*) AS n FROM sync_conflicts").fetchone()["n"]
    return {
        "notes": notes,
        "journal": journal,
        "last_sync": last,
        "server_time": iso_dt(clock.now()),
        "cursor": _current_seq(conn),
        "entities": entities,
        "conflicts": int(conflicts),
        "last_push": _meta_get(conn, "last_push"),
        "last_pull": _meta_get(conn, "last_pull"),
    }
