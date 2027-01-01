import base64
import hashlib
import hmac
import io
import json
import os
import zipfile

from conftest import API, make_client
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC
from jarvis_server.schema import DATA_TABLES


def seed_all(client, auth):
    client.post(API + "/finance/transactions", json={"amount": -500, "category": "еда", "date": "2026-12-30", "description": "Кафе"}, headers=auth)
    client.post(API + "/finance/rules", json={"pattern": "кафе", "category": "еда", "priority": 5}, headers=auth)
    client.post(API + "/finance/subscriptions", json={"name": "Музыка", "amount": 299, "next_charge": "2027-01-01"}, headers=auth)
    client.post(API + "/finance/budget", json={"category": "еда", "limit": 10000}, headers=auth)
    client.post(API + "/finance/bills", json={"name": "Интернет", "amount": 700, "due_date": "2027-01-05"}, headers=auth)
    client.post(API + "/finance/profile", json={"salary_day": 5, "balance": 1000}, headers=auth)
    client.post(API + "/documents", json={"title": "Заметка", "text": "Текст"}, headers=auth)
    client.post(API + "/health/entries", json={"kind": "water", "value": 250, "date": "2026-12-30"}, headers=auth)
    client.post(API + "/health/appointments", json={"doctor": "Иванов", "at": "2099-01-01T10:00:00"}, headers=auth)
    client.post(API + "/health/meals", json={"name": "Борщ", "kcal": 250, "date": "2026-12-30"}, headers=auth)
    client.post(API + "/travel/flights", json={"flight": "SU 100", "from": "Москва", "to": "Сочи", "departure": "2027-01-15T09:00:00"}, headers=auth)
    client.post(API + "/tasks", json={"kind": "morning_digest", "schedule": "daily 09:00"}, headers=auth)
    client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "заметка", "updated_at": "2026-12-30T10:00:00"}]}, headers=auth)


def test_export_and_verify(client, auth):
    seed_all(client, auth)
    r = client.post(API + "/backup/export", headers=auth)
    assert r.status_code == 200, r.text
    b = r.json()
    assert b["id"] == 1
    assert b["files"] == len(DATA_TABLES)
    assert b["size"] > 0
    assert len(b["sha256"]) == 64
    assert b["encrypted"] is False
    assert b["created_at"]
    v = client.get(API + "/backup/verify/1", headers=auth).json()
    assert v == {"ok": True, "files": len(DATA_TABLES), "mismatches": []}


def test_export_archive_structure(client, auth):
    seed_all(client, auth)
    b = client.post(API + "/backup/export", headers=auth).json()
    r = client.get(API + "/backup/export/1", headers=auth)
    assert r.status_code == 200
    assert r.headers["content-type"].startswith("application/zip")
    assert len(r.content) == b["size"]
    zf = zipfile.ZipFile(io.BytesIO(r.content))
    names = set(zf.namelist())
    assert "manifest.json" in names
    manifest = json.loads(zf.read("manifest.json"))
    assert manifest["encrypted"] is False
    assert len(manifest["files"]) == len(DATA_TABLES)
    assert len(names) == len(DATA_TABLES) + 1
    import hashlib
    for entry in manifest["files"]:
        data = zf.read(entry["name"])
        assert hashlib.sha256(data).hexdigest() == entry["sha256"]
        assert len(data) == entry["size"]


def test_backup_not_found(client, auth):
    assert client.get(API + "/backup/verify/99", headers=auth).status_code == 404
    assert client.get(API + "/backup/export/99", headers=auth).status_code == 404


def test_verify_detects_tampered_file(client, auth):
    client.post(API + "/backup/export", headers=auth)
    # Находим файл архива через settings приложения: используем client.app
    settings = client.app.state.settings
    path = settings.backups_dir / "backup-1.zip"
    assert path.exists()
    raw = bytearray(path.read_bytes())
    raw[-1] = raw[-1] ^ 0xFF
    path.write_bytes(bytes(raw))
    v = client.get(API + "/backup/verify/1", headers=auth).json()
    assert v["ok"] is False
    assert v["mismatches"]


