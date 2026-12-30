"""Раздел «Документы»: список, поиск, создание txt/pdf, скачивание, Telegram (всегда отказ)."""

import os
import sqlite3
from pathlib import Path

from fastapi import APIRouter, Depends
from fastapi.responses import Response
from pydantic import BaseModel, field_validator

from . import clock
from .deps import get_conn
from .errors import ApiError, not_configured, not_found, validation_error

router = APIRouter(prefix="/documents", tags=["documents"])

TELEGRAM_ERROR_CODE = "telegram_not_connected"
TELEGRAM_ERROR_MESSAGE = "Telegram не подключён: TDLib отложен (ADR-036)"

_FONT_CANDIDATES = [
    r"C:\Windows\Fonts\arial.ttf",
    r"C:\Windows\Fonts\DejaVuSans.ttf",
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
    "/Library/Fonts/Arial.ttf",
]


def find_pdf_font() -> str | None:
    env = os.environ.get("JARVIS_PDF_FONT", "").strip()
    candidates = ([env] if env else []) + _FONT_CANDIDATES
    for path in candidates:
        if path and Path(path).exists():
            return path
    return None


def render_pdf(title: str, text: str) -> bytes:
    """Генерирует PDF из заголовка и текста. Кириллица — через TrueType-шрифт."""
    try:
        from fpdf import FPDF
    except ImportError:
        raise not_configured("Генерация PDF недоступна: не установлен пакет fpdf2")
    pdf = FPDF(format="A4")
    pdf.set_auto_page_break(True, margin=15)
    pdf.set_margins(15, 15, 15)
    pdf.add_page()
    def write_line(value: str, height: float) -> None:
        if value.strip() == "":
            pdf.ln(height)
        else:
            pdf.multi_cell(0, height, value, new_x="LMARGIN", new_y="NEXT")

    font = find_pdf_font()
    if font:
        pdf.add_font("JarvisDoc", "", font)
        pdf.set_font("JarvisDoc", size=14)
        write_line(title, 8)
        pdf.ln(4)
        pdf.set_font("JarvisDoc", size=11)
        for line in (text or "").split("\n"):
            write_line(line, 6)
    else:
        # Без TTF-шрифта — встроенный Helvetica (только латиница).
        safe = lambda s: s.encode("latin-1", "replace").decode("latin-1")
        pdf.set_font("Helvetica", size=14)
        write_line(safe(title), 8)
        pdf.ln(4)
        pdf.set_font("Helvetica", size=11)
        for line in (text or "").split("\n"):
            write_line(safe(line), 6)
    data = pdf.output()
    return bytes(data)


def doc_item(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "title": row["title"],
        "format": row["format"],
        "size": int(row["size"]),
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
    }


def doc_full(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "title": row["title"],
        "format": row["format"],
        "text": row["text"],
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
    }


class DocumentIn(BaseModel):
    title: str
    text: str = ""
    format: str = "txt"

    @field_validator("title")
    @classmethod
    def _v_title(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("заголовок не может быть пустым")
        return v

    @field_validator("format")
    @classmethod
    def _v_format(cls, v):
        f = (v or "txt").strip().lower()
        if f not in ("txt", "pdf"):
            raise ValueError("формат: допустимо txt или pdf")
        return f


@router.get("")
def list_documents(query: str | None = None, conn=Depends(get_conn)):
    rows = conn.execute("SELECT * FROM documents ORDER BY updated_at DESC, id DESC").fetchall()
    q = (query or "").strip().lower()
    items = []
    for r in rows:
        if q and q not in f"{r['title']}\n{r['text']}".lower():
            continue
        items.append(doc_item(r))
    return {"items": items}


@router.get("/{doc_id}")
def get_document(doc_id: int, conn=Depends(get_conn)):
    row = conn.execute("SELECT * FROM documents WHERE id = ?", (doc_id,)).fetchone()
    if row is None:
        raise not_found("Документ не найден")
    return doc_full(row)


@router.post("")
def create_document(body: DocumentIn, conn=Depends(get_conn)):
    now_iso = clock.now().strftime("%Y-%m-%dT%H:%M:%S")
    if body.format == "pdf":
        size = len(render_pdf(body.title, body.text))
    else:
        size = len((body.text or "").encode("utf-8"))
    cur = conn.execute(
        "INSERT INTO documents (title, format, text, size, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
        (body.title, body.format, body.text or "", size, now_iso, now_iso),
    )
    row = conn.execute("SELECT * FROM documents WHERE id = ?", (cur.lastrowid,)).fetchone()
    return doc_item(row)


@router.get("/{doc_id}/download")
def download_document(doc_id: int, conn=Depends(get_conn)):
    row = conn.execute("SELECT * FROM documents WHERE id = ?", (doc_id,)).fetchone()
    if row is None:
        raise not_found("Документ не найден")
    if row["format"] == "pdf":
        data = render_pdf(row["title"], row["text"])
        filename = f"document-{doc_id}.pdf"
        media_type = "application/pdf"
    else:
        data = (row["text"] or "").encode("utf-8")
        filename = f"document-{doc_id}.txt"
        media_type = "text/plain; charset=utf-8"
    headers = {"Content-Disposition": f'attachment; filename="{filename}"'}
    return Response(content=data, media_type=media_type, headers=headers)


@router.post("/{doc_id}/send-telegram")
def send_document_telegram(doc_id: int):
    # Telegram не подключён (ADR-036) — честный отказ всегда, даже для несуществующего документа.
    raise ApiError(503, TELEGRAM_ERROR_CODE, TELEGRAM_ERROR_MESSAGE)
