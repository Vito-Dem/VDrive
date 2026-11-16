from typing import Annotated

from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession

from app.db import get_session
from app.models import Device, utc_now
from app.security import read_access_token, read_web_token

# "__Host-" obbliga il browser a usare Secure, Path=/ e nessun dominio condiviso.
WEB_COOKIE = "__Host-vdrive"
_SAFE_METHODS = {"GET", "HEAD"}

_bearer = HTTPBearer(auto_error=False)
Session = Annotated[AsyncSession, Depends(get_session)]


async def current_device(
    request: Request,
    session: Session,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> Device:
    unauthorized = HTTPException(
        status.HTTP_401_UNAUTHORIZED,
        "Autenticazione richiesta",
        headers={"WWW-Authenticate": "Bearer"},
    )
    device_id = None
    if credentials is not None:
        device_id = read_access_token(credentials.credentials)
    elif request.method in _SAFE_METHODS and (cookie := request.cookies.get(WEB_COOKIE)):
        # Il sito web è in sola lettura: con il cookie non si può modificare nulla,
        # così una pagina esterna non può sfruttare la sessione del browser.
        device_id = read_web_token(cookie)
    if device_id is None:
        raise unauthorized
    device = await session.get(Device, device_id)
    if device is None or device.revoked_at is not None:
        raise unauthorized
    device.last_seen_at = utc_now()
    await session.commit()
    return device


CurrentDevice = Annotated[Device, Depends(current_device)]
