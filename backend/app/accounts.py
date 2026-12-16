"""Operazioni sugli account comuni a API, sito e riga di comando."""

import uuid

from fastapi import HTTPException, Request, status
from sqlalchemy import select, update
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import Device, User, audit, utc_now
from app.passwords import normalize_username, verify_password
from app.rate_limit import client_key, login_limiter, user_limiter


async def find_user(session: AsyncSession, username: str) -> User | None:
    return (await session.execute(select(User).where(User.username == username))).scalar_one_or_none()


async def open_device(session: AsyncSession, request: Request, username: str, password: str, device_name: str) -> Device:
    """Controlla nome utente e password e collega il dispositivo: vale per il telefono e per il browser."""
    username = normalize_username(username)
    login_limiter.check(client_key(request))
    user_limiter.check(username)
    user = await find_user(session, username)
    valid = await verify_password(user.password_hash if user else None, password)
    if user is None or not valid or user.disabled_at is not None:
        session.add(audit("login_failed", user_id=user.id if user else None))
        await session.commit()
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Nome utente o password non validi")
    user_limiter.forget(username)

    device = Device(user_id=user.id, name=device_name)
    session.add(device)
    await session.flush()
    return device


async def revoke_devices(session: AsyncSession, user_id: uuid.UUID, keep: uuid.UUID | None = None) -> None:
    query = update(Device).where(Device.user_id == user_id, Device.revoked_at.is_(None))
    if keep is not None:
        query = query.where(Device.id != keep)
    await session.execute(query.values(revoked_at=utc_now()))