def test_roundtrip_restore(client, auth):
    seed_all(client, auth)
    client.post(API + "/backup/export", headers=auth)
    archive = client.get(API + "/backup/export/1", headers=auth).content
    # Удаляем данные
    client.delete(API + "/tasks/1", headers=auth)
    client.delete(API + "/finance/rules/1", headers=auth)
    client.post(API + "/finance/profile", json={"salary_day": 25, "balance": 0}, headers=auth)
    # Восстанавливаем
    r = client.post(API + "/backup/import", content=archive, headers={**auth, "Content-Type": "application/zip"})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["verified"] is True
    assert body["files"] == len(DATA_TABLES)
    assert body["restored"] >= 13
    assert len(client.get(API + "/tasks", headers=auth).json()["items"]) == 1
    assert len(client.get(API + "/finance/rules", headers=auth).json()["items"]) == 1
    assert client.get(API + "/finance/profile", headers=auth).json()["salary_day"] == 5
    txs = client.get(API + "/finance/transactions", headers=auth).json()["items"]
    assert len(txs) == 1
    assert txs[0]["amount"] == -500.0
    docs = client.get(API + "/documents", headers=auth).json()["items"]
    assert len(docs) == 1
    assert client.get(API + "/documents/1", headers=auth).json()["text"] == "Текст"
    notes = client.get(API + "/sync/notes", headers=auth).json()["items"]
    assert len(notes) == 1
    assert client.get(API + "/travel/flights/1", headers=auth).json()["flight"] == "SU 100"
    # После восстановления можно добавлять новые записи
    r = client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда", "date": "2026-12-31"}, headers=auth)
    assert r.status_code == 200
    assert r.json()["id"] == 2


def test_import_invalid(client, auth):
    assert client.post(API + "/backup/import", content=b"", headers=auth).status_code == 422
    assert client.post(API + "/backup/import", content=b"not a zip", headers=auth).status_code == 422
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr("foo.txt", "hello")
    r = client.post(API + "/backup/import", content=buf.getvalue(), headers=auth)
    assert r.status_code == 422
    assert "manifest.json" in r.json()["error"]["message"]


def test_import_detects_corrupted_entry(client, auth):
    client.post(API + "/backup/export", headers=auth)
    archive = client.get(API + "/backup/export/1", headers=auth).content
    # Подменяем содержимое одного файла внутри архива, manifest не трогаем
    src = zipfile.ZipFile(io.BytesIO(archive))
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as dst:
        for name in src.namelist():
            data = src.read(name)
            if name == "transactions.json":
                data = data.replace(b"rows", b"ROWS")
            dst.writestr(name, data)
    r = client.post(API + "/backup/import", content=buf.getvalue(), headers=auth)
    assert r.status_code == 422
    assert "целостность" in r.json()["error"]["message"].lower()


def test_import_detects_missing_file(client, auth):
    client.post(API + "/backup/export", headers=auth)
    archive = client.get(API + "/backup/export/1", headers=auth).content
    src = zipfile.ZipFile(io.BytesIO(archive))
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as dst:
        for name in src.namelist():
            if name == "notes.json":
                continue
            dst.writestr(name, src.read(name))
    r = client.post(API + "/backup/import", content=buf.getvalue(), headers=auth)
    assert r.status_code == 422


def test_import_detects_extra_file(client, auth):
    client.post(API + "/backup/export", headers=auth)
    archive = client.get(API + "/backup/export/1", headers=auth).content
    src = zipfile.ZipFile(io.BytesIO(archive))
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as dst:
        for name in src.namelist():
            dst.writestr(name, src.read(name))
        dst.writestr("evil.json", "{}")
    r = client.post(API + "/backup/import", content=buf.getvalue(), headers=auth)
    assert r.status_code == 422


