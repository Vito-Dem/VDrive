import uuid
from datetime import UTC, datetime, timedelta

import httpx

START = datetime(2026, 1, 10, 8, 0, tzinfo=UTC)


def sample(seq: int, speed: float = 60, **values: float) -> dict:
    return {
        "seq": seq,
        "ts": (START + timedelta(seconds=seq)).isoformat(),
        "lat": 41.0 + seq / 10_000,
        "lon": 16.0,
        "obd_speed_kmh": speed,
        "rpm": 1800,
        "fuel_lph": 6,
        **values,
    }


async def create_trip(client: httpx.AsyncClient, auth: dict[str, str]) -> str:
    trip_id = str(uuid.uuid4())
    response = await client.post("/v1/trips", headers=auth, json={"id": trip_id, "started_at": START.isoformat()})
    assert response.status_code == 200
    return trip_id


async def test_trip_flow_and_duplicates(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    assert await create_trip_again(client, auth, trip_id)
    batch = {"samples": [sample(index) for index in range(61)]}

    first = await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json=batch)
    second = await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json=batch)
    assert first.json() == {"received": 61, "stored": 61}
    assert second.json() == {"received": 61, "stored": 0}

    ended = (START + timedelta(minutes=1)).isoformat()
    finish = await client.post(f"/v1/trips/{trip_id}/finish", headers=auth, json={"ended_at": ended})
    stats = finish.json()["stats"]
    assert stats["distance_km"] == 1.0
    assert stats["duration_s"] == 60
    assert stats["average_kmh"] == 60
    assert stats["fuel_l"] == 0.1
    assert stats["fuel_estimated"] is False

    finish_again = await client.post(f"/v1/trips/{trip_id}/finish", headers=auth, json={"ended_at": ended})
    assert finish_again.json()["stats"] == stats


async def create_trip_again(client: httpx.AsyncClient, auth: dict[str, str], trip_id: str) -> bool:
    body = {"id": trip_id, "started_at": START.isoformat()}
    return (await client.post("/v1/trips", headers=auth, json=body)).status_code == 200


async def test_track_is_geojson_and_skips_private_points(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    hidden = sample(1)
    hidden.update(lat=None, lon=None)
    await client.post(
        f"/v1/trips/{trip_id}/samples/batch", headers=auth, json={"samples": [sample(0), hidden, sample(2)]}
    )
    track = (await client.get(f"/v1/trips/{trip_id}/track", headers=auth)).json()
    assert track["geometry"]["type"] == "LineString"
    assert len(track["geometry"]["coordinates"]) == 2


async def test_invalid_values_are_rejected(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    invalid = [sample(0, lat=91.0), sample(0, speed=999), {**sample(0), "unknown": 1}, {**sample(0), "ts": "2026-01-10T08:00:00"}]
    for item in invalid:
        response = await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json={"samples": [item]})
        assert response.status_code == 422


async def test_batch_size_and_body_are_limited(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    too_many = {"samples": [sample(index) for index in range(2_001)]}
    assert (await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json=too_many)).status_code == 422
    response = await client.post(
        f"/v1/trips/{trip_id}/samples/batch",
        headers={**auth, "Content-Type": "application/json"},
        content=b"x" * (3 * 1024 * 1024),
    )
    assert response.status_code == 413


async def test_security_headers_are_present(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    response = await client.get("/v1/trips", headers=auth)
    assert response.headers["x-content-type-options"] == "nosniff"
    assert response.headers["cache-control"] == "no-store"
    assert response.headers["strict-transport-security"] == "max-age=31536000"


async def test_dtc_validation_and_idempotency(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    event = {"id": str(uuid.uuid4()), "code": "p0401", "state": "pending", "observed_at": START.isoformat()}
    assert (await client.post("/v1/dtc-events", headers=auth, json=event)).json()["code"] == "P0401"
    assert (await client.post("/v1/dtc-events", headers=auth, json=event)).status_code == 200
    assert len((await client.get("/v1/dtc-events", headers=auth)).json()) == 1
    bad = {**event, "id": str(uuid.uuid4()), "code": "X1234"}
    assert (await client.post("/v1/dtc-events", headers=auth, json=bad)).status_code == 422
    orphan = {**event, "id": str(uuid.uuid4()), "trip_id": str(uuid.uuid4())}
    assert (await client.post("/v1/dtc-events", headers=auth, json=orphan)).status_code == 404


async def test_stats_use_real_fuel_logs(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    await client.post(
        f"/v1/trips/{trip_id}/samples/batch",
        headers=auth,
        json={"samples": [sample(index) for index in range(61)]},
    )
    await client.post(f"/v1/trips/{trip_id}/finish", headers=auth, json={"ended_at": START.isoformat()})
    for days, liters, odometer in [(0, 40.0, 1_000), (5, 25.0, 1_500)]:
        body = {
            "id": str(uuid.uuid4()),
            "filled_at": (START + timedelta(days=days)).isoformat(),
            "liters": liters,
            "odometer_km": odometer,
        }
        assert (await client.post("/v1/fuel-logs", headers=auth, json=body)).status_code == 200

    params = {"from": (START - timedelta(days=1)).isoformat(), "to": (START + timedelta(days=30)).isoformat()}
    stats = (await client.get("/v1/stats", headers=auth, params=params)).json()
    assert stats["trips"] == 1
    assert stats["trip_liters_per_100km"] == 10.0
    assert stats["real_liters_per_100km"] == 5.0
    assert stats["calibration_factor"] == 0.5


async def test_export_and_delete(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json={"samples": [sample(0)]})
    exported = (await client.get("/v1/export", headers=auth)).json()
    assert len(exported["trips"]) == 1 and len(exported["samples"]) == 1

    wrong = await client.request("DELETE", "/v1/data", headers=auth, json={"confirm": "si"})
    deleted = await client.request("DELETE", "/v1/data", headers=auth, json={"confirm": "CANCELLA TUTTO"})
    assert wrong.status_code == 422
    assert deleted.status_code == 204
    assert (await client.get("/v1/export", headers=auth)).json()["samples"] == []


async def test_raw_samples_restore_everything_in_pages(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    sent = [sample(index, voltage_v=14.1) for index in range(5)]
    await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json={"samples": sent})

    first = (await client.get(f"/v1/trips/{trip_id}/samples/raw", headers=auth, params={"limit": 3})).json()
    rest = (await client.get(f"/v1/trips/{trip_id}/samples/raw", headers=auth, params={"after": 2})).json()
    assert [item["seq"] for item in first + rest] == [0, 1, 2, 3, 4]
    assert first[0]["lat"] == sent[0]["lat"] and first[0]["voltage_v"] == 14.1 and first[0]["fuel_lph"] == 6
    missing = await client.get(f"/v1/trips/{uuid.uuid4()}/samples/raw", headers=auth)
    assert missing.status_code == 404
