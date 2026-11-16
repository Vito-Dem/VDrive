import os
from collections.abc import AsyncIterator
from datetime import UTC, datetime, timedelta

os.environ.setdefault("VDRIVE_ENVIRONMENT", "test")
os.environ.setdefault("VDRIVE_JWT_SECRET", "test-secret-used-only-by-automated-tests")

import httpx
import pytest
from sqlalchemy import text

from app.db import get_sessionmaker
from app.main import app
from app.models import PairingCode
from app.rate_limit import pair_limiter, refresh_limiter
from app.security import hash_secret

CODE = "ABCD-EFGH-JKLM"


@pytest.fixture(autouse=True)
async def clean_state() -> None:
    pair_limiter.reset()
    refresh_limiter.reset()
    async with get_sessionmaker()() as session:
        await session.execute(
            text(
                "TRUNCATE audit_log, exploration_entries, explorations, clear_events, diagnostic_scans, fuel_logs, dtc_events, trip_stats, samples, trips, "
                "refresh_tokens, pairing_codes, devices CASCADE"
            )
        )
        await session.commit()


@pytest.fixture
async def client() -> AsyncIterator[httpx.AsyncClient]:
    transport = httpx.ASGITransport(app=app)
    async with httpx.AsyncClient(transport=transport, base_url="https://testserver") as test_client:
        yield test_client


async def create_code(code: str = CODE, valid_for: timedelta = timedelta(minutes=5)) -> str:
    async with get_sessionmaker()() as session:
        session.add(PairingCode(code_hash=hash_secret(code), expires_at=datetime.now(UTC) + valid_for))
        await session.commit()
    return code


@pytest.fixture
async def tokens(client: httpx.AsyncClient) -> dict[str, str]:
    code = await create_code()
    response = await client.post("/v1/auth/pair", json={"code": code, "device_name": "Telefono"})
    assert response.status_code == 200
    return response.json()


@pytest.fixture
def auth(tokens: dict[str, str]) -> dict[str, str]:
    return {"Authorization": f"Bearer {tokens['access_token']}"}
