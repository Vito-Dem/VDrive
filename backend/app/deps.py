from typing import Annotated

from fastapi import Depends, HTTPException, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession

from app.db import get_session
from app.models import Device, utc_now
from app.security import read_access_token

_bearer = HTTPBearer(auto_error=False)
Session = Annotated[AsyncSession, Depends(get_session)]


async def current_device(
    session: Session,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> Device:
    unauthorized = HTTPException(
        status.HTTP_401_UNAUTHORIZED,
        "Autenticazione richiesta",
        headers={"WWW-Authenticate": "Bearer"},
    )
    if credentials is None:
        raise unauthorized
    device_id = read_access_token(credentials.credentials)
    if device_id is None:
        raise unauthorized
    device = await session.get(Device, device_id)
    if device is None or device.revoked_at is not None:
        raise unauthorized
    device.last_seen_at = utc_now()
    await session.commit()
    return device


CurrentDevice = Annotated[Device, Depends(current_device)]
