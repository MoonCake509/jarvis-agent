"""Резервные копии: ZIP с manifest.json и sha256, проверка целостности, шифрование при JARVIS_BACKUP_KEY.

Формат архива:
  * без ключа — обычный ZIP: файлы данных «<таблица>.json» и manifest.json
    с перечнем файлов (name, sha256, size);
  * с ключом (JARVIS_BACKUP_KEY) — внешний ZIP с manifest.json и payload.bin;
    payload.bin — внутренний ZIP, зашифрованный поточным XOR-ключом
    (блоки keystream = SHA-256(ключ || номер блока)), в manifest.json лежит
    HMAC-SHA256(ключ, payload.bin) и sha256(payload.bin). Внутри — тот же
    внутренний ZIP с manifest.json и файлами данных.
"""

import hashlib
import hmac
import io
import json
import sqlite3
import zipfile
from pathlib import Path

from fastapi import APIRouter, Depends, Request
from fastapi.responses import Response

from . import clock
from .deps import get_conn, get_settings
from .errors import not_configured, not_found, validation_error
from .schema import DATA_TABLES
from .utils import iso_dt

router = APIRouter(prefix="/backup", tags=["backup"])


def _xor_bytes(data: bytes, key: str) -> bytes:
    if not data:
        return b""
    kb = key.encode("utf-8")
    ks = bytearray()
    counter = 0
    while len(ks) < len(data):
        ks.extend(hashlib.sha256(kb + counter.to_bytes(8, "big")).digest())
        counter += 1
    ks = bytes(ks[: len(data)])
    return (int.from_bytes(data, "big") ^ int.from_bytes(ks, "big")).to_bytes(len(data), "big")


def _build_inner_zip(files: dict[str, bytes], created_at: str, encrypted: bool) -> bytes:
    manifest = {
        "version": 1,
        "created_at": created_at,
        "encrypted": encrypted,
        "files": [
            {"name": n, "sha256": hashlib.sha256(b).hexdigest(), "size": len(b)}
            for n, b in sorted(files.items())
        ],
    }
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        for n, b in sorted(files.items()):
            zf.writestr(n, b)
        zf.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=1))
    return buf.getvalue()


def collect_files(conn: sqlite3.Connection) -> dict[str, bytes]:
    files: dict[str, bytes] = {}
    for table in DATA_TABLES:
        rows = [dict(r) for r in conn.execute(f"SELECT * FROM {table} ORDER BY 1")]
        payload = {"table": table, "rows": rows}
        files[f"{table}.json"] = json.dumps(payload, ensure_ascii=False, indent=1).encode("utf-8")
    return files


def build_archive(conn: sqlite3.Connection, backup_key: str | None) -> tuple[bytes, int, bool]:
    created_at = iso_dt(clock.now())
    files = collect_files(conn)
    inner = _build_inner_zip(files, created_at, encrypted=bool(backup_key))
    if backup_key:
        payload = _xor_bytes(inner, backup_key)
        hmac_hex = hmac.new(backup_key.encode("utf-8"), payload, hashlib.sha256).hexdigest()
        outer_manifest = {
            "version": 1,
            "created_at": created_at,
            "encrypted": True,
            "cipher": "xor-sha256-keystream",
            "hmac": hmac_hex,
            "files": [
                {
                    "name": "payload.bin",
                    "sha256": hashlib.sha256(payload).hexdigest(),
                    "size": len(payload),
                }
            ],
        }
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
            zf.writestr("payload.bin", payload)
            zf.writestr("manifest.json", json.dumps(outer_manifest, ensure_ascii=False, indent=1))
        archive = buf.getvalue()
    else:
        archive = inner
    return archive, len(files), bool(backup_key)


