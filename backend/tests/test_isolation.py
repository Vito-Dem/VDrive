"""Ogni utente vede e modifica soltanto i propri dati."""

import uuid
from datetime import timedelta

import httpx

from app.main import app
from tests.conftest import user_auth
from tests.test_api import START, sample
from tests.test_diagnostics import clear_body, scan_body
from tests.test_explorations import entry, header
from tests.test_web import add_finished_trip

PERIOD = {"from": (START - timedelta(days=400)).isoformat(), "to": (START + timedelta(days=400)).isoformat()}
ACCOUNT_PREFIXES = ("/v1/auth/", "/v1/web/")


async def fill(client: httpx.AsyncClient, auth: dict[str, str]) -> dict[str, str]:
    """Riempie ogni tabella per un utente e restituisce gli identificativi."""
    trip = await add_finished_trip(client, auth)
    dtc, fuel, exploration = (str(uuid.uuid4()) for _ in range(3))
    scan, clear = scan_body(), clear_body()
    observed = {"code": "P0401", "state": "stored", "observed_at": START.isoformat(), "trip_id": trip}
    refuel = {"filled_at": START.isoformat(), "liters": 40, "odometer_km": 100_000}
    calls = [
        ("POST", "/v1/dtc-events", {"id": dtc, **observed}),
        ("POST", "/v1/fuel-logs", {"id": fuel, **refuel}),
        ("POST", "/v1/diagnostics/scans", scan),
        ("POST", "/v1/diagnostics/clears", clear),
        ("PUT", f"/v1/diagnostics/explorations/{exploration}", header()),
        ("POST", f"/v1/diagnostics/explorations/{exploration}/entries", {"entries": [entry()]}),
    ]
    for method, path, body in calls:
        assert (await client.request(method, path, headers=auth, json=body)).status_code == 200, path
    return {
        "trip": trip, "dtc": dtc, "fuel": fuel, "scan": scan["id"], "clear": clear["id"], "exploration": exploration,
    }  # fmt: skip


async def read_all(client: httpx.AsyncClient, auth: dict[str, str], ids: dict[str, str]) -> dict[str, httpx.Response]:
    """Risposta di ogni rotta GET dell'API: una rotta nuova non prevista qui fa fallire il test."""
    replaced = {"{trip_id}": ids["trip"], "{exploration_id}": ids["exploration"]}
    responses = {}
    for path, methods in app.openapi()["paths"].items():
        if "get" not in methods or path.startswith(ACCOUNT_PREFIXES):
            continue
        url = path
        for name, value in replaced.items():
            url = url.replace(name, value)
        assert "{" not in url, f"Aggiungi {path} a questo test"
        params = PERIOD if path.startswith("/v1/stats") else None
        responses[path] = await client.get(url, headers=auth, params=params)
    return responses


async def test_no_route_shows_data_of_another_user(client: httpx.AsyncClient) -> None:
    anna, bruno, vuoto = [await user_auth(client, name) for name in ("anna", "bruno", "vuoto")]
    anna_ids = await fill(client, anna)
    before = await read_all(client, anna, anna_ids)
    assert len(before) >= 14
    assert all(response.status_code == 200 for response in before.values())
    bruno_ids = await fill(client, bruno)

    # Un utente senza dati, anche conoscendo gli identificativi di Anna, trova tutto vuoto o inesistente.
    for path, response in (await read_all(client, vuoto, anna_ids)).items():
        if "{" in path:
            assert response.status_code == 404, path
            continue
        assert response.status_code == 200, path
        for identifier in (*anna_ids.values(), *bruno_ids.values()):
            assert identifier not in response.text, path
    stats = (await client.get("/v1/stats", headers=vuoto, params=PERIOD)).json()
    assert stats["trips"] == stats["distance_km"] == 0
    assert (await client.get("/v1/stats/series", headers=vuoto, params=PERIOD)).json() == []
    distribution = (await client.get("/v1/stats/distribution", headers=vuoto, params=PERIOD)).json()
    assert distribution["slots"] == []
    assert sum(band["samples"] for band in distribution["speed"] + distribution["rpm"]) == 0
    assert all(rows == [] for rows in (await client.get("/v1/export", headers=vuoto)).json().values())

    # Con i dati di Bruno sul server, Anna riceve esattamente le stesse risposte di prima.
    for path, response in (await read_all(client, anna, anna_ids)).items():
        assert response.json() == before[path].json(), path


