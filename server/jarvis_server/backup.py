"""Резервные копии: ZIP с manifest.json и sha256, проверка целостности, шифрование при JARVIS_BACKUP_KEY.

Формат архива:
  * без ключа — обычный ZIP: файлы данных «<таблица>.json» и manifest.json
    с перечнем файлов (name, sha256, size);
  * с ключом (JARVIS_BACKUP_KEY) — внешний ZIP с manifest.json и payload.bin;
    payload.bin — внутренний ZIP, зашифрованный AES-256-GCM.

Версии зашифрованного формата (блок 19):
  * version 3 (новые копии) — ключ AES-256 выводится из JARVIS_BACKUP_KEY
    через PBKDF2-HMAC-SHA256 со случайной солью (16 байт) и числом итераций
    KDF_ITERATIONS; параметры лежат в manifest.json (kdf, kdf_iterations,
    salt). HMAC-SHA256 считается производным ключом. Один и тот же пароль
    даёт разные ключи на разных копиях, подбор пароля стоит итераций.
  * version 2 — ключ выводился одним SHA-256 с доменным разделением; HMAC —
    от исходного ключа. Читается, но больше не пишется.
  * version 1 (cipher «xor-sha256-keystream») — читается только для распаковки.
"""

import base64
import hashlib
import hmac
import io
import json
import os
import sqlite3
import zipfile
from pathlib import Path

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC
from fastapi import APIRouter, Depends, Request
from fastapi.responses import Response

from . import clock
from .deps import get_conn, get_settings
from .errors import not_configured, not_found, validation_error
from .schema import DATA_TABLES
from .utils import iso_dt

router = APIRouter(prefix="/backup", tags=["backup"])

FORMAT_VERSION = 3
PREVIOUS_FORMAT_VERSION = 2
LEGACY_FORMAT_VERSION = 1
CIPHER_AES_GCM = "aes-256-gcm"
CIPHER_LEGACY_XOR = "xor-sha256-keystream"
NONCE_SIZE = 12
SALT_SIZE = 16
KDF_PBKDF2 = "pbkdf2-hmac-sha256"
KDF_ITERATIONS = 210_000
KDF_ITERATIONS_MIN = 200_000
KDF_ITERATIONS_MAX = 5_000_000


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


def _derive_gcm_key(backup_key: str) -> bytes:
    """32-байтовый ключ AES-256 из JARVIS_BACKUP_KEY (доменное разделение от HMAC)."""
    return hashlib.sha256(b"jarvis-backup:v2:aes-256-gcm:" + backup_key.encode("utf-8")).digest()


def _gcm_aad(nonce: bytes) -> bytes:
    return b"jarvis-backup:v2:aes-256-gcm:" + nonce


def _derive_key_v3(backup_key: str, salt: bytes, iterations: int) -> bytes:
    """32-байтовый ключ из пароля: PBKDF2-HMAC-SHA256 с солью (блок 19)."""
    kdf = PBKDF2HMAC(
        algorithm=hashes.SHA256(),
        length=32,
        salt=salt,
        iterations=iterations,
    )
    return kdf.derive(backup_key.encode("utf-8"))


def _gcm_aad_v3(nonce: bytes) -> bytes:
    return b"jarvis-backup:v3:aes-256-gcm:" + nonce


def _encrypt_payload_v3(inner: bytes, backup_key: str) -> tuple[bytes, bytes, bytes, bytes]:
    """Шифрует внутренний ZIP как AES-256-GCM. Возвращает (payload, nonce, salt, key)."""
    salt = os.urandom(SALT_SIZE)
    nonce = os.urandom(NONCE_SIZE)
    key = _derive_key_v3(backup_key, salt, KDF_ITERATIONS)
    payload = AESGCM(key).encrypt(nonce, inner, _gcm_aad_v3(nonce))
    return payload, nonce, salt, key


def _decode_salt(value) -> bytes | None:
    if not isinstance(value, str) or not value:
        return None
    try:
        salt = base64.b64decode(value.encode("ascii"), validate=True)
    except (ValueError, UnicodeEncodeError):
        return None
    return salt if len(salt) == SALT_SIZE else None


def _kdf_params(manifest: dict) -> tuple[bytes, int] | None:
    """Соль и число итераций PBKDF2 из manifest.json; None — параметры неверные."""
    if manifest.get("kdf") != KDF_PBKDF2:
        return None
    iterations = manifest.get("kdf_iterations")
    if not isinstance(iterations, int) or isinstance(iterations, bool):
        return None
    if not (KDF_ITERATIONS_MIN <= iterations <= KDF_ITERATIONS_MAX):
        return None
    salt = _decode_salt(manifest.get("salt"))
    if salt is None:
        return None
    return salt, iterations


