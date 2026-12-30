from conftest import API


def push(client, auth, changes, device="phone-1"):
    return client.post(API + "/sync/push", json={"device": device, "changes": changes}, headers=auth)


_MISSING = object()


def ch(type_="note", id_="n-1", updated_at="2026-12-30T10:00:00", deleted=False, payload=_MISSING, **kw):
    item = {
        "type": type_,
        "id": id_,
        "updated_at": updated_at,
        "deleted": deleted,
        "payload": {"text": "Привет"} if payload is _MISSING else payload,
    }
    item.update(kw)
    return item


def test_push_new_entity_applied(client, auth):
    r = push(client, auth, [ch()])
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["applied"] == 1
    assert body["unchanged"] == 0
    assert body["stale"] == 0
    assert body["cursor"] >= 1
    assert body["results"] == [
        {"type": "note", "id": "n-1", "status": "applied", "version": 1, "updated_at": "2026-12-30T10:00:00"}
    ]


def test_push_normalizes_updated_at(client, auth):
    body = push(client, auth, [ch(updated_at="2026-12-30T10:00")]).json()
    assert body["results"][0]["updated_at"] == "2026-12-30T10:00:00"


def test_pull_returns_changes_in_seq_order(client, auth):
    push(client, auth, [ch("note", "n-1", payload={"text": "A"})])
    push(client, auth, [ch("event", "e-1", payload={"title": "Врач"})])
    r = client.get(API + "/sync/pull?cursor=0", headers=auth)
    assert r.status_code == 200
    body = r.json()
    assert body["has_more"] is False
    assert body["server_time"]
    assert [c["id"] for c in body["changes"]] == ["n-1", "e-1"]
    c0 = body["changes"][0]
    assert c0 == {
        "type": "note",
        "id": "n-1",
        "updated_at": "2026-12-30T10:00:00",
        "deleted": False,
        "version": 1,
        "payload": {"text": "A"},
    }
    assert body["cursor"] >= 2
    # Повторный pull с текущим курсором — пусто, курсор сервера.
    again = client.get(API + f"/sync/pull?cursor={body['cursor']}", headers=auth).json()
    assert again["changes"] == []
    assert again["has_more"] is False
    assert again["cursor"] == body["cursor"]


def test_pull_empty_returns_server_cursor(client, auth):
    body = client.get(API + "/sync/pull?cursor=0", headers=auth).json()
    assert body["changes"] == []
    assert body["cursor"] == 0
    push(client, auth, [ch()])
    body = client.get(API + "/sync/pull?cursor=0", headers=auth).json()
    assert len(body["changes"]) == 1
    assert body["cursor"] == 1


def test_pull_types_filter(client, auth):
    push(client, auth, [ch("note", "n-1")])
    push(client, auth, [ch("event", "e-1", payload={"title": "X"})])
    body = client.get(API + "/sync/pull?types=event", headers=auth).json()
    assert [c["id"] for c in body["changes"]] == ["e-1"]
    body = client.get(API + "/sync/pull?types=note,event", headers=auth).json()
    assert len(body["changes"]) == 2
    assert client.get(API + "/sync/pull?types=teleport", headers=auth).status_code == 422


def test_pull_pagination_and_has_more(client, auth):
    push(client, auth, [ch("note", "n-1"), ch("note", "n-2"), ch("note", "n-3")])
    first = client.get(API + "/sync/pull?cursor=0&limit=2", headers=auth).json()
    assert len(first["changes"]) == 2
    assert first["has_more"] is True
    assert first["cursor"] == 2
    second = client.get(API + f"/sync/pull?cursor={first['cursor']}&limit=2", headers=auth).json()
    assert [c["id"] for c in second["changes"]] == ["n-3"]
    assert second["has_more"] is False
    assert second["cursor"] == 3


def test_push_newer_applies_and_bumps_version(client, auth):
    push(client, auth, [ch(payload={"text": "Старое"}, updated_at="2026-12-30T10:00:00")])
    body = push(
        client, auth, [ch(payload={"text": "Новое"}, updated_at="2026-12-30T12:00:00", base_version=1)]
    ).json()
    assert body["applied"] == 1
    res = body["results"][0]
    assert res["status"] == "applied"
    assert res["version"] == 2
    assert res["updated_at"] == "2026-12-30T12:00:00"
    changes = client.get(API + "/sync/pull?cursor=0", headers=auth).json()["changes"]
    assert len(changes) == 1
    assert changes[0]["payload"] == {"text": "Новое"}
    assert changes[0]["version"] == 2
    # base_version совпал — конфликта нет
    assert client.get(API + "/sync/conflicts", headers=auth).json()["total"] == 0