async def test_writes_cannot_touch_data_of_another_user(client: httpx.AsyncClient) -> None:
    anna, bruno = [await user_auth(client, name) for name in ("anna", "bruno")]
    ids = await fill(client, anna)
    before = (await client.get("/v1/export", headers=anna)).json()
    trip, exploration = f"/v1/trips/{ids['trip']}", f"/v1/diagnostics/explorations/{ids['exploration']}"
    at = START.isoformat()
    fault = {"code": "P0299", "state": "stored", "observed_at": at}
    attempts = {
        ("post", "/v1/trips"): ("/v1/trips", {"id": ids["trip"], "started_at": at}),
        ("post", "/v1/trips/{trip_id}/samples/batch"): (f"{trip}/samples/batch", {"samples": [sample(500)]}),
        ("post", "/v1/trips/{trip_id}/finish"): (f"{trip}/finish", {"ended_at": at}),
        ("post", "/v1/dtc-events"): ("/v1/dtc-events", {"id": ids["dtc"], **fault}),
        ("post", "/v1/fuel-logs"): (
            "/v1/fuel-logs",
            {"id": ids["fuel"], "filled_at": at, "liters": 1, "odometer_km": 1},
        ),
        ("put", "/v1/fuel-logs/{log_id}"): (f"/v1/fuel-logs/{ids['fuel']}", {"filled_at": at, "liters": 1}),
        ("delete", "/v1/fuel-logs/{log_id}"): (f"/v1/fuel-logs/{ids['fuel']}", None),
        ("post", "/v1/diagnostics/scans"): ("/v1/diagnostics/scans", scan_body(id=ids["scan"])),
        ("post", "/v1/diagnostics/clears"): ("/v1/diagnostics/clears", clear_body(id=ids["clear"])),
        ("put", "/v1/diagnostics/explorations/{exploration_id}"): (exploration, header(message="altro")),
        ("post", "/v1/diagnostics/explorations/{exploration_id}/entries"): (
            f"{exploration}/entries",
            {"entries": [entry(raw="00")]},
        ),
    }
    for (method, route), (url, body) in attempts.items():
        response = await client.request(method, url, headers=bruno, json=body)
        assert response.status_code == 404, route
    # Nemmeno collegare un proprio errore al viaggio di un altro.
    linked = {"id": str(uuid.uuid4()), **fault, "trip_id": ids["trip"]}
    assert (await client.post("/v1/dtc-events", headers=bruno, json=linked)).status_code == 404
    # "Cancella tutto" cancella solo i dati di chi lo chiede.
    wipe = await client.request("DELETE", "/v1/data", headers=bruno, json={"confirm": "CANCELLA TUTTO"})
    assert wipe.status_code == 204
    assert (await client.get("/v1/export", headers=anna)).json() == before

    writes = {
        (method, path)
        for path, methods in app.openapi()["paths"].items()
        for method in methods
        if method != "get" and not path.startswith(ACCOUNT_PREFIXES)
    }
    # La lettura della ricevuta non tocca il database.
    others = {("delete", "/v1/data"), ("post", "/v1/fuel-logs/receipt")}
    assert writes == {*attempts, *others}, "Aggiungi le nuove rotte a questo test"

    assert (await client.request("DELETE", "/v1/data", headers=anna, json={"confirm": "CANCELLA TUTTO"})).status_code == 204
    assert all(rows == [] for rows in (await client.get("/v1/export", headers=anna)).json().values())
