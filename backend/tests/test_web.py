from datetime import timedelta

import httpx

from app.deps import WEB_COOKIE
from tests.conftest import PASSWORD, create_user
from tests.test_api import START, create_trip, sample

ORIGIN = {"Origin": "https://testserver"}


async def web_login(client: httpx.AsyncClient, username: str = "web", is_admin: bool = False) -> httpx.Response:
    # Utente diverso da quello della fixture del telefono, "vito": passarlo per vederne i dati.
    await create_user(username, is_admin=is_admin)
    body = {"username": username, "password": PASSWORD, "device_name": "Web · test"}
    return await client.post("/v1/web/login", headers=ORIGIN, json=body)


async def add_finished_trip(client: httpx.AsyncClient, auth: dict[str, str], count: int = 61) -> str:
    trip_id = await create_trip(client, auth)
    batch = {"samples": [sample(index, speed=20 if index < 30 else 80, rpm=900 + index * 50) for index in range(count)]}
    assert (await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json=batch)).status_code == 200
    ended = (START + timedelta(seconds=count)).isoformat()
    assert (await client.post(f"/v1/trips/{trip_id}/finish", headers=auth, json={"ended_at": ended})).status_code == 200
    return trip_id


async def test_login_sets_a_strict_cookie_that_reads_data(client: httpx.AsyncClient) -> None:
    response = await web_login(client)
    assert response.status_code == 204
    cookie = response.headers["set-cookie"]
    assert cookie.startswith(f"{WEB_COOKIE}=")
    for attribute in ("HttpOnly", "Secure", "SameSite=strict", "Path=/"):
        assert attribute.lower() in cookie.lower()

    session = await client.get("/v1/web/session")
    assert session.status_code == 200
    assert session.json()["device_name"] == "Web · test"
    assert session.json()["username"] == "web"
    assert session.json()["is_admin"] is False
    assert (await client.get("/v1/trips")).status_code == 200


async def test_login_requires_same_origin(client: httpx.AsyncClient) -> None:
    body = {"username": await create_user(), "password": PASSWORD}
    missing = await client.post("/v1/web/login", json=body)
    other = await client.post("/v1/web/login", headers={"Origin": "https://evil.example"}, json=body)
    assert missing.status_code == other.status_code == 403
    assert (await client.post("/v1/web/login", headers=ORIGIN, json=body)).status_code == 204


async def test_login_rejects_wrong_password(client: httpx.AsyncClient) -> None:
    body = {"username": await create_user(), "password": "password-sbagliata"}
    response = await client.post("/v1/web/login", headers=ORIGIN, json=body)
    assert response.status_code == 401
    assert WEB_COOKIE not in response.cookies


async def test_cookie_is_read_only(client: httpx.AsyncClient) -> None:
    await web_login(client)
    body = {"id": "11111111-1111-4111-8111-111111111111", "started_at": START.isoformat()}
    assert (await client.post("/v1/trips", json=body)).status_code == 401
    assert (await client.request("DELETE", "/v1/data", json={"confirm": "CANCELLA TUTTO"})).status_code == 401


async def test_web_and_app_tokens_are_not_interchangeable(
    client: httpx.AsyncClient, tokens: dict[str, str]
) -> None:
    await web_login(client)
    web_token = client.cookies[WEB_COOKIE]
    assert (await client.get("/v1/trips", headers={"Authorization": f"Bearer {web_token}"})).status_code == 401

    client.cookies.clear()
    client.cookies.set(WEB_COOKIE, tokens["access_token"])
    assert (await client.get("/v1/trips")).status_code == 401


async def test_logout_revokes_the_session(client: httpx.AsyncClient) -> None:
    await web_login(client)
    stolen = client.cookies[WEB_COOKIE]
    assert (await client.post("/v1/web/logout")).status_code == 403
    assert (await client.post("/v1/web/logout", headers=ORIGIN)).status_code == 204

    client.cookies.clear()
    client.cookies.set(WEB_COOKIE, stolen)
    assert (await client.get("/v1/web/session")).status_code == 401


async def test_series_groups_by_local_period(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    await add_finished_trip(client, auth)
    params = {"from": (START - timedelta(days=1)).isoformat(), "to": (START + timedelta(days=1)).isoformat()}
    response = await client.get("/v1/stats/series", headers=auth, params={**params, "bucket": "day"})
    assert response.status_code == 200
    [point] = response.json()
    assert point["period"] == "2026-01-10"
    assert point["trips"] == 1
    assert point["max_kmh"] == 80
    assert point["liters_per_100km"] is not None

    month = await client.get("/v1/stats/series", headers=auth, params={**params, "bucket": "month"})
    assert month.json()[0]["period"] == "2026-01-01"


async def test_series_validates_input(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    params = {"from": START.isoformat(), "to": (START + timedelta(days=1)).isoformat()}
    assert (await client.get("/v1/stats/series", headers=auth, params={**params, "tz": "Marte/Base"})).status_code == 422
    assert (await client.get("/v1/stats/series", headers=auth, params={**params, "bucket": "year"})).status_code == 422
    reversed_period = {"from": params["to"], "to": params["from"]}
    assert (await client.get("/v1/stats/series", headers=auth, params=reversed_period)).status_code == 422


async def test_distribution_counts_bands_and_slots(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    await add_finished_trip(client, auth)
    params = {"from": (START - timedelta(days=1)).isoformat(), "to": (START + timedelta(days=1)).isoformat()}
    response = await client.get("/v1/stats/distribution", headers=auth, params=params)
    assert response.status_code == 200
    data = response.json()
    speed = {band["label"]: band["samples"] for band in data["speed"]}
    assert speed["< 30 km/h"] == 30
    assert speed["70–90 km/h"] == 31
    assert sum(band["samples"] for band in data["rpm"]) == 61
    # 10 gennaio 2026 alle 8:00 UTC: sabato alle 9 in Italia.
    assert data["slots"] == [{"weekday": 6, "hour": 9, "trips": 1, "distance_km": data["slots"][0]["distance_km"]}]


async def test_trip_samples_are_downsampled_without_coordinates(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await add_finished_trip(client, auth)
    response = await client.get(f"/v1/trips/{trip_id}/samples", headers=auth, params={"points": 10})
    assert response.status_code == 200
    points = response.json()
    assert len(points) == 9
    assert "lat" not in points[0] and "lon" not in points[0]
    assert points[0]["speed_kmh"] == 20


async def test_site_is_served_with_its_own_policy(client: httpx.AsyncClient) -> None:
    page = await client.get("/")
    assert page.status_code == 200
    assert "VDrive" in page.text
    policy = page.headers["content-security-policy"]
    assert "script-src 'self'" in policy and "unsafe-inline" not in policy
    assert page.headers["x-frame-options"] == "DENY"

    api = await client.get("/v1/trips")
    assert api.headers["content-security-policy"] == "default-src 'none'; frame-ancestors 'none'"
    assert api.headers["cache-control"] == "no-store"
    assert (await client.get("/v1/does-not-exist")).status_code == 404
    assert (await client.get("/docs")).status_code == 404
