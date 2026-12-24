import uuid
from dataclasses import dataclass
from typing import Annotated, TypeVar
from urllib.parse import urlsplit

from fastapi import Depends, HTTPException, Request, status
from fastapi.security import HTTPAuthorizationCredentials, HTTPBearer
from sqlalchemy.ext.asyncio import AsyncSession

from app.db import get_session
from app.models import ClearEvent, Device, DiagnosticScan, DtcEvent, Exploration, FuelLog, Trip, User, utc_now
from app.security import read_access_token, read_web_token

# "__Host-" obbliga il browser a usare Secure, Path=/ e nessun dominio condiviso.
WEB_COOKIE = "__Host-vdrive"
_SAFE_METHODS = {"GET", "HEAD"}

_bearer = HTTPBearer(auto_error=False)
Session = Annotated[AsyncSession, Depends(get_session)]
Owned = TypeVar("Owned", Trip, DtcEvent, FuelLog, DiagnosticScan, ClearEvent, Exploration)


@dataclass(frozen=True)
class WebSession:
    device: Device
    user: User


def require_same_origin(request: Request) -> None:
    """Il cookie è SameSite=Strict; il controllo dell'origine è una seconda barriera."""
    origin = request.headers.get("origin")
    if origin is None or urlsplit(origin).netloc != request.headers.get("host"):
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Origine non consentita")


async def _active_session(session: AsyncSession, device_id: uuid.UUID | None) -> WebSession:
    """Dispositivo non revocato di un utente attivo, oppure 401."""
    device = await session.get(Device, device_id) if device_id else None
    user = await session.get(User, device.user_id) if device and device.revoked_at is None else None
    if device is None or user is None or user.disabled_at is not None:
        raise HTTPException(
            status.HTTP_401_UNAUTHORIZED,
            "Autenticazione richiesta",
            headers={"WWW-Authenticate": "Bearer"},
        )
    device.last_seen_at = utc_now()
    await session.commit()
    return WebSession(device=device, user=user)


def _cookie_device(request: Request) -> uuid.UUID | None:
    cookie = request.cookies.get(WEB_COOKIE)
    return read_web_token(cookie) if cookie else None


async def current_device(
    request: Request,
    session: Session,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> Device:
    device_id = None
    if credentials is not None:
        device_id = read_access_token(credentials.credentials)
    elif request.method in _SAFE_METHODS:
        # Con il cookie i dati dell'auto sono in sola lettura, così una pagina esterna non può
        # sfruttare la sessione del browser. Unica eccezione i rifornimenti: vedi editing_device.
        device_id = _cookie_device(request)
    return (await _active_session(session, device_id)).device


async def editing_device(
    request: Request,
    session: Session,
    credentials: Annotated[HTTPAuthorizationCredentials | None, Depends(_bearer)],
) -> Device:
    """Per i dati modificabili anche dal sito: con il cookie la richiesta deve partire dal sito stesso."""
    if credentials is not None:
        return await current_device(request, session, credentials)
    return (await web_session(request, session)).device


async def web_session(request: Request, session: Session) -> WebSession:
    """Sessione del sito, per la gestione degli account: le modifiche devono partire dal sito stesso."""
    if request.method not in _SAFE_METHODS:
        require_same_origin(request)
    return await _active_session(session, _cookie_device(request))


CurrentDevice = Annotated[Device, Depends(current_device)]
EditingDevice = Annotated[Device, Depends(editing_device)]
CurrentWebSession = Annotated[WebSession, Depends(web_session)]


async def admin_session(current: CurrentWebSession) -> WebSession:
    if not current.user.is_admin:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "Serve un amministratore")
    return current


AdminSession = Annotated[WebSession, Depends(admin_session)]


async def get_owned(session: AsyncSession, device: Device, model: type[Owned], row_id: uuid.UUID, missing: str) -> Owned:
    """Riga dell'utente corrente: quella di un altro utente risulta inesistente."""
    row = await session.get(model, row_id, populate_existing=True)
    if row is None or row.user_id != device.user_id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, missing)
    return row
