import uuid
from datetime import UTC, datetime

import httpx

from tests.test_web import web_login

AT = datetime(2026, 11, 20, 18, 0, tzinfo=UTC)


def header(**changes: object) -> dict:
    body = {"kind": "rapida", "started_at": AT.isoformat(), "voltage_v": 12.5}
    body.update(changes)
    return body


def entry(**changes: object) -> dict:
    body = {
        "ecu_address": 0x10,
        "service": 0x01,
        "identifier": 0x0C,
        "name": "Giri motore",
        "raw": "1AF8",
        "decoded": "1726 giri/min",
    }
    body.update(changes)
    return body


async def test_exploration_is_created_updated_and_filled(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    exploration_id = str(uuid.uuid4())
    url = f"/v1/diagnostics/explorations/{exploration_id}"
    assert (await client.put(url, headers=auth, json=header())).status_code == 200

    batch = {"entries": [entry(), entry(service=0x22, identifier=0xF187, name="Codice ricambio", raw="3531393335323834", decoded="51935284")]}
    first = await client.post(f"{url}/entries", headers=auth, json=batch)
    again = await client.post(f"{url}/entries", headers=auth, json=batch)
    assert first.json() == {"received": 2, "stored": 2}
    assert again.json() == {"received": 2, "stored": 2}

    done = await client.put(url, headers=auth, json=header(finished_at=AT.isoformat(), message="1 centralina, 2 dati"))
    assert done.json()["entries"] == 2
    assert done.json()["message"] == "1 centralina, 2 dati"

    listed = (await client.get("/v1/diagnostics/explorations", headers=auth)).json()
    assert [item["id"] for item in listed] == [exploration_id]
    engine = (await client.get(f"{url}/entries", headers=auth, params={"ecu": 0x10})).json()
    assert [item["identifier"] for item in engine] == [0x0C, 0xF187]


async def test_entries_need_an_existing_exploration(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    url = f"/v1/diagnostics/explorations/{uuid.uuid4()}/entries"
    assert (await client.post(url, headers=auth, json={"entries": [entry()]})).status_code == 404


async def test_only_read_services_and_hex_values_are_accepted(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    exploration_id = str(uuid.uuid4())
    url = f"/v1/diagnostics/explorations/{exploration_id}"
    await client.put(url, headers=auth, json=header())
    for bad in (entry(service=0x2E), entry(raw="1AF"), entry(raw="zz"), entry(identifier=0x10000), entry(raw="AA" * 513), entry(name="")):
        response = await client.post(f"{url}/entries", headers=auth, json={"entries": [bad]})
        assert response.status_code == 422, bad
    assert (await client.put(url, headers=auth, json=header(kind="altro"))).status_code == 422


async def test_full_scan_progress_and_web_read_only(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    exploration_id = str(uuid.uuid4())
    url = f"/v1/diagnostics/explorations/{exploration_id}"
    await client.put(url, headers=auth, json=header(kind="completa", ecu_address=0x10, next_identifier=0x0100))
    progressed = await client.put(url, headers=auth, json=header(kind="completa", ecu_address=0x10, next_identifier=0x0200))
    assert progressed.json()["next_identifier"] == 0x0200

    await web_login(client, "vito")
    assert len((await client.get("/v1/diagnostics/explorations")).json()) == 1
    assert (await client.put(url, json=header())).status_code == 401


async def test_delete_all_and_export_include_explorations(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    exploration_id = str(uuid.uuid4())
    url = f"/v1/diagnostics/explorations/{exploration_id}"
    await client.put(url, headers=auth, json=header())
    await client.post(f"{url}/entries", headers=auth, json={"entries": [entry()]})

    export = (await client.get("/v1/export", headers=auth)).json()
    assert export["explorations"][0]["id"] == exploration_id
    assert export["exploration_entries"][0]["raw"] == "1AF8"

    await client.request("DELETE", "/v1/data", headers=auth, json={"confirm": "CANCELLA TUTTO"})
    assert (await client.get("/v1/diagnostics/explorations", headers=auth)).json() == []
