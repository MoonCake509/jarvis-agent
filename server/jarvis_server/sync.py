"""Синхронизация заметок и журнала."""

import sqlite3

from fastapi import APIRouter, Depends
from pydantic import BaseModel, field_validator

from . import clock
from .deps import get_conn
from .errors import validation_error
from .utils import iso_dt, parse_dt

router = APIRouter(prefix="/sync", tags=["sync"])

NOTE_KINDS = ("note", "journal")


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


@router.get("/status")
def sync_status(conn=Depends(get_conn)):
    notes = conn.execute("SELECT COUNT(*) AS n FROM notes WHERE kind = 'note'").fetchone()["n"]
    journal = conn.execute("SELECT COUNT(*) AS n FROM notes WHERE kind = 'journal'").fetchone()["n"]
    last = conn.execute("SELECT MAX(updated_at) AS m FROM notes").fetchone()["m"]
    return {
        "notes": notes,
        "journal": journal,
        "last_sync": last,
        "server_time": iso_dt(clock.now()),
    }