def test_encrypted_export_and_verify(tmp_path):
    client, headers, _ = make_client(tmp_path, backup_key="top-secret-key")
    client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=headers)
    b = client.post(API + "/backup/export", headers=headers).json()
    assert b["encrypted"] is True
    archive = client.get(API + f"/backup/export/{b['id']}", headers=headers).content
    zf = zipfile.ZipFile(io.BytesIO(archive))
    names = set(zf.namelist())
    assert names == {"manifest.json", "payload.bin"}
    manifest = json.loads(zf.read("manifest.json"))
    assert manifest["encrypted"] is True
    assert len(manifest["hmac"]) == 64
    # payload.bin — не ZIP (зашифрован)
    payload = zf.read("payload.bin")
    assert not payload.startswith(b"PK")
    # Внутри нет открытого текста
    assert b"\xd0\xb5\xd0\xb4\xd0\xb0" not in payload  # "еда" в UTF-8 не видно
    v = client.get(API + f"/backup/verify/{b['id']}", headers=headers).json()
    assert v["ok"] is True
    assert v["files"] == len(DATA_TABLES)


def test_encrypted_roundtrip(tmp_path):
    client, headers, settings = make_client(tmp_path, backup_key="top-secret-key")
    client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=headers)
    b = client.post(API + "/backup/export", headers=headers).json()
    archive = client.get(API + f"/backup/export/{b['id']}", headers=headers).content
    # Меняем данные, затем восстанавливаем
    client.post(API + "/finance/transactions", json={"amount": -900, "category": "такси"}, headers=headers)
    assert client.get(API + "/finance/transactions", headers=headers).json()["total"] == 2
    r = client.post(API + "/backup/import", content=archive, headers=headers)
    assert r.status_code == 200, r.text
    assert r.json()["verified"] is True
    txs = client.get(API + "/finance/transactions", headers=headers).json()["items"]
    assert len(txs) == 1
    assert txs[0]["category"] == "еда"


def test_encrypted_import_without_key_503(tmp_path):
    client, headers, settings = make_client(tmp_path, backup_key="key-one")
    client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=headers)
    client.post(API + "/backup/export", headers=headers)
    archive = client.get(API + "/backup/export/1", headers=headers).content
    # Новый сервер без ключа
    client2, headers2, _ = make_client(tmp_path / "other", backup_key=None)
    r = client2.post(API + "/backup/import", content=archive, headers=headers2)
    assert r.status_code == 503
    assert r.json()["error"]["code"] == "not_configured"


def test_encrypted_import_wrong_key_422(tmp_path):
    client, headers, settings = make_client(tmp_path, backup_key="key-one")
    client.post(API + "/backup/export", headers=headers)
    archive = client.get(API + "/backup/export/1", headers=headers).content
    client2, headers2, _ = make_client(tmp_path / "other", backup_key="key-two")
    r = client2.post(API + "/backup/import", content=archive, headers=headers2)
    assert r.status_code == 422
    assert "HMAC" in r.json()["error"]["message"]


def test_verify_with_wrong_key_reports_mismatch(tmp_path):
    client, headers, settings = make_client(tmp_path, backup_key="key-one")
    client.post(API + "/backup/export", headers=headers)
    settings.backup_key = "key-two"
    v = client.get(API + "/backup/verify/1", headers=headers).json()
    assert v["ok"] is False
    assert any("HMAC" in m for m in v["mismatches"])


def test_verify_missing_file_on_disk(client, auth):
    client.post(API + "/backup/export", headers=auth)
    path = client.app.state.settings.backups_dir / "backup-1.zip"
    path.unlink()
    assert client.get(API + "/backup/verify/1", headers=auth).status_code == 404
    assert client.get(API + "/backup/export/1", headers=auth).status_code == 404


def _xor_bytes(data, key):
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


def _legacy_v1_archive(inner_zip, key):
    payload = _xor_bytes(inner_zip, key)
    hmac_hex = hmac.new(key.encode("utf-8"), payload, hashlib.sha256).hexdigest()
    manifest = {
        "version": 1,
        "created_at": "2026-12-30T10:00:00",
        "encrypted": True,
        "cipher": "xor-sha256-keystream",
        "hmac": hmac_hex,
        "files": [
            {"name": "payload.bin", "sha256": hashlib.sha256(payload).hexdigest(), "size": len(payload)}
        ],
    }
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("payload.bin", payload)
        zf.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=1))
    return buf.getvalue()


