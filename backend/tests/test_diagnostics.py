import uuid
from datetime import UTC, datetime, timedelta

import httpx

from tests.test_web import web_login

AT = datetime(2026, 11, 5, 10, 0, tzinfo=UTC)


def scan_body(**changes: object) -> dict:
    body = {
        "id": str(uuid.uuid4()),
        "started_at": AT.isoformat(),
        "finished_at": (AT + timedelta(seconds=45)).isoformat(),
        "voltage_v": 12.4,
        "ecus": [
            {
                "address": 0x10,
                "name": "Motore",
                "protocol": "UDS",
                "part_number": "55266876",
                "software": None,
                "error": None,
                "faults": [{"code": "P0401", "failure_type": 0, "status": 0x2F}],
            },
            {"address": 0x58, "name": "Airbag", "protocol": None, "error": "La centralina risponde ma non fornisce gli errori", "faults": []},
        ],
    }
    body.update(changes)
    return body


def clear_body(**changes: object) -> dict:
    body = {
        "id": str(uuid.uuid4()),
        "at": AT.isoformat(),
        "ecu_address": 0x10,
        "ecu_name": "Motore",
        "protocol": "UDS",
        "success": True,
        "message": "Errori cancellati",
        "before": [{"code": "P0401", "failure_type": 0, "status": 0x2F}],
        "after": [],
    }
    body.update(changes)
    return body


async def test_scan_is_stored_once_and_listed(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    body = scan_body()
    first = await client.post("/v1/diagnostics/scans", headers=auth, json=body)
    again = await client.post("/v1/diagnostics/scans", headers=auth, json=body)
    assert first.status_code == again.status_code == 200
    assert first.json() == again.json()

    scans = (await client.get("/v1/diagnostics/scans", headers=auth)).json()
    assert len(scans) == 1
    assert scans[0]["ecus"][0]["faults"][0]["code"] == "P0401"
    assert scans[0]["ecus"][1]["error"].startswith("La centralina")


async def test_scan_validation(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    bad_code = scan_body(ecus=[{"address": 1, "name": "X", "faults": [{"code": "P04G1", "status": 1}]}])
    bad_address = scan_body(ecus=[{"address": 256, "name": "X"}])
    extra_field = scan_body(ecus=[{"address": 1, "name": "X", "command": "2EF190"}])
    backwards = scan_body(finished_at=(AT - timedelta(seconds=1)).isoformat())
    for body in (bad_code, bad_address, extra_field, backwards):
        assert (await client.post("/v1/diagnostics/scans", headers=auth, json=body)).status_code == 422


async def test_clear_events_are_logged_and_audited(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    body = clear_body()
    assert (await client.post("/v1/diagnostics/clears", headers=auth, json=body)).status_code == 200
    assert (await client.post("/v1/diagnostics/clears", headers=auth, json=body)).status_code == 200
    failed = clear_body(success=False, message="Il motore è acceso", after=None)
    assert (await client.post("/v1/diagnostics/clears", headers=auth, json=failed)).status_code == 200

    events = (await client.get("/v1/diagnostics/clears", headers=auth)).json()
    assert sorted(event["success"] for event in events) == [False, True]

    export = (await client.get("/v1/export", headers=auth)).json()
    assert len(export["clear_events"]) == 2


async def test_web_can_read_but_not_write_diagnostics(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    assert (await client.post("/v1/diagnostics/scans", headers=auth, json=scan_body())).status_code == 200
    await web_login(client, "vito")
    assert len((await client.get("/v1/diagnostics/scans")).json()) == 1
    assert (await client.post("/v1/diagnostics/clears", json=clear_body())).status_code == 401


async def test_delete_all_removes_diagnostics(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    await client.post("/v1/diagnostics/scans", headers=auth, json=scan_body())
    await client.post("/v1/diagnostics/clears", headers=auth, json=clear_body())
    response = await client.request("DELETE", "/v1/data", headers=auth, json={"confirm": "CANCELLA TUTTO"})
    assert response.status_code == 204
    assert (await client.get("/v1/diagnostics/scans", headers=auth)).json() == []
    assert (await client.get("/v1/diagnostics/clears", headers=auth)).json() == []


async def test_scan_keeps_the_bus_of_each_ecu(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    airbag = {"address": 0x58, "name": "Airbag", "protocol": "KWP", "faults": [], "bus": "body"}
    body = scan_body(ecus=[*scan_body()["ecus"], airbag])
    assert (await client.post("/v1/diagnostics/scans", headers=auth, json=body)).status_code == 200
    ecus = (await client.get("/v1/diagnostics/scans", headers=auth)).json()[0]["ecus"]
    assert [ecu["bus"] for ecu in ecus] == ["main", "main", "body"]
    wrong = scan_body(ecus=[{**airbag, "bus": "k-line"}])
    assert (await client.post("/v1/diagnostics/scans", headers=auth, json=wrong)).status_code == 422
