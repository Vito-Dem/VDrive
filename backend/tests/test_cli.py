from datetime import timedelta

import httpx
import pytest
from sqlalchemy import update

from app.cli import read_password, recompute_stats, set_admin, set_email
from app.db import get_sessionmaker
from app.models import TripStats, User
from app.passwords import NO_PASSWORD
from tests.conftest import create_user, login
from tests.test_api import START, create_trip, sample


async def test_recompute_stats_fixes_saved_trips(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    trip_id = await create_trip(client, auth)
    batch = {"samples": [sample(index) for index in range(61)]}
    await client.post(f"/v1/trips/{trip_id}/samples/batch", headers=auth, json=batch)
    ended = (START + timedelta(minutes=1)).isoformat()
    original = (await client.post(f"/v1/trips/{trip_id}/finish", headers=auth, json={"ended_at": ended})).json()

    async with get_sessionmaker()() as session:
        await session.execute(update(TripStats).values(fuel_l=99.0, distance_km=0))
        await session.commit()

    await recompute_stats()

    fixed = (await client.get(f"/v1/trips/{trip_id}", headers=auth)).json()
    assert fixed["stats"] == original["stats"]


async def test_admin_takes_over_migrated_data(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    """Dopo la migrazione il telefono resta collegato e i dati passano al primo amministratore."""
    trip_id = await create_trip(client, auth)
    async with get_sessionmaker()() as session:
        await session.execute(update(User).values(username="admin", password_hash=NO_PASSWORD, is_admin=True))
        await session.commit()

    await set_admin("Vito@Example.com", "una-password-lunga")

    assert (await client.get("/v1/trips", headers=auth)).status_code == 200
    tokens = (await login(client, "vito@example.com", "una-password-lunga")).json()
    trips = await client.get("/v1/trips", headers={"Authorization": f"Bearer {tokens['access_token']}"})
    assert [trip["id"] for trip in trips.json()] == [trip_id]


async def test_admin_command_resets_password_and_disconnects(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    await set_admin("vito", "una-password-nuova")
    assert (await client.get("/v1/trips", headers=auth)).status_code == 401
    assert (await login(client, "vito")).status_code == 401
    assert (await login(client, "vito", "una-password-nuova")).status_code == 200


async def test_admin_command_validates_email() -> None:
    await create_user("altro")
    for username in ("nome", "nome cognome@example.com", "nome@example"):
        with pytest.raises(SystemExit):
            await set_admin(username, "una-password-nuova")


def test_password_is_asked_again_until_valid(monkeypatch: pytest.MonkeyPatch) -> None:
    answers = iter(["corta", "password-lunga-1", "diversa", "password-lunga-1", "password-lunga-1"])
    monkeypatch.setattr("sys.stdin.isatty", lambda: True, raising=False)
    monkeypatch.setattr("getpass.getpass", lambda prompt: next(answers))
    assert read_password() == "password-lunga-1"
    assert next(answers, None) is None


async def test_set_email_keeps_the_account(client: httpx.AsyncClient) -> None:
    await create_user("vito", is_admin=True)
    await create_user("anna@example.com")
    # Un secondo amministratore lascerebbe i viaggi sul vecchio utente.
    with pytest.raises(SystemExit, match="set-email vito"):
        await set_admin("vito@example.com", "una-password-nuova")
    for email in ("anna@example.com", "non-valida"):
        with pytest.raises(SystemExit):
            await set_email("vito", email)
    await set_email("vito", "Vito@Example.com")
    assert (await login(client, "vito@example.com")).status_code == 200
    assert (await login(client, "vito")).status_code == 401