def test_push_older_is_stale_kept_server(client, auth):
    push(client, auth, [ch(payload={"text": "Новое"}, updated_at="2026-12-30T12:00:00")])
    body = push(
        client, auth, [ch(payload={"text": "Старое"}, updated_at="2026-12-30T10:00:00", base_version=1)]
    ).json()
    assert body["applied"] == 0
    assert body["stale"] == 1
    assert body["unchanged"] == 0
    assert body["results"][0] == {
        "type": "note",
        "id": "n-1",
        "status": "stale",
        "version": 1,
        "updated_at": "2026-12-30T12:00:00",
    }
    changes = client.get(API + "/sync/pull?cursor=0", headers=auth).json()["changes"]
    assert changes[0]["payload"] == {"text": "Новое"}
    assert changes[0]["version"] == 1
    conflicts = client.get(API + "/sync/conflicts", headers=auth).json()
    assert conflicts["total"] == 1
    item = conflicts["items"][0]
    assert item["type"] == "note"
    assert item["entity_id"] == "n-1"
    assert item["incoming_updated_at"] == "2026-12-30T10:00:00"
    assert item["stored_updated_at"] == "2026-12-30T12:00:00"
    assert item["incoming_version"] == 1
    assert item["stored_version"] == 1
    assert item["resolution"] == "kept_server"
    assert item["at"]


def test_push_same_time_same_payload_unchanged(client, auth):
    first = push(client, auth, [ch(payload={"text": "A"})]).json()
    second = push(client, auth, [ch(payload={"text": "A"})]).json()
    assert second["unchanged"] == 1
    assert second["applied"] == 0
    assert second["results"][0]["status"] == "unchanged"
    assert second["results"][0]["version"] == 1
    assert second["cursor"] == first["cursor"]
    assert client.get(API + "/sync/conflicts", headers=auth).json()["total"] == 0


def test_push_same_time_different_payload_client_wins(client, auth):
    push(client, auth, [ch(payload={"text": "A"}, updated_at="2026-12-30T10:00:00")])
    body = push(
        client, auth, [ch(payload={"text": "B"}, updated_at="2026-12-30T10:00:00", base_version=1)]
    ).json()
    assert body["applied"] == 1
    res = body["results"][0]
    assert res["status"] == "applied"
    assert res["version"] == 2
    conflicts = client.get(API + "/sync/conflicts", headers=auth).json()
    assert conflicts["total"] == 1
    assert conflicts["items"][0]["resolution"] == "same_time_client_wins"
    changes = client.get(API + "/sync/pull?cursor=0", headers=auth).json()["changes"]
    assert changes[0]["payload"] == {"text": "B"}
    assert len(changes) == 1


def test_push_same_time_deleted_differs_client_wins(client, auth):
    push(client, auth, [ch(payload={"text": "A"}, updated_at="2026-12-30T10:00:00")])
    body = push(
        client, auth, [ch(deleted=True, payload=None, updated_at="2026-12-30T10:00:00", base_version=1)]
    ).json()
    assert body["applied"] == 1
    assert body["results"][0]["version"] == 2
    conflicts = client.get(API + "/sync/conflicts", headers=auth).json()
    assert conflicts["items"][0]["resolution"] == "same_time_client_wins"


def test_base_version_mismatch_records_lww_conflict(client, auth):
    push(client, auth, [ch(payload={"text": "A"}, updated_at="2026-12-30T10:00:00")])
    body = push(
        client, auth, [ch(payload={"text": "B"}, updated_at="2026-12-30T11:00:00", base_version=5)]
    ).json()
    assert body["applied"] == 1
    assert body["results"][0]["version"] == 2
    conflicts = client.get(API + "/sync/conflicts", headers=auth).json()
    assert conflicts["total"] == 1
    item = conflicts["items"][0]
    assert item["resolution"] == "lww_over_base_version"
    assert item["incoming_version"] == 5
    assert item["stored_version"] == 1


def test_tombstone_participates_in_pull_and_status(client, auth):
    push(client, auth, [ch("note", "n-1", payload={"text": "A"}, updated_at="2026-12-30T10:00:00")])
    body = push(
        client, auth, [ch("note", "n-1", deleted=True, payload=None, updated_at="2026-12-30T11:00:00")]
    ).json()
    assert body["applied"] == 1
    assert body["results"][0]["version"] == 2
    changes = client.get(API + "/sync/pull?cursor=0", headers=auth).json()["changes"]
    assert len(changes) == 1
    assert changes[0]["deleted"] is True
    assert changes[0]["payload"] is None
    assert changes[0]["version"] == 2
    status = client.get(API + "/sync/status", headers=auth).json()
    assert status["entities"]["note"] == 0


