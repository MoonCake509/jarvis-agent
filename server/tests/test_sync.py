from conftest import API


def test_push_notes(client, auth):
    r = client.post(
        API + "/sync/notes",
        json={"items": [
            {"client_id": "c1", "kind": "note", "text": "Заметка 1", "created_at": "2026-12-30T10:00:00", "updated_at": "2026-12-30T10:00:00"},
            {"client_id": "c2", "kind": "journal", "text": "Запись дня", "created_at": "2026-12-30T11:00:00", "updated_at": "2026-12-30T11:00:00"},
        ]},
        headers=auth,
    )
    assert r.status_code == 200
    body = r.json()
    assert body["accepted"] == 2
    assert body["updated"] == 0
    assert len(body["ids"]) == 2


def test_push_repeat_unchanged(client, auth):
    item = {"client_id": "c1", "kind": "note", "text": "Заметка", "updated_at": "2026-12-30T10:00:00"}
    first = client.post(API + "/sync/notes", json={"items": [item]}, headers=auth).json()
    second = client.post(API + "/sync/notes", json={"items": [item]}, headers=auth).json()
    assert second["accepted"] == 0
    assert second["updated"] == 0
    assert second["ids"] == first["ids"]


def test_push_newer_updates(client, auth):
    client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "Старое", "updated_at": "2026-12-30T10:00:00"}]}, headers=auth)
    r = client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "Новое", "updated_at": "2026-12-30T12:00:00"}]}, headers=auth).json()
    assert r["accepted"] == 0
    assert r["updated"] == 1
    items = client.get(API + "/sync/notes", headers=auth).json()["items"]
    assert len(items) == 1
    assert items[0]["text"] == "Новое"
    assert items[0]["updated_at"] == "2026-12-30T12:00:00"


def test_push_older_is_ignored(client, auth):
    client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "Новое", "updated_at": "2026-12-30T12:00:00"}]}, headers=auth)
    r = client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "Старое", "updated_at": "2026-12-30T10:00:00"}]}, headers=auth).json()
    assert r["updated"] == 0
    items = client.get(API + "/sync/notes", headers=auth).json()["items"]
    assert items[0]["text"] == "Новое"


def test_push_same_timestamp_changed_text_updates(client, auth):
    client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "A", "updated_at": "2026-12-30T10:00:00"}]}, headers=auth)
    r = client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "B", "updated_at": "2026-12-30T10:00:00"}]}, headers=auth).json()
    assert r["updated"] == 1
    assert client.get(API + "/sync/notes", headers=auth).json()["items"][0]["text"] == "B"


def test_push_defaults_timestamps(client, auth):
    r = client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "Без дат"}]}, headers=auth)
    assert r.status_code == 200
    item = client.get(API + "/sync/notes", headers=auth).json()["items"][0]
    assert item["created_at"]
    assert item["updated_at"]
    assert item["created_at"] == item["updated_at"]


def test_pull_all_and_since(client, auth):
    client.post(API + "/sync/notes", json={"items": [
        {"client_id": "c1", "kind": "note", "text": "A", "updated_at": "2026-12-30T10:00:00"},
        {"client_id": "c2", "kind": "note", "text": "B", "updated_at": "2026-12-30T12:00:00"},
        {"client_id": "c3", "kind": "journal", "text": "C", "updated_at": "2026-12-30T11:00:00"},
    ]}, headers=auth)
    body = client.get(API + "/sync/notes", headers=auth).json()
    assert body["total"] == 3
    assert [i["client_id"] for i in body["items"]] == ["c1", "c3", "c2"]
    since = client.get(API + "/sync/notes?since=2026-12-30T10:30:00", headers=auth).json()
    assert since["total"] == 2
    assert [i["client_id"] for i in since["items"]] == ["c3", "c2"]
    assert client.get(API + "/sync/notes?since=bad", headers=auth).status_code == 422


def test_status(client, auth):
    body = client.get(API + "/sync/status", headers=auth).json()
    assert body["notes"] == 0
    assert body["journal"] == 0
    assert body["last_sync"] is None
    assert body["server_time"]
    client.post(API + "/sync/notes", json={"items": [
        {"client_id": "c1", "kind": "note", "text": "A", "updated_at": "2026-12-30T10:00:00"},
        {"client_id": "c2", "kind": "journal", "text": "B", "updated_at": "2026-12-30T12:00:00"},
    ]}, headers=auth)
    body = client.get(API + "/sync/status", headers=auth).json()
    assert body["notes"] == 1
    assert body["journal"] == 1
    assert body["last_sync"] == "2026-12-30T12:00:00"


def test_sync_validation(client, auth):
    assert client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "diary", "text": "x"}]}, headers=auth).status_code == 422
    assert client.post(API + "/sync/notes", json={"items": [{"client_id": "", "kind": "note", "text": "x"}]}, headers=auth).status_code == 422
    assert client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note"}]}, headers=auth).status_code == 422
    assert client.post(API + "/sync/notes", json={"items": [{"client_id": "c1", "kind": "note", "text": "x", "updated_at": "bad"}]}, headers=auth).status_code == 422
    assert client.post(API + "/sync/notes", json={}, headers=auth).status_code == 422
