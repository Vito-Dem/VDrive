"""Password dimenticata: richiesta del link, email e nuova password."""

import re

import httpx
import pytest
from sqlalchemy import update

from app import mail
from app.config import get_settings
from app.db import get_sessionmaker
from app.mail import MailError, send_mail
from app.models import User, utc_now
from app.rate_limit import login_limiter
from app.routes import recovery
from app.security import create_access_token, create_web_token
from tests.conftest import PASSWORD, create_user, login, user_auth
from tests.test_web import ORIGIN, web_login

EMAIL = "anna@example.com"
NEW_PASSWORD = "un-altra-password"
Outbox = list[tuple[str, str, str, str]]


@pytest.fixture
def outbox(monkeypatch: pytest.MonkeyPatch) -> Outbox:
    sent: Outbox = []

    async def fake_send(*message: str) -> None:
        sent.append(message)

    monkeypatch.setattr(recovery, "send_mail", fake_send)
    monkeypatch.setattr(get_settings(), "public_url", "https://drive.example.com/")
    return sent


async def forgot(client: httpx.AsyncClient, email: str = EMAIL) -> httpx.Response:
    return await client.post("/v1/web/password/forgot", headers=ORIGIN, json={"email": email})


async def reset(client: httpx.AsyncClient, token: str, password: str = NEW_PASSWORD) -> httpx.Response:
    body = {"token": token, "password": password}
    return await client.post("/v1/web/password/reset", headers=ORIGIN, json=body)


async def request_token(client: httpx.AsyncClient, outbox: Outbox) -> str:
    recovery.last_sent.clear()
    assert (await forgot(client)).status_code == 204
    match = re.search(r"https://drive\.example\.com/#/reimposta-password\?token=(\S+)", outbox[-1][3])
    assert match is not None and match[0] in outbox[-1][2]
    return match[1]


async def test_link_sets_a_new_password_once(client: httpx.AsyncClient, outbox: Outbox) -> None:
    phone = await user_auth(client, EMAIL)
    token = await request_token(client, outbox)
    assert outbox[0][0] == EMAIL
    assert (await login(client, EMAIL)).status_code == 200  # La richiesta da sola non cambia nulla.

    assert (await reset(client, token, "corta")).status_code == 422
    assert (await reset(client, token)).status_code == 204
    assert (await client.get("/v1/trips", headers=phone)).status_code == 401
    assert (await login(client, EMAIL)).status_code == 401
    assert (await login(client, EMAIL, NEW_PASSWORD)).status_code == 200
    assert (await reset(client, token, PASSWORD)).status_code == 400


async def test_response_does_not_reveal_accounts(client: httpx.AsyncClient, outbox: Outbox) -> None:
    await create_user(EMAIL)
    await create_user("vecchio-nome")
    known = await forgot(client, " Anna@Example.com ")
    for unknown in ("nessuno@example.com", "vecchio-nome", "x"):
        response = await forgot(client, unknown)
        assert (response.status_code, response.content) == (known.status_code, known.content) == (204, b"")
    assert [message[0] for message in outbox] == [EMAIL]


async def test_repeated_requests_send_one_email(client: httpx.AsyncClient, outbox: Outbox) -> None:
    await create_user(EMAIL)
    statuses = [(await forgot(client)).status_code for _ in range(11)]
    assert statuses == [204] * 10 + [429]
    assert len(outbox) == 1


async def test_failed_email_can_be_retried(client: httpx.AsyncClient, monkeypatch: pytest.MonkeyPatch, outbox: Outbox) -> None:
    await create_user(EMAIL)
    working = recovery.send_mail

    async def broken(*_: str) -> None:
        raise MailError("VdMail spento")

    monkeypatch.setattr(recovery, "send_mail", broken)
    assert (await forgot(client)).status_code == 204
    monkeypatch.setattr(recovery, "send_mail", working)
    assert (await forgot(client)).status_code == 204
    assert len(outbox) == 1


