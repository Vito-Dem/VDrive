from datetime import timedelta

import httpx
import jwt
from sqlalchemy import select

from app.db import get_sessionmaker
from app.models import AuditLog
from tests.conftest import create_code


async def test_routes_require_authentication(client: httpx.AsyncClient) -> None:
    for method, path in [("GET", "/v1/trips"), ("GET", "/v1/export"), ("GET", "/v1/fuel-logs")]:
        response = await client.request(method, path)
        assert response.status_code == 401


async def test_pairing_code_works_only_once(client: httpx.AsyncClient) -> None:
    code = await create_code()
    first = await client.post("/v1/auth/pair", json={"code": code.lower(), "device_name": "A"})
    second = await client.post("/v1/auth/pair", json={"code": code, "device_name": "B"})
    assert first.status_code == 200
    assert second.status_code == 401


async def test_expired_pairing_code_is_rejected(client: httpx.AsyncClient) -> None:
    code = await create_code(valid_for=timedelta(seconds=-1))
    response = await client.post("/v1/auth/pair", json={"code": code, "device_name": "A"})
    assert response.status_code == 401


async def test_pairing_attempts_are_rate_limited(client: httpx.AsyncClient) -> None:
    statuses = [
        (await client.post("/v1/auth/pair", json={"code": "WRONG-CODE-123", "device_name": "A"})).status_code
        for _ in range(6)
    ]
    assert statuses == [401] * 5 + [429]


async def test_refresh_rotates_token(client: httpx.AsyncClient, tokens: dict[str, str]) -> None:
    response = await client.post("/v1/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
    assert response.status_code == 200
    assert response.json()["refresh_token"] != tokens["refresh_token"]


async def test_refresh_reuse_revokes_device(client: httpx.AsyncClient, tokens: dict[str, str]) -> None:
    rotated = (await client.post("/v1/auth/refresh", json={"refresh_token": tokens["refresh_token"]})).json()
    reused = await client.post("/v1/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
    assert reused.status_code == 401

    new_token = await client.post("/v1/auth/refresh", json={"refresh_token": rotated["refresh_token"]})
    access = await client.get("/v1/trips", headers={"Authorization": f"Bearer {rotated['access_token']}"})
    assert new_token.status_code == 401
    assert access.status_code == 401
    async with get_sessionmaker()() as session:
        actions = (await session.execute(select(AuditLog.action))).scalars().all()
    assert "refresh_reuse_detected" in actions


async def test_revoked_device_loses_access(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    assert (await client.post("/v1/auth/revoke", headers=auth)).status_code == 204
    assert (await client.get("/v1/trips", headers=auth)).status_code == 401


async def test_forged_token_is_rejected(client: httpx.AsyncClient) -> None:
    forged = jwt.encode({"sub": "x", "aud": "vdrive-api"}, "another-secret-with-enough-length-1234", "HS256")
    response = await client.get("/v1/trips", headers={"Authorization": f"Bearer {forged}"})
    assert response.status_code == 401


async def test_api_docs_are_disabled(client: httpx.AsyncClient) -> None:
    assert (await client.get("/docs")).status_code == 404
    assert (await client.get("/openapi.json")).status_code == 404
