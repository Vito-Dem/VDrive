import uuid
from datetime import UTC, datetime, timedelta
from typing import Any

import httpx
import pytest

from tests.conftest import user_auth
from tests.test_api import START
from tests.test_web import ORIGIN, add_finished_trip, web_login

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


RECEIPT = """RICEVUTA RIFORNIMENTO
Esito transazione: Transazione Completata
INDIRIZZO IMPIANTO Via di Prova 1
QUANTITA' EROGATA (lt) 37.560
TIPO DI CARBURANTE Gasolio
IMPORTO CARBURANTE (E) 80.00
DATA TRANSAZIONE 23/12/2026 02:03:22
IMPORTO TOTALE (E) 85.0"""


def pdf(text: str) -> bytes:
    """PDF minimo con una riga di testo per ogni riga di `text`."""
    lines = "".join(
        "({}) Tj T* ".format(line.replace("\\", r"\\").replace("(", r"\(").replace(")", r"\)"))
        for line in text.splitlines()
    )
    stream = f"BT /F1 12 Tf 14 TL 50 700 Td {lines}ET"
    objects = [
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
        f"<< /Length {len(stream)} >>\nstream\n{stream}\nendstream",
        "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    ]
    content, offsets = "%PDF-1.4\n", []
    for number, body in enumerate(objects, 1):
        offsets.append(len(content))
        content += f"{number} 0 obj\n{body}\nendobj\n"
    table = "".join(f"{offset:010} 00000 n \n" for offset in offsets)
    trailer = f"trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n{len(content)}\n%%EOF"
    return f"{content}xref\n0 6\n0000000000 65535 f \n{table}{trailer}".encode()


async def test_receipt_is_read_without_saving(client: httpx.AsyncClient) -> None:
    await web_login(client)
    response = await client.post("/v1/fuel-logs/receipt", headers=ORIGIN, content=pdf(RECEIPT))
    assert response.status_code == 200
    # Ora italiana, e solo la spesa per il carburante.
    values = response.json()
    assert datetime.fromisoformat(values.pop("filled_at")) == datetime(2026, 12, 23, 1, 3, 22, tzinfo=UTC)
    assert values == {"liters": 37.56, "price_eur_l": 2.13, "total_eur": 80}
    assert (await client.get("/v1/fuel-logs")).json() == []


@pytest.mark.parametrize(
    "content",
    [
        b"",
        b"non un PDF",
        pdf("Un altro documento"),
        pdf(RECEIPT.replace("Completata", "Annullata")),
        pdf(RECEIPT.replace("37.560", "9999")),
        pdf(RECEIPT.replace("23/12/2026", "32/12/2026")),
    ],
)
async def test_unusable_receipts_are_rejected(client: httpx.AsyncClient, content: bytes) -> None:
    await web_login(client)
    response = await client.post("/v1/fuel-logs/receipt", headers=ORIGIN, content=content)
    assert response.status_code == 422 and isinstance(response.json()["detail"], str)


async def test_receipt_requires_the_site_session(client: httpx.AsyncClient) -> None:
    assert (await client.post("/v1/fuel-logs/receipt", headers=ORIGIN, content=pdf(RECEIPT))).status_code == 401
    await web_login(client)
    assert (await client.post("/v1/fuel-logs/receipt", content=pdf(RECEIPT))).status_code == 403


async def test_consumption_compares_refuels_with_trips(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    assert (await client.get("/v1/stats/consumption", headers=auth)).json() == {
        "stretches": [], "real_liters_per_100km": None, "trip_liters_per_100km": None, "calibration_factor": None,
    }  # fmt: skip
    await add_finished_trip(client, auth)
    for hours, liters in ((-1, 40), (1, 0.08)):
        entry = log(filled_at=(START + timedelta(hours=hours)).isoformat(), liters=liters, price_eur_l=2)
        assert (await client.post("/v1/fuel-logs", headers=auth, json=entry)).status_code == 200
    result = (await client.get("/v1/stats/consumption", headers=auth)).json()
    [stretch] = result["stretches"]
    # Un minuto a 6 l/h: 0,1 litri stimati contro 0,08 messi.
    assert (stretch["trips"], stretch["liters"], stretch["estimated_l"], stretch["issue"]) == (1, 0.08, 0.1, None)
    assert result["calibration_factor"] == 0.8
    assert result["real_liters_per_100km"] < result["trip_liters_per_100km"]
