import httpx

from app.deps import WEB_COOKIE
from tests.conftest import PASSWORD, create_user, login, user_auth
from tests.test_web import ORIGIN, web_login

NEW_PASSWORD = "un-altra-password"


async def find(client: httpx.AsyncClient, username: str) -> dict:
    users = (await client.get("/v1/web/users")).json()
    return next(user for user in users if user["username"] == username)


async def test_admin_creates_a_user_who_can_log_in(client: httpx.AsyncClient) -> None:
    await web_login(client, "capo", is_admin=True)
    body = {"username": "Anna@Example.com", "password": PASSWORD}
    created = await client.post("/v1/web/users", headers=ORIGIN, json=body)
    assert created.status_code == 201
    assert created.json()["username"] == "anna@example.com"
    assert "password" not in created.text
    assert (await client.post("/v1/web/users", headers=ORIGIN, json=body)).status_code == 409
    assert (await login(client, "anna@example.com")).status_code == 200
    assert [device["name"] for device in (await find(client, "anna@example.com"))["devices"]] == ["Telefono"]


async def test_weak_credentials_are_rejected(client: httpx.AsyncClient) -> None:
    await web_login(client, "capo", is_admin=True)
    for body in ({"username": "anna@example.com", "password": "corta"}, {"username": "anna", "password": PASSWORD}):
        assert (await client.post("/v1/web/users", headers=ORIGIN, json=body)).status_code == 422


async def test_user_management_is_for_admins_only(client: httpx.AsyncClient, auth: dict[str, str]) -> None:
    target = "11111111-1111-4111-8111-111111111111"
    calls = [
        ("GET", "/v1/web/users", None),
        ("POST", "/v1/web/users", {"username": "intruso@example.com", "password": PASSWORD, "is_admin": True}),
        ("POST", f"/v1/web/users/{target}/password", {"password": PASSWORD}),
        ("PUT", f"/v1/web/users/{target}/status", {"disabled": True}),
    ]
    for method, path, body in calls:
        assert (await client.request(method, path, headers=ORIGIN, json=body)).status_code == 401
        # Il token del telefono non vale per la gestione degli account.
        assert (await client.request(method, path, headers={**ORIGIN, **auth}, json=body)).status_code == 401
    await web_login(client)
    for method, path, body in calls:
        assert (await client.request(method, path, headers=ORIGIN, json=body)).status_code == 403


async def test_account_changes_require_same_origin(client: httpx.AsyncClient) -> None:
    await web_login(client, "capo", is_admin=True)
    device = (await client.get("/v1/web/devices")).json()[0]["id"]
    calls = [
        ("/v1/web/users", {"username": "intruso@example.com", "password": PASSWORD}),
        ("/v1/web/password", {"current_password": PASSWORD, "new_password": NEW_PASSWORD}),
        ("/v1/web/email", {"current_password": PASSWORD, "email": "intruso@example.com"}),
        (f"/v1/web/devices/{device}/revoke", None),
    ]
    for path, body in calls:
        assert (await client.post(path, json=body)).status_code == 403
        assert (await client.post(path, headers={"Origin": "https://evil.example"}, json=body)).status_code == 403


async def test_admin_resets_password_and_disables(client: httpx.AsyncClient) -> None:
    auth = await user_auth(client, "anna")
    await web_login(client, "capo", is_admin=True)
    path = f"/v1/web/users/{(await find(client, 'anna'))['id']}"

    reset = await client.post(f"{path}/password", headers=ORIGIN, json={"password": NEW_PASSWORD})
    assert reset.status_code == 204
    assert (await client.get("/v1/trips", headers=auth)).status_code == 401
    assert (await login(client, "anna")).status_code == 401
    assert (await login(client, "anna", NEW_PASSWORD)).status_code == 200

    assert (await client.put(f"{path}/status", headers=ORIGIN, json={"disabled": True})).status_code == 204
    assert (await find(client, "anna"))["disabled"] is True
    assert (await login(client, "anna", NEW_PASSWORD)).status_code == 401
    assert (await client.put(f"{path}/status", headers=ORIGIN, json={"disabled": False})).status_code == 204
    assert (await login(client, "anna", NEW_PASSWORD)).status_code == 200


async def test_admin_cannot_lock_themselves_out(client: httpx.AsyncClient) -> None:
    await web_login(client, "capo", is_admin=True)
    path = f"/v1/web/users/{(await find(client, 'capo'))['id']}"
    assert (await client.put(f"{path}/status", headers=ORIGIN, json={"disabled": True})).status_code == 409
    assert (await client.post(f"{path}/password", headers=ORIGIN, json={"password": PASSWORD})).status_code == 409


async def test_password_change_disconnects_other_devices(client: httpx.AsyncClient) -> None:
    await web_login(client, "anna")
    phone = (await login(client, "anna")).json()
    auth = {"Authorization": f"Bearer {phone['access_token']}"}
    wrong = {"current_password": "sbagliata", "new_password": NEW_PASSWORD}
    assert (await client.post("/v1/web/password", headers=ORIGIN, json=wrong)).status_code == 403
    right = {"current_password": PASSWORD, "new_password": NEW_PASSWORD}
    assert (await client.post("/v1/web/password", headers=ORIGIN, json=right)).status_code == 204

    assert (await client.get("/v1/web/session")).status_code == 200
    assert (await client.get("/v1/trips", headers=auth)).status_code == 401
    assert (await login(client, "anna")).status_code == 401
    assert (await login(client, "anna", NEW_PASSWORD)).status_code == 200


async def test_users_revoke_only_their_own_devices(client: httpx.AsyncClient) -> None:
    anna = await user_auth(client, "anna")
    await web_login(client, "capo", is_admin=True)
    anna_device = (await find(client, "anna"))["devices"][0]["id"]
    capo_cookie = client.cookies[WEB_COOKIE]

    client.cookies.clear()
    await web_login(client, "bruno")
    assert len((await client.get("/v1/web/devices")).json()) == 1
    assert (await client.post(f"/v1/web/devices/{anna_device}/revoke", headers=ORIGIN)).status_code == 404
    assert (await client.get("/v1/trips", headers=anna)).status_code == 200

    client.cookies.clear()
    client.cookies.set(WEB_COOKIE, capo_cookie)
    assert (await client.post(f"/v1/web/devices/{anna_device}/revoke", headers=ORIGIN)).status_code == 204
    assert (await client.get("/v1/trips", headers=anna)).status_code == 401


async def test_email_replaces_the_old_username(client: httpx.AsyncClient) -> None:
    await create_user("bruno@example.com")
    phone = await user_auth(client, "anna")
    await web_login(client, "anna")

    async def change(email: str, password: str = PASSWORD) -> int:
        body = {"current_password": password, "email": email}
        return (await client.post("/v1/web/email", headers=ORIGIN, json=body)).status_code

    assert await change("anna@example.com", "sbagliata") == 403
    assert await change("bruno@example.com") == 409
    assert await change("non-valida") == 422
    assert await change(" Anna@Example.com ") == 204

    # Dati e dispositivi restano collegati: cambia solo il modo di accedere.
    assert (await client.get("/v1/trips", headers=phone)).status_code == 200
    assert (await client.get("/v1/web/session")).json()["username"] == "anna@example.com"
    assert (await login(client, "anna")).status_code == 401
    assert (await login(client, "ANNA@example.com")).status_code == 200