def _extract(archive: bytes, key: str | None):
    """Возвращает (файлы | None, расхождения, число файлов, нужен_ли_ключ)."""
    try:
        outer = zipfile.ZipFile(io.BytesIO(archive))
    except zipfile.BadZipFile:
        return None, ["некорректный ZIP-архив"], 0, False
    with outer:
        names = outer.namelist()
        if "manifest.json" not in names:
            return None, ["в архиве нет manifest.json"], 0, False
        try:
            manifest = json.loads(outer.read("manifest.json").decode("utf-8"))
        except (ValueError, UnicodeDecodeError, KeyError):
            return None, ["manifest.json не читается"], 0, False
        if not isinstance(manifest, dict):
            return None, ["manifest.json имеет неверный формат"], 0, False
        inner_bytes = archive
        if manifest.get("encrypted"):
            if not key:
                return None, ["архив зашифрован, но JARVIS_BACKUP_KEY не задан"], 0, True
            if "payload.bin" not in names:
                return None, ["в зашифрованном архиве нет payload.bin"], 0, False
            payload = outer.read("payload.bin")
            expected_hmac = str(manifest.get("hmac") or "")
            actual_hmac = hmac.new(key.encode("utf-8"), payload, hashlib.sha256).hexdigest()
            if not hmac.compare_digest(expected_hmac, actual_hmac):
                return None, ["подпись HMAC не совпадает"], 0, False
            mismatches = []
            files_meta = manifest.get("files")
            if isinstance(files_meta, list):
                for f in files_meta:
                    if isinstance(f, dict) and f.get("name") == "payload.bin":
                        if hashlib.sha256(payload).hexdigest() != f.get("sha256"):
                            mismatches.append("payload.bin: sha256 не совпадает")
            if mismatches:
                return None, mismatches, 0, False
            inner_bytes = _xor_bytes(payload, key)
    try:
        inner = zipfile.ZipFile(io.BytesIO(inner_bytes))
    except zipfile.BadZipFile:
        return None, ["внутренний архив повреждён"], 0, False
    with inner:
        inames = inner.namelist()
        if "manifest.json" not in inames:
            return None, ["во внутреннем архиве нет manifest.json"], 0, False
        try:
            imanifest = json.loads(inner.read("manifest.json").decode("utf-8"))
            entries = imanifest.get("files")
            if not isinstance(entries, list):
                raise ValueError
        except (ValueError, UnicodeDecodeError, AttributeError, KeyError):
            return None, ["manifest.json не читается"], 0, False
        declared: dict[str, dict] = {}
        mismatches: list[str] = []
        for e in entries:
            if not isinstance(e, dict) or not isinstance(e.get("name"), str):
                mismatches.append("некорректная запись в manifest.json")
                continue
            declared[e["name"]] = e
        files_count = len(declared)
        for name, e in declared.items():
            if "/" in name or "\\" in name or ".." in name or name in ("", "manifest.json"):
                mismatches.append(f"недопустимое имя файла: {name}")
                continue
            try:
                data = inner.read(name)
            except KeyError:
                mismatches.append(f"{name}: файл отсутствует в архиве")
                continue
            if hashlib.sha256(data).hexdigest() != e.get("sha256"):
                mismatches.append(f"{name}: sha256 не совпадает")
            size = e.get("size")
            if size is not None and int(size) != len(data):
                mismatches.append(f"{name}: размер не совпадает")
        for n in inames:
            if n != "manifest.json" and n not in declared:
                mismatches.append(f"лишний файл в архиве: {n}")
        if mismatches:
            return None, mismatches, files_count, False
        files = {name: inner.read(name) for name in declared}
    return files, [], files_count, False


def export_backup(conn: sqlite3.Connection, settings) -> dict:
    archive, files_count, encrypted = build_archive(conn, settings.backup_key)
    created_at = iso_dt(clock.now())
    digest = hashlib.sha256(archive).hexdigest()
    cur = conn.execute(
        "INSERT INTO backups (created_at, size, sha256, files, encrypted, path) VALUES (?, ?, ?, ?, ?, '')",
        (created_at, len(archive), digest, files_count, 1 if encrypted else 0),
    )
    bid = int(cur.lastrowid)
    settings.backups_dir.mkdir(parents=True, exist_ok=True)
    path = settings.backups_dir / f"backup-{bid}.zip"
    path.write_bytes(archive)
    conn.execute("UPDATE backups SET path = ? WHERE id = ?", (str(path), bid))
    return {
        "id": bid,
        "created_at": created_at,
        "size": len(archive),
        "sha256": digest,
        "files": files_count,
        "encrypted": encrypted,
    }