def _derive_v3(key, salt, iterations):
    kdf = PBKDF2HMAC(algorithm=hashes.SHA256(), length=32, salt=salt, iterations=iterations)
    return kdf.derive(key.encode("utf-8"))


def _legacy_v2_archive(inner_zip, key):
    """Копия в формате 2: ключ — один SHA-256, HMAC — от исходного ключа."""
    nonce = os.urandom(12)
    aes_key = hashlib.sha256(b"jarvis-backup:v2:aes-256-gcm:" + key.encode("utf-8")).digest()
    payload = AESGCM(aes_key).encrypt(nonce, inner_zip, b"jarvis-backup:v2:aes-256-gcm:" + nonce)
    manifest = {
        "version": 2,
        "created_at": "2026-12-30T10:00:00",
        "encrypted": True,
        "cipher": "aes-256-gcm",
        "nonce": base64.b64encode(nonce).decode("ascii"),
        "hmac": hmac.new(key.encode("utf-8"), nonce + payload, hashlib.sha256).hexdigest(),
        "files": [
            {"name": "payload.bin", "sha256": hashlib.sha256(payload).hexdigest(), "size": len(payload)}
        ],
    }
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("payload.bin", payload)
        zf.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=1))
    return buf.getvalue()


def _tamper_payload(archive, key, tamper):
    src = zipfile.ZipFile(io.BytesIO(archive))
    manifest = json.loads(src.read("manifest.json"))
    payload = tamper(src.read("payload.bin"))
    nonce = base64.b64decode(manifest["nonce"])
    if manifest.get("version", 1) >= 3:
        hmac_key = _derive_v3(key, base64.b64decode(manifest["salt"]), manifest["kdf_iterations"])
    else:
        hmac_key = key.encode("utf-8")
    manifest["hmac"] = hmac.new(hmac_key, nonce + payload, hashlib.sha256).hexdigest()
    manifest["files"][0]["sha256"] = hashlib.sha256(payload).hexdigest()
    manifest["files"][0]["size"] = len(payload)
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as dst:
        dst.writestr("payload.bin", payload)
        dst.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False, indent=1))
    return buf.getvalue()


def test_encrypted_archive_declares_pbkdf2_v3(tmp_path):
    client, headers, _ = make_client(tmp_path, backup_key="top-secret-key")
    client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=headers)
    b = client.post(API + "/backup/export", headers=headers).json()
    archive = client.get(API + f"/backup/export/{b['id']}", headers=headers).content
    zf = zipfile.ZipFile(io.BytesIO(archive))
    manifest = json.loads(zf.read("manifest.json"))
    assert manifest["version"] == 3
    assert manifest["cipher"] == "aes-256-gcm"
    assert manifest["kdf"] == "pbkdf2-hmac-sha256"
    assert manifest["kdf_iterations"] >= 200_000
    assert len(base64.b64decode(manifest["salt"])) == 16
    assert len(base64.b64decode(manifest["nonce"])) == 12
    assert len(manifest["hmac"]) == 64


def test_same_password_gives_different_keys(tmp_path):
    """Один пароль — разные ключи: соль случайна на каждую копию."""
    key = "top-secret-key"
    client, headers, _ = make_client(tmp_path, backup_key=key)
    client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=headers)
    client.post(API + "/backup/export", headers=headers)
    client.post(API + "/backup/export", headers=headers)
    m1 = json.loads(zipfile.ZipFile(io.BytesIO(client.get(API + "/backup/export/1", headers=headers).content)).read("manifest.json"))
    m2 = json.loads(zipfile.ZipFile(io.BytesIO(client.get(API + "/backup/export/2", headers=headers).content)).read("manifest.json"))
    assert m1["salt"] != m2["salt"]
    k1 = _derive_v3(key, base64.b64decode(m1["salt"]), m1["kdf_iterations"])
    k2 = _derive_v3(key, base64.b64decode(m2["salt"]), m2["kdf_iterations"])
    assert k1 != k2
    assert len(k1) == 32
    assert m1["kdf_iterations"] >= 200_000