def test_all_entity_types_allowed_and_counted(client, auth):
    types = ["note", "journal", "reminder", "alarm", "task", "list", "setting", "event"]
    changes = [ch(t, f"{t}-1", payload={"title": t}) for t in types]
    body = push(client, auth, changes).json()
    assert body["applied"] == len(types)
    status = client.get(API + "/sync/status", headers=auth).json()
    for t in types:
        assert status["entities"][t] == 1
    assert status["cursor"] == len(types)


def test_status_extended_fields(client, auth):
    body = client.get(API + "/sync/status", headers=auth).json()
    assert body["notes"] == 0
    assert body["journal"] == 0
    assert body["last_sync"] is None
    assert body["server_time"]
    assert body["cursor"] == 0
    assert body["conflicts"] == 0
    assert body["last_push"] is None
    assert body["last_pull"] is None
    assert set(body["entities"].keys()) == {"note", "journal", "reminder", "alarm", "task", "list", "setting", "event"}
    assert all(v == 0 for v in body["entities"].values())
    push(client, auth, [ch()])
    client.get(API + "/sync/pull?cursor=0", headers=auth)
    client.get(API + "/sync/pull?cursor=0", headers=auth)
    body = client.get(API + "/sync/status", headers=auth).json()
    assert body["cursor"] == 1
    assert body["last_push"] is not None
    assert body["last_pull"] is not None


def test_conflicts_limit_and_order(client, auth):
    push(client, auth, [ch(payload={"text": "A"}, updated_at="2026-12-30T12:00:00")])
    push(client, auth, [ch(payload={"text": "old1"}, updated_at="2026-12-30T09:00:00")])
    push(client, auth, [ch(payload={"text": "old2"}, updated_at="2026-12-30T10:00:00")])
    body = client.get(API + "/sync/conflicts?limit=1", headers=auth).json()
    assert body["total"] == 2
    assert len(body["items"]) == 1
    assert body["items"][0]["incoming_updated_at"] == "2026-12-30T10:00:00"


def test_payload_size_boundary(client, auth):
    ok_payload = {"text": "x" * 65000}
    assert push(client, auth, [ch(id_="n-ok", payload=ok_payload)]).status_code == 200
    too_big = {"text": "x" * 70000}
    r = push(client, auth, [ch(id_="n-big", payload=too_big)])
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "validation_error"


def test_sync_v2_validation(client, auth):
    bad_cases = [
        [{"type": "teleport", "id": "x", "updated_at": "2026-12-30T10:00:00"}],
        [{"type": "note", "id": "", "updated_at": "2026-12-30T10:00:00"}],
        [{"type": "note", "id": "   ", "updated_at": "2026-12-30T10:00:00"}],
        [{"type": "note", "id": "x" * 201, "updated_at": "2026-12-30T10:00:00"}],
        [{"type": "note", "id": "x", "updated_at": "not-a-date"}],
        [{"type": "note", "id": "x"}],
        [{"type": "note", "id": "x", "updated_at": "2026-12-30T10:00:00", "payload": [1, 2]}],
        [{"type": "note", "id": "x", "updated_at": "2026-12-30T10:00:00", "payload": "строка"}],
    ]
    for changes in bad_cases:
        r = push(client, auth, changes)
        assert r.status_code == 422, changes
        assert r.json()["error"]["code"] == "validation_error"
    assert client.post(API + "/sync/push", json={"device": "p"}, headers=auth).status_code == 422
    assert client.post(API + "/sync/push", json={"changes": "нет"}, headers=auth).status_code == 422
    assert push(client, auth, [ch()], device="d" * 201).status_code == 422
    assert client.get(API + "/sync/pull?cursor=-1", headers=auth).status_code == 422
    assert client.get(API + "/sync/pull?limit=0", headers=auth).status_code == 422
    assert client.get(API + "/sync/pull?limit=1001", headers=auth).status_code == 422
    assert client.get(API + "/sync/pull?cursor=abc", headers=auth).status_code == 422
    assert client.get(API + "/sync/conflicts?limit=0", headers=auth).status_code == 422
    assert client.get(API + "/sync/conflicts?limit=1001", headers=auth).status_code == 422


def test_existing_notes_protocol_untouched(client, auth):
    r = client.post(
        API + "/sync/notes",
        json={"items": [{"client_id": "c1", "kind": "note", "text": "Заметка", "updated_at": "2026-12-30T10:00:00"}]},
        headers=auth,
    )
    assert r.status_code == 200
    assert r.json()["accepted"] == 1
    status = client.get(API + "/sync/status", headers=auth).json()
    assert status["notes"] == 1
    assert status["entities"]["note"] == 0
