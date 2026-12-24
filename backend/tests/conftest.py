import os
from collections.abc import AsyncIterator

os.environ.setdefault("VDRIVE_ENVIRONMENT", "test")
os.environ.setdefault("VDRIVE_JWT_SECRET", "test-secret-used-only-by-automated-tests")

import httpx
import pytest
from sqlalchemy import text

from app.accounts import find_user
from app.db import get_sessionmaker
from app.main import app
from app.models import User
from app.passwords import hash_password
from app.rate_limit import login_limiter, refresh_limiter, user_limiter
from app.routes.recovery import last_sent

PASSWORD = "password-di-prova"
_hashes: dict[str, str] = {}


@pytest.fixture(autouse=True)
async def clean_state() -> None:
    login_limiter.reset()
    user_limiter.reset()
    refresh_limiter.reset()
    last_sent.clear()
    async with get_sessionmaker()() as session:
        await session.execute(
            text(
                "TRUNCATE audit_log, exploration_entries, explorations, clear_events, diagnostic_scans, fuel_logs, dtc_events, trip_stats, samples, trips, "
                "refresh_tokens, devices, users CASCADE"
            )
        )
        await session.commit()


@pytest.fixture
async def client() -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="https://testserver") as test_client:
        yield test_client


async def create_user(username: str = "vito", password: str = PASSWORD, is_admin: bool = False) -> str:
    """Crea l'utente, se non esiste già."""
    if password not in _hashes:
        _hashes[password] = await hash_password(password)
    async with get_sessionmaker()() as session:
        if await find_user(session, username) is None:
            session.add(User(username=username, password_hash=_hashes[password], is_admin=is_admin))
            await session.commit()
    return username


async def login(client: httpx.AsyncClient, username: str, password: str = PASSWORD) -> httpx.Response:
    body = {"username": username, "password": password, "device_name": "Telefono"}
    return await client.post("/v1/auth/login", json=body)


async def user_auth(client: httpx.AsyncClient, username: str) -> dict[str, str]:
    """Crea un utente e restituisce le intestazioni del suo telefono."""
    response = await login(client, await create_user(username))
    assert response.status_code == 200
    return {"Authorization": f"Bearer {response.json()['access_token']}"}


@pytest.fixture
async def tokens(client: httpx.AsyncClient) -> dict[str, str]:
    response = await login(client, await create_user())
    assert response.status_code == 200
    return response.json()


@pytest.fixture
def auth(tokens: dict[str, str]) -> dict[str, str]:
    return {"Authorization": f"Bearer {tokens['access_token']}"}