def test_reads_legacy_v2_archive(tmp_path):
    key = "legacy-v2-key"
    plain_client, plain_headers, _ = make_client(tmp_path / "plain", backup_key=None)
    plain_client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=plain_headers)
    plain_client.post(API + "/backup/export", headers=plain_headers)
    inner = plain_client.get(API + "/backup/export/1", headers=plain_headers).content
    legacy = _legacy_v2_archive(inner, key)
    client, headers, _ = make_client(tmp_path / "enc", backup_key=key)
    r = client.post(API + "/backup/import", content=legacy, headers=headers)
    assert r.status_code == 200, r.text
    assert r.json()["verified"] is True
    txs = client.get(API + "/finance/transactions", headers=headers).json()["items"]
    assert len(txs) == 1
    assert txs[0]["category"] == "еда"


def test_encrypted_copies_of_same_content_differ(tmp_path):
    client, headers, _ = make_client(tmp_path, backup_key="top-secret-key")
    client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=headers)
    client.post(API + "/backup/export", headers=headers)
    client.post(API + "/backup/export", headers=headers)
    z1 = zipfile.ZipFile(io.BytesIO(client.get(API + "/backup/export/1", headers=headers).content))
    z2 = zipfile.ZipFile(io.BytesIO(client.get(API + "/backup/export/2", headers=headers).content))
    m1 = json.loads(z1.read("manifest.json"))
    m2 = json.loads(z2.read("manifest.json"))
    assert m1["nonce"] != m2["nonce"]
    # Одинаковое содержимое — разные шифртексты (раньше XOR с одной гаммой давал одинаковые)
    assert z1.read("payload.bin") != z2.read("payload.bin")
    assert client.get(API + "/backup/verify/1", headers=headers).json()["ok"] is True
    assert client.get(API + "/backup/verify/2", headers=headers).json()["ok"] is True


def test_encrypted_gcm_detects_tampered_tag(tmp_path):
    key = "top-secret-key"
    client, headers, _ = make_client(tmp_path, backup_key=key)
    client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=headers)
    client.post(API + "/backup/export", headers=headers)
    archive = client.get(API + "/backup/export/1", headers=headers).content
    # Подменяем последний байт тега GCM и пересчитываем внешние sha256/hmac,
    # чтобы проверка дошла именно до тега GCM.
    tampered = _tamper_payload(archive, key, lambda p: p[:-1] + bytes([p[-1] ^ 0xFF]))
    client.post(API + "/backup/import", content=tampered, headers=headers)
    r = client.post(API + "/backup/import", content=tampered, headers=headers)
    assert r.status_code == 422
    assert "GCM" in r.json()["error"]["message"]
    assert "целостность" in r.json()["error"]["message"].lower()


def test_encrypted_gcm_detects_truncated_payload(tmp_path):
    key = "top-secret-key"
    client, headers, _ = make_client(tmp_path, backup_key=key)
    client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=headers)
    client.post(API + "/backup/export", headers=headers)
    archive = client.get(API + "/backup/export/1", headers=headers).content
    truncated = _tamper_payload(archive, key, lambda p: p[:-5])
    r = client.post(API + "/backup/import", content=truncated, headers=headers)
    assert r.status_code == 422
    assert "GCM" in r.json()["error"]["message"]


def test_reads_legacy_v1_xor_archive(tmp_path):
    key = "legacy-key"
    plain_client, plain_headers, _ = make_client(tmp_path / "plain", backup_key=None)
    plain_client.post(API + "/finance/transactions", json={"amount": -100, "category": "еда"}, headers=plain_headers)
    plain_client.post(API + "/backup/export", headers=plain_headers)
    inner = plain_client.get(API + "/backup/export/1", headers=plain_headers).content
    legacy = _legacy_v1_archive(inner, key)
    client, headers, _ = make_client(tmp_path / "enc", backup_key=key)
    r = client.post(API + "/backup/import", content=legacy, headers=headers)
    assert r.status_code == 200, r.text
    assert r.json()["verified"] is True
    txs = client.get(API + "/finance/transactions", headers=headers).json()["items"]
    assert len(txs) == 1
    assert txs[0]["category"] == "еда"

