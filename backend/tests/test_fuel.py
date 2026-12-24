import uuid
from typing import Any

import httpx
import pytest

from tests.conftest import user_auth
from tests.test_api import START
from tests.test_web import ORIGIN, web_login

EMPTY = {"liters": None, "price_eur_l": None, "total_eur": None, "odometer_km": None}


def log(**values: Any) -> dict[str, Any]:
    return {"id": str(uuid.uuid4()), "filled_at": START.isoformat(), **values}


async def test_only_the_date_is_required(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    saved = await client.post("/v1/fuel-logs", headers=auth, json=log())
    assert saved.status_code == 200
    assert saved.json().items() >= {**EMPTY, "full_tank": True}.items()
    assert (await client.get("/v1/fuel-logs", headers=auth)).json() == [saved.json()]


@pytest.mark.parametrize(
    ("given", "expected"),
    [
        ({"liters": 40, "price_eur_l": 1.659}, (40, 1.659, 66.36)),
        ({"liters": 40, "total_eur": 66.36}, (40, 1.659, 66.36)),
        ({"price_eur_l": 1.659, "total_eur": 66.36}, (40, 1.659, 66.36)),
        # Lo scontrino vale più del calcolo.
        ({"liters": 40, "price_eur_l": 1.659, "total_eur": 66.37}, (40, 1.659, 66.37)),
        ({"total_eur": 50}, (None, None, 50)),
        # Un risultato assurdo resta vuoto, senza rifiutare quello che è stato scritto.
        ({"liters": 0.5, "total_eur": 500}, (0.5, None, 500)),
    ],
)
async def test_two_amounts_give_the_third(
    client: httpx.AsyncClient, auth: dict[str, str], given: dict[str, float], expected: tuple[float | None, ...]
) -> None:
    saved = (await client.post("/v1/fuel-logs", headers=auth, json=log(**given))).json()
    assert (saved["liters"], saved["price_eur_l"], saved["total_eur"]) == expected


async def test_details_added_on_the_site_survive_a_repeated_upload(client: httpx.AsyncClient) -> None:
    phone = await user_auth(client, "vito")
    entry = log()
    assert (await client.post("/v1/fuel-logs", headers=phone, json=entry)).status_code == 200

    await web_login(client, "vito")
    values = {"filled_at": START.isoformat(), "liters": 40, "price_eur_l": 1.5, "full_tank": True}
    changed = await client.put(f"/v1/fuel-logs/{entry['id']}", headers=ORIGIN, json=values)
    assert changed.status_code == 200 and changed.json()["total_eur"] == 60

    assert (await client.post("/v1/fuel-logs", headers=phone, json=entry)).json() == changed.json()
    assert (await client.get("/v1/fuel-logs", headers=phone)).json() == [changed.json()]


async def test_site_can_add_and_delete_only_from_its_own_origin(client: httpx.AsyncClient) -> None:
    await web_login(client)
    entry = log(liters=40)
    url = f"/v1/fuel-logs/{entry['id']}"
    values = {"filled_at": START.isoformat()}
    for headers in ({}, {"Origin": "https://evil.example"}):
        assert (await client.post("/v1/fuel-logs", headers=headers, json=entry)).status_code == 403
        assert (await client.put(url, headers=headers, json=values)).status_code == 403
        assert (await client.delete(url, headers=headers)).status_code == 403
    assert (await client.post("/v1/fuel-logs", headers=ORIGIN, json=entry)).status_code == 200
    assert (await client.delete(url, headers=ORIGIN)).status_code == 204
    assert (await client.put(url, headers=ORIGIN, json=values)).status_code == 404

    client.cookies.clear()
    assert (await client.post("/v1/fuel-logs", headers=ORIGIN, json=entry)).status_code == 401