async def test_link_dies_when_email_changes_or_expires(
    client: httpx.AsyncClient, outbox: Outbox, monkeypatch: pytest.MonkeyPatch
) -> None:
    await create_user(EMAIL)
    monkeypatch.setattr(get_settings(), "reset_token_seconds", -1)
    assert (await reset(client, await request_token(client, outbox))).status_code == 400
    monkeypatch.setattr(get_settings(), "reset_token_seconds", 3600)

    token = await request_token(client, outbox)
    await web_login(client, EMAIL)
    body = {"current_password": PASSWORD, "email": "nuova@example.com"}
    assert (await client.post("/v1/web/email", headers=ORIGIN, json=body)).status_code == 204
    assert (await reset(client, token)).status_code == 400


async def test_disabled_user_cannot_recover(client: httpx.AsyncClient, outbox: Outbox) -> None:
    await create_user(EMAIL)
    token = await request_token(client, outbox)
    async with get_sessionmaker()() as session:
        await session.execute(update(User).values(disabled_at=utc_now()))
        await session.commit()
    recovery.last_sent.clear()
    await forgot(client)
    assert len(outbox) == 1
    assert (await reset(client, token)).status_code == 400


async def test_other_tokens_are_rejected(client: httpx.AsyncClient, outbox: Outbox) -> None:
    await create_user(EMAIL)
    token = await request_token(client, outbox)
    async with get_sessionmaker()() as session:
        user = (await session.execute(User.__table__.select())).one()
    for wrong in ("x", create_access_token(user.id), create_web_token(user.id)):
        assert (await reset(client, wrong)).status_code == 400
    # E il link non vale come sessione.
    assert (await client.get("/v1/trips", headers={"Authorization": f"Bearer {token}"})).status_code == 401


async def test_recovery_requires_same_origin(client: httpx.AsyncClient, outbox: Outbox) -> None:
    await create_user(EMAIL)
    token = await request_token(client, outbox)
    for path, body in (("forgot", {"email": EMAIL}), ("reset", {"token": token, "password": NEW_PASSWORD})):
        assert (await client.post(f"/v1/web/password/{path}", json=body)).status_code == 403


async def test_reset_unlocks_a_user_blocked_by_wrong_attempts(client: httpx.AsyncClient, outbox: Outbox) -> None:
    await create_user(EMAIL)
    for _ in range(10):
        await login(client, EMAIL, "sbagliata")
    login_limiter.reset()
    assert (await login(client, EMAIL)).status_code == 429
    login_limiter.reset()
    assert (await reset(client, await request_token(client, outbox))).status_code == 204
    assert (await login(client, EMAIL, NEW_PASSWORD)).status_code == 200


async def test_vdmail_protocol(monkeypatch: pytest.MonkeyPatch) -> None:
    requests: list[httpx.Request] = []
    status = 202

    def answer(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(200, json={"access_token": "abc"}) if request.url.path == "/connect/token" else httpx.Response(status)

    real_client = httpx.AsyncClient
    monkeypatch.setattr(
        mail.httpx, "AsyncClient", lambda **options: real_client(transport=httpx.MockTransport(answer), **options)
    )
    with pytest.raises(MailError, match="non configurato"):
        await send_mail(EMAIL, "Oggetto", "<p>Ciao</p>", "Ciao")
    for name, value in (("vdmail_url", "http://vdmail:8080"), ("vdmail_client_id", "id"), ("vdmail_client_secret", "segreto")):
        monkeypatch.setattr(get_settings(), name, value)
    await send_mail(EMAIL, "Oggetto", "<p>Ciao</p>", "Ciao")
    assert b"grant_type=client_credentials" in requests[0].content and b"scope=mail.send" in requests[0].content
    assert str(requests[1].url) == "http://vdmail:8080/api/send"
    assert requests[1].headers["authorization"] == "Bearer abc"
    status = 429
    with pytest.raises(MailError, match="429"):
        await send_mail(EMAIL, "Oggetto", "<p>Ciao</p>", "Ciao")