def _backup_path(settings, row: sqlite3.Row) -> Path:
    if row["path"]:
        return Path(row["path"])
    return settings.backups_dir / f"backup-{row['id']}.zip"


def restore_archive(conn: sqlite3.Connection, settings, archive: bytes) -> dict:
    files, mismatches, files_count, need_key = _extract(archive, settings.backup_key)
    if need_key:
        raise not_configured("Архив зашифрован: задайте JARVIS_BACKUP_KEY с тем же ключом")
    if files is None or mismatches:
        raise validation_error("Целостность архива нарушена: " + "; ".join(mismatches[:5]))
    restored = 0
    for table in DATA_TABLES:
        fname = f"{table}.json"
        if fname not in files:
            continue
        try:
            payload = json.loads(files[fname].decode("utf-8"))
            rows = payload.get("rows")
            if not isinstance(rows, list):
                raise ValueError
        except (ValueError, UnicodeDecodeError, AttributeError):
            raise validation_error(f"Файл {fname} повреждён: ожидается JSON со списком строк")
        cols = [r["name"] for r in conn.execute(f"PRAGMA table_info({table})")]
        conn.execute(f"DELETE FROM {table}")
        for row in rows:
            if not isinstance(row, dict):
                continue
            use = [c for c in cols if c in row]
            if not use:
                continue
            placeholders = ",".join("?" for _ in use)
            conn.execute(
                f"INSERT INTO {table} ({','.join(use)}) VALUES ({placeholders})",
                [row[c] for c in use],
            )
            restored += 1
    conn.execute("INSERT OR IGNORE INTO profile (id) VALUES (1)")
    return {"restored": restored, "verified": True, "files": files_count}


def verify_backup(conn: sqlite3.Connection, settings, backup_id: int) -> dict:
    row = conn.execute("SELECT * FROM backups WHERE id = ?", (backup_id,)).fetchone()
    if row is None:
        raise not_found("Резервная копия не найдена")
    path = _backup_path(settings, row)
    if not path.exists():
        raise not_found("Файл резервной копии не найден на диске")
    archive = path.read_bytes()
    mismatches: list[str] = []
    if hashlib.sha256(archive).hexdigest() != row["sha256"]:
        mismatches.append("sha256 файла архива не совпадает с записью в базе")
    files, inner_mismatches, files_count, _need_key = _extract(archive, settings.backup_key)
    mismatches.extend(inner_mismatches)
    return {"ok": files is not None and not mismatches, "files": files_count, "mismatches": mismatches}


@router.post("/export")
def backup_export(conn=Depends(get_conn), settings=Depends(get_settings)):
    return export_backup(conn, settings)


@router.get("/export/{backup_id}")
def backup_download(backup_id: int, conn=Depends(get_conn), settings=Depends(get_settings)):
    row = conn.execute("SELECT * FROM backups WHERE id = ?", (backup_id,)).fetchone()
    if row is None:
        raise not_found("Резервная копия не найдена")
    path = _backup_path(settings, row)
    if not path.exists():
        raise not_found("Файл резервной копии не найден на диске")
    data = path.read_bytes()
    headers = {"Content-Disposition": f'attachment; filename="jarvis-backup-{backup_id}.zip"'}
    return Response(content=data, media_type="application/zip", headers=headers)


@router.post("/import")
async def backup_import(request: Request, conn=Depends(get_conn), settings=Depends(get_settings)):
    body = await request.body()
    if not body:
        raise validation_error("Пустое тело запроса: ожидается ZIP-архив")
    return restore_archive(conn, settings, body)


@router.get("/verify/{backup_id}")
def backup_verify(backup_id: int, conn=Depends(get_conn), settings=Depends(get_settings)):
    return verify_backup(conn, settings, backup_id)
