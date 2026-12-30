from conftest import API


def post_metric(client, auth, **kw):
    body = {"device": "band-1", "kind": "steps", "value": 8421, "unit": "steps", "at": "2026-12-30T08:00:00", "source": "tracker"}
    body.update(kw)
    return client.post(API + "/tracker/metrics", json=body, headers=auth)


def test_post_metric_and_list(client, auth):
    r = post_metric(client, auth)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["id"] == 1
    assert body["device"] == "band-1"
    assert body["kind"] == "steps"
    assert body["value"] == 8421
    assert body["unit"] == "steps"
    assert body["at"] == "2026-12-30T08:00:00"
    assert body["source"] == "tracker"
    assert body["created_at"]
    listed = client.get(API + "/tracker/metrics", headers=auth).json()
    assert listed["total"] == 1
    assert listed["items"][0]["id"] == 1
    assert client.get(API + "/tracker/metrics?kind=steps", headers=auth).json()["total"] == 1
    assert client.get(API + "/tracker/metrics?kind=sleep", headers=auth).json()["total"] == 0


def test_metric_defaults(client, auth):
    r = client.post(API + "/tracker/metrics", json={"kind": "weight", "value": 72.5}, headers=auth)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["device"] == ""
    assert body["unit"] == "kg"
    assert body["source"] == "tracker"
    assert body["at"]
    assert body["value"] == 72.5


def test_all_metric_kinds(client, auth):
    for kind in ["steps", "sleep", "weight", "pulse", "calories"]:
        r = post_metric(client, auth, kind=kind, value=10)
        assert r.status_code == 200, (kind, r.text)
    assert client.get(API + "/tracker/metrics", headers=auth).json()["total"] == 5


def test_metric_validation(client, auth):
    assert post_metric(client, auth, kind="altitude").status_code == 422
    assert post_metric(client, auth, at="вчера").status_code == 422
    assert post_metric(client, auth, value="много").status_code == 422
    assert client.post(API + "/tracker/metrics", json={"kind": "steps"}, headers=auth).status_code == 422
    assert client.post(API + "/tracker/metrics", json={"value": 1}, headers=auth).status_code == 422
    assert client.post(API + "/tracker/metrics", json={}, headers=auth).status_code == 422


def test_metrics_filters_and_limit(client, auth):
    post_metric(client, auth, value=100, at="2026-12-28T08:00:00")
    post_metric(client, auth, value=200, at="2026-12-29T08:00:00")
    post_metric(client, auth, value=300, at="2026-12-30T08:00:00")
    post_metric(client, auth, kind="weight", value=70, at="2026-12-30T09:00:00")
    assert client.get(API + "/tracker/metrics?kind=steps&from=2026-12-29&to=2026-12-30", headers=auth).json()["total"] == 2
    body = client.get(API + "/tracker/metrics?kind=steps&from=2026-12-29T09:00:00", headers=auth).json()
    assert body["total"] == 1
    assert body["items"][0]["value"] == 300
    limited = client.get(API + "/tracker/metrics?limit=1", headers=auth).json()
    assert limited["total"] == 4
    assert len(limited["items"]) == 1
    assert limited["items"][0]["id"] == 4
    assert client.get(API + "/tracker/metrics?limit=0", headers=auth).status_code == 422
    assert client.get(API + "/tracker/metrics?limit=1001", headers=auth).status_code == 422
    assert client.get(API + "/tracker/metrics?kind=bad", headers=auth).status_code == 422
    assert client.get(API + "/tracker/metrics?from=bad", headers=auth).status_code == 422


def test_latest_endpoint(client, auth):
    empty = client.get(API + "/tracker/latest", headers=auth).json()
    assert empty == {"items": [], "latest": {}}
    post_metric(client, auth, value=1000, at="2026-12-30T07:00:00")
    post_metric(client, auth, value=5000, at="2026-12-30T09:00:00")
    post_metric(client, auth, kind="weight", value=72.5, at="2026-12-30T08:00:00")
    body = client.get(API + "/tracker/latest", headers=auth).json()
    assert body["latest"] == {"steps": 5000, "weight": 72.5}
    kinds = [i["kind"] for i in body["items"]]
    assert kinds == ["steps", "weight"]
    steps = [i for i in body["items"] if i["kind"] == "steps"][0]
    assert steps["at"] == "2026-12-30T09:00:00"


def test_weather_report_and_latest(client, auth):
    latest = client.get(API + "/weather/latest", headers=auth).json()
    assert latest == {"available": False}
    r = client.post(
        API + "/weather/report",
        json={"temp_c": -3, "feels_like_c": -7, "condition": "снег", "wind_ms": 4, "at": "2026-12-30T08:00:00"},
        headers=auth,
    )
    assert r.status_code == 200, r.text
    saved = r.json()
    assert saved["temp_c"] == -3
    assert saved["feels_like_c"] == -7
    assert saved["condition"] == "снег"
    assert saved["wind_ms"] == 4
    assert saved["at"] == "2026-12-30T08:00:00"
    body = client.get(API + "/weather/latest", headers=auth).json()
    assert body["available"] is True
    assert body["temp_c"] == -3
    assert body["condition"] == "снег"
    client.post(API + "/weather/report", json={"temp_c": 1, "condition": "ясно", "at": "2026-12-30T12:00:00"}, headers=auth)
    body = client.get(API + "/weather/latest", headers=auth).json()
    assert body["temp_c"] == 1
    assert body["condition"] == "ясно"
    assert body["feels_like_c"] is None
    assert body["wind_ms"] is None


def test_weather_validation(client, auth):
    assert client.post(API + "/weather/report", json={"condition": "снег"}, headers=auth).status_code == 422
    assert client.post(API + "/weather/report", json={"temp_c": "холодно"}, headers=auth).status_code == 422
    assert client.post(API + "/weather/report", json={"temp_c": -3, "wind_ms": -1}, headers=auth).status_code == 422
    assert client.post(API + "/weather/report", json={"temp_c": -3, "at": "bad"}, headers=auth).status_code == 422