def _format_version(manifest: dict) -> int | None:
    version = manifest.get("version", LEGACY_FORMAT_VERSION)
    if not isinstance(version, int) or isinstance(version, bool):
        return None
    return version


def _decode_nonce(value) -> bytes | None:
    if not isinstance(value, str) or not value:
        return None
    try:
        nonce = base64.b64decode(value.encode("ascii"), validate=True)
    except (ValueError, UnicodeEncodeError):
        return None
    return nonce if len(nonce) == NONCE_SIZE else None


def _hmac_input(payload: bytes, nonce: bytes | None) -> bytes:
    return payload if nonce is None else nonce + payload


def _decrypt_payload(
    payload: bytes, manifest: dict, backup_key: str, derived: bytes | None = None
) -> tuple[bytes | None, list[str]]:
    """Расшифровывает payload.bin по версии/шифру из manifest.json. Возвращает (байты | None, расхождения)."""
    version = _format_version(manifest)
    cipher = manifest.get("cipher")
    if version is None:
        return None, [f"неизвестная версия архива: {manifest.get('version')!r}"]
    if version >= FORMAT_VERSION:
        if cipher != CIPHER_AES_GCM:
            return None, [f"неизвестный шифр архива: {cipher!r}"]
        nonce = _decode_nonce(manifest.get("nonce"))
        if nonce is None:
            return None, ["в manifest.json неверный nonce"]
        params = _kdf_params(manifest)
        if params is None:
            return None, ["в manifest.json неверные параметры KDF"]
        salt, iterations = params
        key_v3 = derived if derived is not None else _derive_key_v3(backup_key, salt, iterations)
        try:
            plain = AESGCM(key_v3).decrypt(nonce, payload, _gcm_aad_v3(nonce))
        except InvalidTag:
            return None, ["payload.bin: тег AES-GCM не совпадает (архив повреждён или подменён)"]
        return plain, []
    if version == PREVIOUS_FORMAT_VERSION or cipher == CIPHER_AES_GCM:
        if cipher != CIPHER_AES_GCM:
            return None, [f"неизвестный шифр архива: {cipher!r}"]
        nonce = _decode_nonce(manifest.get("nonce"))
        if nonce is None:
            return None, ["в manifest.json неверный nonce"]
        try:
            plain = AESGCM(_derive_gcm_key(backup_key)).decrypt(nonce, payload, _gcm_aad(nonce))
        except InvalidTag:
            return None, ["payload.bin: тег AES-GCM не совпадает (архив повреждён или подменён)"]
        return plain, []
    if version == LEGACY_FORMAT_VERSION and cipher in (None, CIPHER_LEGACY_XOR):
        return _xor_bytes(payload, backup_key), []
    return None, [f"неизвестная версия или шифр архива: version={version!r}, cipher={cipher!r}"]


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
        payload, nonce, salt, derived = _encrypt_payload_v3(inner, backup_key)
        hmac_hex = hmac.new(
            derived, _hmac_input(payload, nonce), hashlib.sha256
        ).hexdigest()
        outer_manifest = {
            "version": FORMAT_VERSION,
            "created_at": created_at,
            "encrypted": True,
            "cipher": CIPHER_AES_GCM,
            "kdf": KDF_PBKDF2,
            "kdf_iterations": KDF_ITERATIONS,
            "salt": base64.b64encode(salt).decode("ascii"),
            "nonce": base64.b64encode(nonce).decode("ascii"),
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
            version = _format_version(manifest)
            if version is None:
                return None, [f"неизвестная версия архива: {manifest.get('version')!r}"], 0, False
            cipher = manifest.get("cipher")
            nonce_for_hmac: bytes | None = None
            hmac_key = key.encode("utf-8")
            if version >= FORMAT_VERSION:
                params = _kdf_params(manifest)
                if params is None:
                    return None, ["в manifest.json неверные параметры KDF"], 0, False
                nonce_for_hmac = _decode_nonce(manifest.get("nonce"))
                if nonce_for_hmac is None:
                    return None, ["в manifest.json неверный nonce"], 0, False
                salt, iterations = params
                hmac_key = _derive_key_v3(key, salt, iterations)
            elif cipher == CIPHER_AES_GCM or version == PREVIOUS_FORMAT_VERSION:
                nonce_for_hmac = _decode_nonce(manifest.get("nonce"))
                if nonce_for_hmac is None:
                    return None, ["в manifest.json неверный nonce"], 0, False
            expected_hmac = str(manifest.get("hmac") or "")
            actual_hmac = hmac.new(
                hmac_key, _hmac_input(payload, nonce_for_hmac), hashlib.sha256
            ).hexdigest()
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
            derived_v3 = hmac_key if version >= FORMAT_VERSION else None
            inner_bytes, decrypt_mismatches = _decrypt_payload(payload, manifest, key, derived_v3)
            if inner_bytes is None:
                return None, decrypt_mismatches, 0, False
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
