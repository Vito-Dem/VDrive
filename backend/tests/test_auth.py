import httpx
import jwt
import pytest
from fastapi import Request
from sqlalchemy import select, update

from app.config import get_settings
from app.db import get_sessionmaker
from app.models import AuditLog, User, utc_now
from app.passwords import NO_PASSWORD
from app.rate_limit import client_key, login_limiter
from tests.conftest import create_user, login


async def test_routes_require_authentication(client: httpx.AsyncClient) -> None:
    for method, path in [("GET", "/v1/trips"), ("GET", "/v1/export"), ("GET", "/v1/fuel-logs")]:
        response = await client.request(method, path)
        assert response.status_code == 401


async def test_login_accepts_only_the_right_password(client: httpx.AsyncClient) -> None:
    await create_user()
    good = await login(client, " Vito ")
    assert good.status_code == 200
    assert good.json()["username"] == "vito"
    wrong = await login(client, "vito", "password-sbagliata")
    unknown = await login(client, "nessuno", "password-sbagliata")
    assert wrong.status_code == unknown.status_code == 401
    # Stessa risposta: non si capisce quali nomi utente esistono.
    assert wrong.json() == unknown.json()


async def test_user_without_password_cannot_log_in(client: httpx.AsyncClient) -> None:
    async with get_sessionmaker()() as session:
        session.add(User(username="admin", password_hash=NO_PASSWORD, is_admin=True))
        await session.commit()
    for password in (NO_PASSWORD, "nessun-utente", "x"):
        assert (await login(client, "admin", password)).status_code == 401


async def test_passwords_are_stored_as_argon2_hashes(client: httpx.AsyncClient, tokens: dict[str, str]) -> None:
    async with get_sessionmaker()() as session:
        [stored] = (await session.execute(select(User.password_hash))).scalars()
    assert stored.startswith("$argon2id$")


async def test_logins_are_rate_limited_per_address(client: httpx.AsyncClient) -> None:
    statuses = [(await login(client, f"utente{index}", "sbagliata")).status_code for index in range(11)]
    assert statuses == [401] * 10 + [429]


async def test_logins_are_rate_limited_per_user(client: httpx.AsyncClient) -> None:
    await create_user()
    statuses = []
    for _ in range(11):
        login_limiter.reset()  # Come se ogni tentativo arrivasse da un indirizzo diverso.
        statuses.append((await login(client, "vito", "sbagliata")).status_code)
    assert statuses == [401] * 10 + [429]
    login_limiter.reset()
    assert (await login(client, "vito")).status_code == 429


async def test_client_address_ignores_forged_header(monkeypatch: pytest.MonkeyPatch) -> None:
    def key(headers: dict[str, str]) -> str:
        raw = [(name.encode(), value.encode()) for name, value in headers.items()]
        return client_key(Request({"type": "http", "headers": raw, "client": ("192.0.2.1", 1)}))

    forged = {"cf-connecting-ip": "198.51.100.7"}
    assert key(forged) == "192.0.2.1"
    monkeypatch.setattr(get_settings(), "client_ip_header", "cf-connecting-ip")
    assert key(forged) == "198.51.100.7"
    assert key({"cf-connecting-ip": "2001:db8::1"}) == key({"cf-connecting-ip": "2001:db8::2"})


async def test_disabled_user_loses_access_until_enabled(client: httpx.AsyncClient, tokens: dict[str, str]) -> None:
    auth = {"Authorization": f"Bearer {tokens['access_token']}"}
    async with get_sessionmaker()() as session:
        await session.execute(update(User).values(disabled_at=utc_now()))
        await session.commit()
    assert (await client.get("/v1/trips", headers=auth)).status_code == 401
    assert (await refresh(client, tokens["refresh_token"])).status_code == 401
    assert (await login(client, "vito")).status_code == 401
    async with get_sessionmaker()() as session:
        await session.execute(update(User).values(disabled_at=None))
        await session.commit()
    assert (await refresh(client, tokens["refresh_token"])).status_code == 200


async def test_refresh_rotates_token(client: httpx.AsyncClient, tokens: dict[str, str]) -> None:
    response = await client.post("/v1/auth/refresh", json={"refresh_token": tokens["refresh_token"]})
    assert response.status_code == 200
    assert response.json()["refresh_token"] != tokens["refresh_token"]


async def refresh(client: httpx.AsyncClient, token: str) -> httpx.Response:
    return await client.post("/v1/auth/refresh", json={"refresh_token": token})


async def test_lost_refresh_response_can_be_retried(client: httpx.AsyncClient, tokens: dict[str, str]) -> None:
    lost = (await refresh(client, tokens["refresh_token"])).json()
    retry = await refresh(client, tokens["refresh_token"])
    assert retry.status_code == 200
    assert (await refresh(client, retry.json()["refresh_token"])).status_code == 200
    assert lost["refresh_token"] != retry.json()["refresh_token"]


async def test_old_token_after_confirmation_revokes_device(client: httpx.AsyncClient, tokens: dict[str, str]) -> None:
    second = (await refresh(client, tokens["refresh_token"])).json()
    third = (await refresh(client, second["refresh_token"])).json()
    assert (await refresh(client, tokens["refresh_token"])).status_code == 401
    assert (await refresh(client, third["refresh_token"])).status_code == 401
    access = await client.get("/v1/trips", headers={"Authorization": f"Bearer {third['access_token']}"})
    assert access.status_code == 401
    async with get_sessionmaker()() as session:
        actions = (await session.execute(select(AuditLog.action))).scalars().all()
    assert "refresh_reuse_detected" in actions


async def test_replaced_token_revokes_device(client: httpx.AsyncClient, tokens: dict[str, str]) -> None:
    replaced = (await refresh(client, tokens["refresh_token"])).json()
    current = (await refresh(client, tokens["refresh_token"])).json()
    assert (await refresh(client, replaced["refresh_token"])).status_code == 401
    assert (await refresh(client, current["refresh_token"])).status_code == 401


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
